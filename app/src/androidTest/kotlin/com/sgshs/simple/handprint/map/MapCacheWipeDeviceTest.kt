package com.sgshs.simple.handprint.map

import android.content.Context
import android.net.http.HttpResponseCache
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.HandprintApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 지도 캐시의 상한과 지우기를 **실제 기기에서**(decisions.md 9절 「타일 캐시」). 인터넷은 쓰지 않는다 — 타일 요청은 아무도 듣지 않는 로컬 포트로 보내 실패시키고,
 * 캐시 안의 내용은 합성 파일 하나로 대신한다. WebView 쪽은 진짜 WebView 가 `clearCache(true)` 를 받았는지 센다(JVM 에는 WebView 구현이 없다).
 */
@RunWith(AndroidJUnit4::class)
class MapCacheWipeDeviceTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val dead = mapOf(TileHost.OSM to "http://127.0.0.1:1", TileHost.TERRAIN to "http://127.0.0.1:1")
    private val cookieUrl = MapConfig.ASSET_ORIGIN + "/"

    @Before
    fun setUp() {
        HttpResponseCache.getInstalled()?.delete()
    }

    @After
    fun tearDown() {
        try {
            HttpResponseCache.getInstalled()?.delete()
        } catch (_: java.io.IOException) {
            // 시험이 폴더를 이미 지웠다.
        }
    }

    /** 디스크 캐시에 타일 한 장이 있는 척하는 합성 파일. 폴더는 요청 때 캐시가 만든다. */
    private fun proxyWithCacheAndAnEntry(): Pair<TileProxy, File> {
        val dir = File(app.cacheDir, "wipe-test-tiles-${System.nanoTime()}")
        val p = TileProxy(dir, MapConfig.userAgent("0.1.1"), dead)
        p.handle(TileHost.OSM, "GET", "/9/1/1.png") // 요청은 실패하지만 캐시는 이때 설치된다
        assertNotNull("타일 요청이 캐시를 설치한다", HttpResponseCache.getInstalled())
        File(dir, "synthetic-entry").also { it.parentFile!!.mkdirs() }.writeText("x")
        return p to dir
    }

    private class RecordingWebView(context: Context) : WebView(context) {
        val clearCalls = CopyOnWriteArrayList<Boolean>()

        override fun clearCache(includeDiskFiles: Boolean) {
            clearCalls += includeDiskFiles
            super.clearCache(includeDiskFiles)
        }
    }

    @Test
    fun theDiskCacheOnTheDeviceIsCappedAt100Mb() {
        val (_, dir) = proxyWithCacheAndAnEntry()
        assertEquals(100L * 1024 * 1024, HttpResponseCache.getInstalled()!!.maxSize())
        dir.deleteRecursively()
    }

    @Test
    fun clearingTheMapCachesClosesTheTileCacheAndAsksTheRealWebViewToClearItsDiskCacheAndCookies() {
        // WebView 를 한 번 써 본 앱이어야 지우기가 WebView 를 건드린다(써 본 적 없는 기기에서는 일부러 만들지 않는다).
        inst.runOnMainSync { WebView(app).destroy() }
        assertTrue("WebView 를 써 본 흔적", File(app.dataDir, "app_webview").exists() || File(app.cacheDir, "WebView").exists())
        val cm = CookieManager.getInstance()
        cm.setCookie(cookieUrl, "synthetic=1")
        cm.flush()
        assertNotNull("시험 쿠키가 먼저 있어야 한다", cm.getCookie(cookieUrl))
        val (tiles, dir) = proxyWithCacheAndAnEntry()
        val made = CopyOnWriteArrayList<RecordingWebView>()

        // 시험 스레드(메인이 아님)에서 부른다: 메인으로 넘겨 끝나기를 기다리는 길까지 함께 본다.
        MapCaches(app, tiles, newWebView = { RecordingWebView(it).also(made::add) }).clearMapCaches()

        assertNull("타일 캐시가 닫혀야 한다", HttpResponseCache.getInstalled())
        assertFalse("타일 캐시 폴더가 남지 않는다", dir.exists())
        assertEquals("지우는 WebView 가 하나 만들어졌다", 1, made.size)
        assertEquals("WebView 의 HTTP 캐시를 디스크까지 지운다", listOf(true), made.single().clearCalls.toList())
        val end = System.nanoTime() + 5_000_000_000L
        while (cm.getCookie(cookieUrl) != null && System.nanoTime() < end) Thread.sleep(100)
        assertNull("쿠키가 지워져야 한다", cm.getCookie(cookieUrl))
    }

    @Test
    fun theAppsOwnMapCachesIsTheOneTheWiperUses() {
        // 앱 객체가 `DataWiper` 에 넘기는 mapCaches 가 이 기기에서도 앱의 타일 캐시를 닫고 폴더를 지운다(JVM 시험과 같은 약속, 진짜 WebView 포함).
        // 「기기 안 데이터 전부 지우기」의 실제 입구 `app.dataWiper.wipe()` 를 부른다 — mapCaches 를 직접 부르면 지우개가 그것을 쓰는지는 못 본다.
        val dir = File(app.cacheDir, "map-tiles").also { it.mkdirs() }
        HttpResponseCache.install(dir, 1024L * 1024)
        File(dir, "synthetic-entry").writeText("x")
        val report = app.dataWiper.wipe()
        assertNull(HttpResponseCache.getInstalled())
        assertFalse(dir.exists())
        assertTrue("지운 뒤 남은 행·사본이 없다: $report", report.rowsLeft == 0L && report.copiesLeft == 0)
    }
}
