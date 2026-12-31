package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.sgshs.simple.handprint.map.MapConfig
import kotlinx.coroutines.launch

/** 이 앱이 쓰는 오픈소스(0.1 에 실제로 들어 있는 것만, decisions.md 10절 표). */
internal val OPEN_SOURCE_LIST: List<Pair<Int, String>> = listOf(
    R.string.about_oss_kotlin to "Apache-2.0",
    R.string.about_oss_androidx to "Apache-2.0",
    R.string.about_oss_compose to "Apache-2.0",
    R.string.about_oss_room to "Apache-2.0",
    R.string.about_oss_moshi to "Apache-2.0",
    R.string.about_oss_cesium to "Apache-2.0",
)

/** 지도 데이터의 라이선스(코드가 아니라 자료). */
internal val MAP_DATA_LICENSES: List<Pair<Int, Int>> = listOf(
    R.string.about_data_osm to R.string.about_data_license_osm,
    R.string.about_data_terrain to R.string.about_data_license_terrain,
)

/**
 * 정보 화면(0.1-plan.md T8·T9): 버전, 「이 앱이 하는 일」 링크(T9d), 데이터 처리 방식, **지도 고지(두 제공자와 그곳에 가는 것)**, 지도 자료 출처와 라이선스(지형 출처 전문·OSM 링크),
 * 타일 캐시 지우기, 오픈소스 라이선스 목록, 「기기 안 데이터 전부 지우기」(확인 2단계).
 * [unbackedRecords] 면(백업한 적이 없거나 마지막 백업 뒤에 새 기록이 있으면) 두 확인창의 맨 위에 그 사실을 먼저 말한다.
 * [scrollToTerrain] 이면 지도 위 「지형: Mapzen, USGS 외」를 눌러 온 것이라 지형 출처 목록으로 바로 스크롤한다.
 */
@Composable
fun AboutScreen(
    wipeAllowed: Boolean,
    onWipe: () -> Unit,
    onBack: () -> Unit,
    onClearTileCache: suspend () -> Unit = {},
    scrollToTerrain: Boolean = false,
    onOpenWhatItDoes: () -> Unit,
    unbackedRecords: Boolean = false,
) {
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
        onClearTileCache = onClearTileCache,
        scrollToTerrain = scrollToTerrain,
        onOpenWhatItDoes = onOpenWhatItDoes,
        unbackedRecords = unbackedRecords,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AboutContent(
    versionName: String,
    versionCode: Long?,
    wipeAllowed: Boolean,
    onWipe: () -> Unit,
    onBack: () -> Unit,
    onClearTileCache: suspend () -> Unit = {},
    scrollToTerrain: Boolean = false,
    onOpenWhatItDoes: () -> Unit = {},
    unbackedRecords: Boolean = false,
) {
    // 지우기 확인 단계: 0 = 닫힘, 1 = 첫 확인, 2 = 마지막 확인. 회전해도 남는다.
    var step by rememberSaveable { mutableIntStateOf(0) }
    // 타일 캐시 지우기: 0 = 아직, 1 = 지우는 중, 2 = 지웠음.
    var cacheStep by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val terrainSection = remember { BringIntoViewRequester() }
    LaunchedEffect(scrollToTerrain) { if (scrollToTerrain) terrainSection.bringIntoView() }
    ScreenScaffold(title = stringResource(R.string.about_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.about_version, versionName, versionCode?.toString() ?: "?"), modifier = Modifier.testTag("about-version"))
            OutlinedButton(onClick = onOpenWhatItDoes, modifier = Modifier.fillMaxWidth().testTag("about-what")) { Text(stringResource(R.string.what_title)) }
            HorizontalDivider()
            Text(stringResource(R.string.about_data_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.about_data_body))
            HorizontalDivider()
            Text(stringResource(R.string.about_map_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.about_map_body), modifier = Modifier.testTag("about-map-body"))
            HorizontalDivider()
            Text(
                stringResource(R.string.about_map_data_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.bringIntoViewRequester(terrainSection).semantics { heading() }.testTag("about-terrain-title"),
            )
            Text(stringResource(R.string.about_map_osm_credit))
            val context = LocalContext.current
            TextButton(onClick = { openInBrowser(context, MapConfig.OSM_COPYRIGHT_URL) }, modifier = Modifier.testTag("about-osm-copyright")) {
                Text(stringResource(R.string.about_map_osm_copyright_link))
            }
            TextButton(onClick = { openInBrowser(context, MapConfig.OSM_FIXTHEMAP_URL) }, modifier = Modifier.testTag("about-osm-fixthemap")) {
                Text(stringResource(R.string.about_map_osm_fixthemap_link))
            }
            Text(stringResource(R.string.about_map_terrain_intro))
            Column(modifier = Modifier.testTag("about-terrain-list"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // 영어 원문 그대로(tilezen 의 출처 문서, Mapzen 호스팅 서비스를 쓸 때 필요한 출처 목록).
                for (line in MapConfig.TERRAIN_ATTRIBUTIONS) Text("• $line", style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            Text(stringResource(R.string.about_map_cache_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.about_map_cache_desc))
            OutlinedButton(
                onClick = {
                    cacheStep = 1
                    scope.launch {
                        onClearTileCache()
                        cacheStep = 2
                    }
                },
                enabled = cacheStep != 1,
                modifier = Modifier.fillMaxWidth().testTag("about-clear-tiles"),
            ) { Text(stringResource(R.string.about_map_cache_button)) }
            if (cacheStep == 2) Text(stringResource(R.string.about_map_cache_done), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("about-clear-tiles-done"))
            HorizontalDivider()
            Text(stringResource(R.string.about_licenses_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            for ((name, license) in OPEN_SOURCE_LIST) Text(stringResource(R.string.about_license_item, stringResource(name), license))
            for ((name, license) in MAP_DATA_LICENSES) Text(stringResource(R.string.about_license_item, stringResource(name), stringResource(license)))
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
            text = {
                WipeQuestion(
                    warning = if (unbackedRecords) stringResource(R.string.wipe_confirm1_unbacked) else null,
                    title = stringResource(R.string.wipe_confirm1_title),
                    body = stringResource(R.string.wipe_confirm1_body),
                )
            },
            confirmButton = { TextButton(onClick = { step = 2 }, modifier = Modifier.testTag("wipe-step1-next")) { Text(stringResource(R.string.wipe_confirm1_next)) } },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.wipe_cancel)) } },
        )
    }
    if (step == 2) {
        AlertDialog(
            onDismissRequest = { step = 0 },
            text = {
                WipeQuestion(
                    warning = if (unbackedRecords) stringResource(R.string.wipe_confirm2_unbacked) else null,
                    title = stringResource(R.string.wipe_confirm2_title),
                    body = stringResource(R.string.wipe_confirm2_body),
                )
            },
            confirmButton = {
                TextButton(onClick = { step = 0; onWipe() }, modifier = Modifier.testTag("wipe-step2-go")) {
                    Text(stringResource(R.string.wipe_confirm2_go), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.wipe_cancel)) } },
        )
    }
}

/**
 * 지우기 확인창의 글: 경고, 물음, 설명의 순서. 물음을 창의 제목 자리에 두지 않는다 — 큰 글자의 제목이 고정돼 있으면 낮은 화면에서
 * 그 아래에 한 줄밖에 남지 않아 경고가 안 보인다. 전체를 함께 스크롤하고 경고를 맨 위에 둔다.
 */
@Composable
private fun WipeQuestion(warning: String?, title: String, body: String) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (warning != null) Text(warning, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("wipe-unbacked"))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = AlertDialogDefaults.titleContentColor,
            modifier = Modifier.semantics { heading() },
        )
        Text(body)
    }
}
