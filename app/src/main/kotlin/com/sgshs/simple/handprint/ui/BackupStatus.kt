package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.LastBackup

/** 홈·설정의 백업 상태 한 줄. 세 경우다(docs/tech/0.2-plan.md 「화면과 문구」). */
@Composable
internal fun lastBackupText(state: LastBackup): String {
    val context = LocalContext.current
    return when (state) {
        LastBackup.Never -> stringResource(R.string.backup_status_never)
        is LastBackup.UpToDate -> stringResource(R.string.backup_status_latest, backupDayLabel(context, state.atUtcMs))
        is LastBackup.NewRecordsSince -> stringResource(R.string.backup_status_new, backupDayLabel(context, state.atUtcMs))
    }
}

/** 올해면 「12월 25일」, 아니면 연도까지. 폰의 시간대와 언어를 따른다. */
internal fun backupDayLabel(context: Context, atUtcMs: Long, nowUtcMs: Long = System.currentTimeMillis()): String {
    val date = DisplayFormat.deviceDate(atUtcMs)
    val thisYear = DisplayFormat.year(DisplayFormat.deviceDate(nowUtcMs))
    return if (DisplayFormat.year(date) == thisYear) DisplayFormat.monthDay(date, context.displayStyle().locale) else dateLabel(context, date)
}
