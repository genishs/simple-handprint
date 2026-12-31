package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 내보내기 안내 화면(0.1-plan.md T9b). 구글 화면 캡처·로고 없이 글로만 안내하므로, 확인할 것은 **문구가 빠짐없이 있는지**와
 * 「위치 설정 열기」·도움말·뒤로 버튼이 반응하는지다. JVM(Robolectric)과 에뮬레이터 둘 다 돈다.
 */
@RunWith(AndroidJUnit4::class)
class ExportGuideUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int) = context.getString(id)

    private fun show(
        onBack: () -> Unit = {},
        open: () -> SettingsLauncher.Result = { SettingsLauncher.Result.LOCATION_SETTINGS },
        help: () -> Unit = {},
    ) {
        rule.setContent { AppTheme { ExportGuideContent(onBack, open, help) } }
    }

    private fun shown(@StringRes id: Int) = rule.onNodeWithText(s(id)).performScrollTo().assertIsDisplayed()

    /** 앱 이름 자리(`%1$s`)가 있는 문구: 앱 이름을 넣어 만든 문구. */
    private fun s2(@StringRes id: Int) = context.getString(id, s(R.string.app_name))

    @Test
    fun method1IsSavingIntoThisAppAndMethod2IsTheOtherRoute() {
        show()
        val appName = s(R.string.app_name)
        // 방법 1 이 방법 2 보다 먼저, 앱 이름이 문구에 들어가 있고, 두 번째부터 저장 화면이 이 앱에서 열린다는 말과 ☰ 메뉴 안내가 있다
        rule.onNodeWithTag("guide-method-1").performScrollTo().assertIsDisplayed()
        shown(R.string.guide_method1_title)
        rule.onNodeWithText(s2(R.string.guide_method1_steps)).performScrollTo().assertIsDisplayed()
        shown(R.string.guide_method1_next_time)
        rule.onNodeWithTag("guide-method-2").performScrollTo().assertIsDisplayed()
        shown(R.string.guide_method1_note)
        shown(R.string.guide_method2_title)
        shown(R.string.guide_step2_save)
        val steps = s2(R.string.guide_method1_steps)
        assertTrue("앱 이름이 들어가야 한다", steps.contains("「$appName」"))
        assertTrue("☰ 메뉴 안내", steps.contains("☰"))
        assertTrue("확인 화면의 「열기」를 눌러야 한다", steps.contains("「열기」"))
        assertTrue("두 번째부터 이 앱에서 열린다", s(R.string.guide_method1_next_time).contains("두 번째부터"))
        assertTrue("저장만으로 가져오지 않는다", s(R.string.guide_method1_note).contains("저장만으로는 아무것도 가져오지 않습니다"))
        // 순서: 방법 1 이 위
        val y1 = rule.onNodeWithTag("guide-method-1").fetchSemanticsNode().boundsInRoot.top
        val y2 = rule.onNodeWithTag("guide-method-2").fetchSemanticsNode().boundsInRoot.top
        assertTrue(y1 < y2)
    }

    @Test
    fun theGuideGivesBothMenuPathsTheEnglishNameAndSaysMenusDiffer() {
        show()
        rule.onNodeWithText(s(R.string.guide_title)).assertIsDisplayed() // 제목은 스크롤 밖 머리줄에 있다
        shown(R.string.guide_menu_note)
        // 방법 A(공식 도움말의 길)와 방법 B(일부 폰·옛 판)
        shown(R.string.guide_path_a_title)
        shown(R.string.guide_path_a_steps)
        shown(R.string.guide_path_a_english)
        shown(R.string.guide_path_b_title)
        shown(R.string.guide_path_b_steps)
        // 문구 자체도 못 박는다: 확인된 메뉴 이름이 바뀌거나 지워지면 알아챈다
        assertEquals("설정 → 위치 → 위치 서비스 → 타임라인 → 「타임라인 데이터 내보내기」", s(R.string.guide_path_a_steps))
        assertEquals("설정 → 위치 정보 → (맨 아래) 타임라인 → 「타임라인 데이터 내보내기」", s(R.string.guide_path_b_steps))
        assertTrue(s(R.string.guide_path_a_english).contains("Export Timeline data"))
    }

    @Test
    fun theGuideExplainsSavingSharingAndTheGoogleSideTipsWithoutInventingMenuPaths() {
        show()
        shown(R.string.guide_step2_save)
        rule.onNodeWithText(s2(R.string.guide_step2_share)).performScrollTo().assertIsDisplayed()
        shown(R.string.guide_tip_autodelete_title)
        shown(R.string.guide_tip_autodelete_body)
        shown(R.string.guide_tip_backup_title)
        shown(R.string.guide_tip_backup_body)
        shown(R.string.guide_tip_menu_note)
        shown(R.string.guide_no_restore)
        // 자동 삭제·구글 백업의 정확한 메뉴 경로는 확인하지 못했다 — 화살표 경로(→)는 확인된 두 길(A·B)에만 있어야 한다
        for (id in listOf(R.string.guide_tip_autodelete_body, R.string.guide_tip_backup_body, R.string.guide_tip_menu_note, R.string.guide_no_restore)) {
            assertFalse("확인하지 못한 메뉴 경로를 적었다: ${s(id)}", s(id).contains("→"))
        }
        // 「되돌려 넣을 수 없다」는 말이 분명하다
        assertTrue(s(R.string.guide_no_restore).contains("되돌려 넣을 수 없습니다"))
    }

    @Test
    fun openLocationSettingsCallsTheLauncherAndStaysQuietWhenItWorks() {
        var opened = 0
        show(open = { opened++; SettingsLauncher.Result.LOCATION_SETTINGS })
        rule.onNodeWithTag("guide-open-settings").performScrollTo().performClick()
        assertEquals(1, opened)
        rule.onAllNodesWithTag("guide-settings-failed").assertCountEquals(0)
    }

    @Test
    fun whenNoSettingsScreenCanBeOpenedAMessageSaysSo() {
        show(open = { SettingsLauncher.Result.FAILED })
        rule.onAllNodesWithTag("guide-settings-failed").assertCountEquals(0)
        rule.onNodeWithTag("guide-open-settings").performScrollTo().performClick()
        shown(R.string.guide_open_settings_failed)
    }

    @Test
    fun theHelpLinkAndTheBackButtonReact() {
        var help = 0
        var back = 0
        show(onBack = { back++ }, help = { help++ })
        rule.onNodeWithTag("guide-help").performScrollTo().performClick()
        assertEquals(1, help)
        rule.onNodeWithContentDescription(s(R.string.back_desc)).performClick()
        assertEquals(1, back)
    }

    @Test
    fun theHelpAddressIsTheOfficialFixedOne() {
        assertEquals("https://support.google.com/gmm/answer/6235133", EXPORT_HELP_URL)
    }
}
