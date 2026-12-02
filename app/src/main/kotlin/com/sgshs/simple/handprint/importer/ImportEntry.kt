package com.sgshs.simple.handprint.importer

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

/** 화면이 보는 가져오기 입구의 상태. 값(좌표·시각·장소 ID)은 없고, `toString` 에도 없다. */
sealed interface ImportUiState {
    /** 아무것도 안 하는 중. */
    data object Idle : ImportUiState

    /** 파일을 열어 첫머리를 확인하는 중(아직 가져오기 전). */
    data object Opening : ImportUiState

    /** 가져오는 중. */
    data class Running(val progress: ImportProgress) : ImportUiState

    /** 끝났다. [ImportEntry.dismiss] 로 [Idle] 로 돌아간다. */
    data class Ended(val end: ImportEnd) : ImportUiState
}

/** 가져오기 하나의 끝. T8 이 결과 화면을 본격으로 만들 때까지는 한 줄 안내에 쓴다. */
sealed interface ImportEnd {
    /** 잘 들어갔다. 건수는 방문·이동·경로 점을 합친 값이다. */
    data class Done(val added: Long, val updated: Long, val unchanged: Long, val alreadyImported: Boolean) : ImportEnd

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
}

/**
 * 「파일 하나 받기」의 입구(0.1-plan.md T7). 파일 고르기·공유·「다른 앱으로 열기」가 모두 [submit] 으로 들어온다.
 *
 * - 화면보다 오래 사는 앱 범위에서 돈다(화면 회전·이동에도 이어진다, decisions.md 8절). 화면은 [state] 를 구독한다.
 * - **메인 스레드에서 불러도 된다**: 열기·첫머리 확인·크기 조회는 전부 IO 에서 한다.
 * - 소스는 **한 번만 연다**: 열어서 첫머리를 [JsonSniffer] 로 본 뒤 그 스트림을 [ImportRunner] 가 이어서 읽는다.
 *   JSON 이 아니면 가져오기를 시작하지 않으므로 DB 도 `import_record` 도 안 바뀐다.
 * - 한 번에 하나만: 하나가 도는 중이면 [submit] 은 `false` 를 돌려주고 아무것도 하지 않는다(받은 파일은 열지도 않는다).
 * - 로그를 남기지 않는다. 오류도 종류만 [ImportEnd] 에 담는다.
 */
class ImportEntry(
    private val runner: ImportRunner,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val state: StateFlow<ImportUiState> get() = _state

    private val lock = Any()
    private var job: ImportJob? = null

    // 열기·확인 중에 취소가 오면 잠깐 담아 둔다(아직 취소할 [ImportJob] 이 없다).
    private val cancelWhileOpening = AtomicBoolean(false)

    /** 받은 파일 하나를 가져오기 시작한다. 이미 하나가 도는 중이면 `false`. */
    fun submit(source: ImportSource): Boolean {
        synchronized(lock) {
            val s = _state.value
            if (s is ImportUiState.Opening || s is ImportUiState.Running) return false
            cancelWhileOpening.set(false)
            _state.value = ImportUiState.Opening
        }
        scope.launch { run(source) }
        return true
    }

    /** 가져오기를 멈춘다. 파서가 곧 멈추고 한 트랜잭션이 통째로 되돌아간다. 열기·확인 중이면 열기가 끝나는 대로 멈춘다. */
    fun cancel() {
        synchronized(lock) {
            when (_state.value) {
                is ImportUiState.Opening -> cancelWhileOpening.set(true)
                is ImportUiState.Running -> job?.cancel()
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
            withContext(io) { openAndImport(source) }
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
    }

    private suspend fun openAndImport(source: ImportSource): ImportEnd {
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
            runner.start(PreOpened(source, stream)).also { j -> synchronized(lock) { job = j; _state.value = ImportUiState.Running(j.progress.value) } }
        } catch (_: IllegalStateException) {
            // 다른 길(앱 안 호출)로 이미 가져오는 중이다. 열어 둔 스트림을 닫는다.
            closeQuietly(stream)
            return ImportEnd.CannotOpen
        }
        // 열기 중에 온 취소 요청을 이어받는다.
        if (cancelWhileOpening.get()) started.cancel()

        // 진행률을 상태로 옮기는 일과 끝 판정이 서로 앞서지 않게, 끝난 뒤에 옮기는 일을 마치고 나서 끝 상태를 둔다.
        val collector = scope.launch { started.progress.collect { p -> synchronized(lock) { if (_state.value is ImportUiState.Running) _state.value = ImportUiState.Running(p) } } }
        val outcome = try {
            started.await()
        } finally {
            collector.cancelAndJoin()
        }
        return when (outcome) {
            is ImportOutcome.Done -> {
                val r = outcome.result
                ImportEnd.Done(
                    added = r.visits.new + r.activities.new + r.pathPoints.new,
                    updated = r.visits.updated + r.activities.updated + r.pathPoints.updated,
                    unchanged = r.visits.unchanged + r.activities.unchanged + r.pathPoints.unchanged,
                    alreadyImported = r.alreadyImported,
                )
            }
            is ImportOutcome.UnsupportedFormat -> ImportEnd.UnsupportedFormat
            is ImportOutcome.Failed -> ImportEnd.Failed(outcome.kind)
            is ImportOutcome.Cancelled -> ImportEnd.Cancelled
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

        @Synchronized
        override fun open(): InputStream {
            val s = stream ?: throw IllegalStateException("이미 열었다")
            stream = null
            return s
        }
    }
}
