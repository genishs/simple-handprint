package com.sgshs.simple.handprint.map

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 약속과 실제가 같은가(decisions.md 9절 「WebView 의 Google 통신」·「타일 요청이 드러내는 것」): ① 병합된 manifest 의 WebView 설정 둘, ② 앱 안 안내 문구가 실제로 나가는 User-Agent 를 빠짐없이 말하는가.
 */
@RunWith(AndroidJUnit4::class)
class MapDisclosureAndManifestTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private val meta
        get() = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData

    @Test
    fun theWebViewDoesNotReportDiagnosticsToGoogle() {
        val m = meta
        assertTrue("MetricsOptOut 항목이 있어야 한다", m.containsKey("android.webkit.WebView.MetricsOptOut"))
        assertEquals(true, m.getBoolean("android.webkit.WebView.MetricsOptOut", false))
    }

    @Test
    fun safeBrowsingIsExplicitlyOff() {
        val m = meta
        assertTrue("EnableSafeBrowsing 항목이 있어야 한다(없으면 기본값 켬)", m.containsKey("android.webkit.WebView.EnableSafeBrowsing"))
        assertEquals(false, m.getBoolean("android.webkit.WebView.EnableSafeBrowsing", true))
    }

    @Test
    fun bothMapNoticesSayThatTheRepoAddressGoesToTheProvidersAndNotJustTheAppNameAndVersion() {
        // README 「데이터 처리 방식」: 「앱 이름·버전과 이 레포 주소」(화면에서는 「이 앱의 공개 주소」). 실제 UA 는 MapConfig.userAgent.
        assertEquals("simple-handprint/0.1.1 (+https://github.com/genishs/simple-handprint)", MapConfig.userAgent("0.1.1"))
        for (id in listOf(R.string.map_notice_body, R.string.about_map_body)) {
            val text = context.getString(id)
            assertTrue("앱 이름·버전과 공개 주소: $text", text.contains("앱 이름·버전과 이 앱의 공개 주소"))
        }
        // 정보 화면은 UA 문자열 자체도 보인다.
        assertTrue(context.getString(R.string.about_map_body).contains("+${MapConfig.REPO_URL}"))
    }
}
