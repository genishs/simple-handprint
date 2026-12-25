package com.sgshs.simple.handprint.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R

/** 구글이 연 공식 도움말(타임라인 데이터 내보내기). 좌표 없는 고정 주소이고, 사용자가 누를 때만 기기 브라우저로 연다. */
internal const val EXPORT_HELP_URL = "https://support.google.com/gmm/answer/6235133"

/**
 * 내보내기 안내(0.1-plan.md T9b): 구글 지도 타임라인에서 파일을 내보내 이 앱으로 가져오는 길을 **글로만** 안내한다(구글 화면 캡처·로고 없음).
 * 메뉴 이름은 폰·안드로이드 판마다 다를 수 있다는 말과 함께 두 길(A·B)을 적고, 가져오는 법은 두 방법(1: 저장 위치로 이 앱 고르기, 2: 다른 곳에 저장한 뒤 고르기·공유)으로 적고(T9c), 함께 해 두면 좋은 구글 쪽 설정과
 * 「이 앱에 가져온 기록은 구글 지도로 되돌려 넣을 수 없다」를 알린다. 자동 삭제·구글 백업 설정의 정확한 메뉴 경로는 확인하지 못해 적지 않았다.
 * 「위치 설정 열기」는 [SettingsLauncher] 가 공식 설정 화면만 연다.
 */
@Composable
fun ExportGuideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    ExportGuideContent(
        onBack = onBack,
        onOpenLocationSettings = { SettingsLauncher.open(context) },
        onOpenHelp = { openInBrowser(context, EXPORT_HELP_URL) },
    )
}

/** 상태 없이 그리는 안내 화면(시험이 직접 그린다). [onOpenLocationSettings] 가 [SettingsLauncher.Result.FAILED] 를 돌려주면 안내 문구를 보인다. */
@Composable
internal fun ExportGuideContent(
    onBack: () -> Unit,
    onOpenLocationSettings: () -> SettingsLauncher.Result,
    onOpenHelp: () -> Unit,
) {
    var settingsFailed by rememberSaveable { mutableStateOf(false) }
    ScreenScaffold(title = stringResource(R.string.guide_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.guide_intro))
            Text(stringResource(R.string.guide_menu_note), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()

            Heading(R.string.guide_step1_title)
            Text(stringResource(R.string.guide_open_settings_desc))
            OutlinedButton(
                onClick = { settingsFailed = onOpenLocationSettings() == SettingsLauncher.Result.FAILED },
                modifier = Modifier.fillMaxWidth().testTag("guide-open-settings"),
            ) { Text(stringResource(R.string.guide_open_settings_button)) }
            if (settingsFailed) {
                Text(
                    stringResource(R.string.guide_open_settings_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("guide-settings-failed"),
                )
            }
            PathCard(R.string.guide_path_a_title, R.string.guide_path_a_steps, extra = R.string.guide_path_a_english, tag = "guide-path-a")
            PathCard(R.string.guide_path_b_title, R.string.guide_path_b_steps, extra = null, tag = "guide-path-b")
            TextButton(onClick = onOpenHelp, modifier = Modifier.fillMaxWidth().testTag("guide-help")) { Text(stringResource(R.string.guide_help_button)) }
            HorizontalDivider()

            Heading(R.string.guide_step2_title)
            val appName = stringResource(R.string.app_name)
            // 방법 1: 이 앱을 저장 위치로 고른다(T9c). 방법 2: 다른 곳에 저장한 뒤 고르거나 공유.
            Card(modifier = Modifier.fillMaxWidth().testTag("guide-method-1")) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.guide_method1_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.guide_method1_steps, appName))
                    Text(stringResource(R.string.guide_method1_next_time))
                    Text(stringResource(R.string.guide_method1_note), style = MaterialTheme.typography.bodySmall)
                }
            }
            Card(modifier = Modifier.fillMaxWidth().testTag("guide-method-2")) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.guide_method2_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.guide_step2_save))
                    Text(stringResource(R.string.guide_step2_share, appName))
                }
            }
            HorizontalDivider()

            Heading(R.string.guide_step3_title)
            Tip(R.string.guide_tip_autodelete_title, R.string.guide_tip_autodelete_body)
            Tip(R.string.guide_tip_backup_title, R.string.guide_tip_backup_body)
            Text(stringResource(R.string.guide_tip_menu_note), style = MaterialTheme.typography.bodySmall)
            Card(modifier = Modifier.fillMaxWidth().testTag("guide-no-restore")) {
                Text(stringResource(R.string.guide_no_restore), modifier = Modifier.padding(16.dp))
            }
        }
    }
}

/** 화면 안 작은 제목(접근성 heading). [WhatItDoesScreen] 도 쓴다. */
@Composable
internal fun Heading(@StringRes titleRes: Int) {
    Text(stringResource(titleRes), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
private fun PathCard(@StringRes titleRes: Int, @StringRes stepsRes: Int, @StringRes extra: Int?, tag: String) {
    Card(modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(stepsRes))
            if (extra != null) Text(stringResource(extra), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Tip(@StringRes titleRes: Int, @StringRes bodyRes: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(bodyRes))
    }
}
