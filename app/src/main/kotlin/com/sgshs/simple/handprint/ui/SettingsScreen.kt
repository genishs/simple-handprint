package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.map.MapSettings

/**
 * 설정 화면(0.1-plan.md T9, 0.2-plan.md T6): 「지도」·「백업」·「가져오기 기록」.
 * 지도는 기본 켬이지만, 첫 안내를 확인하기 전에는 띄우지 않으므로 요청도 없다.
 * 끄면 지도 영역(WebView) 자체를 만들지 않아 지도 관련 통신이 0 이 된다. 다시 켜면 하루 화면에서 안내를 한 번 더 보인다.
 * [hasRecords] 가 `null`(아직 읽는 중)이면 백업 상태와 「백업 파일 만들기」를 띄우지 않는다.
 */
@Composable
fun SettingsScreen(
    settings: MapSettings,
    onBack: () -> Unit,
    lastBackup: LastBackup? = null,
    hasRecords: Boolean? = null,
    onMakeBackup: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
) {
    val state by settings.state.collectAsStateWithLifecycle()
    SettingsContent(
        mapEnabled = state.enabled,
        onMapEnabledChange = settings::setEnabled,
        onBack = onBack,
        lastBackup = lastBackup,
        hasRecords = hasRecords,
        onMakeBackup = onMakeBackup,
        onOpenBackup = onOpenBackup,
        onOpenHistory = onOpenHistory,
    )
}

@Composable
fun SettingsContent(
    mapEnabled: Boolean,
    onMapEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    lastBackup: LastBackup? = null,
    hasRecords: Boolean? = null,
    onMakeBackup: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
) {
    ScreenScaffold(title = stringResource(R.string.settings_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeading(R.string.settings_map_section)
            val on = stringResource(R.string.settings_on)
            val off = stringResource(R.string.settings_off)
            Row(
                modifier = Modifier.fillMaxWidth()
                    .toggleable(value = mapEnabled, role = Role.Switch, onValueChange = onMapEnabledChange)
                    .semantics { stateDescription = if (mapEnabled) on else off }
                    .testTag("settings-map-row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_map_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.settings_map_desc), style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = mapEnabled, onCheckedChange = null, modifier = Modifier.testTag("settings-map-switch"))
            }

            HorizontalDivider()
            SectionHeading(R.string.settings_backup_section)
            if (hasRecords == true && lastBackup != null) Text(lastBackupText(lastBackup), modifier = Modifier.testTag("settings-backup-status"))
            if (hasRecords == false) Text(stringResource(R.string.home_empty))
            if (hasRecords == true) {
                OutlinedButton(onClick = onMakeBackup, modifier = Modifier.fillMaxWidth().testTag("settings-backup")) { Text(stringResource(R.string.backup_make)) }
            }
            OutlinedButton(onClick = onOpenBackup, modifier = Modifier.fillMaxWidth().testTag("settings-restore")) { Text(stringResource(R.string.backup_open)) }

            HorizontalDivider()
            OutlinedButton(onClick = onOpenHistory, modifier = Modifier.fillMaxWidth().testTag("settings-history")) { Text(stringResource(R.string.home_open_history)) }
        }
    }
}

@Composable
private fun SectionHeading(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
}
