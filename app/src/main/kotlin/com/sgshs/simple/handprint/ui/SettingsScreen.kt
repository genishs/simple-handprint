package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.map.MapSettings

/**
 * 설정 화면(0.1-plan.md T9): 「지도 표시」 스위치 하나. 기본 켬이지만, 첫 안내를 확인하기 전에는 지도를 띄우지 않으므로 요청도 없다.
 * 끄면 지도 영역(WebView) 자체를 만들지 않아 지도 관련 통신이 0 이 된다. 다시 켜면 하루 화면에서 안내를 한 번 더 보인다.
 */
@Composable
fun SettingsScreen(settings: MapSettings, onBack: () -> Unit) {
    val state by settings.state.collectAsStateWithLifecycle()
    SettingsContent(mapEnabled = state.enabled, onMapEnabledChange = settings::setEnabled, onBack = onBack)
}

@Composable
fun SettingsContent(mapEnabled: Boolean, onMapEnabledChange: (Boolean) -> Unit, onBack: () -> Unit) {
    ScreenScaffold(title = stringResource(R.string.settings_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
        }
    }
}
