package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.map.MapConfig

/** 앱에 함께 든 CesiumJS 라이선스 파일(지도 엔진이 읽는 assets 의 것 그대로. 한 벌뿐이다). */
internal const val CESIUM_LICENSE_ASSET = "map/cesium/LICENSE.md"

/** 지도 데이터의 라이선스(코드가 아니라 자료). */
internal val MAP_DATA_LICENSES: List<Pair<Int, Int>> = listOf(
    R.string.about_data_osm to R.string.about_data_license_osm,
    R.string.about_data_terrain to R.string.about_data_license_terrain,
)

/** 고지 목록(`res/raw/oss_libraries.txt`) 한 줄. 빌드 검사 `checkLicenseNotices` 가 같은 파일을 읽는다. */
internal data class OssLibrary(val name: String, val license: String)

internal fun parseOssLibraries(text: String): List<OssLibrary> = text.lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .map { line -> line.split('|').map { it.trim() }.let { OssLibrary(it[0], it.getOrElse(1) { "" }) } }
    .toList()

private const val LINES_PER_BLOCK = 30
private val BLANK_LINE = Regex("\n[ \t]*\n")

/**
 * 긴 글을 빈 줄에서 나눈 조각들. 목록이 보이는 조각만 그린다. 아주 긴 문단은 [LINES_PER_BLOCK] 줄씩 더 나눈다.
 * [reflow] 면 고정 폭에 맞춘 줄바꿈을 풀어 화면 폭에 맞춰 흐르게 한다(Apache 전문처럼 문단 안의 줄바꿈에 뜻이 없는 글에만 쓴다). 낱말은 바꾸지 않는다.
 */
internal fun textBlocks(text: String, reflow: Boolean = false): List<String> = text.replace("\r\n", "\n")
    .split(BLANK_LINE)
    .filter { it.isNotBlank() }
    .flatMap { paragraph ->
        val lines = paragraph.trimEnd().trimIndent().lines()
        if (reflow) listOf(lines.joinToString(" ") { it.trim() }) else lines.chunked(LINES_PER_BLOCK).map { it.joinToString("\n") }
    }

private fun rawText(context: Context, id: Int): String = context.resources.openRawResource(id).use { it.readBytes().decodeToString() }

private fun assetText(context: Context, path: String): String = context.assets.open(path).use { it.readBytes().decodeToString() }

/**
 * 「오픈소스 고지」(docs/tech/0.3-plan.md 「정보 화면에 더할 것」): 지도 자료의 출처, 라이브러리 이름과 라이선스, Apache-2.0 전문, CesiumJS 의 `LICENSE.md` 통째로.
 * 글은 모두 앱 안에 있어 통신 없이 나온다. 지도 위 「지형: Mapzen, USGS 외」를 누르면 이 화면으로 오므로 지도 자료 출처를 맨 위에 둔다.
 */
@Composable
fun LicensesScreen(onBack: () -> Unit, openLink: ((String) -> Boolean)? = null) {
    val context = LocalContext.current
    val libraries = remember(context) { parseOssLibraries(rawText(context, R.raw.oss_libraries)) }
    val apache = remember(context) { textBlocks(rawText(context, R.raw.license_apache_2_0), reflow = true) }
    val cesium = remember(context) { textBlocks(assetText(context, CESIUM_LICENSE_ASSET)) }
    val open = rememberLinkOpener(openLink)
    ScreenScaffold(title = stringResource(R.string.licenses_title), onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().testTag("licenses-list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
        ) {
            item { Heading(R.string.about_map_data_title) }
            item { Text(stringResource(R.string.about_map_osm_credit)) }
            item {
                TextButton(onClick = { open(MapConfig.OSM_COPYRIGHT_URL) }, modifier = Modifier.testTag("about-osm-copyright")) {
                    Text(stringResource(R.string.about_map_osm_copyright_link))
                }
            }
            item {
                TextButton(onClick = { open(MapConfig.OSM_FIXTHEMAP_URL) }, modifier = Modifier.testTag("about-osm-fixthemap")) {
                    Text(stringResource(R.string.about_map_osm_fixthemap_link))
                }
            }
            item { Text(stringResource(R.string.about_map_terrain_intro)) }
            // 영어 원문 그대로(tilezen 의 출처 문서, Mapzen 호스팅 서비스를 쓸 때 필요한 출처 목록).
            items(MapConfig.TERRAIN_ATTRIBUTIONS) { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            items(MAP_DATA_LICENSES) { (name, license) -> Text(stringResource(R.string.about_license_item, stringResource(name), stringResource(license))) }

            item { HorizontalDivider() }
            item { Heading(R.string.licenses_libraries_title) }
            items(libraries) { Text(stringResource(R.string.about_license_item, it.name, it.license)) }
            item { Text(stringResource(R.string.about_license_item, stringResource(R.string.about_oss_cesium), "Apache-2.0")) }

            item { HorizontalDivider() }
            item { Heading(R.string.licenses_apache_title) }
            items(apache) { Text(it, style = MaterialTheme.typography.bodySmall) }

            item { HorizontalDivider() }
            item { Heading(R.string.licenses_cesium_title) }
            items(cesium) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
