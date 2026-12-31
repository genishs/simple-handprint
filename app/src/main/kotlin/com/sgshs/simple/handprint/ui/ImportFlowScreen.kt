package com.sgshs.simple.handprint.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.importer.FailureKind
import com.sgshs.simple.handprint.importer.ImportCounts
import com.sgshs.simple.handprint.importer.ImportDoneSummary
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportProgress
import com.sgshs.simple.handprint.importer.ImportUiState

/**
 * 입구의 화면(0.1-plan.md T8, 0.2-plan.md T5): 가져오기의 확인·진행률·결과와 백업 만들기·확인·미리 보기·되살리기를 한 화면에서 상태에 따라 보인다.
 * 홈 위에 겹쳐 열리고, 끝 안내를 닫으면 [ImportUiState.Idle] 이 되어 닫힌다. 백업 쪽 내용은 `BackupFlowContent.kt` 다.
 *
 * 뒤로 가기: 확인·「저장 전」·미리 보기에서는 닫기(취소), 끝 안내에서는 닫기다. **일이 도는 중에는 막는다** — 일은 앱 범위에서 계속 도는데
 * 화면만 닫히면 사용자가 진행을 볼 수도 멈출 수도 없게 되기 때문이다(멈추려면 「취소」 버튼). 예외는 「취소하는 중」인 열기·백업·확인이다:
 * 취소가 듣지 않을 수 있어 떠날 수 있고([onLeave]), 홈이 그 일을 알린다.
 */
@Composable
fun ImportFlowScreen(
    state: ImportUiState,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenCalendar: () -> Unit,
    onChooseBackupTarget: () -> Unit = {},
    onRestore: () -> Unit = {},
    onLeave: () -> Unit = {},
    onPickFile: () -> Unit = {},
) {
    BackHandler(enabled = true) {
        when {
            state is ImportUiState.Confirm || state is ImportUiState.BackupReady || state is ImportUiState.Preview -> onCancel()
            state is ImportUiState.Ended -> onDismiss()
            state is ImportUiState.Leavable && state.cancelling -> onLeave()
            else -> {} // 진행 중에는 화면을 닫지 않는다.
        }
    }
    val title = when (state) {
        is ImportUiState.Confirm -> stringResource(R.string.confirm_title)
        is ImportUiState.Ended -> when (val end = state.end) {
            is ImportEnd.Done -> stringResource(R.string.result_title_done)
            is ImportEnd.Wiped -> stringResource(if (end.report.clean) R.string.wipe_done_title else R.string.wipe_left_title)
            ImportEnd.Cancelled -> stringResource(R.string.result_title_cancelled)
            is ImportEnd.BackupEnded -> stringResource(
                when (end.result) {
                    is BackupResult.Completed -> R.string.backup_done_title
                    BackupResult.Unverified -> R.string.backup_unverified_title
                    is BackupResult.Failed -> R.string.backup_failed_title
                    is BackupResult.Cancelled -> R.string.backup_cancelled_title
                },
            )
            is ImportEnd.CheckFailed -> stringResource(R.string.preview_failed_title)
            is ImportEnd.Restored -> stringResource(R.string.restore_done_title)
            is ImportEnd.RestoreFailed -> stringResource(R.string.restore_failed_title)
            ImportEnd.RestoreCancelled -> stringResource(R.string.restore_cancelled_title)
            else -> stringResource(R.string.result_title_problem)
        }
        ImportUiState.BackupReady, is ImportUiState.BackingUp -> stringResource(R.string.backup_make)
        is ImportUiState.CheckingBackup, is ImportUiState.Preview -> stringResource(R.string.preview_title)
        is ImportUiState.Restoring -> stringResource(R.string.restore_title)
        else -> stringResource(R.string.home_title)
    }
    ScreenScaffold(title = title, onBack = null) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (state) {
                ImportUiState.Idle -> {}
                is ImportUiState.Opening -> Opening(state.cancelling, onCancel, onLeave)
                is ImportUiState.Confirm -> ConfirmContent(state, onConfirm, onCancel)
                is ImportUiState.Running -> Running(state.progress, onCancel)
                ImportUiState.Wiping -> Text(stringResource(R.string.wipe_running), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                is ImportUiState.Ended -> EndedContent(state.end, onDismiss, onOpenCalendar, onPickFile)
                ImportUiState.BackupReady -> BackupReadyContent(onChooseBackupTarget, onCancel)
                is ImportUiState.BackingUp -> BackingUpContent(state.progress, state.cancelling, onCancel, onLeave)
                is ImportUiState.CheckingBackup -> CheckingContent(state.progress, state.cancelling, onCancel, onLeave)
                is ImportUiState.Preview -> PreviewContent(state.preview, onRestore, onCancel)
                is ImportUiState.Restoring -> RestoringContent(state.progress, state.cancelling, onCancel)
            }
        }
    }
}

@Composable
private fun Opening(cancelling: Boolean, onCancel: () -> Unit, onLeave: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(if (cancelling) R.string.working_cancelling else R.string.import_opening), style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    // 파일을 주는 쪽이 응답하지 않으면 취소가 끝나지 않는다: 그때도 화면을 떠날 수 있다.
    if (cancelling) CancelOrLeave(cancelling = true, onCancel = onCancel, onLeave = onLeave) else CancelButton(onCancel)
}

@Composable
private fun Running(p: ImportProgress, onCancel: () -> Unit) {
    val fraction = p.fraction
    val label = when {
        p.phase == ImportProgress.Phase.STARTING -> stringResource(R.string.import_running)
        fraction != null -> stringResource(R.string.import_running_percent, (fraction * 100).toInt())
        else -> LocalContext.current.resources.plural(R.plurals.import_running_segments, p.segmentsRead, p.segmentsRead.toInt())
    }
    val progressDesc = stringResource(R.string.import_progress_desc)
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 문구가 퍼센트마다 바뀌어 TalkBack 이 계속 읽으면 시끄럽다: liveRegion 은 문구에 달지 않고, 막대의 접근성 상태로만 읽게 둔다.
        Text(label)
        val bar = Modifier.fillMaxWidth().semantics { contentDescription = progressDesc; stateDescription = label }
        if (p.phase == ImportProgress.Phase.READING && fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = bar)
        } else {
            LinearProgressIndicator(modifier = bar)
        }
    }
    CancelButton(onCancel)
}

@Composable
private fun CancelButton(onCancel: () -> Unit) {
    val desc = stringResource(R.string.import_cancel_desc)
    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().semantics { contentDescription = desc }) {
        Text(stringResource(R.string.import_cancel))
    }
}

/** 외부 앱이 보낸 파일: 이름·크기를 보이고 사용자가 「열기」를 눌러야 시작한다(T7 검증 nit 3). 크기가 상한을 넘으면 안내와 「닫기」뿐이다. */
@Composable
private fun ConfirmContent(state: ImportUiState.Confirm, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    Text(stringResource(if (state.savedInApp) R.string.confirm_from_saved else R.string.confirm_from_other_app), style = MaterialTheme.typography.bodyMedium)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(state.name?.let { stringResource(R.string.confirm_name, it) } ?: stringResource(R.string.confirm_name_unknown))
            Text(state.sizeBytes?.let { stringResource(R.string.confirm_size, Formatter.formatShortFileSize(context, it)) } ?: stringResource(R.string.confirm_size_unknown))
        }
    }
    if (state.overLimit) {
        Text(stringResource(R.string.import_too_large), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_close)) }
        return
    }
    val goDesc = stringResource(R.string.confirm_go_desc)
    Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth().semantics { contentDescription = goDesc }) { Text(stringResource(R.string.confirm_go)) }
    val cancelDesc = stringResource(R.string.confirm_cancel_desc)
    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().semantics { contentDescription = cancelDesc }) { Text(stringResource(R.string.confirm_cancel)) }
}

@Composable
private fun EndedContent(end: ImportEnd, onDismiss: () -> Unit, onOpenCalendar: () -> Unit, onPickFile: () -> Unit) {
    when (end) {
        is ImportEnd.Done -> {
            DoneContent(end.summary)
            if (end.added + end.updated > 0) {
                Button(onClick = onOpenCalendar, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.result_open_calendar)) }
            }
        }
        is ImportEnd.Wiped -> {
            val r = end.report
            Text(
                if (r.clean) stringResource(R.string.wipe_done_clean)
                else stringResource(R.string.wipe_left_body, count(r.rowsLeft), count(r.copiesLeft.toLong()), count(r.otherFilesLeft.toLong())),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        is ImportEnd.BackupEnded -> BackupEndContent(end.result, onPickFile)
        is ImportEnd.CheckFailed -> RestoreErrorContent(end.error)
        is ImportEnd.Restored -> RestoredContent(end.result, onOpenCalendar)
        is ImportEnd.RestoreFailed -> RestoreErrorContent(end.error)
        ImportEnd.RestoreCancelled -> {
            StatusMark(Mark.STOPPED)
            Text(stringResource(R.string.restore_cancelled_body), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        else -> Text(problemText(end), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_ok)) }
}

/** 잘 끝나지 않은 가져오기의 안내 문구. 어느 쪽이든 「아무것도 바뀌지 않았다」를 함께 말한다. */
@Composable
private fun problemText(end: ImportEnd): String = when (end) {
    ImportEnd.UnsupportedFormat -> stringResource(R.string.import_unsupported)
    is ImportEnd.Failed -> stringResource(
        when (end.kind) {
            FailureKind.TRUNCATED, FailureKind.SYNTAX, FailureKind.STRUCTURE, FailureKind.EMPTY -> R.string.import_failed_broken
            FailureKind.TOO_LARGE -> R.string.import_too_large
            FailureKind.NO_SPACE -> R.string.import_no_space
            FailureKind.IO, FailureKind.OTHER -> R.string.import_failed_other
        },
    )
    ImportEnd.Cancelled -> stringResource(R.string.import_cancelled)
    ImportEnd.NotJson -> stringResource(R.string.import_not_json)
    ImportEnd.EmptyFile -> stringResource(R.string.import_empty_file)
    ImportEnd.CannotOpen -> stringResource(R.string.import_cannot_open)
    ImportEnd.TooLarge -> stringResource(R.string.import_too_large)
    is ImportEnd.Done, is ImportEnd.Wiped, is ImportEnd.BackupEnded, is ImportEnd.CheckFailed,
    is ImportEnd.Restored, is ImportEnd.RestoreFailed, ImportEnd.RestoreCancelled,
    -> ""
}

/**
 * 잘 끝난 결과: 기간, 새로/갱신/변화 없음, 파일 내 중복·키 충돌·건너뜀(0 이 아닐 때만), 「이미 가져온 파일」, 기간이 지난번과 하루 넘게 다를 때의 알림.
 * 값(좌표·장소 ID)은 없다 — 건수와 기간뿐이다.
 */
@Composable
fun DoneContent(summary: ImportDoneSummary) {
    val context = LocalContext.current
    val c = summary.counts
    Column(modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val range = summary.range
        if (range != null) Text(periodLabel(context, range, R.string.result_period)) else Text(stringResource(R.string.result_no_period))
        CountsLines(c)
    }
    if (summary.alreadyImported) {
        Text(stringResource(R.string.import_already), style = MaterialTheme.typography.bodyMedium)
    }
    // 사실만 알린다. 잘못된 일이 아니라서 오류 색을 쓰지 않는다.
    if (summary.startsLater || summary.endsEarlier) {
        Card(modifier = Modifier.fillMaxWidth().testTag("result-period-note")) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (summary.startsLater) Text(stringResource(R.string.result_starts_later))
                if (summary.endsEarlier) Text(stringResource(R.string.result_ends_earlier))
                summary.previousRange?.let { Text(periodLabel(context, it, R.string.result_shrunk_previous)) }
            }
        }
    }
}

/** 건수 줄들. 파일 내 중복·키 충돌·건너뜀은 0 이 아닐 때만 보인다. */
@Composable
fun CountsLines(c: ImportCounts) {
    Text(stringResource(R.string.result_row_new, count(c.visits.new), count(c.activities.new), count(c.pathPoints.new)))
    Text(stringResource(R.string.result_row_updated, count(c.visits.updated), count(c.activities.updated), count(c.pathPoints.updated)))
    Text(stringResource(R.string.result_row_unchanged, count(c.visits.unchanged), count(c.activities.unchanged), count(c.pathPoints.unchanged)))
    val res = LocalContext.current.resources
    if (c.inFileDup > 0) Text(res.plural(R.plurals.result_in_file_dup, c.inFileDup, count(c.inFileDup)))
    if (c.keyConflict > 0) Text(res.plural(R.plurals.result_key_conflict, c.keyConflict, count(c.keyConflict)))
    if (c.skippedSegments > 0) Text(res.plural(R.plurals.result_skipped, c.skippedSegments, count(c.skippedSegments)))
    if (c.unknownKinds > 0) Text(res.plural(R.plurals.result_unknown_kinds, c.unknownKinds, count(c.unknownKinds)))
}
