package com.sgshs.simple.handprint.map

import android.net.http.HttpResponseCache
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/**
 * 지도 타일 디스크 캐시의 상한과 지우기 배선. 캐시 안의 내용은 시험하지 못한다(Robolectric 의 JVM `HttpURLConnection` 은 안드로이드의 캐시를 타지 않는다) —
 * 대신 **캐시가 설치됐는가·상한이 얼마인가·닫혔는가** 를 본다. 실제 캐시 내용을 지우는 시험은 에뮬레이터(`MapCacheWipeDeviceTest`).
 * 인터넷은 쓰지 않는다: 타일 요청은 아무도 듣지 않는 로컬 포트로 보내 실패시킨다(캐시는 요청 전에 설치된다).
 */
@RunWith(AndroidJUnit4::class)
class MapCachesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val dead = mapOf(TileHost.OSM to "http://127.0.0.1:1", TileHost.TERRAIN to "http://127.0.0.1:1")

    @Before
    fun setUp() {
        HttpResponseCache.getInstalled()?.delete()
    }

    @After
    fun tearDown() {
        HttpResponseCache.getInstalled()?.delete()
    }

    /** 캐시를 설치시킨 타일 프록시(요청은 실패한다). */
    private fun proxyWithInstalledCache(dir: File = tmp.newFolder("tiles")): TileProxy {
        val p = TileProxy(dir, MapConfig.userAgent("0.1.1"), dead)
        p.handle(TileHost.OSM, "GET", "/1/0/0.png")
        assertNotNull("타일 요청이 캐시를 설치한다", HttpResponseCache.getInstalled())
        return p
    }

    @Test
    fun theTileDiskCacheIsCappedAt100MbForBothProvidersTogether() {
        proxyWithInstalledCache()
        // 기대값은 상수가 아니라 글자 그대로 쓴다: decisions.md 9절 「타일 캐시」(상한 100MB).
        assertEquals(100L * 1024 * 1024, HttpResponseCache.getInstalled()!!.maxSize())
        assertEquals(104_857_600L, TileProxy.CACHE_MAX_BYTES)
    }

    @Test
    fun clearingTheMapCachesClosesAndDeletesTheTileCache() {
        val dir = tmp.newFolder("tiles2")
        val p = proxyWithInstalledCache(dir)
        File(dir, "synthetic-entry").writeText("x")
        // 새 WebView 는 만들지 않는다(JVM 에는 WebView 구현이 없다 — 만들면 시험이 터진다).
        MapCaches(app, p, newWebView = { error("WebView 를 만들면 안 되는 자리") }).clearMapCaches()
        assertNull("타일 캐시가 닫혀야 한다", HttpResponseCache.getInstalled())
        assertFalse("타일 캐시 폴더가 남지 않는다", dir.exists())
    }

    @Test
    fun theWipeAllDataPathClosesTheTileCacheThroughTheMapCaches() {
        // 전부 지우기는 앱 캐시 폴더도 쓸어 내므로 「폴더가 비었는가」로는 mapCaches 가 배선됐는지 알 수 없다 — 캐시를 **닫았는가** 로 본다(폴더 쓸기는 캐시를 닫지 않는다).
        val tilesDir = File(app.cacheDir, "map-tiles").also { it.mkdirs() }
        HttpResponseCache.install(tilesDir, 1024L * 1024)
        assertNotNull(HttpResponseCache.getInstalled())
        val report = runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }
        assertNull("HandprintApp 의 dataWiper 가 지도 캐시(MapCaches)를 부른다", HttpResponseCache.getInstalled())
        assertTrue(report.toString(), report.clean)
    }
}
