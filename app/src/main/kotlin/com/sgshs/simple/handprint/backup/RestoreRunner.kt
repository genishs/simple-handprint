package com.sgshs.simple.handprint.backup

import android.database.sqlite.SQLiteFullException
import com.sgshs.simple.handprint.core.backup.BackupCancelledException
import com.sgshs.simple.handprint.core.backup.BackupErrorKind
import com.sgshs.simple.handprint.core.backup.BackupException
import com.sgshs.simple.handprint.core.backup.BackupFormat
import com.sgshs.simple.handprint.core.backup.BackupManifest
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.ImportStatus
import com.sgshs.simple.handprint.data.MetaEntity
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.isNoSpace
import com.sgshs.simple.handprint.data.isWriteOutOfSpace
import com.sgshs.simple.handprint.data.recalculatePathDates
import com.sgshs.simple.handprint.importer.BACKUP_FORMAT_KIND
import com.sgshs.simple.handprint.importer.ImportSource
import com.sgshs.simple.handprint.importer.UtcRange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicBoolean

/** 시험용 끼어들 자리. 여기서 던지거나 취소하면 되살리기가 통째로 되돌아가야 한다. */
internal class RestoreHooks(
    /** 확인·되살리기 모두: 읽는 쪽이 묶음을 넘길 때마다, 받는 쪽([RestoreWalk]) 안에서. */
    val inSink: () -> Unit = {},
    /** 되살리는 중 진행을 알릴 때마다(묶음을 넣은 뒤), 같은 트랜잭션 안에서. */
    val afterBatch: () -> Unit = {},
    /** 기록을 다 넣고 경로 점의 날짜를 다시 계산하기 직전. */
    val beforePathDates: () -> Unit = {},
    /** 이력까지 쓴 뒤 확정 직전. */
    val beforeCommit: () -> Unit = {},
    /** 실패·취소로 되돌리고 WAL 을 비운 뒤, 이력 한 줄을 쓰기 직전. */
    val beforeFailureRecord: () -> Unit = {},
    /** 확인을 끝까지 마치고 결과를 돌려주기 직전(여기서 온 취소는 확인하는 쪽이 듣지 못한다). */
    val afterCheck: () -> Unit = {},
)

/**
 * 백업 파일 **확인하기**([check])와 **되살리기**([restore])(docs/tech/0.2-plan.md 「확인하고 되살리기」, 0.2 T4). 화면은 모른다.
 *
 * ```
 * check(source)  → 앱 폴더로 복사 → 끝까지 검사하며 폰과 견줌(DB 를 바꾸지 않음) → RestorePreview
 * restore(preview) → 한 트랜잭션: 다시 검사하며 없는 것만 넣기 → 경로 점 날짜 → ownerId·lastBackupAt → 이력 한 줄
 * discard(preview) → 사본을 지움(이력 없음)
 * ```
 *
 * - **이 폰에 없는 기록만 더한다.** 이미 있는 행은 읽기만 한다. 폰의 장소의 **빈 이름**은 파일의 것으로 채운다. 경로 점의 `offsetMin`·`localDate` 만은 다른 값에서 계산한 것이라,
 *   파일이 새 방문·이동을 더하면 그 시각의 점이 규칙대로 다시 계산된다(decisions.md 7절).
 * - 한 번에 하나만 돈다([check]·[restore] 가 이미 도는 중이면 [IllegalStateException]). 가져오기·지우기와 겹치지 않게 하는 것은 입구(T5)의 몫이다.
 * - 사본은 `workDir/restore-*` 이고 [restore]·[discard]·실패·취소 뒤에 남지 않는다. 프로세스가 죽어 남은 것은 [purgeLeftovers].
 * - 로그를 남기지 않는다. 예외 메시지·원인을 밖으로 내지 않는다(값·파일 이름이 섞일 수 있다).
 *
 * **[check]·[restore]·[discard] 는 어느 스레드에서 불러도 된다(메인 포함).** 소스의 이름·크기·열기와 디스크는 IO 코루틴에서만 만진다.
 * [ImportSource.release] 는 부르지 않는다(소스를 준 쪽이 [check] 가 끝난 뒤 부른다).
 *
 * @param onDataChanged 기록이나 이력이 바뀐 뒤(확정·실패·취소) 불린다. 화면이 DB 를 다시 읽게 하는 데 쓴다.
 * @param freeSpace [workDir] 이 있는 저장공간의 빈 바이트. DB 도 같은 저장공간에 있다.
 */
class RestoreRunner internal constructor(
    private val db: AppDatabase,
    private val workDir: File,
    private val scope: CoroutineScope,
    private val onDataChanged: () -> Unit,
    private val clock: () -> Long,
    private val ids: UuidV7,
    private val freeSpace: () -> Long,
    private val maxBytes: Long,
    private val batchSize: Int,
    private val hooks: RestoreHooks,
) {
    constructor(db: AppDatabase, workDir: File, scope: CoroutineScope, onDataChanged: () -> Unit = {}) : this(
        db, workDir, scope, onDataChanged, System::currentTimeMillis, UuidV7.shared,
        { workDir.apply { mkdirs() }.usableSpace }, BackupFormat.MAX_BYTES, BackupReader.DEFAULT_BATCH_SIZE, RestoreHooks(),
    )

    private val active = AtomicBoolean(false)

    // 지금 쥐고 있는 사본(확인 중이거나 미리 보기가 살아 있는 것). [purgeLeftovers] 가 건드리지 않는다. [lock] 으로만 만진다.
    private val held = HashSet<File>()
    private val lock = Any()

    /**
     * 파일을 앱 폴더로 복사해 처음부터 끝까지 검사하고 폰과 견준다. **DB 를 바꾸지 않는다.** [ImportSource.open] 은 한 번만 부른다.
     * 앞서 만든 미리 보기의 사본은 여기서 지운다(미리 보기는 한 번에 하나).
     */
    fun check(source: ImportSource): RestoreJob<CheckOutcome> {
        claim()
        val job = RestoreJob<CheckOutcome>(RestoreProgress.Phase.COPYING)
        job.outcome = scope.async(Dispatchers.IO) {
            try {
                runCheck(source, job)
            } finally {
                finish(job)
            }
        }
        return job
    }

    /** 미리 보기의 파일을 되살린다. 미리 보기는 한 번만 쓴다 — 어떻게 끝나든 사본을 지운다. */
    fun restore(preview: RestorePreview): RestoreJob<RestoreOutcome> {
        claim()
        val job = RestoreJob<RestoreOutcome>(RestoreProgress.Phase.RESTORING)
        if (!preview.consume()) {
            finish(job)
            job.outcome = CompletableDeferred(RestoreOutcome.Failed(RestoreError.IO))
            return job
        }
        job.outcome = scope.async(Dispatchers.IO) {
            try {
                runRestore(preview, job)
            } finally {
                release(preview.file)
                finish(job)
            }
        }
        return job
    }

    /** 미리 보기를 닫는다: 사본을 지운다. 이력은 남기지 않는다. 이미 쓴 미리 보기면 아무것도 안 한다. */
    fun discard(preview: RestorePreview): Job = scope.launch(Dispatchers.IO) { if (preview.consume()) release(preview.file) }

    /** 앱이 시작될 때 부른다(백그라운드 스레드). 앞선 프로세스가 죽으며 남긴 사본을 지운다. */
    fun purgeLeftovers() {
        synchronized(lock) {
            workDir.listFiles { f -> f.name.startsWith(FILE_PREFIX) }?.forEach { if (it !in held) it.delete() }
        }
    }

    private fun claim() = check(active.compareAndSet(false, true)) { "이미 확인하거나 되살리는 중이다" }

    private fun finish(job: RestoreJob<*>) {
        job.progressFlow.value = job.progressFlow.value.copy(phase = RestoreProgress.Phase.FINISHED)
        active.set(false)
    }

    private fun release(file: File) {
        synchronized(lock) {
            file.delete()
            held.remove(file)
        }
    }

    // ---- 확인 ----

    private class Failure(val error: RestoreError) : RuntimeException()

    private fun runCheck(source: ImportSource, job: RestoreJob<CheckOutcome>): CheckOutcome {
        var copy: File? = null
        var keep = false
        try {
            synchronized(lock) { held.toList() }.forEach(::release)
            val size = quietly { source.sizeBytes }
            if (size != null && size > maxBytes) return CheckOutcome.Failed(RestoreError.TOO_LARGE)
            val name = quietly { source.displayName }
            workDir.mkdirs()
            if (size != null && freeSpace() < size) return CheckOutcome.Failed(RestoreError.NO_SPACE)
            val file = File(workDir, "$FILE_PREFIX${ids.next()}.tmp")
            synchronized(lock) { held.add(file) }
            copy = file
            copy(source, file, size, job)

            val reader = BackupReader(batchSize, maxBytes)
            job.progressFlow.value = RestoreProgress(RestoreProgress.Phase.CHECKING, 0L, null)
            // 처음의 행 수와 뒤의 키 조회가 같은 순간을 보게 한 트랜잭션에서 읽는다. 쓰지 않는다.
            val preview = db.runInTransaction(
                Callable {
                    val walk = RestoreWalk(db, apply = false, onBatch = hooks.inSink)
                    val manifest = reader.read(
                        file,
                        walk,
                        progress = { done, total -> job.progressFlow.value = RestoreProgress(RestoreProgress.Phase.CHECKING, done, total) },
                        isCancelled = { job.isCancelRequested },
                    )
                    previewOf(manifest, walk, file, name)
                },
            )
            hooks.afterCheck()
            keep = true
            return CheckOutcome.Ready(preview)
        } catch (t: Throwable) {
            val error = errorOf(t) ?: return CheckOutcome.Cancelled
            return CheckOutcome.Failed(error)
        } finally {
            if (!keep) copy?.let(::release)
        }
    }

    private fun copy(source: ImportSource, target: File, size: Long?, job: RestoreJob<CheckOutcome>) {
        val input = try {
            source.open()
        } catch (_: Exception) {
            throw Failure(RestoreError.IO)
        }
        input.use {
            val out = try {
                FileOutputStream(target)
            } catch (e: IOException) {
                throw Failure(writeError(e))
            }
            out.use {
                val buffer = ByteArray(COPY_BUFFER)
                var total = 0L
                while (true) {
                    if (job.isCancelRequested) throw BackupCancelledException()
                    val n = try {
                        input.read(buffer)
                    } catch (_: Exception) {
                        throw Failure(RestoreError.IO)
                    }
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw Failure(RestoreError.TOO_LARGE)
                    try {
                        out.write(buffer, 0, n)
                    } catch (e: IOException) {
                        throw Failure(writeError(e))
                    }
                    job.progressFlow.value = RestoreProgress(RestoreProgress.Phase.COPYING, total, size)
                }
            }
        }
    }

    /** 앱 폴더의 사본을 쓰다 난 오류. 고른 파일을 읽다 난 오류는 여기로 오지 않는다. */
    private fun writeError(e: IOException): RestoreError = if (isWriteOutOfSpace(e, freeSpace)) RestoreError.NO_SPACE else RestoreError.IO

    private fun previewOf(manifest: BackupManifest, walk: RestoreWalk, file: File, name: String?): RestorePreview {
        val phoneOwner = db.metaDao().get(MetaStore.OWNER_ID)
        val range = manifest.range?.let { UtcRange(it.startUtcMs, it.endUtcMs) }
        val counts = manifest.counts
        val owner = manifest.ownerId?.takeIf { it.isNotEmpty() }
        return RestorePreview(
            createdAtUtcMs = manifest.createdAtUtcMs,
            range = range,
            inFile = RecordCounts(counts.visits, counts.activities, counts.pathPoints),
            comparison = if (walk.phoneWasEmpty) null else walk.comparison(),
            differentOwner = !walk.phoneWasEmpty && phoneOwner != null && owner != null && phoneOwner != owner,
            file = file,
            sourceName = name,
            recordsBytes = manifest.recordsBytes,
            namesToFill = walk.namesFilled(),
        )
    }

    // ---- 되살리기 ----

    private fun runRestore(preview: RestorePreview, job: RestoreJob<RestoreOutcome>): RestoreOutcome {
        val file = preview.file
        // 시작하기 전의 거절은 이력에 남기지 않는다.
        try {
            if (!file.isFile) return RestoreOutcome.Failed(RestoreError.IO)
            if (freeSpace() < preview.recordsBytes * SPACE_FACTOR) return RestoreOutcome.Failed(RestoreError.NO_SPACE)
        } catch (_: Exception) {
            return RestoreOutcome.Failed(RestoreError.IO)
        }
        val startedAt = clock()
        val size = file.length()
        val result = try {
            db.runInTransactionKeepingCause { apply(preview, startedAt, size, job) }
        } catch (t: Throwable) {
            val error = errorOf(t)
            // 되돌려도 WAL 은 자란 크기 그대로 남는다(공간이 모자라 실패했으면 남은 자리를 쥔다). 먼저 비우고 이력을 쓴 뒤, 이력 몫도 비운다.
            checkpointQuietly()
            hooks.beforeFailureRecord()
            writeRecord(if (error == null) ImportStatus.CANCELLED else ImportStatus.FAILED, startedAt, preview, size)
            checkpointQuietly()
            notifyChanged()
            return if (error == null) RestoreOutcome.Cancelled else RestoreOutcome.Failed(error)
        }
        // 여기부터는 확정됐다. 뒤에서 무엇이 잘못돼도 「실패」가 아니다.
        afterCommit()
        return RestoreOutcome.Done(result)
    }

    /** 트랜잭션 안. 여기서 빠져나가는 길은 확정 아니면 전부 되돌리기다. */
    private fun apply(preview: RestorePreview, startedAt: Long, size: Long, job: RestoreJob<RestoreOutcome>): RestoreResult {
        val checkCancelled = { if (job.isCancelRequested) throw BackupCancelledException() }
        val walk = RestoreWalk(db, apply = true, clock = clock, onBatch = hooks.inSink)
        val manifest = BackupReader(batchSize, maxBytes).read(
            preview.file,
            walk,
            progress = { done, total ->
                job.progressFlow.value = RestoreProgress(RestoreProgress.Phase.RESTORING, done, total)
                hooks.afterBatch()
            },
            isCancelled = { job.isCancelRequested },
        )
        job.progressFlow.value = RestoreProgress(RestoreProgress.Phase.FINISHING, manifest.counts.total, manifest.counts.total)
        hooks.beforePathDates()
        db.recalculatePathDates(checkCancelled = checkCancelled)

        val now = clock()
        val meta = db.metaDao()
        val owner = manifest.ownerId?.takeIf { it.isNotEmpty() }
        if (owner != null && (walk.phoneWasEmpty || meta.get(MetaStore.OWNER_ID) == null)) {
            meta.put(MetaEntity(MetaStore.OWNER_ID, owner))
            meta.putIfAbsent(MetaEntity(MetaStore.DB_CREATED_AT, now.toString()))
        }
        val added = walk.added()
        val there = walk.alreadyThere()
        val complete = walk.comparison().allPhoneRecordsInFile
        val namesFilled = walk.namesFilled()
        noteLastBackup(manifest.createdAtUtcMs, now, complete, grew = added.total > 0 || namesFilled > 0)

        // 파일의 가져오기 이력을 넣은 **뒤에** 쓴다(rowid 가 뒤라야 다시 내보낼 때 경로 점의 가져오기 번호가 밀리지 않는다).
        db.importRecordDao().insert(
            record(ImportStatus.DONE, startedAt, preview, size).copy(
                rangeStartUtcMs = manifest.range?.startUtcMs, rangeEndUtcMs = manifest.range?.endUtcMs,
                visitsNew = added.visits, visitsUnchanged = there.visits,
                activitiesNew = added.activities, activitiesUnchanged = there.activities,
                pathPointsNew = added.pathPoints, pathPointsUnchanged = there.pathPoints,
            ),
        )
        hooks.beforeCommit()
        // 취소를 마지막으로 보는 곳. 이 뒤에는 확정된다.
        checkCancelled()
        return RestoreResult(added, there, complete, namesFilled)
    }

    /**
     * 되살린 뒤의 「마지막 백업」(트랜잭션 안).
     * - 폰에만 있는 기록도 값이 다른 기록도 파일에 없는 이름도 없고([complete]) 파일이 알던 마지막 백업보다 오래되지 않았으면 **이 파일이 곧 이 폰의 백업**이다.
     *   시계가 빠른 폰에서 만든 파일이 「앞날의 백업」이 되지 않게 파일의 날짜는 지금을 넘기지 않는다.
     *   날짜를 견주는 것은 어느 파일을 마지막 백업이라 부를지만 정한다: 시계가 틀려도 빠진 기록이 있는데 「최신」이 되지는 않는다.
     * - 그렇지 않은데 기록이 늘었거나 이름이 채워졌으면([grew]), 마지막 백업 파일에는 그것이 없을 수 있다. 그 표시를 남긴다(새 백업을 만들면 지워진다).
     * - 늘어난 것이 없으면 아무것도 바꾸지 않는다.
     */
    private fun noteLastBackup(createdAtUtcMs: Long, now: Long, complete: Boolean, grew: Boolean) {
        val meta = MetaStore(db)
        val made = minOf(createdAtUtcMs, now)
        val known = meta.lastBackupAt()
        if (complete && (known == null || made >= known)) {
            meta.noteBackupHoldsAll(made)
        } else if (grew) {
            meta.noteRecordsChanged()
        }
    }

    /** 확정 뒤의 일은 최선을 다할 뿐이다 — 데이터는 이미 안전하다. */
    private fun afterCommit() {
        notifyChanged()
        checkpointQuietly()
    }

    private fun checkpointQuietly() {
        try {
            db.checkpointTruncate()
        } catch (_: Throwable) {
        }
    }

    private fun notifyChanged() {
        try {
            onDataChanged()
        } catch (_: Throwable) {
        }
    }

    private fun record(status: ImportStatus, startedAt: Long, preview: RestorePreview, size: Long) = ImportRecordEntity(
        id = ids.next().toString(), startedAt = startedAt, finishedAt = clock(), status = status.name,
        sourceName = preview.sourceName, sizeBytes = size, sha256 = null, formatKind = BACKUP_FORMAT_KIND,
        rangeStartUtcMs = null, rangeEndUtcMs = null,
    )

    /** 실패·취소 한 줄. 본 트랜잭션이 되돌아간 뒤에 따로 쓴다. 쓰기에 실패해도 결과는 그대로 돌려준다. */
    private fun writeRecord(status: ImportStatus, startedAt: Long, preview: RestorePreview, size: Long) {
        try {
            db.importRecordDao().insert(record(status, startedAt, preview, size))
        } catch (_: Throwable) {
        }
    }

    // ---- 오류 ----

    /**
     * 취소면 `null`. Room 의 `runInTransaction` 이 검사 예외를 감싸므로 원인을 따라가며 본다.
     * 메모리·스택이 모자란 것([VirtualMachineError])은 「못 읽는 파일」이다: 형식 상한 안에서도 조작한 파일(장소 수백만 건 등)은
     * 힙을 넘길 수 있다. 어느 쪽이든 트랜잭션은 되돌아가고 사본은 지워진다.
     */
    private fun errorOf(thrown: Throwable): RestoreError? {
        var cause: Throwable? = thrown
        var depth = 0
        while (cause != null && depth++ < 8) {
            when (cause) {
                is BackupCancelledException -> return null
                is Failure -> return cause.error
                is BackupException -> return when (cause.kind) {
                    BackupErrorKind.NOT_OURS -> RestoreError.NOT_OURS
                    BackupErrorKind.TOO_NEW -> RestoreError.TOO_NEW
                    BackupErrorKind.BROKEN -> RestoreError.BROKEN
                    BackupErrorKind.TOO_LARGE -> RestoreError.TOO_LARGE
                    BackupErrorKind.IO -> RestoreError.IO
                }
                is VirtualMachineError -> return RestoreError.BROKEN
                is SQLiteFullException -> return RestoreError.NO_SPACE
                // 고른 파일을 읽다 난 것은 [Failure] 로 먼저 걸러진다. 여기의 ENOSPC 는 사본을 닫을 때처럼 이 앱이 쓰던 것이다.
                is IOException -> return if (cause.isNoSpace()) RestoreError.NO_SPACE else RestoreError.IO
            }
            cause = cause.cause
        }
        return RestoreError.OTHER
    }

    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    }

    internal companion object {
        /** 이 러너가 만드는 사본의 이름 앞머리. [purgeLeftovers] 는 이 이름의 파일만 지운다. */
        const val FILE_PREFIX = "restore-"

        /** 되살리기 전에 빈 공간이 `records.bytes` 의 이 배수보다 커야 한다. */
        const val SPACE_FACTOR = 3L

        private const val COPY_BUFFER = 64 * 1024
    }
}
