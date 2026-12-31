package com.sgshs.simple.handprint.ui

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 정보 화면의 바깥 링크(0.3 T6): 처리방침 주소, 의견 설문 주소, 브라우저가 없을 때. 링크 여는 함수를 바꿔 끼워 실제 브라우저는 열지 않는다. */
@RunWith(AndroidJUnit4::class)
class AboutLinksUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int) = context.getString(id)

    private val opened = ArrayList<String>()

    private fun showAbout(hasBrowser: Boolean, onFeedback: () -> Unit = {}, onLicenses: () -> Unit = {}) {
        rule.setContent {
            AppTheme {
                AboutContent(
                    "0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, onOpenFeedback = onFeedback, onOpenLicenses = onLicenses,
                    openLink = { opened.add(it); hasBrowser },
                )
            }
        }
    }

    private fun showFeedback(hasBrowser: Boolean) {
        rule.setContent { AppTheme { FeedbackScreen(onBack = {}, openLink = { opened.add(it); hasBrowser }) } }
    }

    private fun clipboardText(): String? {
        var text: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            text = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        }
        return text
    }

    @Test
    fun thePrivacyButtonOpensThePublishedAddress() {
        showAbout(hasBrowser = true)
        rule.onNodeWithTag("about-privacy").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("https://genishs.github.io/adrddday-privacy/simplehandprint-privacy.html"), opened)
        rule.onAllNodesWithTag("link-url").assertCountEquals(0)
    }

    @Test
    fun withoutABrowserTheAddressIsShownAsTextAndCanBeCopied() {
        showAbout(hasBrowser = false)
        rule.onNodeWithTag("about-privacy").performScrollTo().performClick()
        rule.onNodeWithTag("link-url").assertTextEquals(PRIVACY_POLICY_URL)
        rule.onNodeWithText(s(R.string.no_browser_body)).assertIsDisplayed()
        rule.onAllNodesWithTag("link-copied").assertCountEquals(0)
        rule.onNodeWithTag("link-copy").performClick()
        rule.onNodeWithTag("link-copied").assertIsDisplayed()
        assertEquals(PRIVACY_POLICY_URL, clipboardText())
        rule.onNodeWithTag("link-close").performClick()
        rule.onAllNodesWithTag("link-url").assertCountEquals(0)
    }

    @Test
    fun theFeedbackAndNoticeButtonsGoToTheirScreens() {
        var feedback = 0
        var licenses = 0
        showAbout(hasBrowser = true, onFeedback = { feedback++ }, onLicenses = { licenses++ })
        rule.onNodeWithTag("about-feedback").performScrollTo().performClick()
        rule.onNodeWithTag("about-licenses").performScrollTo().performClick()
        assertEquals(1, feedback)
        assertEquals(1, licenses)
        assertEquals("화면을 옮길 뿐 아직 아무것도 열지 않는다", emptyList<String>(), opened)
    }

    @Test
    fun theFeedbackScreenSaysNotToAttachRecordsBeforeAnythingIsOpened() {
        showFeedback(hasBrowser = true)
        assertEquals("내 위치 기록이나 지도 화면은 붙이지 마세요.", s(R.string.feedback_warning))
        rule.onNodeWithText(s(R.string.feedback_warning)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.feedback_body)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(s(R.string.feedback_prefilled)).performScrollTo().assertIsDisplayed()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun eachTapOpensTheFormWithAFreshReceiptNumberAndNothingElseAboutThePhone() {
        showFeedback(hasBrowser = true)
        repeat(3) { rule.onNodeWithTag("feedback-open").performScrollTo().performClick() }
        assertEquals(3, opened.size)
        val receipts = opened.map { Uri.parse(it).getQueryParameter(FeedbackLink.ENTRY_RECEIPT) }
        assertEquals("누를 때마다 다르다: $receipts", 3, receipts.toSet().size)
        for (url in opened) {
            val uri = Uri.parse(url)
            assertEquals(
                setOf("usp", FeedbackLink.ENTRY_APP, FeedbackLink.ENTRY_VERSION, FeedbackLink.ENTRY_ANDROID, FeedbackLink.ENTRY_RECEIPT),
                uri.queryParameterNames,
            )
            assertEquals("심플 손자취", uri.getQueryParameter(FeedbackLink.ENTRY_APP))
        }
        assertNotEquals(opened[0], opened[1])
    }

    @Test
    fun withoutABrowserTheFormAddressIsShownAsText() {
        showFeedback(hasBrowser = false)
        rule.onNodeWithTag("feedback-open").performScrollTo().performClick()
        rule.onNodeWithTag("link-url").assertTextEquals(opened.single())
        rule.onNodeWithTag("link-copy").performClick()
        assertEquals(opened.single(), clipboardText())
    }
}
