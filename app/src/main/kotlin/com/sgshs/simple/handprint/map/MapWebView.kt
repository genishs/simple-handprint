package com.sgshs.simple.handprint.map

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/**
 * 지도 WebView 를 만드는 곳(decisions.md 9절). 보안 설정은 모두 여기에 모은다:
 * `WebViewAssetLoader` 로만 페이지를 서빙(`file://` 아님), 파일·콘텐츠 접근 끔, `addJavascriptInterface` 안 씀(앱과는 우리 출처에서만 받는 `WebMessageListener` 하나),
 * 다른 주소로의 이동 모두 막음, 콘솔 메시지를 logcat 에 넘기지 않음, WebView 의 UA 는 [MapConfig.userAgent].
 */
object MapWebViewFactory {
    /** 이 기기에서 지도 WebView 를 쓸 수 있는가(`WebMessageListener` 지원). 못 쓰면 지도 영역에 「이 기기에서는 지도를 그릴 수 없습니다」. */
    fun supported(): Boolean = try {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    } catch (_: RuntimeException) {
        false // WebView 구현이 없거나 깨진 기기
    }

    /** 못 만들면(WebView 가 없는 기기 등) `null`. 만든 WebView 는 이미 페이지 읽기를 시작했다. */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, userAgent: String, tiles: TileProxy, bridge: MapBridge, onRendererGone: () -> Unit): WebView? {
        if (!supported()) return null
        val wv = try {
            WebView(context)
        } catch (_: RuntimeException) {
            return null
        }
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            // 디버그 빌드에서만: 트래픽·렌더링 확인용 원격 디버깅. 배포 빌드는 켜지 않는다(decisions.md 9절 「로그」).
            WebView.setWebContentsDebuggingEnabled(true)
        }
        with(wv.settings) {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            @Suppress("DEPRECATION")
            databaseEnabled = false
            setGeolocationEnabled(false)
            safeBrowsingEnabled = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(false)
            setSupportMultipleWindows(false)
            textZoom = 100
            userAgentString = userAgent
        }
        wv.setBackgroundColor(BACKGROUND)
        val assets = WebViewAssetLoader.Builder()
            .setDomain(MapConfig.ASSET_HOST)
            .addPathHandler(MapConfig.ASSET_PATH_PREFIX, WebViewAssetLoader.AssetsPathHandler(context))
            .build()
        wv.webViewClient = MapWebViewClient(assets, tiles, onRendererGone)
        wv.webChromeClient = SilentChromeClient()
        WebViewCompat.addWebMessageListener(wv, BRIDGE_NAME, setOf(MapConfig.ASSET_ORIGIN), bridge)
        wv.loadUrl(MapConfig.PAGE_URL)
        return wv
    }

    /** 화면을 떠날 때. WebView 를 놓아 주고 페이지를 비운다. */
    fun release(wv: WebView) {
        wv.stopLoading()
        wv.webViewClient = WebViewClient()
        wv.removeAllViews()
        wv.destroy()
    }

    const val BRIDGE_NAME = "handprint"
    private const val BACKGROUND = 0xFF1B2733.toInt()
}

/**
 * 요청마다 길을 가른다([MapRequestPolicy]): assets 는 `WebViewAssetLoader`(+ CSP 헤더), OSM·지형 타일은 앱이 대신 받고([TileProxy]), 그 밖은 403.
 * 다른 주소로의 이동은 모두 막는다. 주소·좌표를 로그에 남기지 않는다.
 */
class MapWebViewClient(
    private val assets: WebViewAssetLoader,
    private val tiles: TileProxy,
    private val onRendererGone: () -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url
        return when (MapRequestPolicy.route(uri.scheme, uri.host, uri.path, request.method)) {
            MapRoute.ASSET -> assets.shouldInterceptRequest(uri)?.also { withCsp(it, uri) }
            MapRoute.OSM_TILE -> tiles.handle(TileHost.OSM, request.method, uri.path.orEmpty())
            MapRoute.TERRAIN_TILE -> tiles.handle(TileHost.TERRAIN, request.method, uri.path.orEmpty())
            MapRoute.PASS -> null
            MapRoute.BLOCK -> blocked()
        }
    }

    private fun withCsp(response: WebResourceResponse, uri: Uri) {
        if (uri.path != MapConfig.PAGE_PATH) return
        val headers = HashMap(response.responseHeaders ?: emptyMap())
        headers["Content-Security-Policy"] = MapConfig.contentSecurityPolicy()
        headers["X-Content-Type-Options"] = "nosniff"
        response.responseHeaders = headers
    }

    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onRendererGone()
        return true // 앱이 죽지 않게 한다. 지도 영역은 「그릴 수 없음」으로 바뀐다.
    }
}

/** 콘솔 메시지(네트워크 실패 메시지에는 타일 주소가 실릴 수 있다)를 logcat 에 넘기지 않는다. 디버그·배포 모두(decisions.md 9절 「로그」). */
private class SilentChromeClient : WebChromeClient() {
    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
}

/**
 * 앱과 지도 페이지 사이의 다리(`WebMessageListener`). 우리 출처(`https://appassets.androidplatform.net`)의 최상위 페이지가 보낸 것만 받는다.
 * 페이지가 `ready` 를 알리면 `init`, 그리고 쥐고 있던 그날 선·점을 보낸다. 페이지가 다시 읽혀도(`ready` 가 또 오면) 같은 순서로 다시 보낸다.
 * 형식은 [MapMessages].
 */
class MapBridge(
    private val noGl: Boolean = false,
    private val onStatus: (MapStatus) -> Unit = {},
    private val animationsEnabled: () -> Boolean = { ValueAnimator.areAnimatorsEnabled() },
) : WebViewCompat.WebMessageListener {
    private var reply: JavaScriptReplyProxy? = null
    private var day: MapDay? = null

    /** 그날 선·점을 쥐고(페이지가 아직 안 열렸으면 열릴 때) 보낸다. 안드로이드 「애니메이션 제거」면 즉시 이동한다(이동 시간 0). */
    fun setDay(day: MapDay) {
        this.day = day
        reply?.postMessage(MapMessages.day(day, instant = !animationsEnabled()))
    }

    /** 목록 항목 [index] 로 날아간다. 페이지가 아직 안 열렸으면 무시한다(항목은 그날을 읽은 뒤에야 누를 수 있다). */
    fun fly(index: Int) {
        reply?.postMessage(MapMessages.fly(index, instant = !animationsEnabled()))
    }

    override fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy) {
        if (!isMainFrame || !fromOurOrigin(sourceOrigin)) return
        when (val m = MapMessages.parse(message.data)) {
            FromPage.Ready -> {
                reply = replyProxy
                replyProxy.postMessage(MapMessages.init(noGl))
                day?.let { replyProxy.postMessage(MapMessages.day(it, instant = !animationsEnabled())) }
            }
            is FromPage.Status -> onStatus(m.status)
            null -> Unit
        }
    }

    private fun fromOurOrigin(origin: Uri): Boolean = origin.scheme == "https" && origin.host == MapConfig.ASSET_HOST && (origin.port == -1 || origin.port == 443)
}
