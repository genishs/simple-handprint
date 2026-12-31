package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.importer.ImportUiState

/**
 * 홈 화면(0.1-plan.md T8, 0.2-plan.md T6). 한 화면에서 무엇이 중요한지 보이게 덜어 냈다.
 * - 기록이 있으면: 「가진 기록」 카드의 「날짜별로 보기」(가장 큰 단추)와 그 아래 「요약 보기」 → 백업 카드 → 「파일 고르기」와 내보내는 법 → 작은 글 단추.
 * - 비었으면: 안내 카드(첫 단계) → 「파일 고르기」 → 「백업 파일에서 되살리기」 → 작은 글 단추.
 * 가져오기 진행·결과는 이 화면이 아니라 가져오기 화면([ImportFlowScreen])이 보인다. 「가져오기 기록」은 설정에 있다.
 * [lastBackup] 이 `null`(아직 읽는 중)이면 백업 카드를 띄우지 않는다.
 * [leftBehind] 는 「취소하는 중」에 떠나온 열기·백업·확인이다: 끝날 때까지 다른 일을 시작할 수 없다고 알리고 돌아가는 길을 둔다.
 * 글꼴이 커져도 잘리지 않게 세로 스크롤이다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    overview: Load<Overview>,
    onPickFile: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenExportGuide: () -> Unit,
    onOpenWhatItDoes: () -> Unit,
    lastBackup: LastBackup? = null,
    onMakeBackup: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    leftBehind: ImportUiState.Leavable? = null,
    onReturnToWork: () -> Unit = {},
    onOpenSummary: () -> Unit = {},
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.home_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() },
            )

            if (leftBehind != null) LeftBehindCard(leftBehind, onReturnToWork)

            val loaded = (overview as? Load.Ready)?.value
            val records = loaded?.takeIf { !it.isEmpty }
            val empty = loaded?.isEmpty == true
            when {
                overview == Load.Loading -> Text(stringResource(R.string.loading))
                overview == Load.Failed -> Text(stringResource(R.string.load_failed))
                records != null -> RecordsCard(records, onOpenCalendar, onOpenSummary)
                else -> EmptyCard(onOpenExportGuide, onOpenWhatItDoes)
            }
            if (records != null && lastBackup != null) BackupCard(lastBackup, onMakeBackup)

            Column(modifier = Modifier.fillMaxWidth()) {
                val pickDesc = stringResource(R.string.import_pick_file_desc)
                OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth().semantics { contentDescription = pickDesc }) {
                    Text(stringResource(R.string.import_pick_file))
                }
                // 파일이 없는 사람이 막히지 않게: 내보내는 법으로 가는 길. 기록이 비었으면 위 카드에 같은 길이 있어 여기서는 숨긴다.
                if (!empty) {
                    TextButton(onClick = onOpenExportGuide, modifier = Modifier.fillMaxWidth().testTag("home-export-guide")) {
                        Text(stringResource(R.string.home_export_guide_link), textAlign = TextAlign.Center)
                    }
                }
            }
            // 「백업 파일에서 되살리기」는 같은 파일 고르기를 연다(어느 파일인지는 내용으로 가른다). 기록이 있으면 설정의 「백업」에 있다.
            if (records == null) {
                OutlinedButton(onClick = onRestoreBackup, modifier = Modifier.fillMaxWidth().testTag("home-restore")) {
                    Text(stringResource(R.string.restore_title), textAlign = TextAlign.Center)
                }
            }

            FlowRow(modifier = Modifier.fillMaxWidth().testTag("home-links"), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onOpenSettings, modifier = Modifier.testTag("home-settings")) { Text(stringResource(R.string.home_open_settings)) }
                TextButton(onClick = onOpenAbout, modifier = Modifier.testTag("home-about")) { Text(stringResource(R.string.home_open_about)) }
                // 빈 홈은 위 카드에 같은 길이 있다.
                if (records != null) {
                    TextButton(onClick = onOpenWhatItDoes, modifier = Modifier.testTag("home-what")) { Text(stringResource(R.string.what_title)) }
                }
            }
        }
    }
}

@Composable
private fun LeftBehindCard(leftBehind: ImportUiState.Leavable, onReturnToWork: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag("home-left-behind")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val what = when (leftBehind) {
                is ImportUiState.BackingUp -> R.string.home_backup_cancelling
                is ImportUiState.CheckingBackup -> R.string.home_check_cancelling
                is ImportUiState.Opening -> R.string.home_open_cancelling
            }
            Text(stringResource(what), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.working_blocks_others), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onReturnToWork) { Text(stringResource(R.string.home_return_to_work)) }
        }
    }
}

@Composable
private fun EmptyCard(onOpenExportGuide: () -> Unit, onOpenWhatItDoes: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.what_headline), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("home-headline"))
            Text(stringResource(R.string.home_empty), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.home_empty_guide_hint), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpenExportGuide, modifier = Modifier.fillMaxWidth().testTag("home-empty-guide")) { Text(stringResource(R.string.home_empty_guide_button)) }
            // 내보내는 법(채운 단추)보다 덜 눈에 띄는 글 단추다. 파일을 내보내는 것이 먼저 할 일이다.
            TextButton(onClick = onOpenWhatItDoes, modifier = Modifier.fillMaxWidth().testTag("home-empty-what")) { Text(stringResource(R.string.home_what_button)) }
        }
    }
}

@Composable
private fun RecordsCard(o: Overview, onOpenCalendar: () -> Unit, onOpenSummary: () -> Unit) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_summary_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            val first = o.firstDate
            val last = o.lastDate
            if (first != null && last != null) {
                Text(stringResource(R.string.home_period, dateLabel(context, first), dateLabel(context, last)))
            }
            Text(Labels.counts(context.resources, o.visits, o.activities, o.pathPoints))
            Button(onClick = onOpenCalendar, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("home-calendar")) {
                Text(stringResource(R.string.home_open_calendar), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            }
            OutlinedButton(onClick = onOpenSummary, modifier = Modifier.fillMaxWidth().testTag("home-summary")) {
                Text(stringResource(R.string.home_open_summary), textAlign = TextAlign.Center)
            }
            val li = o.lastImport
            if (li != null) {
                val newCount = li.visitsNew + li.activitiesNew + li.pathPointsNew
                val updatedCount = li.visitsUpdated + li.activitiesUpdated + li.pathPointsUpdated
                Text(
                    stringResource(R.string.home_last_import, deviceDateTimeLabel(context, li.finishedAt ?: li.startedAt), count(newCount), count(updatedCount)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** 상태 한 줄과 「백업 파일 만들기」. 닫기·미루기는 없다. 백업이 최신이면 단추는 눈에 덜 띄는 글 단추다. */
@Composable
private fun BackupCard(lastBackup: LastBackup, onMakeBackup: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag("home-backup-card")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lastBackupText(lastBackup), modifier = Modifier.testTag("home-backup-status"))
            val modifier = Modifier.fillMaxWidth().testTag("home-backup")
            if (lastBackup is LastBackup.UpToDate) {
                TextButton(onClick = onMakeBackup, modifier = modifier) { Text(stringResource(R.string.backup_make)) }
            } else {
                FilledTonalButton(onClick = onMakeBackup, modifier = modifier) { Text(stringResource(R.string.backup_make)) }
            }
        }
    }
}
