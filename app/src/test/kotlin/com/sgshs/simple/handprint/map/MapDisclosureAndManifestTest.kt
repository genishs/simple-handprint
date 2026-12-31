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
    fun theFirstNoticeSaysWhereTheMapComesFromAndWhatGoesThere() {
        // 첫 안내는 짧게 말한다: 두 곳, 지도로 본 지역, 접속 주소, 앱 이름. 자세한 것은 정보 화면과 README 에 있다.
        val text = context.getString(R.string.map_notice_body)
        for (part in listOf("OpenStreetMap", "AWS", "지도로 본 지역", "접속 주소(IP)", "앱 이름", "가져온 기록은 보내지 않습니다")) {
            assertTrue("첫 안내에 「$part」: $text", text.contains(part))
        }
    }

    @Test
    fun theAboutScreenSaysEverythingThatGoesToTheProviders() {
        // README 「데이터 처리 방식」: 타일 번호, 접속 IP, 앱 이름·버전과 이 레포 주소. 실제 UA 는 MapConfig.userAgent.
        assertEquals("simple-handprint/0.1.1 (+https://github.com/genishs/simple-handprint)", MapConfig.userAgent("0.1.1"))
        val text = context.getString(R.string.about_map_body)
        for (part in listOf("타일 번호", "접속 주소(IP)", "앱 이름·버전과 소스 주소", "simple-handprint, ${MapConfig.REPO_URL}")) {
            assertTrue("정보 화면에 「$part」: $text", text.contains(part))
        }
        // 자리표시 글자가 그대로 보이지 않는다.
        assertTrue(text, !text.contains("<버전>"))
    }
}
