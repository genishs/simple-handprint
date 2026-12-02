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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.importer.FailureKind
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportProgress
import com.sgshs.simple.handprint.importer.ImportUiState

/**
 * 홈 화면. 0.1 의 T8 에서 기간·건수·최근 가져오기를 채운다. T7 은 「파일 고르기」와 가져오기의 「가져오는 중 / 끝남 / 실패」 한 줄만 둔다.
 * 글꼴이 커져도 잘리지 않게 세로 스크롤이다. 진행 상태와 결과 문구는 TalkBack 이 바뀔 때 읽는다(liveRegion).
 */
@Composable
fun HomeScreen(
    state: ImportUiState,
    onPickFile: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = stringResource(R.string.home_title), style = MaterialTheme.typography.headlineMedium)
            Text(text = stringResource(R.string.home_empty), style = MaterialTheme.typography.bodyLarge)
            Text(text = stringResource(R.string.import_intro), style = MaterialTheme.typography.bodyMedium)

            val busy = state is ImportUiState.Opening || state is ImportUiState.Running
            val pickDesc = stringResource(R.string.import_pick_file_desc)
            Button(
                onClick = onPickFile,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = pickDesc },
            ) {
                Text(stringResource(R.string.import_pick_file))
            }

            ImportStatus(state, onCancel, onDismiss)
        }
    }
}

@Composable
private fun ImportStatus(state: ImportUiState, onCancel: () -> Unit, onDismiss: () -> Unit) {
    when (state) {
        ImportUiState.Idle -> {}

        ImportUiState.Opening -> {
            Column(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.import_opening))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            CancelButton(onCancel)
        }

        is ImportUiState.Running -> {
            val p = state.progress
            val fraction = p.fraction
            val label = when {
                p.phase == ImportProgress.Phase.STARTING -> stringResource(R.string.import_running)
                fraction != null -> stringResource(R.string.import_running_percent, (fraction * 100).toInt())
                else -> stringResource(R.string.import_running_segments, p.segmentsRead.toInt())
            }
            val progressDesc = stringResource(R.string.import_progress_desc)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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

        is ImportUiState.Ended -> {
            Column(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (line in endLines(state.end)) Text(line)
            }
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_ok)) }
        }
    }
}

@Composable
private fun CancelButton(onCancel: () -> Unit) {
    val desc = stringResource(R.string.import_cancel_desc)
    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().semantics { contentDescription = desc }) {
        Text(stringResource(R.string.import_cancel))
    }
}

@Composable
private fun endLines(end: ImportEnd): List<String> = when (end) {
    is ImportEnd.Done -> buildList {
        add(stringResource(R.string.import_done, end.added.toInt(), end.updated.toInt(), end.unchanged.toInt()))
        if (end.alreadyImported) add(stringResource(R.string.import_already))
    }
    ImportEnd.UnsupportedFormat -> listOf(stringResource(R.string.import_unsupported))
    is ImportEnd.Failed -> listOf(
        stringResource(
            when (end.kind) {
                FailureKind.TRUNCATED, FailureKind.SYNTAX, FailureKind.STRUCTURE, FailureKind.EMPTY -> R.string.import_failed_broken
                FailureKind.IO, FailureKind.OTHER -> R.string.import_failed_other
            },
        ),
    )
    ImportEnd.Cancelled -> listOf(stringResource(R.string.import_cancelled))
    ImportEnd.NotJson -> listOf(stringResource(R.string.import_not_json))
    ImportEnd.EmptyFile -> listOf(stringResource(R.string.import_empty_file))
    ImportEnd.CannotOpen -> listOf(stringResource(R.string.import_cannot_open))
}
