package com.sgshs.simple.handprint.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.map.MapCacheCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 「기기 안 데이터 전부 지우기」와 지도 캐시(0.1-plan.md T9) + T8 검증 nit #13-3(DataWiper 의 사본·기타 파일 수, HandprintApp 의 cacheDir 연결).
 */
@RunWith(AndroidJUnit4::class)
class DataWiperMapTest {
    private lateinit var env: ImportEnv
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        env = ImportEnv(app)
    }

    @After
    fun tearDown() = env.close()

    @Test
    fun theMapCachesAreClearedBeforeTheCacheFolderIsSweptAndTheReportCountsWhatIsLeft() {
        val cache = File(env.dir, "cache").also { it.mkdirs() }
        File(cache, "map-tiles").also { it.mkdirs() }.let { File(it, "journal").writeText("x") }
        val order = ArrayList<String>()
        val cleaner = MapCacheCleaner {
            order += "mapCaches(남은 파일 ${cache.walkTopDown().count { it.isFile }}개)"
        }
        val report = DataWiper(env.db, env.copies, listOf(cache), cleaner).wipe()
        assertEquals(listOf("mapCaches(남은 파일 1개)"), order)
        assertTrue(report.toString(), report.clean)
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test
    fun verifyCountsLeftoverCopiesAndOtherFilesSoADirtyWipeIsNotReportedClean() {
        val cache = File(env.dir, "cache2").also { it.mkdirs() }
        File(cache, "a").writeText("x")
        File(cache, "b").mkdirs()
        val wiper = DataWiper(env.db, env.copies, listOf(cache))
        val before = wiper.verify()
        assertEquals(2, before.otherFilesLeft)
        assertFalse(before.clean)
        assertTrue(wiper.wipe().clean)
        assertEquals(0, wiper.verify().otherFilesLeft)
    }

    @Test
    fun theAppsWiperIsWiredToTheRealCacheFolderAndTheMapCaches() {
        val leftover = File(app.cacheDir, "synthetic-leftover.bin").also { it.writeText("x") }
        val tiles = File(app.cacheDir, "map-tiles").also { it.mkdirs() }
        File(tiles, "e1").writeText("y")
        val report = runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }
        assertFalse("HandprintApp 의 dataWiper 가 앱 캐시 폴더를 비운다", leftover.exists())
        assertFalse("타일 캐시 폴더도 지운다", tiles.exists())
        assertTrue(report.toString(), report.clean)
    }

    @Test
    fun mapSettingsAreNotRecordsAndSurviveAWipe() {
        val settings = app.mapSettings
        settings.acknowledge()
        runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }
        assertEquals(com.sgshs.simple.handprint.map.MapGate.ACTIVE, settings.state.value.gate)
        settings.setEnabled(false) // 다른 시험에 설정을 남기지 않는다
        settings.setEnabled(true)
    }
}
