package com.sgshs.simple.handprint.importer

import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.parse.ExportCancelledException
import com.sgshs.simple.handprint.core.parse.ExportFormat
import com.sgshs.simple.handprint.core.parse.ExportParseException
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.ImportStatus
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.isDatabaseFull
import com.sgshs.simple.handprint.data.isWriteOutOfSpace
import com.sgshs.simple.handprint.data.recalculatePathDates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 가져오기 진행 중인 일 하나의 손잡이. 화면(T8)은 [progress] 를 구독하고 [cancel] 로 멈추고 [outcome] 으로 결과를 받는다.
 * 일은 앱 범위 코루틴에서 돌므로 화면 회전·화면 이동에도 이어진다.
 */
class ImportJob internal constructor(val importId: String) {
    private val cancelRequested = AtomicBoolean(false)

    // STARTING 은 크기와 무관하게 fraction 0 이다([ImportProgress.fraction]). 전체 크기는 IO 스레드가 알아내면 바로 이 값에 얹는다 — [ImportRunner.start] 는 호출 스레드에서 크기를 묻지 않는다.
    internal val progressFlow = MutableStateFlow(ImportProgress(ImportProgress.Phase.STARTING, 0L, null, 0L))

    val progress: StateFlow<ImportProgress> get() = progressFlow

    /** 끝나면 [ImportOutcome] 하나로 완료된다(예외로 끝나지 않는다 — 실패·취소도 결과 값이다). */
    lateinit var outcome: Deferred<ImportOutcome>
        internal set

    /** 취소를 요청한다. 파서가 구간마다·256KB 마다 확인하므로 곧 멈추고, 한 트랜잭션이 통째로 되돌아간다. */
    fun cancel() = cancelRequested.set(true)

    internal val isCancelRequested: Boolean get() = cancelRequested.get()

    suspend fun await(): ImportOutcome = outcome.await()
}

/**
 * 파일 하나를 가져오는 파이프라인(0.1-plan.md T6, decisions.md 6·8절).
 *
 * 한 번 읽으며 SHA-256·바이트 세기·gzip 사본·파싱을 겹쳐 하고([TeeInputStream]), **한 파일 = 한 트랜잭션**으로 합친다([AppDatabase.mergeImport], 묶음 500건).
 * - 잘 끝남: 같은 트랜잭션 안에서 `import_record`(DONE)를 쓰고 커밋 → 그 뒤에야 사본 이름을 확정한다([OriginalCopies.commit]).
 *   같은 해시의 DONE 기록이 이미 있으면 결과에 [ImportResult.alreadyImported] 를 싣되 합치기는 그대로 탄다.
 * - 실패·취소: 트랜잭션이 통째로 되돌아가고(기록 테이블 변화 0), 사본 임시 파일을 지우고, 자란 WAL 을 비운 뒤([AppDatabase.checkpointTruncate]),
 *   `import_record`(FAILED/CANCELLED)를 **따로** 쓴다.
 * - 지원하지 않는 형식: 파서가 알아본 즉시 멈추고 아무것도 합치지 않는다. 여기서도 WAL 을 비운 뒤 FAILED 로 기록하되 [ImportOutcome.UnsupportedFormat] 으로 알린다.
 *
 * 한 번에 하나만 돈다([start] 가 이미 도는 중이면 [IllegalStateException]). 어떤 경로로도 로그를 남기지 않는다(좌표·시각·장소 ID 가 새지 않게, decisions.md 11절).
 *
 * **[start] 는 어느 스레드에서 불러도 된다(메인 포함).** 소스의 크기·이름·열기는 전부 이 일의 IO 코루틴 안에서 처음 불린다 — `ContentResolver.query` 가 메인 스레드를 막지 않는다.
 *
 * @param scope 앱 범위 코루틴(화면보다 오래 산다). 일은 `Dispatchers.IO` 에서 돈다.
 * @param maxBytes 한 파일에서 읽을 수 있는 바이트 상한([ImportLimits.MAX_BYTES]). 넘으면 [FailureKind.TOO_LARGE] 로 끝나고 아무것도 합치지 않는다.
 * @param recoverHook 시험용. [recoverLeftovers] 가 잠금을 쥐고 정리를 시작할 때 불린다(가져오기가 이 동안 기다리는지 시험한다).
 * @param freeSpace 사본을 두는 저장공간의 빈 바이트. 사본을 쓰다 난 오류가 공간 때문인지 가를 때 본다.
 * @param beforePathDatesHook 시험용. 합치기가 끝나고 경로 점의 날짜를 다시 계산하기 직전에 불린다(계산 중의 취소를 시험한다).
 * @param inTransactionHook 시험용. `import_record`(DONE)를 쓴 **직후, 커밋 직전에** 같은 트랜잭션 안에서 불린다. 여기서 던지면 기록과 데이터가 함께 되돌아가야 한다.
 */
class ImportRunner(
    private val db: AppDatabase,
    private val originals: OriginalCopies,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ids: UuidV7 = UuidV7.shared,
    private val batchSize: Int = ExportReader.DEFAULT_BATCH_SIZE,
    private val inTransactionHook: () -> Unit = {},
    private val maxBytes: Long = ImportLimits.MAX_BYTES,
    private val recoverHook: () -> Unit = {},
    private val beforePathDatesHook: () -> Unit = {},
    private val freeSpace: () -> Long = originals::usableSpace,
) {
    private val active = AtomicReference<ImportJob?>(null)

    // 앱 시작 때의 정리([recoverLeftovers])가 훑는 동안에는 가져오기가 사본 임시 파일을 만들기 시작하지 않는다.
    // 공유로 앱이 켜지면 정리와 첫 가져오기가 거의 동시에 시작할 수 있어서, 정리가 막 시작된 가져오기의 `.part` 를 「죽어서 남은 것」으로 보고 지우는 틈을 막는다.
    private val recoverLock = java.util.concurrent.locks.ReentrantLock()

    /** 지금 도는 가져오기. 없으면 `null`. */
    val activeJob: ImportJob? get() = active.get()

    /** 가져오기를 시작한다. 이미 하나가 돌고 있으면 [IllegalStateException]. 파일은 이 일이 끝날 때까지 한 번만 열린다. */
    fun start(source: ImportSource): ImportJob {
        val job = ImportJob(ids.next().toString())
        check(active.compareAndSet(null, job)) { "이미 가져오는 중이다" }
        job.outcome = scope.async(Dispatchers.IO) {
            try {
                execute(source, job)
            } finally {
                active.set(null)
                // 이 가져오기 때문에 미룬 정리가 있으면 이어서 한다(다른 가져오기가 이미 시작됐으면 그 끝이 이어받는다).
                recoverLock.lock()
                try {
                    runRecoverIfIdleLocked()
                } finally {
                    recoverLock.unlock()
                }
            }
        }
        return job
    }

    // 정리를 부탁받았는데 가져오기가 도는 중이라 미룬 경우(T7 검증 nit 5). 가져오기가 끝나는 때 이어서 한다. [recoverLock] 으로만 읽고 쓴다.
    private var recoverRequested = false

    /**
     * 앱이 시작될 때 부른다(백그라운드 스레드). 가져오는 중 앱 프로세스가 죽어 남은 사본 임시 파일을 정리한다 — 커밋된 가져오기의 것이면 살리고, 아니면 지운다.
     * 기록 테이블은 한 트랜잭션이라 죽으면 통째로 되돌아가 있으므로 손댈 것이 없다.
     * **가져오기가 도는 중이면 건너뛰지 않고 미룬다**: 도는 가져오기의 `.part` 를 「죽어서 남은 것」으로 오인하면 안 되므로 지금은 못 하지만, 그 가져오기가 끝나면 이어서 한다
     * (그렇지 않으면 이전 비정상 종료의 임시 파일이 다음 실행까지 남는다).
     */
    fun recoverLeftovers() {
        recoverLock.lock()
        try {
            recoverRequested = true
            runRecoverIfIdleLocked()
        } finally {
            recoverLock.unlock()
        }
    }

    /** [recoverLock] 을 쥔 채 부른다. 부탁이 있고 도는 가져오기가 없을 때만 정리한다. 도는 가져오기가 있으면 그 가져오기의 끝이 이어받는다. */
    private fun runRecoverIfIdleLocked() {
        if (!recoverRequested || active.get() != null) return
        recoverRequested = false
        recoverHook()
        recoverLocked()
    }

    private fun recoverLocked() {
        val dao = db.importRecordDao()
        // 살린 사본 때문에 최근 3개 규칙이 오래된 사본을 치우면, 그 기록의 사본 이름도 비운다(커밋 때 치우는 것과 같다).
        originals.recover(isDone = { dao.isDone(it) }, onPruned = { dao.clearOriginalCopyName(it) })
    }

    // ---- 본체 ----

    private sealed interface Step {
        class Committed(val result: ImportResult) : Step
        class Unsupported(val format: ExportFormat) : Step
    }

    private fun execute(source: ImportSource, job: ImportJob): ImportOutcome {
        val importId = job.importId
        val startedAt = clock()
        var total: Long? = null
        var pending: OriginalCopies.Pending? = null
        var bytesSoFar = 0L
        var formatSeen: ExportFormat? = null
        var teeRef: TeeInputStream? = null
        var mergeStarted = false
        // 원본 사본을 만들거나 마무리하다 난 오류(읽는 동안의 것은 [TeeInputStream.copyFailure]). 고른 파일을 읽다 난 오류는 담지 않는다.
        var copyWriteFailure: IOException? = null
        fun <T> writingCopy(block: () -> T): T = try {
            block()
        } catch (e: IOException) {
            copyWriteFailure = e
            throw e
        }
        try {
            // 정리가 훑는 중이면 끝나길 기다린다(정리가 시작하기 전에 이 일이 먼저 active 가 됐다면 정리는 건너뛴다).
            recoverLock.lock()
            recoverLock.unlock()
            // 크기는 여기서(IO) 처음 묻는다. 컨텐트 제공자에 묻는 일이라 메인 스레드에서 부르면 멎을 수 있다.
            total = source.sizeBytes
            job.progressFlow.value = ImportProgress(ImportProgress.Phase.STARTING, 0L, total, 0L)
            val digest = MessageDigest.getInstance("SHA-256")
            val step: Step = source.open().use { input ->
                val p = writingCopy { originals.begin(importId) }.also { pending = it }
                val tee = TeeInputStream(input, digest, p.out, maxBytes).also { teeRef = it }
                db.mergeImport(importId, clock, ids) { merger ->
                    mergeStarted = true
                    val summary = try {
                        ExportReader(batchSize).read(
                            tee,
                            merger.asSink(),
                            progress = { bytes, segments ->
                                job.progressFlow.value = ImportProgress(ImportProgress.Phase.READING, bytes, total, segments)
                            },
                            isCancelled = { job.isCancelRequested },
                        )
                    } finally {
                        bytesSoFar = tee.bytes
                    }
                    formatSeen = summary.format
                    if (!summary.format.isSupported) return@mergeImport Step.Unsupported(summary.format)

                    // 파서가 문서 끝에서 멈추고 남긴 뒷부분(공백 등)도 해시·사본에 넣는다.
                    if (!tee.drain { job.isCancelRequested }) throw ExportCancelledException()
                    // 파서가 매긴 경로 점의 날짜는 임시값이다. 합친 것 전체를 보고 같은 트랜잭션에서 확정한다(decisions.md 7절).
                    // 여기서 바뀐 수는 결과의 「갱신」에 넣지 않는다.
                    beforePathDatesHook()
                    db.recalculatePathDates(checkCancelled = { if (job.isCancelRequested) throw ExportCancelledException() })
                    writingCopy { originals.seal(p) }
                    val sha256 = hex(digest.digest())

                    val dao = db.importRecordDao()
                    val alreadyImported = dao.hasDoneWithHash(sha256)
                    val previous = dao.lastDone()
                    val previousRange = rangeOf(previous?.rangeStartUtcMs, previous?.rangeEndUtcMs)
                    val range = rangeOf(summary.rangeStartUtcMs, summary.rangeEndUtcMs)
                    val finishedAt = clock()
                    val copyName = originals.finalName(importId)
                    dao.insert(
                        ImportRecordEntity(
                            id = importId, startedAt = startedAt, finishedAt = finishedAt, status = ImportStatus.DONE.name,
                            sourceName = source.displayName, sizeBytes = tee.bytes, sha256 = sha256, formatKind = summary.format.name,
                            rangeStartUtcMs = summary.rangeStartUtcMs, rangeEndUtcMs = summary.rangeEndUtcMs,
                            visitsNew = merger.visits.new, visitsUpdated = merger.visits.updated, visitsUnchanged = merger.visits.unchanged,
                            visitsInFileDup = merger.visits.inFileDup, visitsKeyConflict = merger.visits.keyConflict,
                            activitiesNew = merger.activities.new, activitiesUpdated = merger.activities.updated,
                            activitiesUnchanged = merger.activities.unchanged, activitiesInFileDup = merger.activities.inFileDup,
                            activitiesKeyConflict = merger.activities.keyConflict,
                            pathPointsNew = merger.pathPoints.new, pathPointsUpdated = merger.pathPoints.updated,
                            pathPointsUnchanged = merger.pathPoints.unchanged, pathPointsInFileDup = merger.pathPoints.inFileDup,
                            visitsNoLevel = summary.visitsNoLevel, skippedSegments = summary.skippedSegments,
                            unknownKinds = summary.unknownKinds, memoriesSeen = summary.memories, originalCopyName = copyName,
                        ),
                    )
                    // 기록을 더하거나 바꿨으면 마지막 백업 파일에는 그것이 없다. 같은 트랜잭션이라 되돌아가면 함께 되돌아간다.
                    val changed = listOf(merger.visits, merger.activities, merger.pathPoints).sumOf { it.new + it.updated }
                    if (changed > 0) MetaStore(db).noteRecordsChanged()
                    // 기록 INSERT 는 합치기와 같은 트랜잭션 안이다 — 여기서 던지면 둘 다 되돌아간다(시험이 지킨다).
                    inTransactionHook()
                    Step.Committed(
                        ImportResult(
                            importId = importId, summary = summary,
                            visits = MergeCounts.of(merger.visits), activities = MergeCounts.of(merger.activities),
                            pathPoints = MergeCounts.of(merger.pathPoints),
                            sha256 = sha256, sizeBytes = tee.bytes, alreadyImported = alreadyImported,
                            previousRange = previousRange, range = range, originalCopyName = copyName,
                            elapsedMs = finishedAt - startedAt,
                        ),
                    )
                }
            }
            return when (step) {
                is Step.Unsupported -> {
                    pending?.discard()
                    truncateWal()
                    writeRecord(importId, ImportStatus.FAILED, startedAt, source, step.format, bytesSoFar)
                    job.progressFlow.value = ImportProgress(ImportProgress.Phase.FINISHED, bytesSoFar, total, 0L)
                    ImportOutcome.UnsupportedFormat(importId, step.format)
                }

                is Step.Committed -> {
                    afterCommit(pending!!)
                    job.progressFlow.value = ImportProgress(ImportProgress.Phase.FINISHED, step.result.sizeBytes, total, step.result.summary.segments)
                    ImportOutcome.Done(step.result)
                }
            }
        } catch (t: Throwable) {
            pending?.discard()
            // 되돌린 뒤에도 자란 WAL 파일은 남는다. 이력 한 줄보다 먼저 비운다(공간이 모자라 실패했으면 그 한 줄이 써질 자리도 생긴다).
            if (mergeStarted) truncateWal()
            val cause = unwrap(t)
            val bytes = bytesSoFar
            // 읽은 바이트가 상한을 넘겨 멈췄다. 파서는 이것을 입출력 오류(또는 잘림)로 볼 수 있어, 스트림이 남긴 표시로 가른다.
            if (teeRef?.exceeded == true) {
                writeRecord(importId, ImportStatus.FAILED, startedAt, source, formatSeen, bytes)
                job.progressFlow.value = ImportProgress(ImportProgress.Phase.FINISHED, bytes, total, job.progressFlow.value.segmentsRead)
                return ImportOutcome.Failed(importId, FailureKind.TOO_LARGE, null, null)
            }
            // 사본을 쓰다 난 것이면 파서가 「입출력 오류」로 감쌌어도 공간 때문인지 먼저 본다.
            val copyError = teeRef?.copyFailure ?: copyWriteFailure
            val noSpace = if (copyError != null) isWriteOutOfSpace(copyError, freeSpace) else cause.isDatabaseFull()
            val outcome: ImportOutcome = when {
                cause is ExportCancelledException -> {
                    writeRecord(importId, ImportStatus.CANCELLED, startedAt, source, formatSeen, bytes)
                    ImportOutcome.Cancelled(importId)
                }

                noSpace -> {
                    writeRecord(importId, ImportStatus.FAILED, startedAt, source, formatSeen, bytes)
                    ImportOutcome.Failed(importId, FailureKind.NO_SPACE, null, null)
                }

                cause is ExportParseException -> {
                    writeRecord(importId, ImportStatus.FAILED, startedAt, source, formatSeen, bytes)
                    ImportOutcome.Failed(importId, FailureKind.of(cause.kind), cause.jsonPath, cause.bytePosition)
                }

                // 예외 메시지·원인은 담지 않는다(값이 섞일 수 있다). 종류만 남긴다.
                else -> {
                    writeRecord(importId, ImportStatus.FAILED, startedAt, source, formatSeen, bytes)
                    val kind = if (cause is IOException) FailureKind.IO else FailureKind.OTHER
                    ImportOutcome.Failed(importId, kind, null, null)
                }
            }
            job.progressFlow.value = ImportProgress(ImportProgress.Phase.FINISHED, bytes, total, job.progressFlow.value.segmentsRead)
            return outcome
        }
    }

    /** 커밋 뒤: 사본 이름을 확정하고(오래된 사본 지움) WAL 을 비운다. 둘 다 최선을 다할 뿐 — 데이터는 이미 안전하다. */
    private fun afterCommit(p: OriginalCopies.Pending) {
        try {
            for (removed in originals.commit(p)) db.importRecordDao().clearOriginalCopyName(removed)
        } catch (_: Exception) {
            // 이름을 못 바꿨으면 .part 가 남는다 → 다음 실행 때 recoverLeftovers 가 DONE 기록을 보고 살린다.
        }
        truncateWal()
    }

    /** WAL 파일을 비운다. 최선을 다할 뿐이라 실패해도 가져오기의 결과는 그대로다. 트랜잭션 밖에서 부른다. */
    private fun truncateWal() {
        try {
            db.checkpointTruncate()
        } catch (_: Throwable) {
        }
    }

    /** 실패·취소·미지원의 `import_record` 한 줄. 본 트랜잭션이 되돌아간 **뒤에 따로** 쓴다(decisions.md 6절). 쓰기에 실패해도 결과는 그대로 돌려준다. */
    private fun writeRecord(importId: String, status: ImportStatus, startedAt: Long, source: ImportSource, format: ExportFormat?, bytes: Long) {
        try {
            db.importRecordDao().insert(
                ImportRecordEntity(
                    id = importId, startedAt = startedAt, finishedAt = clock(), status = status.name,
                    sourceName = source.displayName, sizeBytes = source.sizeBytes ?: bytes.takeIf { it > 0 },
                    sha256 = null, formatKind = format?.name, rangeStartUtcMs = null, rangeEndUtcMs = null,
                ),
            )
        } catch (_: Exception) {
        }
    }

    private fun rangeOf(start: Long?, end: Long?): UtcRange? = if (start != null && end != null) UtcRange(start, end) else null

    /** Room 의 `runInTransaction` 은 검사 예외를 `RuntimeException("Exception in transaction", e)` 로 감싼다 → 원인을 벗긴다. */
    private fun unwrap(t: Throwable): Throwable {
        var c: Throwable = t
        var depth = 0
        while (depth++ < 8) {
            if (c is ExportCancelledException || c is ExportParseException) return c
            c = c.cause ?: break
        }
        return t
    }

    private fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(HEX[(b.toInt() shr 4) and 0xf]).append(HEX[b.toInt() and 0xf])
        return sb.toString()
    }

    private companion object {
        val HEX = "0123456789abcdef".toCharArray()
    }
}
