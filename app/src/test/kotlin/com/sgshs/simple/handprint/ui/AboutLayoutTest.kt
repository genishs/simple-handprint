package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 정보·의견 보내기·오픈소스 고지·브라우저 없음 대화상자의 배치(0.3 T6): 320dp 에서 글꼴 2.0, 낮은 가로 화면, 어두운 화면에서
 * **모든 단추에 닿고 단추의 글이 잘리지 않는다.** 글자 폭을 실제로 재는 그래픽 모드를 쓴다([DayScreenLayoutTest] 방식).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutLayoutTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun show(fontScale: Float, content: @Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { AppTheme { content() } }
        }
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.assertFullyVisible(name: String): SemanticsNodeInteraction {
        assertIsDisplayed()
        val node = fetchSemanticsNode()
        assertEquals("$name 가로가 잘렸다", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals("$name 세로가 잘렸다", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
        return this
    }

    /** 단추 안의 글이 줄임표·넘침 없이 다 그려진다. */
    private fun assertTextFits(tag: String) {
        val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text).and(hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true)
        val count = texts.fetchSemanticsNodes().size
        assertTrue("$tag: 글이 없다", count > 0)
        for (i in 0 until count) {
            val node = texts[i]
            val seen = node.fetchSemanticsNode()
            val results = ArrayList<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val r = results.single()
            for (line in 0 until r.lineCount) {
                assertTrue("$tag ${line}번째 줄이 넘쳤다", r.getLineRight(line) - r.getLineLeft(line) <= seen.size.width + 1f)
                assertFalse("$tag 줄임표", r.isLineEllipsized(line))
            }
            assertTrue("$tag 아래가 잘렸다", r.getLineBottom(r.lineCount - 1) <= seen.size.height + 1f)
        }
    }

    private fun assertButtonReachable(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertFullyVisible(tag).assertHeightIsAtLeast(40.dp)
        assertTextFits(tag)
    }

    private fun about() {
        show(2f) { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, openLink = { false }) }
        for (tag in listOf("about-privacy", "about-more", "about-what", "about-feedback", "about-licenses", "about-clear-tiles", "about-wipe")) assertButtonReachable(tag)
    }

    private fun feedback() {
        show(2f) { FeedbackScreen(onBack = {}, openLink = { false }) }
        assertButtonReachable("feedback-open")
    }

    private fun licenses() {
        show(2f) { LicensesScreen(onBack = {}) }
        for (tag in listOf("about-osm-copyright", "about-osm-fixthemap")) {
            rule.onNodeWithTag("licenses-list").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertFullyVisible(tag).assertHeightIsAtLeast(40.dp)
            assertTextFits(tag)
        }
    }

    private fun dialog() {
        show(2f) { NoBrowserDialog(FeedbackLink.url("심플 손자취", "0.0.0 (1)"), onDismiss = {}) }
        for (tag in listOf("link-copy", "link-close")) {
            rule.onNodeWithTag(tag).assertFullyVisible(tag).assertHeightIsAtLeast(40.dp)
            assertTextFits(tag)
        }
        // 글 영역이 몇 줄은 보여야 주소를 읽을 수 있다(제목이 자리를 다 차지하면 안 된다).
        rule.onNodeWithTag("link-text").assertHeightIsAtLeast(120.dp)
        rule.onNodeWithTag("link-url").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("link-copy").performClick()
        rule.onNodeWithTag("link-copied").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("link-close").assertFullyVisible("link-close")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port")
    fun aboutOnANarrowScreenWithTheLargestFont() = about()

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun aboutInLandscapeWithTheLargestFont() = about()

    @Test @Config(qualifiers = "w320dp-h640dp-port-night")
    fun aboutInTheDark() = about()

    @Test @Config(qualifiers = "w320dp-h640dp-port")
    fun feedbackOnANarrowScreenWithTheLargestFont() = feedback()

    @Test @Config(qualifiers = "w640dp-h360dp-land-night")
    fun feedbackInLandscapeInTheDark() = feedback()

    @Test @Config(qualifiers = "w320dp-h640dp-port-night")
    fun noticesOnANarrowDarkScreenWithTheLargestFont() = licenses()

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun noticesInLandscapeWithTheLargestFont() = licenses()

    @Test @Config(qualifiers = "w320dp-h640dp-port")
    fun theNoBrowserDialogOnANarrowScreenWithTheLargestFont() = dialog()

    @Test @Config(qualifiers = "w640dp-h320dp-land-night")
    fun theNoBrowserDialogInLandscape() = dialog()
}
