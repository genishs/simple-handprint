package com.sgshs.simple.handprint.map

import android.net.http.HttpResponseCache
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 타일 대리 요청(README·decisions.md 9절의 약속): 두 제공자에게 가는 헤더는 우리가 정한 것뿐이다. 실제 소켓으로 로컬 서버에 받아 **서버가 받은 헤더 전체**를 단언한다.
 * 타일 서버(OSM·S3)를 흉내 내는 로컬 HTTP 서버라 인터넷은 쓰지 않는다.
 */
@RunWith(AndroidJUnit4::class)
class TileProxyTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: HttpServer
    private val seen = CopyOnWriteArrayList<Map<String, List<String>>>()
    private val paths = CopyOnWriteArrayList<String>()
    private var status = 200
    private var cacheControl: String? = "max-age=3600"
    private val ua = MapConfig.userAgent("0.1.1")

    @Before
    fun setUp() {
        HttpResponseCache.getInstalled()?.delete()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex: HttpExchange ->
            seen += ex.requestHeaders.mapKeys { it.key.lowercase() }
            paths += ex.requestURI.path
            val body = ByteArray(16) { 7 }
            ex.responseHeaders.add("Content-Type", "image/png")
            cacheControl?.let { ex.responseHeaders.add("Cache-Control", it) }
            ex.sendResponseHeaders(status, if (status == 200) body.size.toLong() else -1L)
            if (status == 200) ex.responseBody.use { it.write(body) } else ex.close()
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        HttpResponseCache.getInstalled()?.delete()
    }

    private fun proxy(base: String = "http://127.0.0.1:${server.address.port}") =
        TileProxy(tmp.newFolder(), ua, mapOf(TileHost.OSM to base, TileHost.TERRAIN to base))

    @Test
    fun onlyOurHeadersLeaveForTheProvidersAndTheUserAgentIsExact() {
        val p = proxy()
        for (host in TileHost.values()) {
            seen.clear()
            val r = p.handle(host, "GET", "/12/3490/1587.png")
            assertEquals(200, r.statusCode)
            r.data.close()
            val h = seen.single()
            assertEquals(listOf(ua), h["user-agent"])
            assertEquals(listOf("image/png,image/*;q=0.8"), h["accept"])
            // 서버가 받은 헤더 이름 전체: 우리가 정한 둘과, 플랫폼 HTTP 클라이언트가 붙이는 연결용 헤더뿐이다.
            val allowed = setOf("host", "user-agent", "accept", "accept-encoding", "connection")
            assertTrue("예상 밖의 헤더: ${h.keys - allowed}", h.keys.all { it in allowed })
            for (forbidden in listOf("referer", "origin", "x-requested-with", "cookie", "accept-language", "cache-control", "pragma", "if-none-match", "sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform", "sec-fetch-site")) {
                assertFalse("$forbidden 가 나갔다", forbidden in h.keys)
            }
        }
    }

    @Test
    fun theProductionBasesAreHttpsAndExactlyTheTwoProviderHosts() {
        // 시험이 로컬 서버 주소를 넣는 바로 그 생성자의 기본값이 배포 앱이 쓰는 값이다(HandprintApp 은 기본값을 쓴다).
        val defaults = TileProxy(tmp.newFolder(), ua).bases
        assertEquals(
            mapOf(TileHost.OSM to "https://tile.openstreetmap.org", TileHost.TERRAIN to "https://s3.amazonaws.com"),
            defaults,
        )
        assertTrue(defaults.values.all { it.startsWith("https://") && it.removePrefix("https://").all { c -> c.isLowerCase() || c == '.' || c.isDigit() } })
        assertEquals(setOf(TileHost.OSM, TileHost.TERRAIN), defaults.keys)
    }

    @Test
    fun theResponseCarriesCorsHeadersAndTheServersContentType() {
        val r = proxy().handle(TileHost.OSM, "GET", "/1/0/0.png")
        assertEquals("image/png", r.mimeType)
        assertEquals("*", r.responseHeaders["Access-Control-Allow-Origin"])
        assertEquals(16, r.data.readBytes().size)
    }

    // 서버 캐시 헤더를 따르는 디스크 캐시(같은 타일을 두 번 받지 않기·조건부 요청)는 안드로이드 플랫폼의 HttpResponseCache 가 하는 일이라
    // Robolectric 의 JVM HttpURLConnection 으로는 시험할 수 없다. 에뮬레이터에서 「이미 본 날 다시 열기」의 요청 수로 확인한다(0.1-plan.md T9 트래픽 확인).

    @Test
    fun clearingTheCacheDeletesTheFolderAndLeavesTheCacheClosed() {
        val dir = tmp.newFolder()
        val p = TileProxy(dir, ua, mapOf(TileHost.OSM to "http://127.0.0.1:${server.address.port}", TileHost.TERRAIN to "http://127.0.0.1:${server.address.port}"))
        p.handle(TileHost.OSM, "GET", "/5/1/1.png").data.readBytes()
        java.io.File(dir, "synthetic-entry").also { it.parentFile!!.mkdirs() }.writeText("x")
        p.clearCache()
        assertNull("지운 뒤에는 캐시가 닫혀 있다", HttpResponseCache.getInstalled())
        assertFalse("캐시 폴더가 남지 않는다", dir.exists())
    }

    @Test
    fun optionsIsAnsweredWithoutTouchingTheNetwork() {
        val r = proxy().handle(TileHost.OSM, "OPTIONS", "/5/2/2.png")
        assertEquals(204, r.statusCode)
        assertEquals("*", r.responseHeaders["Access-Control-Allow-Origin"])
        assertTrue(seen.isEmpty())
    }

    @Test
    fun anHttpErrorIsPassedOnWithoutCountingAsOffline() {
        status = 429
        val p = proxy()
        repeat(5) { assertEquals(429, p.handle(TileHost.OSM, "GET", "/5/3/3.png").statusCode) }
        assertFalse(p.failing.value)
    }

    @Test
    fun threeConnectionFailuresInARowMeanOfflineAndOneSuccessClearsIt() {
        val dead = proxy(base = "http://127.0.0.1:1") // 아무도 듣지 않는 포트
        repeat(2) { assertEquals(504, dead.handle(TileHost.OSM, "GET", "/5/4/4.png").statusCode) }
        assertFalse(dead.failing.value)
        assertEquals(504, dead.handle(TileHost.TERRAIN, "GET", "/5/4/4.png").statusCode)
        assertTrue(dead.failing.value)
        dead.resetHealth()
        assertFalse(dead.failing.value)

        val live = proxy()
        val p = TileProxy(tmp.newFolder(), ua, mapOf(TileHost.OSM to "http://127.0.0.1:1", TileHost.TERRAIN to "http://127.0.0.1:${server.address.port}"))
        repeat(3) { p.handle(TileHost.OSM, "GET", "/5/4/4.png") }
        assertTrue(p.failing.value)
        p.handle(TileHost.TERRAIN, "GET", "/5/4/4.png").data.close()
        assertFalse(p.failing.value)
        live.clearCache()
    }
}
