package com.sgshs.simple.handprint.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.VisitItem
import com.sgshs.simple.handprint.map.MapConfig
import com.sgshs.simple.handprint.map.MapDay
import com.sgshs.simple.handprint.map.MapGate
import com.sgshs.simple.handprint.map.MapSettings
import com.sgshs.simple.handprint.map.TileProxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 하루 화면의 지도 자리(0.1-plan.md T9). 핵심은 **지도를 끄거나 안내를 확인하기 전에는 WebView 를 만들지 않는다**(= 지도 관련 통신 0)는 것이다.
 * Robolectric 에는 WebView 구현이 없어 「지도를 쓸 수 없는 기기」 경로가 되고, 그때도 목록은 그대로여야 한다. 값은 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class MapPanelUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = context.getString(id)

    private fun env(configure: MapSettings.() -> Unit = {}): MapEnv {
        val prefs = context.getSharedPreferences("map-ui-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        val settings = MapSettings(prefs).apply(configure)
        val tiles = TileProxy(java.io.File(context.cacheDir, "map-ui-test-tiles"), MapConfig.userAgent("0.1.1"))
        return MapEnv(settings, tiles, MapConfig.userAgent("0.1.1"))
    }

    private fun webViews(): List<WebView> {
        val out = ArrayList<WebView>()
        fun walk(v: View) {
            if (v is WebView) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(rule.activity.window.decorView)
        return out
    }

    private val t0 = 1_741_132_800_000L
    private val day = DayData(
        20250305,
        listOf(VisitItem(t0, t0 + 3_600_000, 540, 540, 20250305, 20250305, 0, "WORK"), VisitItem(t0 + 7_200_000, t0 + 9_000_000, 540, 540, 20250305, 20250305, 0, "HOME")),
        pathPointCount = 0,
    )

    private fun show(env: MapEnv, onItemClick: ((Int) -> Unit)? = null) {
        rule.setContent {
            AppTheme {
                DayContent(
                    date = 20250305, day = Load.Ready(day), canPrev = false, canNext = false, onPrev = {}, onNext = {}, onBack = {},
                    onItemClick = onItemClick,
                    mapSlot = { MapPanel(env, Load.Ready(MapDay(emptyList(), emptyList(), emptyList())), null, onOpenSettings = {}, onOpenTerrainCredits = {}) },
                )
            }
        }
    }

    @Test
    fun withTheMapSwitchedOffNoWebViewIsCreatedAndTheListIsStillThere() {
        show(env { turnOff() })
        rule.onNodeWithTag("map-off").assertIsDisplayed()
        assertTrue("지도를 끄면 WebView 를 만들지 않는다", webViews().isEmpty())
        rule.onAllNodesWithTag("map-area").assertCountEquals(0)
        rule.onNodeWithTag("day-summary").assertIsDisplayed()
        rule.onNodeWithTag("day-list").assertIsDisplayed()
    }

    @Test
    fun beforeTheFirstNoticeIsConfirmedOnlyTheNoticeShowsAndNoWebViewExists() {
        show(env())
        rule.onNodeWithTag("map-notice").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.map_notice_show)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.map_notice_skip)).assertIsDisplayed()
        assertTrue("안내를 확인하기 전에는 WebView 를 만들지 않는다(요청 0)", webViews().isEmpty())
        rule.onAllNodesWithTag("map-area").assertCountEquals(0)
    }

    @Test
    fun choosingToSkipTheMapIsTheSameAsSwitchingItOffAndNeverAsksAgain() {
        val e = env()
        show(e)
        rule.onNodeWithTag("map-notice-skip").performClick()
        rule.waitForIdle()
        assertEquals(MapGate.OFF, e.settings.state.value.gate)
        rule.onNodeWithTag("map-off").assertIsDisplayed()
        rule.onAllNodesWithTag("map-notice").assertCountEquals(0)
        assertTrue(webViews().isEmpty())
    }

    @Test
    fun acceptingTheNoticeStartsTheMapAndADeviceWithoutAWebViewShowsTheCannotDrawNoteWhileTheListStays() {
        val e = env()
        show(e)
        rule.onNodeWithTag("map-notice-show").performClick()
        rule.waitForIdle()
        assertEquals(MapGate.ACTIVE, e.settings.state.value.gate)
        rule.onNodeWithTag("map-unavailable").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.map_unavailable)).assertIsDisplayed()
        rule.onNodeWithTag("day-list").assertIsDisplayed()
        rule.onAllNodesWithTag("map-attribution").assertCountEquals(0)
    }

    @Test
    fun listItemsAreClickableOnlyWhenTheMapCanUseTheTap() {
        var tapped = -1
        show(env { acknowledge() }, onItemClick = { tapped = it })
        rule.onAllNodesWithTag("day-list").assertCountEquals(1)
        // 항목 카드는 클릭 가능이고, 누르면 목록 번호가 나간다
        rule.onNodeWithText(context.getString(R.string.day_visit, s(R.string.type_home))).performClick()
        assertEquals(1, tapped)
    }

    @Test
    fun listItemsHaveNoClickActionWhenThereIsNoMapToFlyOn() {
        show(env { turnOff() }, onItemClick = null)
        rule.onNodeWithText(context.getString(R.string.day_visit, s(R.string.type_home))).assert(hasNoClickAction())
    }

    @Test
    fun theAttributionTextsAreResourcesAndTheLinksAreFixedAddresses() {
        // 출처 문구는 화면 문구라 자원이다(코드에 둘 수 없다 — HardcodedUiStringsTest). 저작권 표시 문구 자체는 그대로여야 한다.
        assertEquals("© OpenStreetMap contributors", context.getString(R.string.map_attribution_osm))
        assertEquals("지형: Mapzen, USGS 외", context.getString(R.string.map_attribution_terrain))
        assertEquals("https://www.openstreetmap.org/copyright", MapConfig.OSM_COPYRIGHT_URL)
        assertEquals("https://www.openstreetmap.org/fixthemap", MapConfig.OSM_FIXTHEMAP_URL)
        assertEquals("simple-handprint/0.1.1 (+https://github.com/genishs/simple-handprint)", MapConfig.userAgent("0.1.1"))
    }
}
