package com.sgshs.simple.handprint.importer

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri

/**
 * 공유 시트(`ACTION_SEND`)·「다른 앱으로 열기」(`ACTION_VIEW`)로 들어온 인텐트에서 가져올 파일의 URI 를 꺼낸다(decisions.md 8절).
 *
 * **들어오는 인텐트는 아무 앱이나 보낼 수 있다 — 아무것도 믿지 않는다.**
 * - `content://` 만 받는다. `file://`(경로를 사칭해 앱이 읽을 수 있는 다른 파일을 가리킬 수 있다)·`http(s)`·그 밖의 스킴은 버린다.
 * - 인텐트 필터가 MIME 을 걸러 주지만 필터는 안전장치가 아니다(누구든 필터를 건너뛰고 이 액티비티를 이름으로 부를 수 있다). 그래서 여기서 다시 거른다.
 * - 여러 개(`ACTION_SEND_MULTIPLE`)는 받지 않는다. 잘못된 종류의 extra 로 앱이 죽지 않는다(예외는 삼키고 「없음」으로 본다).
 * - URI·이름·extra 를 로그에 남기지 않는다.
 *
 * 이 함수는 URI 를 **열지 않는다.** 열기·내용 확인은 [ImportEntry] 가 IO 스레드에서 한다.
 */
object IncomingIntent {
    /** 가져올 URI. 이 앱이 받을 인텐트가 아니거나 URI 가 안전하지 않으면 `null`. */
    fun uriOf(intent: Intent?): Uri? {
        if (intent == null) return null
        val uri = try {
            when (intent.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> streamOf(intent) ?: clipUriOf(intent.clipData)
                else -> null
            }
        } catch (_: RuntimeException) {
            // 잘못 꾸려진 Parcelable·번들(BadParcelableException 등) — 값이 섞일 수 있어 메시지는 버린다.
            null
        }
        return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && !it.authority.isNullOrEmpty() }
    }

    private fun streamOf(intent: Intent): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") (intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri)

    private fun clipUriOf(clip: ClipData?): Uri? = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).uri else null
}
