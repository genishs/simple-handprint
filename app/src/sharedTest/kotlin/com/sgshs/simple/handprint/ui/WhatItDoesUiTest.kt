package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 「이 앱이 하는 일」 화면(0.1-plan.md T9d). 글로만 된 화면이라 확인할 것은 핵심 문장이 빠지지 않는지, 제목이 heading 인지,
 * 안내로 가는 단추와 뒤로가 반응하는지다. JVM(Robolectric)과 에뮬레이터 둘 다 돈다.
 */
@RunWith(AndroidJUnit4::class)
class WhatItDoesUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int) = context.getString(id)

    private fun show(onBack: () -> Unit = {}, onGuide: () -> Unit = {}) {
        rule.setContent { AppTheme { WhatItDoesScreen(onBack, onGuide) } }
    }

    private fun shown(@StringRes id: Int) = rule.onNodeWithText(s(id)).performScrollTo().assertIsDisplayed()

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private val bodies = listOf(R.string.what_1_body, R.string.what_2_body, R.string.what_3_body, R.string.what_4_body, R.string.what_5_body, R.string.what_6_body)
    private val details = listOf(
        R.string.what_more_again, R.string.what_more_merge, R.string.what_more_location, R.string.what_more_private,
        R.string.what_more_originals, R.string.what_more_uninstall, R.string.what_more_backup_contents,
        R.string.what_more_drive, R.string.what_more_photo,
    )

    private fun state(@StringRes id: Int) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, s(id))
    private fun assertCollapsed() {
        rule.onNodeWithTag("what-more").assert(state(R.string.what_more_state_closed))
        details.forEach { rule.onAllNodesWithText(s(it)).assertCountEquals(0) }
    }

    @Test
    fun theTitleAndTheSixSectionTitlesAreHeadingsAndComeWithTheirText() {
        show()
        rule.onNodeWithText(s(R.string.what_title)).assertIsDisplayed().assert(isHeading) // 제목은 스크롤 밖 머리줄에 있다
        shown(R.string.what_headline)
        for (title in listOf(R.string.what_1_title, R.string.what_2_title, R.string.what_3_title, R.string.what_4_title, R.string.what_5_title, R.string.what_6_title)) {
            shown(title).assert(isHeading)
        }
        bodies.forEach { shown(it) }
    }

    @Test
    fun thePromisesAreWordedExactly() {
        // 문구를 못 박는다: 약속이 바뀌거나 지워지면 알아챈다
        assertEquals("구글 타임라인은 그대로, 사본만 간직합니다.", s(R.string.what_headline))
        assertEquals("건드리지 않습니다. 이 앱에서 기록을 지워도 구글 타임라인은 그대로입니다.", s(R.string.what_3_body))
        assertEquals("이 폰 안에 있습니다. 개발자는 볼 수 없습니다. 백업 파일을 만들면 직접 고른 곳에도 저장됩니다. 지도를 켜면, 지도로 본 지역은 지도를 내주는 곳에 전달됩니다.", s(R.string.what_4_body))
        assertEquals("기록도 함께 사라집니다. 백업 파일을 만들어 드라이브처럼 폰 밖에 두세요. 새 폰에서 그 파일을 열면 되살아납니다.", s(R.string.what_5_body))
        assertEquals("앱을 지우면 앱 안의 기록도 지워집니다. 지우기 전에 백업 파일을 열어 확인하세요.", s(R.string.what_more_uninstall))
        assertEquals("백업 파일에는 기록과 붙인 이름만 담깁니다. 지도 설정과 가져온 원본 파일의 사본은 담기지 않습니다.", s(R.string.what_more_backup_contents))
        assertEquals("쌓이기만 하던 발자취에 사진과 이야기를 더해, 추억과 생명을 불어넣겠습니다. 새로운 데이터를 다루는 기능은 먼저 설명하고, 동의하신 경우에만 켭니다.", s(R.string.what_6_body))
        assertEquals("같은 기록은 두 번 쌓이지 않습니다. 구글에서 내용이 바뀐 기록은 새 내용으로 바뀝니다.", s(R.string.what_more_merge))
        assertTrue(s(R.string.what_more_drive).contains("예정입니다"))
        assertTrue(s(R.string.what_more_photo).contains("목표입니다"))
    }

    @Test
    fun theDetailsStartCollapsedAndOpenAndCloseWithTheStateSpoken() {
        show()
        assertCollapsed()
        rule.onNodeWithTag("what-more").performScrollTo().performClick()
        rule.onNodeWithTag("what-more").assert(state(R.string.what_more_state_open))
        details.forEach { shown(it) }
        rule.onNodeWithTag("what-more").performScrollTo().performClick()
        assertCollapsed()
    }

    @Test
    fun theDetailsCanBeOpenedAndClosedWithTheAccessibilityActions() {
        show()
        rule.onNodeWithTag("what-more").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
        rule.onNodeWithTag("what-more").performSemanticsAction(SemanticsActions.Expand)
        shown(R.string.what_more_again)
        rule.onNodeWithTag("what-more").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
        rule.onNodeWithTag("what-more").performSemanticsAction(SemanticsActions.Collapse)
        assertCollapsed()
    }

    @Test
    fun theOpenDetailsStayOpenWhenTheScreenIsRecreated() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent { AppTheme { WhatItDoesScreen({}, {}) } }
        rule.onNodeWithTag("what-more").performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("what-more").assert(state(R.string.what_more_state_open))
        shown(R.string.what_more_again)
    }

    @Test
    fun theGuideButtonAndTheBackButtonReact() {
        var guide = 0
        var back = 0
        show(onBack = { back++ }, onGuide = { guide++ })
        rule.onNodeWithTag("what-guide").performScrollTo().performClick()
        assertEquals(1, guide)
        rule.onNodeWithContentDescription(s(R.string.back_desc)).performClick()
        assertEquals(1, back)
    }
}
