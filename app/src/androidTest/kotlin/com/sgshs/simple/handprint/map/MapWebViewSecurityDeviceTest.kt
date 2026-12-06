package com.sgshs.simple.handprint.map

import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 지도 WebView 의 보안 설정이 **실제 WebView 에서** 지켜지는가(decisions.md 9절). JVM(Robolectric)에는 WebView 구현이 없어 에뮬레이터에서만 돈다.
 *
 * 인터넷은 쓰지 않는다: 타일 대리 요청은 아무도 듣지 않는 로컬 포트로 보낸다(요청은 실패할 뿐이다). 페이지는 앱 assets 에서 읽는다. 값은 합성이다.
 * 어느 설정이든 바꾸면(허용으로, 반환값 `false` 로, CSP 를 없애) 이 시험이 깨져야 한다 — 변이 확인 결과는 PR 에 적는다.
 */
@RunWith(AndroidJUnit4::class)
class MapWebViewSecurityDeviceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ua = MapConfig.userAgent("0.1.1")
    private val dead = mapOf(TileHost.OSM to "http://127.0.0.1:1", TileHost.TERRAIN to "http://127.0.0.1:1")
    private lateinit var tiles: TileProxy

    @Before
    fun setUp() {
        tiles = TileProxy(File(ctx.cacheDir, "webview-security-test-tiles"), ua, dead)
    }

    @After
    fun tearDown() {
        tiles.clearCache()
    }

    private fun request(url: String, method: String = "GET") = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = method
        override fun getRequestHeaders(): MutableMap<String, String> = hashMapOf()
    }

    /** 메인 스레드에서 돌리고 결과를 돌려준다. 안에서 던진 것(단언 실패)은 시험 스레드로 다시 던진다 — 메인에서 그냥 던지면 앱이 죽어 시험 전체가 끊긴다. */
    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        inst.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun createOnMain(bridge: MapBridge = MapBridge()): WebView {
        val wv = onMain { MapWebViewFactory.create(ctx, ua, tiles, bridge) {} }
        assertNotNull("이 기기에서 지도 WebView 를 만들 수 있어야 한다", wv)
        return wv!!
    }

    private fun releaseOnMain(wv: WebView) = onMain { MapWebViewFactory.release(wv) }

    /** 페이지에서 식을 돌린다. 결과는 JSON 으로 감싸인 문자열(`"object"` 처럼 따옴표 포함). */
    private fun js(wv: WebView, expr: String): String {
        val latch = CountDownLatch(1)
        var out = "null"
        onMain { wv.evaluateJavascript(expr) { out = it ?: "null"; latch.countDown() } }
        assertTrue("JS 가 돌아오지 않았다: $expr", latch.await(15, TimeUnit.SECONDS))
        return out
    }

    private fun waitFor(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            if (condition()) return
            Thread.sleep(200)
        }
        throw AssertionError("시간 안에 이루어지지 않았다: $what")
    }

    /** 지도 페이지를 실제로 띄우고(CesiumJS 가 로드될 때까지) 시험을 돌린다. 타일 요청은 모두 실패한다. */
    private fun withLoadedMapPage(block: (WebView) -> Unit) {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        var wv: WebView? = null
        try {
            scenario.onActivity { act ->
                wv = MapWebViewFactory.create(act, ua, tiles, MapBridge()) {}
                act.addContentView(wv, ViewGroup.LayoutParams(800, 800))
            }
            assertNotNull("WebView", wv)
            val w = wv!!
            // 페이지 스크립트가 CSP 아래에서 돌아 Cesium 이 올라올 때까지(소프트웨어 GPU 라 그림은 기다리지 않는다).
            waitFor(90_000, "지도 페이지의 Cesium 로드") { js(w, "typeof Cesium") == "\"object\"" }
            block(w)
        } finally {
            wv?.let { w -> scenario.onActivity { MapWebViewFactory.release(w) } }
            scenario.close()
        }
    }

    @Test
    fun theWebViewSettingsAreLockedDown() {
        val w = createOnMain()
        try {
            val s = onMain { w.settings }
            assertTrue(onMain { s.javaScriptEnabled }) // 지도 페이지는 JS 로 돈다
            assertFalse("allowFileAccess", onMain { s.allowFileAccess })
            assertFalse("allowContentAccess", onMain { s.allowContentAccess })
            @Suppress("DEPRECATION")
            assertFalse("allowFileAccessFromFileURLs", onMain { s.allowFileAccessFromFileURLs })
            @Suppress("DEPRECATION")
            assertFalse("allowUniversalAccessFromFileURLs", onMain { s.allowUniversalAccessFromFileURLs })
            assertEquals("mixedContentMode", WebSettings.MIXED_CONTENT_NEVER_ALLOW, onMain { s.mixedContentMode })
            assertFalse("domStorageEnabled", onMain { s.domStorageEnabled })
            assertFalse("safeBrowsingEnabled", onMain { s.safeBrowsingEnabled })
            assertFalse("supportMultipleWindows", onMain { s.supportMultipleWindows() })
            assertFalse("javaScriptCanOpenWindowsAutomatically", onMain { s.javaScriptCanOpenWindowsAutomatically })
            assertEquals("User-Agent 는 앱이 정한 값", ua, onMain { s.userAgentString })
        } finally {
            releaseOnMain(w)
        }
    }

    @Test
    fun everyNavigationIsRefusedByTheWiredClient() {
        val w = createOnMain()
        try {
            val client = onMain { w.webViewClient }
            for (url in listOf(
                "https://example.com/", "http://example.com/", "https://tile.openstreetmap.org/1/2/3.png", "https://api.cesium.com/v1/assets",
                MapConfig.PAGE_URL, "https://appassets.androidplatform.net/assets/other", "file:///etc/hosts", "content://com.android.contacts/contacts",
                "intent://scan/#Intent;scheme=zxing;end", "javascript:void(0)", "data:text/html,<p>x</p>", "mailto:a@example.com",
            )) {
                assertTrue("이동을 막지 않았다: $url", client.shouldOverrideUrlLoading(w, request(url)))
            }
        } finally {
            releaseOnMain(w)
        }
    }

    @Test
    fun thePageResponseCarriesTheExactCspAndEveryOtherHostIsForbidden() {
        val w = createOnMain()
        try {
            val client = onMain { w.webViewClient }
            val page = client.shouldInterceptRequest(w, request(MapConfig.PAGE_URL))
            assertNotNull("페이지 응답", page)
            assertEquals(200, page!!.statusCode)
            val csp = page.responseHeaders["Content-Security-Policy"]
            assertNotNull("페이지 응답에 CSP 헤더가 있어야 한다", csp)
            assertEquals(MapConfig.contentSecurityPolicy(), csp)
            assertTrue(csp!!.startsWith("default-src 'none';"))
            assertFalse("넓은 출처가 CSP 에 들어갔다: $csp", csp.contains(" https: ") || csp.contains(" https:;") || csp.contains(" * ") || csp.contains(" http:"))
            assertEquals("nosniff", page.responseHeaders["X-Content-Type-Options"])
            // 허용 목록 밖은 네트워크로 나가기 전에 403(타일 호스트의 http·다른 호스트·assets 의 다른 폴더·상위 경로).
            for (url in listOf(
                "https://example.com/", "https://api.cesium.com/v1/assets", "https://assets.ion.cesium.com/x", "http://tile.openstreetmap.org/1/2/3.png",
                "https://appassets.androidplatform.net/assets/other", "https://appassets.androidplatform.net/assets/map/../AndroidManifest.xml",
            )) {
                assertEquals(url, 403, client.shouldInterceptRequest(w, request(url))?.statusCode)
            }
        } finally {
            releaseOnMain(w)
        }
    }

    @Test
    fun theRunningPageEnforcesTheCspAndCannotLeaveOrOpenWindows() {
        withLoadedMapPage { w ->
            // ① CSP 가 실제로 걸려 있다: `script-src` 에 `'unsafe-inline'` 이 없으므로 끼워 넣은 인라인 스크립트는 돌지 않고, 위반 이벤트가 온다.
            js(w, "(function(){window.__v=0;window.__inline=0;document.addEventListener('securitypolicyviolation',function(){window.__v++});" +
                "var s=document.createElement('script');s.textContent='window.__inline=1';document.head.appendChild(s);return 'ok'})()")
            waitFor(10_000, "CSP 위반 이벤트") { js(w, "String(window.__v)").trim('"').toInt() >= 1 }
            assertEquals("CSP 가 막아야 할 인라인 스크립트가 돌았다", "0", js(w, "String(window.__inline)").trim('"'))
            // ② 새 창은 열리지 않는다.
            assertEquals("null", js(w, "String(window.open('https://example.com/'))").trim('"'))
            // ③ 페이지가 스스로 다른 주소로 이동하려 해도 이동하지 않는다(shouldOverrideUrlLoading).
            js(w, "location.href='https://example.com/nav'")
            Thread.sleep(3_000)
            val url = onMain { w.url }
            assertEquals("다른 주소로 이동했다", MapConfig.PAGE_URL, url)
        }
    }

    @Test
    fun consoleMessagesNeverReachLogcat() {
        val marker = "SILENT-${System.nanoTime()}"
        // 직접 불러 본다: true = 「처리했다」(WebView 가 기본으로 logcat 에 남기지 않는다).
        val w = createOnMain()
        try {
            val chrome = onMain { w.webChromeClient }
            val handled = chrome!!.onConsoleMessage(ConsoleMessage("m-$marker", "synthetic.js", 1, ConsoleMessage.MessageLevel.ERROR))
            assertTrue("콘솔 메시지를 logcat 에 넘기지 않아야 한다(true 를 돌려준다)", handled)
        } finally {
            releaseOnMain(w)
        }
        // 실제 페이지가 낸 콘솔 메시지도 logcat 에 없다. 대조군: 같은 WebView 의 기본 클라이언트는 같은 방식으로 남는다 — 그렇지 않으면 이 검사가 아무것도 못 보는 것이다.
        val control = "CONTROL-${System.nanoTime()}"
        val plain = onMain {
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                webChromeClient = WebChromeClient()
                loadDataWithBaseURL("https://appassets.androidplatform.net/", "<html><script>console.error('$control')</script></html>", "text/html", "utf-8", null)
            }
        }
        try {
            withLoadedMapPage { page ->
                js(page, "console.error('$marker'); console.log('$marker'); 'ok'")
                Thread.sleep(2_000)
                val log = logcat()
                assertTrue("대조군이 logcat 에 보이지 않아 이 검사를 믿을 수 없다(logcat 크기·필터 확인)", log.contains(control))
                assertFalse("페이지의 콘솔 메시지가 logcat 에 남았다", log.contains(marker))
            }
        } finally {
            // 단언이 실패해도 대조군 WebView 를 남기지 않는다(다음 시험에 끌고 가지 않는다).
            onMain { plain.destroy() }
        }
    }

    /** 이 앱 프로세스가 남긴 logcat 전부(앱은 자기 로그만 읽을 수 있다). */
    private fun logcat(): String {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "raw"))
        return p.inputStream.bufferedReader().use { it.readText() }.also { p.waitFor() }
    }
}
