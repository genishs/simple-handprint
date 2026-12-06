package com.sgshs.simple.handprint.map

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 지도 캐시를 지우는 일. 「타일 캐시 지우기」와 「기기 안 데이터 전부 지우기」가 쓴다(시험은 가짜로 갈아 끼운다). */
fun interface MapCacheCleaner {
    fun clearMapCaches()
}

/**
 * 「본 지역」이 남는 곳 둘을 지운다(decisions.md 9절 「타일 캐시」): ① 앱의 타일 디스크 캐시(OSM·지형, [TileProxy.clearCache]),
 * ② WebView 의 HTTP 캐시·저장소(타일은 앱이 받으므로 보통 비어 있다 — 그래도 지운다)(`WebView.clearCache(true)`, `WebStorage.deleteAllData()`, 쿠키).
 *
 * 어느 스레드에서 불러도 된다. WebView 는 메인 스레드에서만 만지므로 메인으로 넘겨 끝나기를 기다린다(메인에서 부르면 바로 돈다).
 * WebView 를 한 번도 띄운 적 없는 기기에서는 WebView 를 새로 만들지 않는다(그 자료가 없다).
 */
class MapCaches(
    private val context: Context,
    private val tiles: TileProxy,
    /** 지울 때 쓰는 WebView 를 만드는 곳. 시험이 `clearCache` 호출을 세는 WebView 로 갈아 끼운다. */
    private val newWebView: (Context) -> WebView = { WebView(it) },
) : MapCacheCleaner {
    override fun clearMapCaches() {
        tiles.clearCache()
        if (!webViewEverUsed()) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            clearWebViewOnMain()
            return
        }
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                clearWebViewOnMain()
            } finally {
                done.countDown()
            }
        }
        done.await(WAIT_SECONDS, TimeUnit.SECONDS)
    }

    private fun clearWebViewOnMain() {
        try {
            val wv = newWebView(context.applicationContext)
            try {
                wv.clearCache(true)
                wv.clearFormData()
                wv.clearHistory()
            } finally {
                wv.destroy()
            }
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: RuntimeException) {
            // WebView 가 없거나 깨진 기기: 지울 자료도 없다.
        }
    }

    private fun webViewEverUsed(): Boolean {
        val data = context.applicationContext.dataDir
        return java.io.File(data, "app_webview").exists() || java.io.File(context.applicationContext.cacheDir, "WebView").exists()
    }

    private companion object {
        const val WAIT_SECONDS = 15L
    }
}
