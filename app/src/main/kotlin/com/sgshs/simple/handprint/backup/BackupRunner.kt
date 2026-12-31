package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.net.Uri
import com.sgshs.simple.handprint.core.backup.BackupCancelledException
import com.sgshs.simple.handprint.core.backup.BackupHeader
import com.sgshs.simple.handprint.core.backup.BackupManifest
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.backup.BackupSink
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.core.backup.BackupWriter
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 만들고 있는 일 하나의 손잡이. [progress] 를 구독하고 [cancel] 로 멈추고 [await] 로 결과를 받는다. */
class BackupJob internal constructor() {
    private val cancelRequested = AtomicBoolean(false)
    internal val progressFlow = MutableStateFlow(BackupProgress(BackupStep.CREATING, 0L, 0L))
    val progress: StateFlow<BackupProgress> get() = progressFlow

    /** 끝나면 [BackupResult] 하나로 완료된다(예외로 끝나지 않는다). */
    lateinit var outcome: Deferred<BackupResult>
        internal set

    /** 취소를 요청한다. 확인까지 끝난 뒤에 온 취소는 듣지 않는다(이미 만든 백업을 지우지 않는다). */
    fun cancel() = cancelRequested.set(true)

    internal val isCancelRequested: Boolean get() = cancelRequested.get()

    suspend fun await(): BackupResult = outcome.await()
}

/**
 * 백업 파일 만들기(docs/tech/0.2-plan.md 「만들기」의 2~7번). 화면과 저장 화면 부르기는 여기 없다.
 *
 * 1. 고른 곳이 이 앱의 받은 파일함이면 만들어진 문서를 지우고 끝낸다.
 * 2. [workDir] 의 임시 파일에 만든다. DB 는 **한 트랜잭션 안에서** 읽고, 같은 트랜잭션의 표별 `COUNT(*)` 와 manifest 의 건수가 같아야 한다.
 * 3. 임시 파일을 [BackupReader] 로 끝까지 읽어 manifest 를 대조하고, 장소를 가리키는 방문 수가 DB 와 같은지 본다. 여기까지는 고른 곳에 아무것도 쓰지 않았다.
 * 4. 고른 곳에 복사하고, 닫은 뒤 **다시 열어** 길이와 SHA-256 을 견준다.
 * 5. 같을 때만 `meta.lastBackupAt` 에 파일을 만든 때를 적는다.
 *
 * 실패·취소면 만들어진 빈 문서였던 것만 지운다. **받았을 때 내용이 있던 문서(와 알 수 없는 문서)는 지우지 않는다.**
 * 빈 문서임이 확인되지 않은 곳은 **열기 전에** `meta.lastBackupAt` 을 지운다: 그 파일이 마지막 백업이었는지 알 수 없어,
 * 5 까지 가지 못하면(확인하지 못함·실패·취소·프로세스 종료) 「마지막 백업 없음」으로 남는다.
 * 임시 파일에는 위치 기록 전체가 들어 있다: 어떻게 끝나든 지우고, 프로세스가 죽어 남은 것은 [clearLeftovers] 와 다음 [start] 가 지운다.
 * 로그를 남기지 않고, 예외의 메시지를 결과에 담지 않는다.
 *
 * 한 번에 하나만 돈다(이미 도는 중이면 [start] 가 [IllegalStateException]). 가져오기·지우기와 겹치지 않게 하는 것은 부르는 입구의 몫이다.
 *
 * @param workDir 이 클래스만 쓰는 폴더. 안의 것은 언제든 지운다.
 * @param ownAuthority 이 앱의 받은 파일함 제공자.
 * @param pageSize DB 를 한 번에 읽는 행 수.
 * @param stepHook 시험용. 단계에 들어갈 때 불린다.
 * @param pageHook 시험용. 트랜잭션 안에서 한 묶음을 넘긴 뒤에 불린다.
 * @param confirmDelaysMs 다시 읽은 것이 다를 때 다음에 또 읽기까지 쉬는 시간들. 시험에서 짧게 바꾼다.
 */
class BackupRunner(
    private val db: AppDatabase,
    private val resolver: ContentResolver,
    val workDir: File,
    private val ownAuthority: String,
    private val appVersion: () -> String,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pageSize: Int = PAGE_SIZE,
    private val stepHook: (BackupStep) -> Unit = {},
    private val pageHook: () -> Unit = {},
    private val confirmDelaysMs: List<Long> = CONFIRM_DELAYS_MS,
) {
    private val active = AtomicReference<BackupJob?>(null)
    private val dirLock = Any()

    val activeJob: BackupJob? get() = active.get()

    /**
     * [target](시스템 저장 화면이 돌려준 문서)에 백업을 만든다. 어느 스레드에서 불러도 된다. 일은 IO 코루틴에서 돈다.
     * 이미 하나가 도는 중이면 [IllegalStateException] 이고 [target] 은 건드리지 않는다.
     */
    fun start(target: Uri): BackupJob = start(ResolverBackupDocument(resolver, target))

    internal fun start(document: BackupDocument): BackupJob {
        val job = BackupJob()
        check(active.compareAndSet(null, job)) { "already running" }
        job.outcome = scope.async(Dispatchers.IO) {
            try {
                execute(document, job)
            } finally {
                synchronized(dirLock) { emptyWorkDir() }
                active.set(null)
            }
        }
        return job
    }

    /**
     * 앱이 시작될 때 부른다(백그라운드 스레드). 이전 프로세스가 죽으며 남긴 임시 파일을 지운다.
     * 만드는 중이면 아무것도 안 한다: 남은 것은 그 일이 시작할 때 이미 지웠고, 지금 있는 것은 그 일의 것이다.
     */
    fun clearLeftovers() {
        synchronized(dirLock) {
            if (active.get() == null) emptyWorkDir()
        }
    }

    private fun emptyWorkDir() {
        workDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private class Cancelled : RuntimeException("cancelled")

    private fun BackupJob.throwIfCancelled() {
        if (isCancelRequested) throw Cancelled()
    }

    private fun BackupJob.enter(step: BackupStep, total: Long) {
        progressFlow.value = BackupProgress(step, 0L, total)
        stepHook(step)
    }

    private fun execute(document: BackupDocument, job: BackupJob): BackupResult {
        var before = BackupDocument.ContentState.UNKNOWN
        var touched = false
        var opened = false
        var failure = BackupFailure.CREATE

        // 내용이 있던 것이 확실하고, 쓰기로 여는 데까지 갔을 때만 「있던 내용이 없어졌다」고 말한다.
        fun overwroteExisting() = opened && before == BackupDocument.ContentState.HAS_CONTENT
        fun failed(reason: BackupFailure) = BackupResult.Failed(reason, discard(document, before, touched), overwroteExisting())
        fun cancelled() = BackupResult.Cancelled(discard(document, before, touched), overwroteExisting())
        try {
            // 쓰기 전에 본다: 실패했을 때 지워도 되는 문서인지 여기서 정해진다.
            before = document.contentState()
            if (document.authority == ownAuthority) {
                // 받은 파일함은 읽기를 거부해 빈 문서인지 확인할 수 없다. 저장 화면이 방금 만든 것이므로 크기가 있다고 알린 것만 남긴다.
                val leftover = before != BackupDocument.ContentState.HAS_CONTENT && !document.delete()
                return BackupResult.Failed(BackupFailure.OWN_INBOX, leftover)
            }
            job.throwIfCancelled()

            synchronized(dirLock) {
                emptyWorkDir()
                if (!workDir.isDirectory && !workDir.mkdirs()) throw IOException("no work dir")
            }
            val temp = File(workDir, TEMP_NAME)
            val (manifest, expected) = createTemp(temp, job)
            checkTemp(temp, manifest, expected, job)
            job.throwIfCancelled()

            failure = BackupFailure.WRITE
            val total = temp.length()
            job.enter(BackupStep.SAVING, total)
            val digest = MessageDigest.getInstance("SHA-256")
            // SAVING 에 들어서며 온 취소는 여기서 잡는다. 열고 나서 잡으면 있던 백업이 이미 비워져 있다.
            job.throwIfCancelled()
            // 여기서 못 지우면 고른 곳을 열지 않고 쓰기 실패로 끝난다.
            if (before != BackupDocument.ContentState.EMPTY) MetaStore(db).remove(MetaStore.LAST_BACKUP_AT)
            // 여는 것만으로도 내용이 비워질 수 있어, 열기 전에 「건드렸다」로 둔다.
            touched = true
            var length = 0L
            val plainFile = document.write { out ->
                opened = true
                temp.inputStream().use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        job.throwIfCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        length += n
                        job.progressFlow.value = BackupProgress(BackupStep.SAVING, length, total)
                    }
                }
            }
            job.throwIfCancelled()
            // 해시는 쓴 것으로 구하므로, 덜(더) 옮긴 것은 다시 읽기로는 드러나지 않는다.
            if (length != total) throw IOException("length changed")

            job.enter(BackupStep.CONFIRMING, length)
            return when (confirm(document, length, digest.digest(), job)) {
                Reread.SAME -> {
                    recordLastBackup(manifest.createdAtUtcMs)
                    BackupResult.Completed(manifest.createdAtUtcMs, manifest.counts)
                }

                Reread.UNREADABLE -> BackupResult.Unverified

                // 지우는 것은 다시 읽은 것이 최종본이라고 믿을 수 있을 때뿐이다: 보통 파일로 썼고 제공자가 이 폰의 저장소일 때.
                // 드라이브처럼 파일로 받아 두었다가 닫은 뒤에 올리는 제공자도 보통 파일 디스크립터를 줄 수 있다.
                // 그 밖에는 처리 중인지 깨진 것인지 알 수 없어, 멀쩡히 올라가는 중일지 모르는 백업을 지우지 않는다.
                Reread.DIFFERENT ->
                    if (plainFile && document.authority in PHONE_STORAGE_AUTHORITIES) {
                        failed(BackupFailure.MISMATCH)
                    } else {
                        BackupResult.Unverified
                    }
            }
        } catch (_: Cancelled) {
            return cancelled()
        } catch (_: BackupCancelledException) {
            return cancelled()
        } catch (_: Throwable) {
            // 예외의 메시지·원인에는 값이나 파일 이름이 섞일 수 있어 담지 않는다. 어느 단계였는지만 남긴다.
            return failed(failure)
        }
    }

    private fun createTemp(temp: File, job: BackupJob): Pair<BackupManifest, ExpectedRecords> {
        val ownerId = MetaStore(db).ownerId()
        val version = appVersion()
        return FileOutputStream(temp).use { file ->
            val out = file.buffered(BUFFER_BYTES)
            val written = db.runInTransaction(
                Callable {
                    val expected = db.expectedRecords()
                    val total = expected.counts.total
                    job.enter(BackupStep.CREATING, total)
                    val manifest = BackupWriter().write(
                        out,
                        BackupHeader(createdAtUtcMs = clock(), appVersion = version, ownerId = ownerId),
                        progress = { done, _ -> job.progressFlow.value = BackupProgress(BackupStep.CREATING, done, total) },
                        isCancelled = { job.isCancelRequested },
                    ) { db.exportRecords(this, pageSize, pageHook) }
                    if (manifest.counts != expected.counts) throw IOException("rows missing")
                    manifest to expected
                },
            )
            out.flush()
            file.fd.sync()
            written
        }
    }

    private fun checkTemp(temp: File, written: BackupManifest, expected: ExpectedRecords, job: BackupJob) {
        val total = written.counts.total
        job.enter(BackupStep.CHECKING, total)
        // 쓰는 쪽은 장소 목록에 없는 `placeRef` 를 오류 없이 빼고 적는다. 있는 장소를 가리키는 방문은 파일에서도 가리켜야 한다.
        var visitsWithPlace = 0L
        val count = object : BackupSink {
            override fun onVisits(batch: List<BackupVisit>) {
                visitsWithPlace += batch.count { it.placeRef != null }
            }
        }
        val read = BackupReader().read(
            temp,
            count,
            progress = { done, _ -> job.progressFlow.value = BackupProgress(BackupStep.CHECKING, done, total) },
            isCancelled = { job.isCancelRequested },
        )
        if (read != written || visitsWithPlace != expected.visitsWithPlace) throw IOException("check failed")
    }

    private enum class Reread { SAME, DIFFERENT, UNREADABLE }

    /**
     * 같아질 때까지 [confirmDelaysMs] 만큼씩 쉬며 다시 읽는다. 제공자는 닫은 **뒤에** 저장할 수 있어, 직후에는 덜 쓰였거나 옛 내용일 수 있다.
     * 마지막으로 읽은 결과를 돌려준다.
     */
    private fun confirm(document: BackupDocument, length: Long, sha256: ByteArray, job: BackupJob): Reread {
        var result = compare(document, length, sha256, job)
        for (wait in confirmDelaysMs) {
            if (result == Reread.SAME) break
            pause(wait, job)
            result = compare(document, length, sha256, job)
        }
        return result
    }

    /** [ms] 만큼 쉰다. 쉬는 동안에도 취소를 듣는다. */
    private fun pause(ms: Long, job: BackupJob) {
        var left = ms
        while (left > 0) {
            job.throwIfCancelled()
            val slice = minOf(left, CANCEL_CHECK_MS)
            Thread.sleep(slice)
            left -= slice
        }
        job.throwIfCancelled()
    }

    /** 고른 곳을 처음부터 끝까지 다시 읽는다. 더 길면 끝까지 읽지 않고 다르다고 한다. */
    private fun compare(document: BackupDocument, length: Long, sha256: ByteArray, job: BackupJob): Reread {
        val digest = MessageDigest.getInstance("SHA-256")
        var read = 0L
        try {
            val input = document.openRead()
            try {
                val buffer = ByteArray(BUFFER_BYTES)
                while (read <= length) {
                    job.throwIfCancelled()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    read += n
                    job.progressFlow.value = BackupProgress(BackupStep.CONFIRMING, minOf(read, length), length)
                }
            } finally {
                try {
                    input.close()
                } catch (_: Exception) {
                }
            }
        } catch (e: Cancelled) {
            throw e
        } catch (_: Exception) {
            job.throwIfCancelled()
            return Reread.UNREADABLE
        }
        return if (read == length && digest.digest().contentEquals(sha256)) Reread.SAME else Reread.DIFFERENT
    }

    /** 확인까지 끝난 파일은 이 기록이 실패해도 그대로 둔다(그때는 마지막 백업 날짜가 예전 값이거나, 열기 전에 지웠으면 없다). */
    private fun recordLastBackup(createdAtUtcMs: Long) {
        try {
            db.runInTransaction {
                val meta = MetaStore(db)
                meta.put(MetaStore.LAST_BACKUP_AT, createdAtUtcMs.toString())
                // 지금의 기록 전체로 만든 파일이다: 되살리기가 남긴 표시는 끝났다.
                meta.remove(MetaStore.BACKUP_LACKS_RECORDS)
                meta.remove(MetaStore.BACKUP_COVERS_UNTIL)
            }
        } catch (_: Exception) {
        }
    }

    /** 실패·취소의 뒷정리. 고른 곳에 무언가 남았을 수 있으면 `true`. */
    private fun discard(document: BackupDocument, before: BackupDocument.ContentState, touched: Boolean): Boolean =
        when (before) {
            BackupDocument.ContentState.EMPTY -> !document.delete()
            BackupDocument.ContentState.HAS_CONTENT -> touched
            BackupDocument.ContentState.UNKNOWN -> true
        }

    internal companion object {
        /** 다시 읽기 사이에 쉬는 시간. 점점 늘리고 합쳐서 15초 남짓(읽는 시간은 따로). */
        val CONFIRM_DELAYS_MS = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L)

        /** 닫은 뒤의 내용이 곧 저장된 내용인 제공자(이 폰의 저장소). 모르는 제공자는 여기에 넣지 않는다. */
        private val PHONE_STORAGE_AUTHORITIES = setOf(
            "com.android.externalstorage.documents",
            "com.android.providers.downloads.documents",
        )

        private const val CANCEL_CHECK_MS = 100L
        private const val TEMP_NAME = "backup.tmp"
        private const val BUFFER_BYTES = 64 * 1024

        /** 표를 한 번에 읽는 행 수. */
        private const val PAGE_SIZE = 2_000
    }
}
