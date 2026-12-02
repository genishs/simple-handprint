package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.sgshs.simple.handprint.R

/** 이 앱이 쓰는 오픈소스(0.1 에 실제로 들어 있는 것만, decisions.md 10절 표). 지도가 들어오는 T9 에서 지도 관련 항목을 더한다. */
internal val OPEN_SOURCE_LIST: List<Pair<String, String>> = listOf(
    "Kotlin 표준 라이브러리 · kotlinx-coroutines" to "Apache-2.0",
    "AndroidX (core, activity, lifecycle, navigation)" to "Apache-2.0",
    "Jetpack Compose · Material 3" to "Apache-2.0",
    "Room" to "Apache-2.0",
    "Moshi · okio" to "Apache-2.0",
)

/**
 * 정보 화면(0.1-plan.md T8): 버전, 데이터 처리 방식, 오픈소스 라이선스 목록, 「기기 안 데이터 전부 지우기」(확인 2단계).
 * 지도 제공자 고지·지도 자료 출처·타일 캐시 지우기는 지도가 들어오는 T9 에서 더한다 — 이 버전은 통신을 하지 않으므로 지금 그것을 적으면 사실과 다르다.
 */
@Composable
fun AboutScreen(wipeAllowed: Boolean, onWipe: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val info = remember(context) {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Exception) {
            null
        }
    }
    AboutContent(
        versionName = info?.versionName ?: "?",
        versionCode = info?.let { PackageInfoCompat.getLongVersionCode(it) },
        wipeAllowed = wipeAllowed,
        onWipe = onWipe,
        onBack = onBack,
    )
}

@Composable
fun AboutContent(versionName: String, versionCode: Long?, wipeAllowed: Boolean, onWipe: () -> Unit, onBack: () -> Unit) {
    // 지우기 확인 단계: 0 = 닫힘, 1 = 첫 확인, 2 = 마지막 확인. 회전해도 남는다.
    var step by rememberSaveable { mutableIntStateOf(0) }
    ScreenScaffold(title = stringResource(R.string.about_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.about_version, versionName, versionCode?.toString() ?: "?"), modifier = Modifier.testTag("about-version"))
            HorizontalDivider()
            Text(stringResource(R.string.about_data_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.about_data_body))
            HorizontalDivider()
            Text(stringResource(R.string.about_licenses_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            for ((name, license) in OPEN_SOURCE_LIST) Text(stringResource(R.string.about_license_item, name, license))
            HorizontalDivider()
            Text(stringResource(R.string.about_wipe_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.about_wipe_desc))
            Button(
                onClick = { step = 1 },
                enabled = wipeAllowed,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                modifier = Modifier.fillMaxWidth().testTag("about-wipe"),
            ) { Text(stringResource(R.string.about_wipe_button)) }
            if (!wipeAllowed) Text(stringResource(R.string.about_wipe_busy), style = MaterialTheme.typography.bodySmall)
        }
    }

    if (step == 1) {
        AlertDialog(
            onDismissRequest = { step = 0 },
            title = { Text(stringResource(R.string.wipe_confirm1_title)) },
            text = { Text(stringResource(R.string.wipe_confirm1_body)) },
            confirmButton = { TextButton(onClick = { step = 2 }, modifier = Modifier.testTag("wipe-step1-next")) { Text(stringResource(R.string.wipe_confirm1_next)) } },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.wipe_cancel)) } },
        )
    }
    if (step == 2) {
        AlertDialog(
            onDismissRequest = { step = 0 },
            title = { Text(stringResource(R.string.wipe_confirm2_title)) },
            text = { Text(stringResource(R.string.wipe_confirm2_body)) },
            confirmButton = {
                TextButton(onClick = { step = 0; onWipe() }, modifier = Modifier.testTag("wipe-step2-go")) {
                    Text(stringResource(R.string.wipe_confirm2_go), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.wipe_cancel)) } },
        )
    }
}
