package com.sgshs.simple.handprint.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File

/** 오픈소스 고지의 글과 바깥 주소(0.3 T6). 화면 없이 확인하는 것: 글이 빠짐없이 나뉘는지, 설문 주소에 무엇이 들어가는지, 브라우저가 없는 기기. */
@RunWith(AndroidJUnit4::class)
class NoticesAndLinksTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun raw(id: Int) = app.resources.openRawResource(id).use { it.readBytes().decodeToString() }
    private fun asset(path: String) = app.assets.open(path).use { it.readBytes().decodeToString() }

    private fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun theWholeApacheTextIsShownAndOnlyItsLineBreaksChange() {
        val text = raw(R.raw.license_apache_2_0)
        val blocks = textBlocks(text, reflow = true)
        assertEquals(words(text), blocks.flatMap { words(it) })
        assertTrue(text.contains("Version 2.0, January 2004"))
        assertTrue(text.contains("END OF TERMS AND CONDITIONS"))
        assertTrue(text.contains("limitations under the License."))
        assertTrue("조각이 여럿이라 보이는 것만 그린다(${blocks.size})", blocks.size > 20)
    }

    @Test
    fun theCesiumLicenceFileIsShownWholeFromTheOneCopyInTheAssets() {
        val text = asset(CESIUM_LICENSE_ASSET)
        val blocks = textBlocks(text)
        assertEquals(words(text), blocks.flatMap { words(it) })
        assertTrue("조각이 작다", blocks.all { it.lines().size <= 30 })
        assertTrue(blocks.size > 50)
        // 두 벌을 두지 않는다: 앱 소스의 자원·assets 가운데 이 파일 하나뿐이다
        val copies = File("src/main").walkTopDown().filter { it.isFile && it.length() == File("src/main/assets/$CESIUM_LICENSE_ASSET").length() && it.readBytes().contentEquals(File("src/main/assets/$CESIUM_LICENSE_ASSET").readBytes()) }.toList()
        assertEquals(1, copies.size)
    }

    @Test
    fun everyNoticeLineHasANameAndALicenceWhoseTextIsInTheApp() {
        val libraries = parseOssLibraries(raw(R.raw.oss_libraries))
        assertTrue(libraries.size >= 10)
        assertTrue(libraries.all { it.name.isNotBlank() && it.license == "Apache-2.0" })
        assertEquals("이름이 겹치지 않는다", libraries.size, libraries.map { it.name }.toSet().size)
    }

    @Test
    fun theFormAddressCarriesExactlyTheFourValues() {
        val url = Uri.parse(FeedbackLink.url("심플 손자취", "1.2.3 (4)", androidRelease = "15", receipt = "FB-0101-ABCD"))
        assertEquals("docs.google.com", url.host)
        assertEquals("https", url.scheme)
        assertEquals(
            mapOf(
                "usp" to "pp_url",
                "entry.922463102" to "심플 손자취",
                "entry.1100377854" to "1.2.3 (4)",
                "entry.1570171565" to "Android 15",
                "entry.1352207067" to "FB-0101-ABCD",
            ),
            url.queryParameterNames.associateWith { url.getQueryParameter(it) },
        )
        assertFalse("기기 모델 칸은 채우지 않는다", url.queryParameterNames.contains("entry.280934564"))
        val real = FeedbackLink.url("심플 손자취", "1.2.3 (4)")
        for (leak in listOf(Build.MODEL, Build.MANUFACTURER, Build.DEVICE, Build.ID, Build.FINGERPRINT)) {
            if (leak.isNotBlank() && leak != "unknown") assertFalse("$leak 가 주소에 있다: $real", Uri.decode(real).contains(leak, ignoreCase = true))
        }
    }

    @Test
    fun receiptNumbersAreRandomAndHaveTheBoardsShape() {
        val numbers = List(20) { FeedbackLink.newReceiptNumber() }
        assertTrue(numbers.toString(), numbers.all { it.matches(Regex("FB-\\d{4}-[A-HJ-NP-Z2-9]{4}")) })
        assertTrue("겹치지 않는다: $numbers", numbers.toSet().size >= 19)
    }

    @Test
    fun aPhoneWithoutABrowserGetsAFalseInsteadOfACrash() {
        assertTrue(openInBrowser(app, PRIVACY_POLICY_URL))
        shadowOf(app).checkActivities(true)
        assertFalse(openInBrowser(app, PRIVACY_POLICY_URL))
    }

    @Test
    fun thePrivacyAddressIsWrittenInOnePlaceOnly() {
        val hits = File("src/main").walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
            .flatMap { file -> Regex("simplehandprint-privacy").findAll(if (file.extension == "kt") SourceScan.stripComments(file.readText()) else file.readText()).map { file.name } }
            .toList()
        assertEquals(listOf("ExternalLinks.kt"), hits)
    }
}
