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
import com.sgshs.simple.handprint.importer.FailureKind
import com.sgshs.simple.handprint.importer.ImportCounts
import com.sgshs.simple.handprint.importer.ImportDoneSummary
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportProgress
import com.sgshs.simple.handprint.importer.ImportUiState

/**
 * 가져오기 화면(0.1-plan.md T8): 확인(외부 앱이 보낸 파일)·진행률과 취소·결과를 한 화면에서 상태에 따라 보인다.
 * 홈 위에 겹쳐 열리고, 끝 안내를 닫으면 [ImportUiState.Idle] 이 되어 닫힌다.
 *
 * 뒤로 가기: 확인 화면에서는 취소, 끝 안내에서는 닫기다. **열기·가져오기·지우기 중에는 막는다** — 가져오기는 앱 범위에서 계속 도는데
 * 화면만 닫히면 사용자가 진행을 볼 수도 멈출 수도 없게 되기 때문이다(멈추려면 「취소」 버튼).
 */
@Composable
fun ImportFlowScreen(
    state: ImportUiState,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenCalendar: () -> Unit,
) {
    BackHandler(enabled = true) {
        when (state) {
            is ImportUiState.Confirm -> onCancel()
            is ImportUiState.Ended -> onDismiss()
            else -> {} // 진행 중에는 화면을 닫지 않는다.
        }
    }
    val title = when (state) {
        is ImportUiState.Confirm -> stringResource(R.string.confirm_title)
        is ImportUiState.Ended -> when (val end = state.end) {
            is ImportEnd.Done -> stringResource(R.string.result_title_done)
            is ImportEnd.Wiped -> stringResource(if (end.report.clean) R.string.wipe_done_title else R.string.wipe_left_title)
            ImportEnd.Cancelled -> stringResource(R.string.result_title_cancelled)
            else -> stringResource(R.string.result_title_problem)
        }
        else -> stringResource(R.string.home_title)
    }
    ScreenScaffold(title = title, onBack = null) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (state) {
                ImportUiState.Idle -> {}
                ImportUiState.Opening -> Opening(onCancel)
                is ImportUiState.Confirm -> ConfirmContent(state, onConfirm, onCancel)
                is ImportUiState.Running -> Running(state.progress, onCancel)
                ImportUiState.Wiping -> Text(stringResource(R.string.wipe_running), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                is ImportUiState.Ended -> EndedContent(state.end, onDismiss, onOpenCalendar)
            }
        }
    }
}

@Composable
private fun Opening(onCancel: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.import_opening))
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    CancelButton(onCancel)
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

/** 외부 앱이 보낸 파일: 이름·크기를 보이고 사용자가 「가져오기」를 눌러야 시작한다(T7 검증 nit 3). 크기가 상한을 넘으면 안내와 「닫기」뿐이다. */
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
private fun EndedContent(end: ImportEnd, onDismiss: () -> Unit, onOpenCalendar: () -> Unit) {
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
            FailureKind.IO, FailureKind.OTHER -> R.string.import_failed_other
        },
    )
    ImportEnd.Cancelled -> stringResource(R.string.import_cancelled)
    ImportEnd.NotJson -> stringResource(R.string.import_not_json)
    ImportEnd.EmptyFile -> stringResource(R.string.import_empty_file)
    ImportEnd.CannotOpen -> stringResource(R.string.import_cannot_open)
    ImportEnd.TooLarge -> stringResource(R.string.import_too_large)
    is ImportEnd.Done, is ImportEnd.Wiped -> ""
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

/** 건수 줄들. 파일 내 중복·키 충돌·계층 없음·건너뜀은 0 이 아닐 때만 보인다. 가져오기 이력의 펼침도 같은 줄을 쓴다. */
@Composable
fun CountsLines(c: ImportCounts) {
    Text(stringResource(R.string.result_row_new, count(c.visits.new), count(c.activities.new), count(c.pathPoints.new)))
    Text(stringResource(R.string.result_row_updated, count(c.visits.updated), count(c.activities.updated), count(c.pathPoints.updated)))
    Text(stringResource(R.string.result_row_unchanged, count(c.visits.unchanged), count(c.activities.unchanged), count(c.pathPoints.unchanged)))
    val res = LocalContext.current.resources
    if (c.inFileDup > 0) Text(res.plural(R.plurals.result_in_file_dup, c.inFileDup, count(c.inFileDup)))
    if (c.keyConflict > 0) Text(res.plural(R.plurals.result_key_conflict, c.keyConflict, count(c.keyConflict)))
    if (c.visitsNoLevel > 0) Text(res.plural(R.plurals.result_no_level, c.visitsNoLevel, count(c.visitsNoLevel)))
    if (c.skippedSegments > 0) Text(res.plural(R.plurals.result_skipped, c.skippedSegments, count(c.skippedSegments)))
    if (c.unknownKinds > 0) Text(res.plural(R.plurals.result_unknown_kinds, c.unknownKinds, count(c.unknownKinds)))
}
