package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.core.backup.BackupCounts

/** 만들기의 단계. 앞의 셋은 「만드는 중」, [CONFIRMING] 은 「저장한 파일을 확인하는 중」이다. */
enum class BackupStep {
    /** 앱 폴더의 임시 파일에 기록을 쓴다. 진행률은 기록 수. */
    CREATING,

    /** 임시 파일을 되살리기와 같은 코드로 읽어 대조한다. 진행률은 기록 수. */
    CHECKING,

    /** 고른 곳에 쓴다. 진행률은 바이트. */
    SAVING,

    /** 고른 곳을 다시 읽어 확인한다. 진행률은 바이트. */
    CONFIRMING,
}

data class BackupProgress(val step: BackupStep, val done: Long, val total: Long) {
    /** 이 단계 안에서의 비율(0~1). 전체를 모르면 0. */
    val fraction: Float get() = if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * 만들기의 끝. **[Completed] 만 「백업했습니다」이고, 그때만 `meta.lastBackupAt` 에 새 값이 적힌다.**
 * 빈 문서임이 확인되지 않은 곳에 쓰기 시작했는데 [Completed] 가 아니면 `lastBackupAt` 은 지워져 있다([Unverified] 도 그렇다:
 * 믿고 있던 백업이 확인 안 된 내용으로 바뀌었을 수 있다). 그 밖에는 예전 값 그대로다.
 * 값(시각·파일 이름·위치)은 `toString` 에 싣지 않는다(decisions.md 11절).
 */
sealed interface BackupResult {
    /** 고른 곳을 다시 읽은 값이 만든 파일과 같다. [counts] 는 파일에 담은 행 수다(지움 표시가 있는 것도 센다). */
    data class Completed(val createdAtUtcMs: Long, val counts: BackupCounts) : BackupResult {
        override fun toString() = "Completed(counts=$counts)"
    }

    /**
     * 쓰기는 끝났는데 확인하지 못했다: 다시 읽을 수 없었거나, 폰의 저장소가 아닌 곳(또는 통로)에 넘긴 것이 아직(또는 끝내)
     * 같게 읽히지 않았다. 문서는 그대로 둔다.
     */
    data object Unverified : BackupResult

    /**
     * 만들지 못했다. 앱의 기록은 그대로다.
     * [mayHaveLeftover] 면 고른 곳에 빈 파일이나 쓰다 만 파일이 남았을 수 있다. 처음부터 내용이 있던 문서를 건드리지 않았으면 `false` 다.
     * [overwroteExisting] 이면 **고른 파일에 있던 내용이 없어졌다**(화면이 분명히 말해야 한다). 내용이 있던 것이 확실한 문서를
     * 쓰기로 연 뒤에만 `true` 다. 있었는지 알 수 없는 문서는 `false` 다.
     */
    data class Failed(val reason: BackupFailure, val mayHaveLeftover: Boolean, val overwroteExisting: Boolean = false) : BackupResult

    /** 사용자가 취소했다. [mayHaveLeftover]·[overwroteExisting] 은 [Failed] 와 같다. */
    data class Cancelled(val mayHaveLeftover: Boolean, val overwroteExisting: Boolean = false) : BackupResult
}

enum class BackupFailure {
    /** 고른 곳이 이 앱의 받은 파일함이다(「이 앱 안에는 저장할 수 없습니다」). */
    OWN_INBOX,

    /** 앱 안에서 파일을 만들거나 검사하지 못했다(기록 읽기, 앱 저장 공간 부족 등). 고른 곳에는 아직 쓰지 않았다. */
    CREATE,

    /** 고른 곳에 쓰지 못했다(제공자 오류, 그곳의 공간 부족 등). */
    WRITE,

    /** 폰의 저장소에 보통 파일로 썼는데 여러 번 다시 읽어도 만든 파일과 다르다(잘림·바뀜·찌꺼기). */
    MISMATCH,
}
