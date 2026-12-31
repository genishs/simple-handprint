package com.sgshs.simple.handprint.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.map.MapBridge
import com.sgshs.simple.handprint.map.MapConfig
import com.sgshs.simple.handprint.map.MapDay
import com.sgshs.simple.handprint.map.MapGate
import com.sgshs.simple.handprint.map.MapSettings
import com.sgshs.simple.handprint.map.MapStatus
import com.sgshs.simple.handprint.map.MapWebViewFactory
import com.sgshs.simple.handprint.map.TileProxy

/** 하루 화면이 지도에 쓰는 것들. 앱 객체가 만들어 넘긴다(시험은 가짜로 갈아 끼운다). */
class MapEnv(
    val settings: MapSettings,
    val tiles: TileProxy,
    val userAgent: String,
    /** 디버그 빌드 전용 시험 경로: 페이지가 WebGL 컨텍스트를 못 얻은 경우를 흉내 낸다(0.1-plan.md T9 완료 기준). */
    val forceNoWebGl: () -> Boolean = { false },
)

/** 목록 항목을 눌렀다는 요청. 같은 항목을 또 눌러도 다시 날아가도록 [seq] 가 매번 오른다. */
data class FlyRequest(val index: Int, val seq: Int)

/**
 * 하루 화면의 지도 자리(0.1-plan.md T9, decisions.md 9절). **지도는 목록의 보조 영역이다**(세로는 목록 위, 가로는 목록 왼쪽) — 어떤 이유로 못 그려도 목록은 그대로다.
 * - 설정의 「지도 표시」가 꺼져 있으면 WebView 를 만들지 않는다(지도 관련 통신 0).
 * - 켜져 있어도 첫 안내를 확인하기 전에는 안내만 보이고 WebView 를 만들지 않는다(요청 0).
 * - 지도가 떠 있는 동안 출처 문구 둘이 오른쪽 아래에 항상 보인다(접거나 숨기지 않는다).
 */
@Composable
fun MapPanel(
    env: MapEnv,
    day: Load<MapDay>,
    flyRequest: FlyRequest?,
    onOpenSettings: () -> Unit,
    onOpenTerrainCredits: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by env.settings.state.collectAsStateWithLifecycle()
    // 카드(첫 안내·꺼짐)는 큰 글꼴이면 남는 높이보다 길어 가로·세로 모두 스크롤한다(안내의 두 단추에 늘 닿아야 한다).
    // 지도 자체는 스크롤 안에 두지 않는다 — 끄는 손짓이 다툰다.
    val cardScroll = key(state.gate) { rememberScrollState() }
    val scrollModifier = when {
        state.gate == MapGate.ACTIVE -> Modifier
        // 세로의 「꺼짐」 카드는 아래 목록이 주인공이라 화면 높이의 1/4 까지만 쓴다.
        state.gate == MapGate.OFF && !isLandscape() -> Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp / 4).dp).verticalScroll(cardScroll)
        else -> Modifier.verticalScroll(cardScroll)
    }
    Box(modifier = modifier.fillMaxWidth().then(scrollModifier).padding(horizontal = 16.dp, vertical = 8.dp)) {
        when (state.gate) {
            MapGate.OFF -> MapOffCard(onOpenSettings)
            MapGate.NEEDS_NOTICE -> MapNoticeCard(onShow = env.settings::acknowledge, onSkip = env.settings::turnOff)
            MapGate.ACTIVE -> MapActive(env, day, flyRequest, onOpenTerrainCredits)
        }
    }
}

@Composable
private fun isLandscape(): Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

@Composable
private fun MapOffCard(onOpenSettings: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag("map-off")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.map_off_text), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.testTag("map-off-settings")) { Text(stringResource(R.string.map_off_open_settings)) }
        }
    }
}

/** 처음 지도를 띄우기 전의 안내. 버튼은 「지도 보기」와 「지도 없이 보기」 둘이다. 확인하기 전에는 WebView 를 만들지 않는다. */
@Composable
private fun MapNoticeCard(onShow: () -> Unit, onSkip: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag("map-notice")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.map_notice_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.map_notice_body), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.map_notice_skip_hint), style = MaterialTheme.typography.bodySmall)
            Button(onClick = onShow, modifier = Modifier.fillMaxWidth().testTag("map-notice-show")) { Text(stringResource(R.string.map_notice_show)) }
            OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth().testTag("map-notice-skip")) { Text(stringResource(R.string.map_notice_skip)) }
        }
    }
}

@Composable
private fun MapActive(env: MapEnv, day: Load<MapDay>, flyRequest: FlyRequest?, onOpenTerrainCredits: () -> Unit) {
    val context = LocalContext.current
    val landscape = isLandscape()
    var unavailable by remember { mutableStateOf(false) }
    var drawn by remember { mutableStateOf(false) }
    var terrainFailing by remember { mutableStateOf(false) }
    val osmFailing by env.tiles.failing.collectAsStateWithLifecycle()

    val bridge = remember {
        MapBridge(
            noGl = env.forceNoWebGl(),
            onStatus = { status ->
                when (status) {
                    MapStatus.DRAWN -> drawn = true
                    MapStatus.WEBGL_UNAVAILABLE, MapStatus.ERROR -> unavailable = true
                    MapStatus.TERRAIN_FAILED -> terrainFailing = true
                    MapStatus.TERRAIN_OK -> terrainFailing = false
                }
            },
        )
    }
    // 지도를 새로 띄울 때 지난번 연결 실패 기록으로 「오프라인」을 보이지 않는다.
    remember { env.tiles.resetHealth() }
    val webView: WebView? = remember { MapWebViewFactory.create(context, env.userAgent, env.tiles, bridge, onRendererGone = { unavailable = true }) }
    val gone = unavailable || webView == null

    DisposableEffect(webView) { onDispose { webView?.let(MapWebViewFactory::release) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(webView, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> webView?.onPause()
                Lifecycle.Event.ON_RESUME -> webView?.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(day) { (day as? Load.Ready)?.let { bridge.setDay(it.value) } }
    LaunchedEffect(flyRequest) { flyRequest?.let { bridge.fly(it.index) } }

    // 못 그릴 때는 낮은 상자만 둔다(지도는 보조 영역이다). 그릴 때 가로는 목록 옆이라 남는 높이를 다 쓴다.
    val heightModifier = when {
        gone -> Modifier.height(120.dp)
        landscape -> Modifier.fillMaxHeight()
        else -> Modifier.height(300.dp)
    }
    Box(modifier = Modifier.fillMaxWidth().then(heightModifier).clip(RoundedCornerShape(12.dp)).testTag("map-area")) {
        if (gone) {
            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.map_unavailable),
                    modifier = Modifier.padding(16.dp).testTag("map-unavailable"),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@Box
        }
        AndroidView(factory = { webView!! }, modifier = Modifier.fillMaxSize())
        MapNoteOverlay(mapNote(offline = osmFailing || terrainFailing, day = day, drawn = drawn))
        Attribution(onOpenTerrainCredits = onOpenTerrainCredits, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** 지도 위에 겹쳐 알릴 것. [LOADING] 은 첫 그림 전이다. */
internal enum class MapNote { OFFLINE, NO_LOCATION, LOAD_FAILED, LOADING }

/** 무엇을 알릴지. 타일을 못 받는 상태([offline])가 먼저라서, 그림이 끝내 안 나와도 진행 표시가 남지 않는다. */
internal fun mapNote(offline: Boolean, day: Load<MapDay>, drawn: Boolean): MapNote? = when {
    offline -> MapNote.OFFLINE
    day is Load.Ready && day.value.isEmpty -> MapNote.NO_LOCATION
    day is Load.Failed -> MapNote.LOAD_FAILED
    !drawn -> MapNote.LOADING
    else -> null
}

/**
 * 지도 위의 알림. 첫 그림 전에는 지도 **왼쪽 위**에 진행 표시와 글을 한 줄짜리 작은 알약으로 둔다(움직이는 표시가 있어 멈춘 듯 보이지 않는다, 0.2-plan.md T7 a).
 * 첫 그림(`drawn`)은 첫 화면의 타일이 모두 끝난 때라 그 전에도 지도와 경로가 보인다. 그래서 가운데를 가리지 않고, 터치도 삼키지 않는다(`Surface` 를 쓰지 않는다).
 * 나머지는 위쪽 가운데의 쪽지다.
 */
@Composable
internal fun BoxScope.MapNoteOverlay(note: MapNote?) {
    if (note == null) return
    val text = stringResource(
        when (note) {
            MapNote.OFFLINE -> R.string.map_offline
            MapNote.NO_LOCATION -> R.string.map_no_location
            MapNote.LOAD_FAILED -> R.string.load_failed
            MapNote.LOADING -> R.string.map_loading
        },
    )
    val background = Color(0xCC000000)
    val shape = RoundedCornerShape(8.dp)
    if (note == MapNote.LOADING) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp).testTag("map-note").background(background, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp).testTag("map-progress"))
            // 한 줄로 둔다: 아주 좁으면 끝을 줄인다(화면 읽기는 전체를 읽는다).
            Text(text, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Surface(color = background, shape = shape, modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).testTag("map-note")) {
            Text(text, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), textAlign = TextAlign.Center)
        }
    }
}

/**
 * 출처 문구 둘. 지도 오른쪽 아래에 **항상** 보인다(OSM 정책: 접거나 버튼 뒤에 숨기지 않는다). WebView 위에 겹친 앱 화면 요소다.
 * 큰 글꼴에서도 잘리지 않게 세로로 쌓는다. 링크는 좌표 없는 고정 주소만 연다.
 */
@Composable
private fun Attribution(onOpenTerrainCredits: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Surface(color = Color(0xB3FFFFFF), shape = RoundedCornerShape(topStart = 8.dp), modifier = modifier.testTag("map-attribution")) {
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text(
                stringResource(R.string.map_attribution_osm),
                color = Color(0xFF0B3D91),
                fontSize = 11.sp,
                modifier = Modifier.clickable(role = Role.Button) { openInBrowser(context, MapConfig.OSM_COPYRIGHT_URL) }.padding(vertical = 3.dp).testTag("map-attribution-osm"),
            )
            Text(
                stringResource(R.string.map_attribution_terrain),
                color = Color(0xFF0B3D91),
                fontSize = 11.sp,
                modifier = Modifier.clickable(role = Role.Button, onClick = onOpenTerrainCredits).padding(vertical = 3.dp).testTag("map-attribution-terrain"),
            )
        }
    }
}

/** 좌표 없는 고정 주소를 기기 브라우저로 연다. WebView 안에서 열지 않는다. 브라우저가 없으면 조용히 넘어간다. */
internal fun openInBrowser(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // 브라우저가 없는 기기
    }
}
