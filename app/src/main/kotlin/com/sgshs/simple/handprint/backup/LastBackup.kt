package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore

/**
 * 홈·설정이 보는 「마지막 백업」(docs/tech/0.2-plan.md 「화면과 문구」). 상태를 따로 저장하지 않고 `meta`(`lastBackupAt` 과 되살리기가 남긴 두 값)와
 * 가져오기 이력으로 안다.
 * `toString` 은 시각을 싣지 않는다(decisions.md 11절).
 */
sealed interface LastBackup {
    /** 확인까지 끝난 백업이 없다(전부 지운 뒤, 있던 파일을 덮어쓰다 끝내지 못한 뒤도 같다). */
    data object Never : LastBackup

    /** [atUtcMs] 에 만든 파일이 마지막 백업이고, 그 파일에 없는 새 기록(가져오기·되살리기)이 없다. */
    data class UpToDate(val atUtcMs: Long) : LastBackup {
        override fun toString() = "UpToDate(<redacted>)"
    }

    /** 마지막 백업([atUtcMs]) 뒤에 새 기록이 있다. */
    data class NewRecordsSince(val atUtcMs: Long) : LastBackup {
        override fun toString() = "NewRecordsSince(<redacted>)"
    }
}

/** DB 를 읽으므로 백그라운드 스레드에서 부른다. */
internal fun AppDatabase.readLastBackup(): LastBackup {
    val meta = MetaStore(this)
    val at = meta.lastBackupAt() ?: return LastBackup.Never
    val since = maxOf(at, meta.backupCoversUntil() ?: at)
    return if (meta.backupLacksRecords() || importRecordDao().hasNewRecordsSince(since)) LastBackup.NewRecordsSince(at) else LastBackup.UpToDate(at)
}
