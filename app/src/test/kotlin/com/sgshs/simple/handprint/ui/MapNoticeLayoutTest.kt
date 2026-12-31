package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.data.VisitItem
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.map.MapConfig
import com.sgshs.simple.handprint.map.MapDay
import com.sgshs.simple.handprint.map.MapGate
import com.sgshs.simple.handprint.map.MapSettings
import com.sgshs.simple.handprint.map.TileProxy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 세로 화면의 지도 카드: **첫 안내의 두 단추에 늘 닿는다**. 화면 세 가지 × 글자 크기 세 가지를 실제 글자 폭을 재는 모드로 그린다.
 * 고르지 않고는 지도 안내를 지날 수 없으므로, 「지도 없이 보기」가 잘리면 통신에 동의하는 길만 남는다.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapNoticeLayoutTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val t0 = 1_741_132_800_000L
    private val day = DayData(
        20251229,
        List(8) { VisitItem(t0 + it * 600_000L, t0 + it * 600_000L + 300_000L, 540, 540, 20251229, 20251229, it, "WORK") },
        pathPointCount = 0,
    )

    private fun env(): MapEnv {
        val ua = MapConfig.userAgent("0.1.1")
        val settings = MapSettings(context.getSharedPreferences("map-notice-layout-${System.nanoTime()}", Context.MODE_PRIVATE))
        return MapEnv(settings, TileProxy(File(context.cacheDir, "map-notice-layout-tiles"), ua), ua)
    }

    private fun SemanticsNodeInteraction.assertFullyVisible(what: String): SemanticsNodeInteraction {
        assertIsDisplayed()
        val node = fetchSemanticsNode()
        assertEquals("$what: 가로가 잘렸다", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals("$what: 세로가 잘렸다", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
        return this
    }

    private fun reachEveryButtonAtEveryFontSize() {
        var current by mutableStateOf(1f to env())
        rule.setContent {
            val (fontScale, map) = current
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme {
                    key(map) {
                        DayContent(
                            date = 20251229, day = Load.Ready(day), canPrev = true, canNext = true, onPrev = {}, onNext = {}, onBack = {},
                            mapSlot = { MapPanel(map, Load.Ready(MapDay(emptyList(), emptyList(), emptyList())), null, onOpenSettings = {}, onOpenTerrainCredits = {}) },
                        )
                    }
                }
            }
        }
        for (fontScale in listOf(1f, 1.5f, 2f)) {
            val map = env()
            current = fontScale to map
            rule.waitForIdle()
            for (tag in listOf("map-notice-show", "map-notice-skip")) {
                rule.onNodeWithTag(tag).performScrollTo().assertFullyVisible("글자 $fontScale $tag").assertHeightIsAtLeast(40.dp)
            }
            rule.onNodeWithTag("map-notice-skip").performClick()
            rule.waitForIdle()
            assertEquals(MapGate.OFF, map.settings.state.value.gate)
            // 지도를 끈 뒤: 카드의 단추에 닿고, 아래 목록이 읽을 만한 높이를 가진다.
            rule.onNodeWithTag("day-list").assertIsDisplayed().assertHeightIsAtLeast(96.dp)
            rule.onNodeWithTag("map-off-settings").performScrollTo().assertFullyVisible("글자 $fontScale 설정에서 켜기")
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-port")
    fun narrowPortrait() = reachEveryButtonAtEveryFontSize()

    @Test
    @Config(qualifiers = "w360dp-h640dp-port")
    fun smallPortrait() = reachEveryButtonAtEveryFontSize()

    @Test
    @Config(qualifiers = "w411dp-h866dp-port")
    fun tallPortrait() = reachEveryButtonAtEveryFontSize()
}
