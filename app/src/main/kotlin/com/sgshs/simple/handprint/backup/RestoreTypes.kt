package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.importer.UtcRange
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/*
 * 백업 파일 확인하기·되살리기(docs/tech/0.2-plan.md 「확인하고 되살리기」)가 화면에 주는 값.
 * 좌표·장소 ID 는 없고, 시각·파일 이름은 `toString` 에 싣지 않는다(decisions.md 11절).
 */

/** 확인·되살리기의 진행 상태. */
data class RestoreProgress(val phase: Phase, val done: Long, val total: Long?) {
    /** [COPYING] 의 [done]·[total] 은 바이트, [CHECKING]·[RESTORING] 은 기록 수다. [FINISHING] 은 날짜 계산처럼 비율을 알 수 없는 마무리다. */
    enum class Phase { COPYING, CHECKING, RESTORING, FINISHING, FINISHED }

    /** 0.0~1.0. 알 수 없으면 `null`. [Phase.FINISHED] 는 실패·취소여도 1 이다. */
    val fraction: Float?
        get() = when {
            phase == Phase.FINISHED -> 1f
            phase == Phase.FINISHING || total == null || total <= 0 -> null
            else -> (done.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
        }
}

/** 방문·이동·경로 점의 건수. 지움 표시가 있는 것도 센다. */
data class RecordCounts(val visits: Long, val activities: Long, val pathPoints: Long) {
    val total: Long get() = visits + activities + pathPoints

    companion object {
        val ZERO = RecordCounts(0, 0, 0)
    }
}

/**
 * 파일과 이 폰의 기록을 합치기 키로 맞춰 본 결과.
 *
 * @property onlyInFile 이 파일에만 있는 기록(N). 되살리면 더해진다.
 * @property onlyOnPhone 이 폰에만 있는 기록(M). 폰에는 보이는데 파일에는 지움 표시로만 있는 기록도 여기에 센다.
 * @property changedOnPhone 키는 파일에도 있지만 **값이 다른** 방문·이동의 수. 되살리기는 폰의 값을 둔다.
 *   이 파일로 새 폰에 되살리면 폰의 지금 값이 아니라 파일의 값이 된다. 폰에서 지웠는데 파일에는 남아 있는 것,
 *   가리키는 장소나 그 장소에 붙인 값이 다른 방문도 여기에 센다. **붙인 이름의 차이는 여기에 세지 않는다**([namesNotInFile]).
 * @property namesNotInFile 이 폰에서 이름을 붙인 장소 가운데 파일에 **같은 이름이 없는** 것의 수(파일에 장소가 없거나, 이름이 비었거나 다르다).
 *   되살리기는 폰의 이름을 둔다.
 */
data class RestoreComparison(
    val onlyInFile: RecordCounts,
    val onlyOnPhone: RecordCounts,
    val changedOnPhone: Long,
    val namesNotInFile: Long = 0,
) {
    /**
     * 폰의 모든 방문·이동·경로 점이 파일에 있고 값도 같으며, 폰에서 붙인 이름도 모두 파일에 있다.
     * 사용자는 이 말을 믿고 앱을 지운다. 되살리기가 「마지막 백업」 날짜를 적는 조건도 이 값이다.
     * (폰에 이름이 없고 파일에만 있는 것은 폰이 잃을 것이 없어 여기에 걸리지 않는다. 다만 그때 화면은 「모두 있습니다」를 말하지 않는다.)
     */
    val allPhoneRecordsInFile: Boolean get() = onlyOnPhone.total == 0L && changedOnPhone == 0L && namesNotInFile == 0L
}

/**
 * 검사를 마친 백업 파일의 미리 보기. **아직 아무것도 바뀌지 않았다.** [RestoreRunner.restore] 나 [RestoreRunner.discard] 에 **한 번만** 쓴다.
 * 이것이 화면에 떠 있는 동안에는 가져오기·지우기를 시작하지 않게 해야 [comparison] 이 맞는다.
 */
class RestorePreview internal constructor(
    /** 파일을 만든 때(UTC 밀리초). */
    val createdAtUtcMs: Long,
    /** 방문·이동의 기간. 하나도 없으면 `null`. */
    val range: UtcRange?,
    /** 파일에 든 건수. */
    val inFile: RecordCounts,
    /** 폰과 견준 결과. 폰에 기록이 하나도 없으면 `null`(견줄 것이 없다). */
    val comparison: RestoreComparison?,
    /** 폰과 파일의 `ownerId` 가 다르다(「이 폰에서 이어 온 백업이 아닙니다」). 막지는 않는다. */
    val differentOwner: Boolean,
    internal val file: File,
    internal val sourceName: String?,
    internal val recordsBytes: Long,
    /** 폰에 있는데 이름이 빈 장소 가운데 파일의 이름이 채워질 곳의 수. */
    val namesToFill: Long = 0,
) {
    /** 되살리면 더해지는 건수. */
    val toAdd: RecordCounts get() = comparison?.onlyInFile ?: inFile

    /** 되살릴 것이 있다(더할 기록이나 채울 이름). 없으면 「되살리기」 단추 없이 「닫기」만 둔다. */
    val canRestore: Boolean get() = toAdd.total > 0 || namesToFill > 0

    private val used = AtomicBoolean(false)

    internal fun consume(): Boolean = used.compareAndSet(false, true)

    override fun toString() = "RestorePreview(<redacted>)"
}

/** 확인·되살리기가 안 된 이유. 값 없는 분류만 있다. */
enum class RestoreError {
    /** 이 앱의 백업 파일이 아니다. */
    NOT_OURS,

    /** 더 새로운 앱에서 만든 파일이다. */
    TOO_NEW,

    /** 온전하지 않은 파일이다(잘림·깨짐·변조). */
    BROKEN,

    /** 상한(2GiB)을 넘는다. */
    TOO_LARGE,

    /** 폰의 빈 공간이 모자란다. */
    NO_SPACE,

    /** 파일을 열거나 읽지 못했다(이미 쓴 미리 보기를 다시 쓴 경우도). */
    IO,

    /** 그 밖의 오류. */
    OTHER,
}

/** [RestoreRunner.check] 의 끝. 어느 쪽이든 DB 는 바뀌지 않았다. */
sealed interface CheckOutcome {
    data class Ready(val preview: RestorePreview) : CheckOutcome

    data class Failed(val error: RestoreError) : CheckOutcome

    data object Cancelled : CheckOutcome
}

/**
 * 잘 끝난 되살리기.
 *
 * @property added 더한 건수.
 * @property alreadyThere 이미 있어서 그대로 둔 건수.
 * @property backupDateRecorded 이 폰에만 있거나 값이 다른 기록이 없어([RestoreComparison.allPhoneRecordsInFile]) 「마지막 백업」 날짜를
 *   이 파일의 것으로 맞췄다(이미 더 늦은 값이 있으면 그대로 뒀다).
 * @property namesFilled 이름이 비어 있던 폰의 장소에 파일의 이름을 채운 곳의 수.
 */
data class RestoreResult(
    val added: RecordCounts,
    val alreadyThere: RecordCounts,
    val backupDateRecorded: Boolean,
    val namesFilled: Long = 0,
)

/**
 * [RestoreRunner.restore] 의 끝. [Done] 이 아니면 기록(`place`·`visit`·`activity`·`path_point`)과 `meta` 는 이전과 같고,
 * `import_record` 에 실패·취소 한 줄만 남는다(시작하기 전에 거절한 [RestoreError.NO_SPACE]·[RestoreError.IO] 는 그 줄도 없다).
 */
sealed interface RestoreOutcome {
    data class Done(val result: RestoreResult) : RestoreOutcome

    data class Failed(val error: RestoreError) : RestoreOutcome

    data object Cancelled : RestoreOutcome
}

/** 도는 일 하나의 손잡이(`ImportJob` 과 같은 모양). 화면 회전·화면 이동에도 이어진다. */
class RestoreJob<T> internal constructor(first: RestoreProgress.Phase) {
    private val cancelRequested = AtomicBoolean(false)

    internal val progressFlow = MutableStateFlow(RestoreProgress(first, 0L, null))

    val progress: StateFlow<RestoreProgress> get() = progressFlow

    /** 끝나면 결과 값 하나로 완료된다(예외로 끝나지 않는다). */
    lateinit var outcome: Deferred<T>
        internal set

    /** 취소를 요청한다. 되살리기는 **확정하기 전까지** 언제나 통째로 되돌아간다. 확정한 뒤의 취소는 아무것도 하지 않는다. */
    fun cancel() = cancelRequested.set(true)

    internal val isCancelRequested: Boolean get() = cancelRequested.get()

    suspend fun await(): T = outcome.await()
}
