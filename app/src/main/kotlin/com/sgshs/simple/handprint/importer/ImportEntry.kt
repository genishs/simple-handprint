package com.sgshs.simple.handprint.importer

import com.sgshs.simple.handprint.data.WipeReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** 화면이 보는 입구의 상태. 값(좌표·시각·장소 ID)은 없고, `toString` 에도 없다. */
sealed interface ImportUiState {
    /** 아무것도 안 하는 중. */
    data object Idle : ImportUiState

    /** 파일을 열어 첫머리를 확인하는 중(아직 가져오기 전) — 또는 외부 인텐트로 받은 파일의 이름·크기를 알아보는 중. */
    data object Opening : ImportUiState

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

    /** 끝났다. [ImportEntry.dismiss] 로 [Idle] 로 돌아간다. */
    data class Ended(val end: ImportEnd) : ImportUiState
}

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
}

/**
 * 「파일 하나 받기」의 입구(0.1-plan.md T7·T8). 앱 안 파일 고르기는 [submit] 으로, 공유·「다른 앱으로 열기」는 [propose] 로 들어온다.
 *
 * - **외부 앱이 보낸 파일은 사용자가 확인한 뒤에야 가져온다**(T7 검증 nit 3): [propose] 는 이름·크기만 알아보고 [ImportUiState.Confirm] 에서 멈춘다.
 *   사용자가 [confirm] 해야 [submit] 과 같은 길을 탄다. 외부 앱이 사용자 몰래 가짜 기록을 넣지 못하게 하려는 것이다. 앱 안 파일 고르기는 사용자가 직접 고른 것이라 확인 없이 간다.
 * - 크기 상한 [maxBytes]: 선언된 크기가 넘으면 열지 않고 [ImportEnd.TooLarge], 모르거나 거짓이면 파이프라인이 읽다가 막는다([ImportLimits]).
 * - 화면보다 오래 사는 앱 범위에서 돈다(화면 회전·이동에도 이어진다, decisions.md 8절). 화면은 [state] 를 구독한다.
 * - **메인 스레드에서 불러도 된다**: 열기·첫머리 확인·크기 조회는 전부 IO 에서 한다.
 * - 소스는 **한 번만 연다**: 열어서 첫머리를 [JsonSniffer] 로 본 뒤 그 스트림을 [ImportRunner] 가 이어서 읽는다.
 *   JSON 이 아니면 가져오기를 시작하지 않으므로 DB 도 `import_record` 도 안 바뀐다.
 * - 한 번에 하나만: 하나가 도는 중이면 [submit]·[propose] 는 `false` 를 돌려주고 아무것도 하지 않는다(받은 파일은 열지도 않는다).
 * - 로그를 남기지 않는다. 오류도 종류만 [ImportEnd] 에 담는다.
 */
class ImportEntry(
    private val runner: ImportRunner,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** 선언된 크기가 이보다 크면 열지 않고 안내한다. */
    private val maxBytes: Long = ImportLimits.MAX_BYTES,
    /** 작업이 끝나 화면이 다시 읽어야 할 때(가져오기·지우기 끝) 불린다. */
    private val onDataChanged: () -> Unit = {},
) {
    private val _state = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val state: StateFlow<ImportUiState> get() = _state

    private val lock = Any()
    private var job: ImportJob? = null

    // [propose] 로 받아 사용자의 확인을 기다리는 소스.
    private var pending: ImportSource? = null

    // 열기·확인 중에 취소가 오면 잠깐 담아 둔다(아직 취소할 [ImportJob] 이 없다).
    private val cancelWhileOpening = AtomicBoolean(false)

    // 시험용: 가져오기를 시작한 뒤 잡아 두기 직전에 불린다(취소가 그 사이에 끼어드는 순서를 시험하려고).
    @Volatile
    internal var beforeRegisterHook: () -> Unit = {}

    private fun busy(s: ImportUiState) = s is ImportUiState.Opening || s is ImportUiState.Running || s is ImportUiState.Wiping

    /** 사용자가 직접 고른 파일 하나를 가져오기 시작한다(확인 없이). 이미 하나가 도는 중이면 `false`. */
    fun submit(source: ImportSource): Boolean {
        synchronized(lock) {
            if (busy(_state.value)) return false
            replacePending() // 대체: 받아 둔 파일은 지우지 않는다(받은 파일함에 남아 다시 올라온다).
            cancelWhileOpening.set(false)
            _state.value = ImportUiState.Opening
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
            _state.value = ImportUiState.Opening
        }
        scope.launch { prepare(source) }
        return true
    }

    /** 확인 화면의 「가져오기」. [ImportUiState.Confirm] 일 때만(그리고 상한 안일 때만) 시작한다. */
    fun confirm() {
        val source: ImportSource
        synchronized(lock) {
            val s = _state.value
            if (s !is ImportUiState.Confirm || s.overLimit) return
            source = pending ?: return
            pending = null
            cancelWhileOpening.set(false)
            _state.value = ImportUiState.Opening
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
            if (busy(s) || s is ImportUiState.Confirm) return false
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

    /**
     * 가져오기를 멈춘다. 파서가 곧 멈추고 한 트랜잭션이 통째로 되돌아간다. 열기·확인 중이면 열기가 끝나는 대로 멈춘다.
     * 확인 화면([ImportUiState.Confirm])에서는 파일을 버리고 처음으로 돌아간다(열지도 않았다).
     */
    fun cancel() {
        synchronized(lock) {
            when (_state.value) {
                is ImportUiState.Opening -> cancelWhileOpening.set(true)
                is ImportUiState.Running -> job?.cancel()
                is ImportUiState.Confirm -> {
                    dropPending()
                    _state.value = ImportUiState.Idle
                }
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

    private suspend fun run(source: ImportSource) {
        val end: ImportEnd = try {
            withContext(io) {
                try {
                    openAndImport(source)
                } finally {
                    // 받아 둔 파일(저장 위치로 골라 저장된 것)은 끝나면 지운다 — 성공·실패·취소 모두. 기본 소스는 아무것도 안 한다.
                    releaseQuietly(source)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 예외 메시지·원인에 URI·이름이 섞일 수 있어 담지 않는다.
            ImportEnd.CannotOpen
        }
        synchronized(lock) {
            job = null
            _state.value = ImportUiState.Ended(end)
        }
        onDataChanged()
    }

    private suspend fun openAndImport(source: ImportSource): ImportEnd {
        // 알린 크기가 상한을 넘으면 열지도 않는다(IO 에서 처음 묻는다 — 메인 스레드를 막지 않는다). 모르거나 거짓이면 파이프라인이 읽다가 막는다.
        val declared = try {
            source.sizeBytes
        } catch (_: Exception) {
            null
        }
        if (declared != null && declared > maxBytes) return ImportEnd.TooLarge
        val sniffed = try {
            JsonSniffer.sniff(source.open())
        } catch (_: Exception) {
            return ImportEnd.CannotOpen
        }
        when (sniffed.verdict) {
            JsonSniffer.Verdict.EMPTY -> return ImportEnd.EmptyFile
            JsonSniffer.Verdict.NOT_JSON -> return ImportEnd.NotJson
            JsonSniffer.Verdict.JSON_LIKE -> {}
        }
        val stream = sniffed.stream!!
        if (cancelWhileOpening.get()) {
            closeQuietly(stream)
            return ImportEnd.Cancelled
        }
        val started = try {
            runner.start(PreOpened(source, stream))
        } catch (_: IllegalStateException) {
            // 다른 길(앱 안 호출)로 이미 가져오는 중이다. 열어 둔 스트림을 닫는다.
            closeQuietly(stream)
            return ImportEnd.CannotOpen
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
        return when (outcome) {
            is ImportOutcome.Done -> ImportEnd.Done(ImportDoneSummary.of(outcome.result))
            is ImportOutcome.UnsupportedFormat -> ImportEnd.UnsupportedFormat
            is ImportOutcome.Failed -> if (outcome.kind == FailureKind.TOO_LARGE) ImportEnd.TooLarge else ImportEnd.Failed(outcome.kind)
            is ImportOutcome.Cancelled -> ImportEnd.Cancelled
        }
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
