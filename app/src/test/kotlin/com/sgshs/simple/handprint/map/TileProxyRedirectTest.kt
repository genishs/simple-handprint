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
            ex.responseHeaders.add("Location", "http://127.0.0.1:${b.address.port}/redirected.png")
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
        for (status in listOf(301, 302, 303, 307, 308)) {
            redirectStatus = status
            hitsOnA.clear()
            val p = proxyToA()
            for (host in TileHost.values()) {
                val r = p.handle(host, "GET", "/12/3490/1587.png")
                assertEquals("$status → ${host.name}", 502, r.statusCode)
                assertEquals(0, r.data.readBytes().size)
            }
            assertEquals("$status: A 는 두 번 받았다", 2, hitsOnA.size)
            assertTrue("$status: 다른 서버로 요청이 나갔다: $hitsOnB", hitsOnB.isEmpty())
        }
    }

    @Test
    fun aRedirectDoesNotCountTowardOfflineBecauseTheServerAnswered() {
        val p = proxyToA()
        repeat(5) { assertEquals(502, p.handle(TileHost.OSM, "GET", "/5/1/1.png").statusCode) }
        assertFalse("3xx 는 연결 실패가 아니다", p.failing.value)
        assertTrue(hitsOnB.isEmpty())
    }

    @Test
    fun aRedirectInBetweenDoesNotResetTheConnectionFailureCount() {
        // 못 받음 2번 + 리다이렉트(서버는 답함 = 연결됨, 세기를 0 으로 되돌린다) + 못 받음 2번: 연속 3번이 아니므로 오프라인이 아니다 — 3xx 가 「연결됨」으로 세어진다는 결정을 못 박는다.
        val dead = TileProxy(tmp.newFolder(), "ua", mapOf(TileHost.OSM to "http://127.0.0.1:1", TileHost.TERRAIN to "http://127.0.0.1:${a.address.port}"))
        repeat(2) { dead.handle(TileHost.OSM, "GET", "/5/2/2.png") }
        assertFalse(dead.failing.value)
        assertEquals(502, dead.handle(TileHost.TERRAIN, "GET", "/5/2/2.png").statusCode)
        repeat(2) { dead.handle(TileHost.OSM, "GET", "/5/2/2.png") }
        assertFalse(dead.failing.value)
        dead.handle(TileHost.OSM, "GET", "/5/2/2.png")
        assertTrue(dead.failing.value)
    }
}
