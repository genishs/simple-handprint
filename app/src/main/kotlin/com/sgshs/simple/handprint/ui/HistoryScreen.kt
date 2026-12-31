package com.sgshs.simple.handprint.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.importer.BACKUP_FORMAT_KIND
import com.sgshs.simple.handprint.importer.ImportCounts
import com.sgshs.simple.handprint.importer.UtcRange

/**
 * 가져오기 이력(0.1-plan.md T8): 가져오기 하나가 한 줄 — 언제·파일 이름·크기·결과. 잘 끝난 것은 건수와 기간을 함께 보인다.
 * 실패·취소·지원하지 않는 형식도 남는다(「기록은 바뀌지 않았습니다」). 지원하지 않는 형식은 `formatKind` 로 가른다([historyKindOf]).
 */
@Composable
fun HistoryScreen(repo: TimelineRepository, dataVersion: Int, onBack: () -> Unit) {
    val records = rememberLoad(dataVersion) { repo.history() }.value
    HistoryContent(records, onBack)
}

@Composable
fun HistoryContent(records: Load<List<ImportRecordEntity>>, onBack: () -> Unit) {
    ScreenScaffold(title = stringResource(R.string.history_title), onBack = onBack) {
        when (records) {
            Load.Loading -> Text(stringResource(R.string.loading), modifier = Modifier.padding(24.dp))
            Load.Failed -> Text(stringResource(R.string.load_failed), modifier = Modifier.padding(24.dp))
            is Load.Ready ->
                if (records.value.isEmpty()) {
                    Text(stringResource(R.string.history_empty), modifier = Modifier.padding(24.dp))
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().testTag("history-list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        items(records.value, key = { it.id }) { HistoryItem(it) }
                    }
                }
        }
    }
}

@Composable
private fun HistoryItem(r: ImportRecordEntity) {
    val context = LocalContext.current
    val kind = historyKindOf(r)
    val status = stringResource(
        when (kind) {
            // 백업 파일 되살리기도 같은 표에 남는다. 저장된 값은 그대로 두고 화면의 말만 가른다.
            HistoryKind.DONE -> if (r.formatKind == BACKUP_FORMAT_KIND) R.string.history_status_restored else R.string.history_status_done
            HistoryKind.CANCELLED -> R.string.history_status_cancelled
            HistoryKind.UNSUPPORTED -> R.string.history_status_unsupported
            HistoryKind.FAILED -> R.string.history_status_failed
        },
    )
    val colors = when (kind) {
        HistoryKind.DONE -> CardDefaults.cardColors()
        else -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    }
    val whenText = deviceDateTimeLabel(context, r.finishedAt ?: r.startedAt)
    val size = r.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
    Card(colors = colors, modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(status, style = MaterialTheme.typography.titleMedium)
            // 파일 이름은 제공자가 준 값이다(정리해 저장했다). 화면에만 보이고 로그에는 가지 않는다.
            Text(r.sourceName ?: stringResource(R.string.history_no_name))
            // 끝내지 못한 가져오기의 크기는 파일의 크기가 아니라 거기까지 읽은 양일 수 있다(T8 검증 nit #13-8) — 「읽음」을 붙여 구분한다.
            val sizeRes = if (kind == HistoryKind.FAILED || kind == HistoryKind.CANCELLED) R.string.history_when_read else R.string.history_when_size
            Text(if (size != null) stringResource(sizeRes, whenText, size) else whenText, style = MaterialTheme.typography.bodySmall)
            if (kind == HistoryKind.DONE) {
                val c = ImportCounts.of(r)
                Text(stringResource(R.string.history_counts, count(c.added), count(c.updated), count(c.unchanged)))
                val start = r.rangeStartUtcMs
                val end = r.rangeEndUtcMs
                if (start != null && end != null) Text(periodLabel(context, UtcRange(start, end), R.string.history_period), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(stringResource(R.string.history_nothing_changed), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
