package com.sgshs.simple.handprint.ui

import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.VisitItem
import com.sgshs.simple.handprint.map.MapConfig
import com.sgshs.simple.handprint.map.MapDay
import com.sgshs.simple.handprint.map.MapSettings
import com.sgshs.simple.handprint.map.TileProxy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 하루 화면의 배치(0.1-plan.md T10). **노드가 있다는 것이 아니라 화면 안에 보이는지**를 본다 — 그래서 글자 크기를 실제로 재는 그래픽 모드를 쓰고,
 * 화면 크기는 시스템 표시줄을 뺀 가로 폰 크기로 잡는다. 값은 합성이다.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w914dp-h360dp-land")
class DayScreenLayoutTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun env(configure: MapSettings.() -> Unit = {}): MapEnv {
        val prefs = context.getSharedPreferences("day-layout-${System.nanoTime()}", Context.MODE_PRIVATE)
        val ua = MapConfig.userAgent("0.1.1")
        return MapEnv(MapSettings(prefs).apply(configure), TileProxy(java.io.File(context.cacheDir, "day-layout-tiles"), ua), ua)
    }

    private val t0 = 1_741_132_800_000L

    /** 항목마다 머문 시간이 달라(n+1분) 몇 번째인지 가린다. */
    private fun dayOf(date: Int, count: Int = 20) = DayData(
        date,
        List(count) { VisitItem(t0 + it * 600_000L, t0 + it * 600_000L + (it + 1) * 60_000L, 540, 540, date, date, it, "WORK") },
        pathPointCount = 0,
    )

    private fun item(n: Int) = "· " + Labels.duration(context.resources, (n + 1) * 60_000L)

    private fun show(env: MapEnv, fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme {
                    DayContent(
                        date = 20250305, day = Load.Ready(dayOf(20250305)), canPrev = true, canNext = true, onPrev = {}, onNext = {}, onBack = {},
                        onItemClick = {},
                        mapSlot = { MapPanel(env, Load.Ready(MapDay(emptyList(), emptyList(), emptyList())), null, onOpenSettings = {}, onOpenTerrainCredits = {}) },
                    )
                }
            }
        }
    }

    /** 화면에 일부가 아니라 전부 보인다(부모에 잘리거나 화면 밖으로 나가지 않았다). */
    private fun SemanticsNodeInteraction.assertFullyVisible(): SemanticsNodeInteraction {
        assertIsDisplayed()
        val node = fetchSemanticsNode()
        assertEquals("가로가 잘렸다", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals("세로가 잘렸다", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
        return this
    }

    private fun firstTitle() = rule.onAllNodesWithText(context.getString(R.string.day_visit, context.getString(R.string.type_work)), useUnmergedTree = true).onFirst()

    /** 목록이 쓸 만한 높이를 갖고 첫 항목의 제목이 전부 보인다. */
    private fun assertTheListCanBeRead() {
        rule.onNodeWithTag("day-list").assertIsDisplayed().assertHeightIsAtLeast(96.dp)
        firstTitle().assertFullyVisible()
    }

    private fun assertBothNoticeButtonsCanBeReached() {
        for (tag in listOf("map-notice-show", "map-notice-skip")) {
            rule.onNodeWithTag(tag).performScrollTo().assertFullyVisible().assertHeightIsAtLeast(40.dp)
        }
    }

    /** 320dp 화면의 지도 너비(양옆 16dp 를 뺀 288dp)에서 가장 큰 글꼴: 알약은 한 줄이고 글이 잘리지 않는다. */
    @Test
    @Config(qualifiers = "w320dp-h640dp-port")
    fun theLoadingPillFitsOneLineOnANarrowMapWithTheLargestFont() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AppTheme { Box(Modifier.size(width = 288.dp, height = 300.dp).testTag("box")) { MapNoteOverlay(MapNote.LOADING) } }
            }
        }
        val box = rule.onNodeWithTag("box").getBoundsInRoot()
        val note = rule.onNodeWithTag("map-note").getBoundsInRoot()
        assertTrue("지도 안에 있다: $note / $box", note.left >= box.left && note.right <= box.right)
        assertTrue("낮다: $note", note.bottom - note.top < 64.dp)
        val results = ArrayList<TextLayoutResult>()
        rule.onNodeWithText(context.getString(R.string.map_loading), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals("한 줄", 1, results.single().lineCount)
        assertFalse("줄임표로 잘리지 않는다", results.single().isLineEllipsized(0))
    }

    @Test
    fun inLandscapeTheMapAreaSitsBesideAReadableList() {
        show(env { acknowledge() })
        // Robolectric 에는 WebView 가 없어 지도 자리는 「그릴 수 없습니다」 상자다. 진짜 지도의 크기는 에뮬레이터에서 본다.
        rule.onNodeWithTag("map-area").assertFullyVisible()
        assertTheListCanBeRead()
        val map = rule.onNodeWithTag("map-area").getBoundsInRoot()
        val list = rule.onNodeWithTag("day-list").getBoundsInRoot()
        assertTrue("지도가 목록 왼쪽에 있어야 한다: map=$map list=$list", map.right <= list.left)
        // 지도를 끄는 손짓이 스크롤과 다투지 않게, 지도는 스크롤 영역 안에 두지 않는다.
        rule.onNodeWithTag("map-area").assert(!hasAnyAncestor(hasScrollAction()))
        rule.onNodeWithTag("day-prev").assertFullyVisible()
        rule.onNodeWithTag("day-next").assertFullyVisible()
    }

    @Test
    fun inLandscapeWithTheMapOffTheListIsReadable() {
        show(env { turnOff() })
        assertTheListCanBeRead()
        rule.onNodeWithTag("map-off-settings").performScrollTo().assertFullyVisible()
    }

    @Test
    fun inLandscapeBothNoticeButtonsCanBeReached() {
        show(env())
        assertTheListCanBeRead()
        assertBothNoticeButtonsCanBeReached()
    }

    @Test
    fun inLandscapeWithTheLargestFontBothNoticeButtonsCanBeReached() {
        show(env(), fontScale = 2f)
        rule.onNodeWithTag("day-list").assertIsDisplayed().assertHeightIsAtLeast(96.dp)
        firstTitle().performScrollTo().assertFullyVisible()
        rule.onNodeWithTag("day-prev").assertFullyVisible()
        rule.onNodeWithTag("day-next").assertFullyVisible()
        assertBothNoticeButtonsCanBeReached()
    }

    @Test
    @Config(qualifiers = "w640dp-h312dp-land")
    fun onASmallLandscapePhoneWithTheLargestFontEverythingCanStillBeReached() {
        show(env(), fontScale = 2f)
        rule.onNodeWithTag("day-list").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        firstTitle().performScrollTo().assertFullyVisible()
        assertBothNoticeButtonsCanBeReached()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun inPortraitTheMapStaysAboveTheListAtFullWidth() {
        show(env { acknowledge() })
        val next = rule.onNodeWithTag("day-next").getBoundsInRoot()
        val map = rule.onNodeWithTag("map-area").getBoundsInRoot()
        val summary = rule.onNodeWithTag("day-summary").getBoundsInRoot()
        val list = rule.onNodeWithTag("day-list").getBoundsInRoot()
        assertTrue(next.bottom <= map.top)
        assertTrue(map.bottom <= summary.top)
        assertTrue(summary.bottom <= list.top)
        assertEquals(16f, map.left.value, 0.5f)
        assertEquals(395f, map.right.value, 0.5f)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun movingToAnotherDayStartsTheListFromTheTop() {
        var date by mutableIntStateOf(20250305)
        var loaded by mutableStateOf(dayOf(20250305))
        rule.setContent {
            AppTheme { DayContent(date, Load.Ready(loaded), canPrev = true, canNext = true, onPrev = { date-- }, onNext = { date++ }, onBack = {}) }
        }
        for (button in listOf("day-next", "day-prev")) {
            rule.onNodeWithTag("day-list").performScrollToIndex(12)
            rule.onNodeWithText(item(12), substring = true).assertIsDisplayed()
            rule.onNodeWithTag(button).performClick()
            rule.waitForIdle()
            // 실제 화면처럼 날짜가 먼저 바뀌고 그날 기록은 나중에 온다.
            loaded = dayOf(date)
            rule.waitForIdle()
            rule.onNodeWithText(item(0), substring = true).assertIsDisplayed()
            rule.onNodeWithText(item(12), substring = true).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun rotatingKeepsTheListPosition() {
        var landscape by mutableStateOf(false)
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                AppTheme { DayContent(20250305, Load.Ready(dayOf(20250305)), canPrev = true, canNext = true, onPrev = {}, onNext = {}, onBack = {}) }
            }
        }
        rule.onNodeWithTag("day-list").performScrollToIndex(12)
        for (turnToLandscape in listOf(true, false)) {
            landscape = turnToLandscape
            restoration.emulateSavedInstanceStateRestore()
            rule.onNodeWithText(item(12), substring = true).assertIsDisplayed()
            rule.onNodeWithText(item(11), substring = true).assertDoesNotExist()
        }
    }
}
