package com.sgshs.simple.handprint.map

import android.net.http.HttpResponseCache
import android.webkit.WebResourceResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 앱이 대신 받는 타일의 제공자 둘. */
enum class TileHost { OSM, TERRAIN }

/**
 * 지도 타일을 **앱이 대신 받는다**(decisions.md 9절 「OSM 타일 정책 대응」·「WebView 요청의 다른 헤더」). WebView 가 두 타일 호스트로 내는 요청은 모두 가로채 여기로 온다 —
 * 그래서 **WebView 자신은 네트워크로 나가지 않고**(assets 만 읽는다), 두 제공자에게 가는 헤더는 우리가 정한 것뿐이다.
 *
 * - **헤더는 `User-Agent`([MapConfig.userAgent])와 `Accept` 둘만 우리가 쓴다.** Referer·`Origin`·`X-Requested-With`·Client Hints(`Sec-CH-UA*`)·`Accept-Language`·쿠키는 붙지 않는다
 *   (WebView 가 직접 보내면 붙는다 — T9 트래픽 확인에서 지형 요청으로 확인했다). `Cache-Control: no-cache` 류도 보내지 않는다(OSM 정책 3.2).
 *   플랫폼이 붙이는 것은 `Host`·`Connection`·`Accept-Encoding: gzip` 뿐이다.
 * - **리다이렉트(3xx)는 따라가지 않는다**: 502 로 답하고, 오프라인 세기에는 넣지 않는다(서버는 답했다). 이유는 decisions.md 9절 「리다이렉트」.
 * - 디스크 캐시(`HttpResponseCache`, 상한 [CACHE_MAX_BYTES], 두 제공자 합계)가 서버 캐시 헤더(`Cache-Control`·`Expires`·`ETag`·`Last-Modified`)를 따르고,
 *   만료된 타일은 조건부 요청으로 확인한다. 미리 받기·오프라인 보관은 없다: 화면이 부른 타일만 받는다. 만료를 무시하고 붙잡는 설정(`max-stale`·`only-if-cached`)도 쓰지 않는다.
 * - 돌려주는 응답에 CORS 헤더를 붙인다(페이지는 가짜 출처 `https://appassets.androidplatform.net` 에서 연다).
 * - **주소·좌표를 로그에 남기지 않는다.** 실패는 개수만 센다([failing]).
 *
 * 참고: `HttpResponseCache.install` 은 프로세스 전체의 `HttpURLConnection` 기본 캐시가 된다. 스토어 등록 뒤 드라이브 통신을 넣을 때 그 요청이 이 캐시를 타지 않는지 확인한다.
 */
class TileProxy(
    private val cacheDir: File,
    private val userAgent: String,
    /** 제공자별 주소(스킴+호스트). 배포 앱은 기본값 — **둘 다 `https://` 의 정해진 호스트** — 을 쓴다. 시험만 로컬 서버 주소를 넣는다. */
    internal val bases: Map<TileHost, String> = DEFAULT_BASES,
) {
    private val lock = Any()
    private var consecutiveFailures = 0
    private val _failing = MutableStateFlow(false)

    /** 연달아 [FAILING_AFTER] 번 못 받았으면 `true`(연결이 안 되는 것으로 본다). 한 번이라도 받으면 `false`. HTTP 오류 응답(429 등)은 연결 문제가 아니라 세지 않는다. */
    val failing: StateFlow<Boolean> get() = _failing

    /** [path] 는 이미 [MapRequestPolicy] 를 통과한 타일 경로다. 블로킹이므로 WebView 의 요청 스레드에서만 부른다. */
    fun handle(host: TileHost, method: String, path: String): WebResourceResponse {
        if (method.equals("OPTIONS", ignoreCase = true)) return empty(204, "No Content")
        ensureCache()
        return try {
            fetch(host, path)
        } catch (_: IOException) {
            recordResult(connected = false)
            empty(504, "Gateway Timeout")
        } catch (_: RuntimeException) {
            // 안드로이드가 던지는 잡다한 런타임 예외로 WebView 요청 스레드가 죽지 않게 한다. 메시지엔 주소가 있을 수 있어 담지 않는다.
            recordResult(connected = false)
            empty(502, "Bad Gateway")
        }
    }

    private fun fetch(host: TileHost, path: String): WebResourceResponse {
        val conn = URL(bases.getValue(host) + path).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = false
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.useCaches = true
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("Accept", "image/png,image/*;q=0.8")
        val code = conn.responseCode
        // 서버가 답했으니 연결은 된 것이다 — 3xx 도 HTTP 오류(429 등)와 같이 「오프라인」 세기에 넣지 않는다(decisions.md 9절 「리다이렉트」).
        recordResult(connected = true)
        if (code in 300..399) {
            // 따라가지 않는다: 타일 서버의 정상 응답에 리다이렉트는 없고, 따라가면 앱이 정한 헤더(User-Agent)를 들고 모르는 호스트로 나가게 된다.
            // WebResourceResponse 는 3xx 상태를 거부하므로(생성자가 던진다) 우연히 502 가 되던 것을 여기서 일부러 502 로 답한다. Location 값은 보지도 로그에 남기지도 않는다.
            conn.disconnect()
            return empty(502, "Bad Gateway")
        }
        if (code != HttpURLConnection.HTTP_OK) {
            val reason = conn.responseMessage?.takeIf { it.isNotBlank() } ?: "Error"
            conn.disconnect()
            return empty(code, reason)
        }
        val type = conn.contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() } ?: "image/png"
        val body = object : FilterInputStream(conn.inputStream) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    conn.disconnect()
                }
            }
        }
        return WebResourceResponse(type, null, 200, "OK", corsHeaders(), body)
    }

    /** 지도를 새로 띄울 때: 지난번의 연결 실패 기록을 버린다. */
    fun resetHealth() {
        synchronized(lock) {
            consecutiveFailures = 0
            _failing.value = false
        }
    }

    private fun recordResult(connected: Boolean) {
        synchronized(lock) {
            consecutiveFailures = if (connected) 0 else consecutiveFailures + 1
            _failing.value = consecutiveFailures >= FAILING_AFTER
        }
    }

    private fun ensureCache() {
        synchronized(lock) {
            if (HttpResponseCache.getInstalled() != null) return
            try {
                HttpResponseCache.install(cacheDir, CACHE_MAX_BYTES)
            } catch (_: IOException) {
                // 캐시 없이도 받아 온다.
            }
        }
    }

    /**
     * 디스크 캐시를 비운다(「지도 캐시 지우기」·「기기 안 데이터 전부 지우기」). 캐시를 닫고 파일을 지우며, 다음 요청 때 새로 연다.
     * 닫은 채 두므로 지운 직후 캐시 폴더에 저널 파일 같은 것이 남지 않는다.
     */
    fun clearCache() {
        synchronized(lock) {
            try {
                HttpResponseCache.getInstalled()?.delete()
            } catch (_: IOException) {
                // 아래에서 폴더를 직접 지운다.
            }
            cacheDir.deleteRecursively()
        }
    }

    private fun empty(status: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", status, reason, corsHeaders(), ByteArrayInputStream(ByteArray(0)))

    private fun corsHeaders(): MutableMap<String, String> = hashMapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "GET, OPTIONS",
    )

    companion object {
        internal val DEFAULT_BASES: Map<TileHost, String> = mapOf(
            TileHost.OSM to "https://${MapConfig.OSM_HOST}",
            TileHost.TERRAIN to "https://${MapConfig.TERRAIN_HOST}",
        )

        /** 두 제공자 합계(OSM 배경 + 지형). 지형 타일이 PNG 한 장 수십~백 KB 라 OSM 쪽만 50MB 로 잡으면 지형이 밀어낸다. */
        const val CACHE_MAX_BYTES = 100L * 1024 * 1024
        const val FAILING_AFTER = 3
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
    }
}
