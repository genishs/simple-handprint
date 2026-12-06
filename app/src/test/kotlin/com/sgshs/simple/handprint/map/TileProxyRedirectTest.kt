package com.sgshs.simple.handprint.map

import android.net.http.HttpResponseCache
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 타일 대리 요청은 리다이렉트를 따라가지 않는다(decisions.md 9절 「리다이렉트」). 로컬 서버 둘: A 는 어떤 요청이든 B 로 보낸다.
 * B 는 요청을 받으면 성공 응답을 주므로, **따라가면 B 가 요청을 받고 결과가 200 이 된다** — 둘 다 이 시험이 잡는다.
 */
@RunWith(AndroidJUnit4::class)
class TileProxyRedirectTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var a: HttpServer
    private lateinit var b: HttpServer
    private val hitsOnA = CopyOnWriteArrayList<String>()
    private val hitsOnB = CopyOnWriteArrayList<String>()
    private var redirectStatus = 302

    /**
     * 3xx 전체를 훑는다: 범위를 좁히는 변경(`301..399`, `300..307`, `300..399` 의 한쪽 끝을 줄임)이 잡히도록 양 끝(300·399)과 경계(307·308)를 모두 넣는다.
     * 300(Multiple Choices)·304(Not Modified)·305/306 도 3xx 라서 리다이렉트처럼 따라가지 않고 「연결됨」으로 센다.
     */
    private val allThreeXx = listOf(300, 301, 302, 303, 304, 305, 306, 307, 308, 399)

    /** 3xx 응답이 가져선 안 되는 것: 리다이렉트 대상(B 의 주소·포트·경로)이나 `Location` 계열 머리글이 응답의 어느 곳에도 없다. */
    private fun assertNothingFromTheRedirectLeaksInto(r: android.webkit.WebResourceResponse, context: String) {
        val forbiddenNames = listOf("location", "refresh", "link", "redirect")
        val leaked = ArrayList<String>()
        for ((name, value) in r.responseHeaders.orEmpty()) {
            if (forbiddenNames.any { name.contains(it, ignoreCase = true) }) leaked += "머리글 이름 $name"
            if (value.contains("redirected", ignoreCase = true) || value.contains("127.0.0.1") || value.contains(b.address.port.toString())) leaked += "머리글 값 $name=$value"
        }
        val visibleText = listOf(r.reasonPhrase, r.mimeType, r.encoding).joinToString("|")
        if (visibleText.contains("redirected", ignoreCase = true) || visibleText.contains("127.0.0.1") || visibleText.contains(b.address.port.toString())) leaked += "상태 문구·형식 $visibleText"
        assertTrue("$context: 리다이렉트 값이 새어 나왔다: $leaked", leaked.isEmpty())
        // 앱이 정한 것만: CORS 머리글 둘뿐이고 상태 문구는 고정이다
        assertEquals(context, setOf("Access-Control-Allow-Origin", "Access-Control-Allow-Methods"), r.responseHeaders.keys)
        assertEquals(context, "Bad Gateway", r.reasonPhrase)
        assertEquals(0, r.data.readBytes().size)
    }

    @Before
    fun setUp() {
        HttpResponseCache.getInstalled()?.delete()
        b = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        b.createContext("/") { ex ->
            hitsOnB += ex.requestURI.path
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, 3)
            ex.responseBody.use { it.write(byteArrayOf(1, 2, 3)) }
        }
        b.start()
        a = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        a.createContext("/") { ex ->
            hitsOnA += ex.requestURI.path
            // 서버 A 는 리다이렉트 대상을 여러 머리글에 싣는다(`Location` 과, 그 값에서 파생될 수 있는 다른 이름들).
            val target = "http://127.0.0.1:${b.address.port}/redirected.png"
            ex.responseHeaders.add("Location", target)
            ex.responseHeaders.add("Content-Location", target)
            ex.responseHeaders.add("Refresh", "0; url=$target")
            ex.responseHeaders.add("Link", "<$target>; rel=canonical")
            ex.responseHeaders.add("X-Redirect-Target", target)
            ex.sendResponseHeaders(redirectStatus, -1)
            ex.close()
        }
        a.start()
    }

    @After
    fun tearDown() {
        a.stop(0)
        b.stop(0)
        HttpResponseCache.getInstalled()?.delete()
    }

    private fun proxyToA(): TileProxy {
        val base = "http://127.0.0.1:${a.address.port}"
        return TileProxy(tmp.newFolder(), MapConfig.userAgent("0.1.1"), mapOf(TileHost.OSM to base, TileHost.TERRAIN to base))
    }

    @Test
    fun aRedirectIsNeverFollowedAndIsAnsweredWith502ForEveryRedirectStatus() {
        for (status in allThreeXx) {
            redirectStatus = status
            hitsOnA.clear()
            val p = proxyToA()
            for (host in TileHost.values()) {
                val r = p.handle(host, "GET", "/12/3490/1587.png")
                assertEquals("$status → ${host.name}", 502, r.statusCode)
                assertNothingFromTheRedirectLeaksInto(r, "$status → ${host.name}")
            }
            assertEquals("$status: A 는 두 번 받았다", 2, hitsOnA.size)
            assertTrue("$status: 다른 서버로 요청이 나갔다: $hitsOnB", hitsOnB.isEmpty())
        }
    }

    @Test
    fun everyThreeXxStatusCountsAsConnectedNotOffline() {
        // 3xx 는 연결 실패가 아니다(서버가 답했다). 300 과 308·399 까지 모두: 범위를 좁히면(`301..399`·`300..307`) 그 상태가 연결 실패로 세어져 여기서 실패한다.
        for (status in allThreeXx) {
            redirectStatus = status
            val p = proxyToA()
            repeat(5) { assertEquals("$status", 502, p.handle(TileHost.OSM, "GET", "/5/1/1.png").statusCode) }
            assertFalse("$status 는 연결 실패가 아니다", p.failing.value)
        }
        assertTrue(hitsOnB.isEmpty())
    }

    @Test
    fun aRedirectInBetweenResetsTheConnectionFailureCountForEveryThreeXxStatus() {
        // 못 받음 2번 + 리다이렉트(서버는 답함 = 연결됨, 세기를 0 으로 되돌린다) + 못 받음 2번: 연속 3번이 아니므로 오프라인이 아니다 — 3xx 가 「연결됨」으로 세어진다는 결정을 못 박는다.
        // 300·308·399 도 같다(범위를 좁히면 그 상태가 세기를 되돌리지 못해 오프라인이 된다).
        for (status in allThreeXx) {
            redirectStatus = status
            val dead = TileProxy(tmp.newFolder(), "ua", mapOf(TileHost.OSM to "http://127.0.0.1:1", TileHost.TERRAIN to "http://127.0.0.1:${a.address.port}"))
            repeat(2) { dead.handle(TileHost.OSM, "GET", "/5/2/2.png") }
            assertFalse("$status", dead.failing.value)
            assertEquals("$status", 502, dead.handle(TileHost.TERRAIN, "GET", "/5/2/2.png").statusCode)
            repeat(2) { dead.handle(TileHost.OSM, "GET", "/5/2/2.png") }
            assertFalse("$status: 3xx 가 세기를 되돌렸으니 연속 3번이 아니다", dead.failing.value)
            dead.handle(TileHost.OSM, "GET", "/5/2/2.png")
            assertTrue("$status", dead.failing.value)
        }
    }
}
