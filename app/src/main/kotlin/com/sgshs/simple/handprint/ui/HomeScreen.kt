package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.importer.ImportUiState

/**
 * 홈 화면(0.1-plan.md T8): 가진 기록의 기간·건수, 마지막 가져오기 요약, 「파일 고르기」와 다른 화면으로 가는 길.
 * 가져오기 진행·결과는 이 화면이 아니라 가져오기 화면([ImportFlowScreen])이 보인다.
 * [leftBehind] 는 「취소하는 중」에 떠나온 백업·확인이다: 끝날 때까지 다른 일을 시작할 수 없다고 알리고 돌아가는 길을 둔다.
 * 글꼴이 커져도 잘리지 않게 세로 스크롤이다.
 */
@Composable
fun HomeScreen(
    overview: Load<Overview>,
    onPickFile: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenExportGuide: () -> Unit,
    onOpenWhatItDoes: () -> Unit,
    onMakeBackup: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    leftBehind: ImportUiState.Leavable? = null,
    onReturnToWork: () -> Unit = {},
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

            if (leftBehind != null) {
                Card(modifier = Modifier.fillMaxWidth().testTag("home-left-behind")) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(if (leftBehind is ImportUiState.BackingUp) R.string.home_backup_cancelling else R.string.home_check_cancelling))
                        Text(stringResource(R.string.working_blocks_others), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onReturnToWork) { Text(stringResource(R.string.home_return_to_work)) }
                    }
                }
            }

            when (overview) {
                Load.Loading -> Text(stringResource(R.string.loading))
                Load.Failed -> Text(stringResource(R.string.load_failed))
                is Load.Ready -> OverviewCard(overview.value, onOpenExportGuide, onOpenWhatItDoes)
            }

            Text(text = stringResource(R.string.import_intro), style = MaterialTheme.typography.bodyMedium)
            val pickDesc = stringResource(R.string.import_pick_file_desc)
            Button(onClick = onPickFile, modifier = Modifier.fillMaxWidth().semantics { contentDescription = pickDesc }) {
                Text(stringResource(R.string.import_pick_file))
            }
            if (overview is Load.Ready && !overview.value.isEmpty) {
                OutlinedButton(onClick = onMakeBackup, modifier = Modifier.fillMaxWidth().testTag("home-backup")) { Text(stringResource(R.string.backup_make)) }
            }
            // 「백업 파일에서 되살리기」는 같은 파일 고르기를 연다(어느 파일인지는 내용으로 가른다).
            OutlinedButton(onClick = onRestoreBackup, modifier = Modifier.fillMaxWidth().testTag("home-restore")) { Text(stringResource(R.string.restore_title)) }
            // 파일이 없는 사람이 막히지 않게: 내보내는 법으로 가는 길. 기록이 비었으면 위 카드에 같은 길이 있어 여기서는 숨긴다.
            if (!(overview is Load.Ready && overview.value.isEmpty)) {
                TextButton(onClick = onOpenExportGuide, modifier = Modifier.fillMaxWidth().testTag("home-export-guide")) {
                    Text(stringResource(R.string.home_export_guide_link))
                }
            }
            OutlinedButton(onClick = onOpenCalendar, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_open_calendar)) }
            OutlinedButton(onClick = onOpenHistory, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_open_history)) }
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().testTag("home-settings")) { Text(stringResource(R.string.home_open_settings)) }
            OutlinedButton(onClick = onOpenAbout, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_open_about)) }
            // 빈 홈은 위 카드에 같은 길이 있다. 기록이 있으면 맨 아래의 글 링크 하나만 둔다(홈이 복잡해지지 않게).
            if (overview is Load.Ready && !overview.value.isEmpty) {
                TextButton(onClick = onOpenWhatItDoes, modifier = Modifier.fillMaxWidth().testTag("home-what")) { Text(stringResource(R.string.what_title)) }
            }
        }
    }
}

@Composable
private fun OverviewCard(o: Overview, onOpenExportGuide: () -> Unit, onOpenWhatItDoes: () -> Unit) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (o.isEmpty) {
                Text(stringResource(R.string.what_headline), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("home-headline"))
                Text(stringResource(R.string.home_empty), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.home_empty_guide_hint), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = onOpenExportGuide, modifier = Modifier.fillMaxWidth().testTag("home-empty-guide")) { Text(stringResource(R.string.home_empty_guide_button)) }
                // 내보내는 법(채운 단추)보다 덜 눈에 띄는 글 단추다. 파일을 내보내는 것이 먼저 할 일이다.
                TextButton(onClick = onOpenWhatItDoes, modifier = Modifier.fillMaxWidth().testTag("home-empty-what")) { Text(stringResource(R.string.home_what_button)) }
                return@Column
            }
            Text(stringResource(R.string.home_summary_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            val first = o.firstDate
            val last = o.lastDate
            if (first != null && last != null) {
                Text(stringResource(R.string.home_period, dateLabel(context, first), dateLabel(context, last)))
            }
            Text(Labels.counts(context.resources, o.visits, o.activities, o.pathPoints))
            val li = o.lastImport
            if (li != null) {
                val newCount = li.visitsNew + li.activitiesNew + li.pathPointsNew
                val updatedCount = li.visitsUpdated + li.activitiesUpdated + li.pathPointsUpdated
                Text(
                    stringResource(R.string.home_last_import, deviceDateTimeLabel(context, li.finishedAt ?: li.startedAt), count(newCount), count(updatedCount)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
