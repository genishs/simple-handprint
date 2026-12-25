package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

    @Test
    fun theTitleAndTheSixSectionTitlesAreHeadingsAndComeWithTheirText() {
        show()
        rule.onNodeWithText(s(R.string.what_title)).assertIsDisplayed().assert(isHeading) // 제목은 스크롤 밖 머리줄에 있다
        shown(R.string.what_headline)
        for (title in listOf(R.string.what_1_title, R.string.what_2_title, R.string.what_3_title, R.string.what_4_title, R.string.what_5_title, R.string.what_6_title)) {
            shown(title).assert(isHeading)
        }
        for (body in listOf(R.string.what_1_body, R.string.what_2_step2, R.string.what_2_step3, R.string.what_2_after, R.string.what_4_private, R.string.what_4_no_server, R.string.what_4_originals)) {
            shown(body)
        }
        rule.onNodeWithText(context.getString(R.string.what_2_step1, s(R.string.app_name))).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theUntouchedTimelineTheBackupAndTheConsentSentencesAreOnTheScreen() {
        show()
        rule.onNodeWithTag("what-untouched").performScrollTo()
        shown(R.string.what_3_copy_only)
        shown(R.string.what_3_wipe)
        shown(R.string.what_3_location)
        shown(R.string.what_5_now)
        shown(R.string.what_5_next)
        shown(R.string.what_6_goal)
        shown(R.string.what_6_copy)
        shown(R.string.what_6_consent)
        // 문구 자체도 못 박는다: 약속이 바뀌거나 지워지면 알아챈다
        assertEquals("구글 타임라인은 그대로 두고, 사본만 따로 간직합니다.", s(R.string.what_headline))
        assertTrue(s(R.string.what_3_copy_only).contains("구글 타임라인을 고치거나 지우지 않습니다"))
        assertTrue(s(R.string.what_5_now).contains("지금은 이 폰 안에만 보관합니다"))
        assertTrue(s(R.string.what_5_next).contains("예정입니다"))
        // 6번은 목표로만 말하고, 구글 타임라인은 그대로이며, 새 데이터를 다루는 기능은 동의 뒤에만 켠다
        assertTrue(s(R.string.what_6_goal).contains("목표입니다"))
        assertTrue(s(R.string.what_6_copy).contains("구글 타임라인은 그대로입니다"))
        assertTrue(s(R.string.what_6_consent).contains("동의하신 경우에만 켭니다"))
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
