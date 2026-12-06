package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.map.MapConfig
import com.sgshs.simple.handprint.map.MapDay
import com.sgshs.simple.handprint.map.MapSettings
import com.sgshs.simple.handprint.map.TileProxy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * **지도가 꺼져 있으면(또는 첫 안내 전이면) 그날의 좌표를 읽지 않는다**(decisions.md 9절·11절). 좌표는 [TimelineRepository.mapDay] 로만 읽히므로 그 호출을 센다.
 * 실제 [DayScreen] 을 그린다 — 화면의 판단(`mapActive`)을 시험하려는 것이라 [DayContent] 만 그리면 안 된다. 값은 합성이고 DB 는 비어 있다.
 */
@RunWith(AndroidJUnit4::class)
class DayScreenMapReadTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var env: ImportEnv
    private val mapDayCalls = AtomicInteger()

    @Before
    fun setUp() {
        env = ImportEnv(context)
    }

    @After
    fun tearDown() = env.close()

    private fun countingRepo() = object : TimelineRepository(env.db) {
        override suspend fun mapDay(date: Int): MapDay {
            mapDayCalls.incrementAndGet()
            return super.mapDay(date)
        }
    }

    private fun mapEnv(configure: MapSettings.() -> Unit): MapEnv {
        val prefs = context.getSharedPreferences("day-map-read-${System.nanoTime()}", Context.MODE_PRIVATE)
        val ua = MapConfig.userAgent("0.1.1")
        return MapEnv(MapSettings(prefs).apply(configure), TileProxy(File(context.cacheDir, "day-map-read-tiles"), ua), ua)
    }

    /** 하루 화면을 그리고, 그날 목록이 읽혀 나올 때까지(= 화면의 읽기 효과가 모두 돈 뒤까지) 기다린다. */
    private fun showAndLetItLoad(map: MapEnv?) {
        val repo = countingRepo()
        rule.setContent { AppTheme { DayScreen(repo, dataVersion = 0, initialDate = 20250305, onBack = {}, map = map) } }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("day-summary").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test
    fun withTheMapSwitchedOffTheDaysCoordinatesAreNeverRead() {
        showAndLetItLoad(mapEnv { turnOff() })
        assertEquals("지도가 꺼져 있는데 좌표를 읽었다", 0, mapDayCalls.get())
    }

    @Test
    fun beforeTheFirstNoticeIsConfirmedTheCoordinatesAreNotReadEither() {
        showAndLetItLoad(mapEnv { })
        assertEquals("안내를 확인하기 전에 좌표를 읽었다", 0, mapDayCalls.get())
    }

    @Test
    fun withoutAMapEnvironmentNothingIsRead() {
        showAndLetItLoad(null)
        assertEquals(0, mapDayCalls.get())
    }

    @Test
    fun withTheMapActiveTheCoordinatesAreReadOnce() {
        // 대조군: 이 시험이 없으면 위 시험들은 「읽는 코드가 아예 없어도」 통과한다.
        showAndLetItLoad(mapEnv { acknowledge() })
        rule.waitUntil(10_000) { mapDayCalls.get() > 0 }
        assertTrue(mapDayCalls.get() >= 1)
    }
}
