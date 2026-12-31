package com.sgshs.simple.handprint.importer

import android.net.Uri
import com.sgshs.simple.handprint.backup.BackupFailure
import com.sgshs.simple.handprint.backup.BackupJob
import com.sgshs.simple.handprint.backup.BackupProgress
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.backup.BackupRunner
import com.sgshs.simple.handprint.backup.CheckOutcome
import com.sgshs.simple.handprint.backup.RestoreError
import com.sgshs.simple.handprint.backup.RestoreJob
import com.sgshs.simple.handprint.backup.RestoreOutcome
import com.sgshs.simple.handprint.backup.RestorePreview
import com.sgshs.simple.handprint.backup.RestoreProgress
import com.sgshs.simple.handprint.backup.RestoreResult
import com.sgshs.simple.handprint.backup.RestoreRunner
import com.sgshs.simple.handprint.backup.UriGrants
import com.sgshs.simple.handprint.data.RenameResult
import com.sgshs.simple.handprint.data.WipeReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 화면이 보는 입구의 상태. 값(좌표·시각·장소 ID)은 `toString` 에 없다.
 * 가져오기·전부 지우기·백업 만들기·백업 파일 확인·미리 보기·되살리기가 **이 상태 하나**에 있어 서로 겹치지 않는다.
 */
sealed interface ImportUiState {
    /** 아무것도 안 하는 중. */
    data object Idle : ImportUiState

    /**
     * 외부 앱(공유·「다른 앱으로 열기」)이 보낸 파일을 **사용자가 확인하기를 기다리는 중**(0.1-plan.md T8, T7 검증 nit 3).
     * 확인([ImportEntry.confirm]) 전에는 파일을 열지도 않는다. [overLimit] 면 가져올 수 없고 닫기만 된다.
     * 이름은 제공자가 준 값(정리한 것)이라 `toString` 에 싣지 않는다.
     */
    data class Confirm(val name: String?, val sizeBytes: Long?, val overLimit: Boolean, val savedInApp: Boolean = false) : ImportUiState {
        override fun toString() = "Confirm(<redacted>, overLimit=$overLimit, savedInApp=$savedInApp)"
    }

    /** 가져오는 중. */
    data class Running(val progress: ImportProgress) : ImportUiState

    /** 「기기 안 데이터 전부 지우기」가 도는 중. 가져오기를 받지 않는다. */
    data object Wiping : ImportUiState

    /**
     * 백업 만들기의 「저장 전」(안내와 「저장할 곳 고르기」). 저장 화면이 떠 있는 동안에도 이 상태다. 아직 아무 일도 시작하지 않았다:
     * [Confirm] 처럼 다른 파일이 들어오면 자리를 내주고, [ImportEntry.cancel] 이면 [Idle] 이다. 전부 지우기는 받지 않는다.
     */
    data object BackupReady : ImportUiState

    /**
     * 오래 걸리고 **제공자가 응답 없이 멈추면 취소가 듣지 않을 수 있는** 일. [cancelling] 이면 「취소하는 중」이고 그때만 [ImportEntry.leave] 로
     * 화면을 떠날 수 있다. [away] 면 화면을 떠난 것이라 홈 등이 보이고, 「백업 중」을 알리고 [ImportEntry.comeBack] 으로 돌아온다.
     * 일이 끝날 때까지 다른 일은 시작할 수 없고, 끝나면 저절로 다음 상태가 된다([away] 는 사라진다).
     */
    sealed interface Leavable : ImportUiState {
        val cancelling: Boolean
        val away: Boolean
    }

    /** 파일을 열어 첫머리를 확인하는 중(아직 가져오기 전) — 또는 외부 인텐트로 받은 파일의 이름·크기를 알아보는 중. */
    data class Opening(override val cancelling: Boolean = false, override val away: Boolean = false) : Leavable

    /** 백업 만드는 중. [progress] 의 단계가 [com.sgshs.simple.handprint.backup.BackupStep.CONFIRMING] 이면 「저장한 파일을 확인하는 중」이다. */
    data class BackingUp(val progress: BackupProgress, override val cancelling: Boolean = false, override val away: Boolean = false) : Leavable

    /** 압축 파일을 앱 폴더로 복사하며 백업 파일인지 확인하는 중. DB 는 바뀌지 않는다. */
    data class CheckingBackup(val progress: RestoreProgress, override val cancelling: Boolean = false, override val away: Boolean = false) : Leavable

    /** 백업 파일의 미리 보기. **아직 아무것도 바뀌지 않았다.** [ImportEntry.confirmRestore] 나 [ImportEntry.cancel](닫기) 로만 나간다. */
    data class Preview(val preview: RestorePreview) : ImportUiState

    /** 되살리는 중. [cancelling] 은 취소를 요청했다는 뜻이다(확정한 뒤의 요청은 듣지 않고 완료로 끝난다). */
    data class Restoring(val progress: RestoreProgress, val cancelling: Boolean = false) : ImportUiState

    /** 끝났다. [ImportEntry.dismiss] 로 [Idle] 로 돌아간다. */
    data class Ended(val end: ImportEnd) : ImportUiState
}

/** 화면을 떠난 채([ImportUiState.Leavable.away]) 일이 도는 중인가. 참이면 입구 화면으로 덮지 않는다. */
val ImportUiState.isAway: Boolean get() = this is ImportUiState.Leavable && away

/** 작업 하나의 끝. 결과 화면이 이것으로 문구를 정한다. */
sealed interface ImportEnd {
    /** 잘 들어갔다. 건수·기간은 [summary] 에 있다. */
    data class Done(val summary: ImportDoneSummary) : ImportEnd {
        val added: Long get() = summary.counts.added
        val updated: Long get() = summary.counts.updated
        val unchanged: Long get() = summary.counts.unchanged
        val alreadyImported: Boolean get() = summary.alreadyImported
    }

    /** 내려받기·내보내기 형식이 아니다(옛 Takeout·아이폰·알 수 없음). 안내만 한다. */
    data object UnsupportedFormat : ImportEnd

    /** 읽다가 실패했다(깨졌거나 중간에 잘림). 아무것도 안 들어갔다. */
    data class Failed(val kind: FailureKind) : ImportEnd

    data object Cancelled : ImportEnd

    /** 첫머리가 JSON 이 아니다. 가져오기를 시작하지 않았다(DB 변화 0, 기록도 없음). */
    data object NotJson : ImportEnd

    /** 비어 있다. 가져오기를 시작하지 않았다. */
    data object EmptyFile : ImportEnd

    /** 파일을 열 수 없다(권한 없음·사라짐 등). 가져오기를 시작하지 않았다. */
    data object CannotOpen : ImportEnd

    /** 크기 상한([ImportLimits.MAX_BYTES])을 넘는다. 알린 크기가 크면 열지도 않고, 읽다 넘으면 멈춘다. 아무것도 안 들어갔다. */
    data object TooLarge : ImportEnd

    /** 「기기 안 데이터 전부 지우기」가 끝났다. 지운 뒤 남은 것을 [report] 로 확인한다. */
    data class Wiped(val report: WipeReport) : ImportEnd

    /**
     * 백업 만들기가 끝났다. [result] 가 네 결과(완료·확인 못 함·실패·취소)이고, 실패·취소의 `mayHaveLeftover`·`overwroteExisting` 을 화면이 말해야 한다.
     * [BackupResult.Completed] 만 「백업했습니다」다.
     */
    data class BackupEnded(val result: BackupResult) : ImportEnd

    /** 압축 파일을 열었는데 되살릴 수 없다(이 앱의 백업이 아님·더 새 형식·온전하지 않음 등). 아무것도 바뀌지 않았다. */
    data class CheckFailed(val error: RestoreError) : ImportEnd

    /** 되살렸다. */
    data class Restored(val result: RestoreResult) : ImportEnd

    /** 되살리지 못했다. 기록은 이전과 같다. */
    data class RestoreFailed(val error: RestoreError) : ImportEnd

    /** 되살리기를 취소했다. 기록은 이전과 같다. */
    data object RestoreCancelled : ImportEnd
}

/**
 * 「파일 하나 받기」의 입구(0.1-plan.md T7·T8, 0.2-plan.md T5). 앱 안 파일 고르기는 [submit] 으로, 공유·「다른 앱으로 열기」·받은 파일함은 [propose] 로 들어온다.
 * **네 길 모두 같은 곳을 지난다**: 첫 바이트를 보고 타임라인 파일이면 가져오고, 압축 파일이면 백업 확인([ImportUiState.CheckingBackup] → [ImportUiState.Preview])으로 간다.
 * 백업 만들기([prepareBackup] → [startBackup])와 되살리기([confirmRestore])도 여기서 시작한다. 그래서 「한 번에 하나」가 한곳에 있다.
 *
 * - **외부 앱이 보낸 파일은 사용자가 확인한 뒤에야 가져온다**(T7 검증 nit 3): [propose] 는 이름·크기만 알아보고 [ImportUiState.Confirm] 에서 멈춘다.
 *   사용자가 [confirm] 해야 [submit] 과 같은 길을 탄다. 외부 앱이 사용자 몰래 가짜 기록을 넣지 못하게 하려는 것이다. 앱 안 파일 고르기는 사용자가 직접 고른 것이라 확인 없이 간다.
 * - 크기 상한 [maxBytes]: 선언된 크기가 넘으면 열지 않고 [ImportEnd.TooLarge], 모르거나 거짓이면 파이프라인이 읽다가 막는다([ImportLimits]).
 * - 화면보다 오래 사는 앱 범위에서 돈다(화면 회전·이동에도 이어진다, decisions.md 8절). 화면은 [state] 를 구독한다.
 * - **메인 스레드에서 불러도 된다**: 열기·첫머리 확인·크기 조회는 전부 IO 에서 한다.
 * - 소스는 **한 번만 연다**: 열어서 첫머리를 [JsonSniffer] 로 본 뒤 그 스트림을 [ImportRunner] 나 [RestoreRunner] 가 이어서 읽는다.
 *   둘 다 아니면 시작하지 않으므로 DB 도 `import_record` 도 안 바뀐다.
 * - 한 번에 하나만: 하나가 도는 중이거나 미리 보기가 열려 있으면 [submit]·[propose] 는 `false` 를 돌려주고 아무것도 하지 않는다(받은 파일은 열지도 않는다).
 * - 로그를 남기지 않는다. 오류도 종류만 [ImportEnd] 에 담는다.
 */
class ImportEntry(
    private val runner: ImportRunner,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** 선언된 크기가 이보다 크면 열지 않고 안내한다. */
    private val maxBytes: Long = ImportLimits.MAX_BYTES,
    /** 작업이 끝나 화면이 다시 읽어야 할 때(가져오기·지우기·백업·되살리기 끝) 불린다. */
    private val onDataChanged: () -> Unit = {},
    /** 없으면 백업을 만들지 않는다. */
    private val backups: BackupRunner? = null,
    /** 없으면 압축 파일은 JSON 이 아닌 파일로 본다. */
    private val restores: RestoreRunner? = null,
    private val grants: UriGrants = UriGrants { {} },
    /** 저장 화면이 만든 문서를 쓰지 않게 됐을 때 치운다. IO 에서 불린다. */
    private val discardUnused: (Uri) -> Unit = {},
) {
    private val _state = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val state: StateFlow<ImportUiState> get() = _state

    private val lock = Any()
    private var job: ImportJob? = null

    private var backupJob: BackupJob? = null
    private var backupTarget: Uri? = null
    private var checkJob: RestoreJob<CheckOutcome>? = null
    private var restoreJob: RestoreJob<RestoreOutcome>? = null

    // 장소 이름을 쓰는 중([rename]). 화면의 상태는 바꾸지 않지만 그동안 다른 일을 시작하지 않는다. [lock] 으로만 만진다.
    private var renaming = false

    // [propose] 로 받아 사용자의 확인을 기다리는 소스.
    private var pending: ImportSource? = null

    // 열기·확인 중에 취소가 오면 잠깐 담아 둔다(아직 취소할 [ImportJob] 이 없다).
    private val cancelWhileOpening = AtomicBoolean(false)

    // 시험용: 가져오기를 시작한 뒤 잡아 두기 직전에 불린다(취소가 그 사이에 끼어드는 순서를 시험하려고).
    @Volatile
    internal var beforeRegisterHook: () -> Unit = {}

    /** 다른 일을 시작할 수 없는 상태. [ImportUiState.Confirm]·[ImportUiState.BackupReady] 는 아직 시작 전이라 여기에 없다. */
    private fun busy(s: ImportUiState) = renaming || s is ImportUiState.Opening || s is ImportUiState.Running || s is ImportUiState.Wiping ||
        s is ImportUiState.BackingUp || s is ImportUiState.CheckingBackup || s is ImportUiState.Preview || s is ImportUiState.Restoring

    /** 사용자의 대답이나 저장할 곳을 기다리는 중. 전부 지우기와 새 백업 준비를 받지 않는다(새 파일은 자리를 대신한다). */
    private fun waiting(s: ImportUiState) = s is ImportUiState.Confirm

    /** 사용자가 직접 고른 파일 하나를 가져오기 시작한다(확인 없이). 이미 하나가 도는 중이면 `false`. */
    fun submit(source: ImportSource): Boolean {
        synchronized(lock) {
            if (busy(_state.value)) return false
            replacePending() // 대체: 받아 둔 파일은 지우지 않는다(받은 파일함에 남아 다시 올라온다).
            cancelWhileOpening.set(false)
            _state.value = ImportUiState.Opening()
        }
        scope.launch { run(source) }
        return true
    }

    /**
     * 외부 앱이 보낸 파일을 받는다. 이름·크기만 알아보고 [ImportUiState.Confirm] 에서 **멈춘다** — 사용자가 [confirm] 하기 전에는 파일을 열지 않는다.
     * 이미 하나가 도는 중이면 `false`. 확인을 기다리던 다른 파일이 있으면 이것이 대신한다(둘 다 아직 시작 전이다).
     */
    fun propose(source: ImportSource): Boolean {
        synchronized(lock) {
            if (busy(_state.value)) return false
            replacePending() // 대체: 받아 둔 파일은 지우지 않는다(받은 파일함에 남아 다시 올라온다).
            cancelWhileOpening.set(false)
            _state.value = ImportUiState.Opening()
        }
        scope.launch { prepare(source) }
        return true
    }

    /** 확인 화면의 「열기」. [ImportUiState.Confirm] 일 때만(그리고 상한 안일 때만) 시작한다. */
    fun confirm() {
        val source: ImportSource
        synchronized(lock) {
            val s = _state.value
            if (s !is ImportUiState.Confirm || s.overLimit || renaming) return
            source = pending ?: return
            pending = null
            cancelWhileOpening.set(false)
            _state.value = ImportUiState.Opening()
        }
        scope.launch { run(source) }
    }

    /** [propose] 한 파일의 이름·크기를 IO 에서 알아보고 확인을 기다리는 상태로 간다. 파일 내용은 열지 않는다. */
    private suspend fun prepare(source: ImportSource) {
        val (name, size) = withContext(io) {
            try {
                source.displayName to source.sizeBytes
            } catch (_: Exception) {
                null to null
            }
        }
        val saved = try {
            source.savedInApp
        } catch (_: Exception) {
            false
        }
        synchronized(lock) {
            if (_state.value !is ImportUiState.Opening) {
                // 대체됐다 — 받아 둔 파일은 지우지 않는다(다음에 다시 올라온다).
                try { source.abandon() } catch (_: Exception) {}
                return
            }
            if (cancelWhileOpening.getAndSet(false)) {
                // 사용자가 아직 확인하기 전에 취소했다. 시작한 일이 없으니 끝 안내 없이 처음으로 돌아간다.
                _state.value = ImportUiState.Idle
                releaseAsync(source)
                return
            }
            pending = source
            _state.value = ImportUiState.Confirm(name, size, overLimit = size != null && size > maxBytes, savedInApp = saved)
        }
    }

    /**
     * 「기기 안 데이터 전부 지우기」를 돌린다. 가져오기·확인 대기가 없을 때만 시작한다(있으면 `false`). 도는 동안 입구는 가져오기를 받지 않는다([ImportUiState.Wiping]).
     * [action] 은 IO 에서 돌고 지운 뒤 남은 것을 돌려준다. 끝나면 [ImportEnd.Wiped] 로 끝난다.
     */
    fun startWipe(action: () -> WipeReport): Boolean {
        synchronized(lock) {
            val s = _state.value
            if (busy(s) || waiting(s) || s is ImportUiState.BackupReady) return false
            pending = null
            _state.value = ImportUiState.Wiping
        }
        scope.launch {
            val end: ImportEnd = try {
                ImportEnd.Wiped(withContext(io) { action() })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ImportEnd.Failed(FailureKind.OTHER)
            }
            synchronized(lock) { _state.value = ImportUiState.Ended(end) }
            onDataChanged()
        }
        return true
    }

    // ---- 장소 이름 ----

    /**
     * 장소 이름 저장도 「한 번에 하나」를 지난다. 다른 일이 도는 중(떠나온 「취소하는 중」과 미리 보기도)이면 [action] 을 부르지 않고
     * [RenameResult.BUSY] 다 — 백업이 읽은 뒤에 바뀐 이름이 「최신」으로 남거나, 미리 보기의 셈이 어긋나지 않게 한다.
     * 화면의 상태는 바꾸지 않는다(가져오기 화면이 열리지 않는다). [action] 은 IO 에서 돌고, 부른 화면이 없어져도 끝까지 돈다.
     */
    fun rename(action: () -> RenameResult): Deferred<RenameResult> {
        synchronized(lock) {
            if (busy(_state.value)) return CompletableDeferred(RenameResult.BUSY)
            renaming = true
        }
        return scope.async(io) {
            val result = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                RenameResult.FAILED
            } finally {
                synchronized(lock) { renaming = false }
            }
            if (result == RenameResult.SAVED) onDataChanged()
            result
        }
    }

    // ---- 백업 만들기 ----

    /** 「백업 파일 만들기」. 「저장 전」 상태로 간다. 다른 일이 있으면 `false`. */
    fun prepareBackup(): Boolean {
        synchronized(lock) {
            val s = _state.value
            if (backups == null || busy(s) || waiting(s)) return false
            _state.value = ImportUiState.BackupReady
        }
        return true
    }

    /** 저장 화면을 고르지 않고 닫았다. [ImportUiState.BackupReady] 일 때만 처음으로 돌아간다(그 사이에 시작된 다른 일은 건드리지 않는다). */
    fun leaveBackupReady() {
        synchronized(lock) {
            if (_state.value is ImportUiState.BackupReady) _state.value = ImportUiState.Idle
        }
    }

    /**
     * 저장 화면이 돌려준 [target] 에 백업을 만든다. **화면(Activity)의 결과 콜백에서 바로 부른다** — 그 자리에서 주소의 지속 권한을 잡고,
     * 일이 끝나면 놓는다. 그 사이에 다른 일이 시작됐으면 `false` 이고, 방금 만들어진 빈 문서는 치운다.
     * 프로세스가 죽었다 살아난 뒤에 온 결과([ImportUiState.Idle])는 받는다(사용자가 방금 고른 것이다).
     */
    fun startBackup(target: Uri): Boolean {
        val runner = backups ?: return false
        synchronized(lock) {
            val s = _state.value
            if (busy(s) || waiting(s)) {
                if (target != backupTarget) refuse(target)
                return false
            }
            val release = grants.hold(target)
            val started = try {
                runner.start(target)
            } catch (_: IllegalStateException) {
                release()
                refuse(target)
                return false
            }
            backupJob = started
            backupTarget = target
            _state.value = ImportUiState.BackingUp(started.progress.value)
            scope.launch { follow(started, release) }
        }
        return true
    }

    private fun refuse(target: Uri) {
        scope.launch(io) { quietly { discardUnused(target) } }
    }

    private suspend fun follow(job: BackupJob, release: () -> Unit) {
        val collector = scope.launch {
            job.progress.collect { p -> synchronized(lock) { (_state.value as? ImportUiState.BackingUp)?.let { _state.value = it.copy(progress = p) } } }
        }
        val result: BackupResult = try {
            job.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BackupResult.Failed(BackupFailure.CREATE, mayHaveLeftover = true)
        } finally {
            collector.cancelAndJoin()
        }
        quietly { release() }
        synchronized(lock) {
            backupJob = null
            backupTarget = null
            _state.value = ImportUiState.Ended(ImportEnd.BackupEnded(result))
        }
        onDataChanged()
    }

    // ---- 백업 파일 확인과 되살리기 ----

    /** 압축 파일: 열어 둔 스트림을 이어서 확인한다. IO 에서 불린다. 돌려주는 것은 다음 상태다. */
    private suspend fun checkBackup(runner: RestoreRunner, source: ImportSource, stream: InputStream): ImportUiState {
        try {
            val job: RestoreJob<CheckOutcome>
            synchronized(lock) {
                if (cancelWhileOpening.get()) return ImportUiState.Idle
                job = try {
                    runner.check(PreOpened(source, stream))
                } catch (_: IllegalStateException) {
                    return ImportUiState.Ended(ImportEnd.CannotOpen)
                }
                checkJob = job
                _state.value = ImportUiState.CheckingBackup(job.progress.value)
            }
            val collector = scope.launch {
                job.progress.collect { p -> synchronized(lock) { (_state.value as? ImportUiState.CheckingBackup)?.let { _state.value = it.copy(progress = p) } } }
            }
            val outcome = try {
                job.await()
            } finally {
                collector.cancelAndJoin()
            }
            return when (outcome) {
                is CheckOutcome.Ready -> ImportUiState.Preview(outcome.preview)
                is CheckOutcome.Failed -> ImportUiState.Ended(ImportEnd.CheckFailed(outcome.error))
                CheckOutcome.Cancelled -> ImportUiState.Idle
            }
        } finally {
            // 복사를 시작하기 전에 거절하면(크기·공간) 스트림이 열린 채 남는다. 두 번 닫아도 해가 없다.
            closeQuietly(stream)
        }
    }

    /** 미리 보기의 「되살리기」. 더할 기록도 채울 이름도 없으면 아무것도 안 한다(화면에도 단추가 없다). */
    fun confirmRestore(): Boolean {
        val runner = restores ?: return false
        synchronized(lock) {
            val s = _state.value as? ImportUiState.Preview ?: return false
            if (!s.preview.canRestore) return false
            val started = try {
                runner.restore(s.preview)
            } catch (_: IllegalStateException) {
                return false
            }
            restoreJob = started
            _state.value = ImportUiState.Restoring(started.progress.value)
            scope.launch { follow(started) }
        }
        return true
    }

    private suspend fun follow(job: RestoreJob<RestoreOutcome>) {
        val collector = scope.launch {
            job.progress.collect { p -> synchronized(lock) { (_state.value as? ImportUiState.Restoring)?.let { _state.value = it.copy(progress = p) } } }
        }
        val end: ImportEnd = try {
            when (val outcome = job.await()) {
                is RestoreOutcome.Done -> ImportEnd.Restored(outcome.result)
                is RestoreOutcome.Failed -> ImportEnd.RestoreFailed(outcome.error)
                RestoreOutcome.Cancelled -> ImportEnd.RestoreCancelled
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ImportEnd.RestoreFailed(RestoreError.OTHER)
        } finally {
            collector.cancelAndJoin()
        }
        synchronized(lock) {
            restoreJob = null
            _state.value = ImportUiState.Ended(end)
        }
        onDataChanged()
    }

    // ---- 취소·떠나기·닫기 ----

    /**
     * 지금 일을 멈추거나 화면을 닫는다.
     * - 가져오기: 파서가 곧 멈추고 한 트랜잭션이 통째로 되돌아간다. 열기·확인 중이면 열기가 끝나는 대로 멈춘다.
     * - [ImportUiState.Confirm]·[ImportUiState.BackupReady]·[ImportUiState.Preview]: 처음으로 돌아간다. 미리 보기의 임시 사본은 지운다.
     * - 백업·확인·되살리기: 취소를 요청하고 끝날 때까지 「취소하는 중」이다. 끝을 정하는 것은 실행기다.
     */
    fun cancel() {
        synchronized(lock) {
            when (val s = _state.value) {
                is ImportUiState.Opening -> {
                    cancelWhileOpening.set(true)
                    _state.value = s.copy(cancelling = true)
                }
                is ImportUiState.Running -> job?.cancel()
                is ImportUiState.Confirm -> {
                    dropPending()
                    _state.value = ImportUiState.Idle
                }
                ImportUiState.BackupReady -> _state.value = ImportUiState.Idle
                is ImportUiState.BackingUp -> {
                    backupJob?.cancel()
                    _state.value = s.copy(cancelling = true)
                }
                is ImportUiState.CheckingBackup -> {
                    checkJob?.cancel()
                    _state.value = s.copy(cancelling = true)
                }
                is ImportUiState.Preview -> {
                    restores?.discard(s.preview)
                    _state.value = ImportUiState.Idle
                }
                is ImportUiState.Restoring -> {
                    restoreJob?.cancel()
                    _state.value = s.copy(cancelling = true)
                }
                else -> {}
            }
        }
    }

    /** 「취소하는 중」인 화면을 떠난다. 일과 「한 번에 하나」는 그대로다. */
    fun leave() = setAway(true)

    /** 떠났던 화면으로 돌아온다. */
    fun comeBack() = setAway(false)

    private fun setAway(away: Boolean) {
        synchronized(lock) {
            when (val s = _state.value) {
                is ImportUiState.Opening -> if (s.cancelling) _state.value = s.copy(away = away)
                is ImportUiState.BackingUp -> if (s.cancelling) _state.value = s.copy(away = away)
                is ImportUiState.CheckingBackup -> if (s.cancelling) _state.value = s.copy(away = away)
                else -> {}
            }
        }
    }

    /** 끝 안내를 닫고 [ImportUiState.Idle] 로 돌아간다. 끝난 상태가 아니면 아무것도 안 한다. */
    fun dismiss() {
        synchronized(lock) {
            if (_state.value is ImportUiState.Ended) _state.value = ImportUiState.Idle
        }
    }

    /**
     * 새로 받은 파일이 기다릴 때 **묵은** 끝 안내를 대신 닫는다. 백업의 끝은 닫지 않는다: 저장 화면에서 돌아오자마자 끝날 수 있고,
     * 「저장하지 못함」·「있던 내용이 지워짐」을 사용자가 못 보게 된다.
     */
    fun dismissOldNotice() {
        synchronized(lock) {
            val s = _state.value
            if (s is ImportUiState.Ended && s.end !is ImportEnd.BackupEnded) _state.value = ImportUiState.Idle
        }
    }

    private suspend fun run(source: ImportSource) {
        val next: ImportUiState = try {
            withContext(io) {
                try {
                    openAndImport(source)
                } finally {
                    // 받아 둔 파일(저장 위치로 골라 저장된 것)은 끝나면 지운다 — 성공·실패·취소 모두. 기본 소스는 아무것도 안 한다.
                    // 백업 파일은 이때 앱 폴더에 사본이 있거나 확인이 끝난 뒤다.
                    releaseQuietly(source)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 예외 메시지·원인에 URI·이름이 섞일 수 있어 담지 않는다.
            ImportUiState.Ended(ImportEnd.CannotOpen)
        }
        val settled: ImportUiState
        synchronized(lock) {
            job = null
            checkJob = null
            val now = _state.value
            // 취소를 눌렀는데 확인이 이미 끝났거나, 여는 중에 취소하고 화면을 떠났다: 미리 보기도 안내도 띄우지 않는다.
            val dropped = (now is ImportUiState.CheckingBackup && now.cancelling) || (now is ImportUiState.Opening && now.away)
            settled = if (dropped) {
                if (next is ImportUiState.Preview) restores?.discard(next.preview)
                ImportUiState.Idle
            } else {
                next
            }
            _state.value = settled
        }
        if (settled is ImportUiState.Ended) onDataChanged()
    }

    private suspend fun openAndImport(source: ImportSource): ImportUiState {
        fun ended(end: ImportEnd) = ImportUiState.Ended(end)
        // 알린 크기가 상한을 넘으면 열지도 않는다(IO 에서 처음 묻는다 — 메인 스레드를 막지 않는다). 모르거나 거짓이면 파이프라인이 읽다가 막는다.
        val declared = try {
            source.sizeBytes
        } catch (_: Exception) {
            null
        }
        if (declared != null && declared > maxBytes) return ended(ImportEnd.TooLarge)
        val sniffed = try {
            JsonSniffer.sniff(source.open())
        } catch (_: Exception) {
            return ended(ImportEnd.CannotOpen)
        }
        when (sniffed.verdict) {
            JsonSniffer.Verdict.EMPTY -> return ended(ImportEnd.EmptyFile)
            JsonSniffer.Verdict.NOT_JSON -> return ended(ImportEnd.NotJson)
            JsonSniffer.Verdict.ZIP -> {
                val runner = restores
                if (runner == null) {
                    closeQuietly(sniffed.stream!!)
                    return ended(ImportEnd.NotJson)
                }
                return checkBackup(runner, source, sniffed.stream!!)
            }
            JsonSniffer.Verdict.JSON_LIKE -> {}
        }
        val stream = sniffed.stream!!
        if (cancelWhileOpening.get()) {
            closeQuietly(stream)
            return ended(ImportEnd.Cancelled)
        }
        val started = try {
            runner.start(PreOpened(source, stream))
        } catch (_: IllegalStateException) {
            // 다른 길(앱 안 호출)로 이미 가져오는 중이다. 열어 둔 스트림을 닫는다.
            closeQuietly(stream)
            return ended(ImportEnd.CannotOpen)
        }
        beforeRegisterHook()
        // 가져오기를 잡아 두는 일과 「열기 중에 온 취소」를 이어받는 일을 한 잠금 안에서 한다.
        // 취소가 이 잠금 앞에서 오면 플래그로, 뒤에서 오면 job.cancel() 로 닿아서 빠지는 틈이 없다.
        synchronized(lock) {
            job = started
            _state.value = ImportUiState.Running(started.progress.value)
            if (cancelWhileOpening.get()) started.cancel()
        }

        // 진행률을 상태로 옮기는 일과 끝 판정이 서로 앞서지 않게, 끝난 뒤에 옮기는 일을 마치고 나서 끝 상태를 둔다.
        val collector = scope.launch { started.progress.collect { p -> synchronized(lock) { if (_state.value is ImportUiState.Running) _state.value = ImportUiState.Running(p) } } }
        val outcome = try {
            started.await()
        } finally {
            collector.cancelAndJoin()
        }
        return ended(
            when (outcome) {
                is ImportOutcome.Done -> ImportEnd.Done(ImportDoneSummary.of(outcome.result))
                is ImportOutcome.UnsupportedFormat -> ImportEnd.UnsupportedFormat
                is ImportOutcome.Failed -> if (outcome.kind == FailureKind.TOO_LARGE) ImportEnd.TooLarge else ImportEnd.Failed(outcome.kind)
                is ImportOutcome.Cancelled -> ImportEnd.Cancelled
            },
        )
    }

    /** 확인을 기다리던 소스를 다른 파일에 자리를 내주고 놓는다(지우지 않는다). 잠금 안에서 부른다. */
    private fun replacePending() {
        pending?.let { try { it.abandon() } catch (_: Exception) {} }
        pending = null
    }

    /** 사용자가 확인 화면에서 취소해 소스를 버린다 — 받아 둔 파일이면 지운다. 잠금 안에서 부른다. */
    private fun dropPending() {
        pending?.let { releaseAsync(it) }
        pending = null
    }

    /** 메인 스레드·잠금 안에서 디스크를 만지지 않도록 IO 에서 소스를 놓아 준다. */
    private fun releaseAsync(source: ImportSource) {
        scope.launch(io) { releaseQuietly(source) }
    }

    private fun releaseQuietly(source: ImportSource) {
        try {
            source.release()
        } catch (_: Exception) {
        }
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
        }
    }

    private fun closeQuietly(s: InputStream) {
        try {
            s.close()
        } catch (_: Exception) {
        }
    }

    /** 이미 열어 첫머리를 본 스트림을 파이프라인에 넘기는 소스. [open] 은 한 번만 된다. 이름·크기는 원래 소스에서 가져온다(IO 스레드에서 처음 불린다). */
    private class PreOpened(private val base: ImportSource, private var stream: InputStream?) : ImportSource {
        override val displayName: String? get() = base.displayName
        override val sizeBytes: Long? get() = base.sizeBytes
        override val savedInApp: Boolean get() = base.savedInApp

        @Synchronized
        override fun open(): InputStream {
            val s = stream ?: throw IllegalStateException("이미 열었다")
            stream = null
            return s
        }
    }
}
