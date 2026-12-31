package com.sgshs.simple.handprint.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 앱 전체 흐름(0.1-plan.md T8 완료 기준 「합성 데이터로 모든 화면을 돌아다닐 때 오류 없음」): 진짜 앱 객체(DB·입구·저장소) 위에서
 * 외부 앱이 보낸 파일의 확인 → 가져오기 → 결과 → 달력 → 하루 → 가져오기 이력 → 정보 → 기기 안 데이터 전부 지우기를 화면으로 돈다.
 * JVM(Robolectric)과 에뮬레이터 둘 다 돈다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class AppFlowUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int, vararg args: Any) = app.getString(id, *args)

    @Before
    fun clean() {
        // 에뮬레이터에서는 앱 객체가 시험 사이에 이어진다: 이전 시험이 남긴 기록·상태를 비운다.
        app.importEntry.cancel()
        app.importEntry.dismiss()
        runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }
        app.importEntry.dismiss()
    }

    private fun waitForText(text: String, timeoutMs: Long = 60_000) {
        rule.waitUntil(timeoutMs) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForTag(tag: String, timeoutMs: Long = 60_000) {
        rule.waitUntil(timeoutMs) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun back() {
        rule.onNodeWithContentDescription(s(R.string.back_desc)).performClick()
    }

    private fun importAndClose(bytes: ByteArray) {
        val entry = app.importEntry
        assertTrue(entry.submit(BytesSource(bytes)))
        rule.waitUntil(60_000) { entry.state.value is ImportUiState.Ended }
        entry.dismiss()
        rule.waitForIdle()
    }

    /** 정보 화면에서 「전부 지우기」의 첫 확인을 열고, 「백업하지 않은 기록」 줄이 [warned] 대로인지 보고 닫는다. */
    private fun checkTheWipeWarning(warned: Boolean) {
        rule.onNodeWithTag("about-wipe").performScrollTo().performClick()
        waitForTag("wipe-step1-next")
        // 「마지막 백업」은 화면 밖에서 다시 읽힌다: 기대한 모양이 될 때까지 기다린다.
        rule.waitUntil(30_000) { rule.onAllNodesWithTag("wipe-unbacked").fetchSemanticsNodes().isNotEmpty() == warned }
        rule.onNodeWithText(s(R.string.wipe_cancel)).performClick()
    }

    @Test
    fun theWipeWarningFollowsRecordsAddedAfterTheLastBackup() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        val first = synthBytes(SyntheticConfig(days = 2)).first
        waitForText(s(R.string.home_empty))
        importAndClose(first)
        // 백업을 마친 것과 같은 표시를 남기고, 화면이 다시 읽게 변화 없는 재가져오기를 한 번 한다.
        runBlocking(Dispatchers.IO) { MetaStore(app.database).noteBackupHoldsAll(System.currentTimeMillis()) }
        importAndClose(first)
        waitForText(s(R.string.home_open_about))
        rule.onNodeWithText(s(R.string.home_open_about)).performScrollTo().performClick()
        waitForTag("about-wipe")

        checkTheWipeWarning(warned = false)
        importAndClose(synthBytes(SyntheticConfig(seed = 2, days = 5)).first)
        waitForTag("about-wipe")
        checkTheWipeWarning(warned = true)
    }

    @Test
    fun theWholeJourneyFromAFileSentByAnotherAppToWipingEverything() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        val entry = app.importEntry

        // 1. 처음엔 비어 있다
        waitForText(s(R.string.home_empty))

        // 2. 외부 앱이 파일을 보냈다: 확인 화면에서 멈추고 아무것도 읽지 않는다
        val (bytes, stats) = synthBytes(SyntheticConfig(days = 12))
        val source = BytesSource(bytes, displayName = "from-another-app.json")
        assertTrue(entry.propose(source))
        waitForText(s(R.string.confirm_title))
        rule.onNodeWithText(s(R.string.confirm_name, "from-another-app.json")).assertIsDisplayed()
        assertEquals("확인 전에는 열지 않는다", 0, source.opened)
        assertEquals("확인 전에는 DB 가 비어 있다", 0L, runBlocking(Dispatchers.IO) { app.database.visitDao().count() })

        // 3. 「가져오기」를 누르면 가져오고 결과를 보인다
        rule.onNodeWithText(s(R.string.confirm_go)).performClick()
        waitForText(s(R.string.result_title_done))
        rule.onNodeWithText(s(R.string.result_row_new, count(stats.uniqueVisits.toLong()), "*", "*").substringBefore("*"), substring = true).assertIsDisplayed()
        assertEquals(1, source.opened)
        val overview = runBlocking(Dispatchers.IO) { app.timeline.overview() }
        val lastDate = overview.lastDate!!
        assertTrue(overview.visits > 0)

        // 4. 「달력에서 보기」 → 달력(마지막 기록의 달)
        rule.onNodeWithText(s(R.string.result_open_calendar)).performClick()
        waitForTag("calendar-grid")
        waitForTag("day-$lastDate")
        // 점이 찍히려면 읽기가 끝나야 한다: 누를 수 있는 날이 생길 때까지 기다린다
        rule.waitUntil(60_000) { rule.onAllNodes(hasClickAction().and(hasTestTag("day-$lastDate"))).fetchSemanticsNodes().isNotEmpty() }

        // 5. 기록 있는 날을 눌러 하루 화면
        rule.onNodeWithTag("day-$lastDate").performClick()
        waitForTag("day-summary")
        rule.waitUntil(60_000) { rule.onAllNodesWithTag("day-list").fetchSemanticsNodes().isNotEmpty() }

        // 6. 뒤로 → 달력 → 뒤로 → 홈(가진 기록)
        back()
        waitForTag("calendar-grid")
        back()
        waitForText(s(R.string.home_summary_title))

        // 7. 설정 → 가져오기 이력: 방금 가져온 한 줄
        rule.onNodeWithTag("home-settings").performScrollTo().performClick()
        waitForTag("settings-history")
        rule.onNodeWithTag("settings-history").performScrollTo().performClick()
        waitForText(s(R.string.history_status_done))
        rule.onNodeWithText("from-another-app.json").assertIsDisplayed()
        back()
        waitForTag("settings-history")
        back()
        waitForText(s(R.string.home_summary_title))

        // 8. 정보 → 전부 지우기(확인 두 번)
        rule.onNodeWithText(s(R.string.home_open_about)).performScrollTo().performClick()
        waitForTag("about-version")
        rule.onNodeWithTag("about-wipe").performScrollTo().performClick()
        waitForTag("wipe-step1-next")
        rule.onNodeWithTag("wipe-step1-next").performClick()
        waitForTag("wipe-step2-go")
        rule.onNodeWithTag("wipe-step2-go").performClick()

        // 9. 지운 뒤 확인 결과가 보이고, 확인을 누르면 정보 화면으로 돌아온다
        waitForText(s(R.string.wipe_done_title))
        rule.onNodeWithText(s(R.string.wipe_done_clean)).assertIsDisplayed()
        assertEquals(ImportUiState.Ended::class, entry.state.value::class)
        rule.onNodeWithText(s(R.string.import_ok)).performClick()
        waitForTag("about-version")
        runBlocking(Dispatchers.IO) {
            assertEquals(0L, app.database.visitDao().count())
            assertEquals(0L, app.database.importRecordDao().count())
            assertEquals(0, app.originalCopies.fileCount())
        }

        // 10. 홈으로 돌아가면 비어 있다
        back()
        waitForText(s(R.string.home_empty))
    }

    @Test
    fun theAboutScreenOpensFeedbackAndTheNoticesAndComesBack() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForText(s(R.string.home_empty))
        rule.onNodeWithText(s(R.string.home_open_about)).performScrollTo().performClick()
        waitForTag("about-version")
        rule.onNodeWithTag("about-feedback").performScrollTo().performClick()
        waitForTag("feedback-open")
        back()
        waitForTag("about-version")
        rule.onNodeWithTag("about-licenses").performScrollTo().performClick()
        waitForTag("licenses-list")
        back()
        waitForTag("about-version")
    }

    @Test
    fun cancelingAtTheConfirmScreenReturnsToWhereTheUserWas() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForText(s(R.string.home_empty))
        rule.onNodeWithText(s(R.string.home_open_about)).performScrollTo().performClick()
        waitForTag("about-version")

        val source = BytesSource(synthBytes(SyntheticConfig(days = 3)).first, displayName = "x.json")
        assertTrue(app.importEntry.propose(source))
        waitForText(s(R.string.confirm_title))
        rule.onNodeWithText(s(R.string.confirm_cancel)).performClick()
        // 확인 화면이 닫히고 원래 있던 정보 화면이 남아 있다
        waitForTag("about-version")
        assertEquals(0, source.opened)
        assertEquals(ImportUiState.Idle, app.importEntry.state.value)
        assertEquals(0L, runBlocking(Dispatchers.IO) { app.database.visitDao().count() })
    }

    @Test
    fun aFileThatIsNotATimelineShowsAGuidanceScreenAndLeavesTheDatabaseAlone() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForText(s(R.string.home_empty))
        assertTrue(app.importEntry.submit(BytesSource("just some words".toByteArray(), displayName = "notes.txt")))
        waitForText(s(R.string.import_not_json))
        rule.onNodeWithText(s(R.string.result_title_problem)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.import_ok)).performClick()
        waitForText(s(R.string.home_empty))
        assertEquals(0L, runBlocking(Dispatchers.IO) { app.database.importRecordDao().count() })
    }

    @Test
    fun aSecondFileSentWhileOneIsWaitingForConfirmationReplacesIt() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForText(s(R.string.home_empty))
        val bytes = synthBytes(SyntheticConfig(days = 3)).first
        assertTrue(app.importEntry.propose(BytesSource(bytes, displayName = "first.json")))
        waitForText(s(R.string.confirm_name, "first.json"))
        assertTrue(app.importEntry.propose(BytesSource(bytes, displayName = "second.json")))
        waitForText(s(R.string.confirm_name, "second.json"))
        rule.onNodeWithText(s(R.string.confirm_cancel)).performClick()
        waitForText(s(R.string.home_empty))
    }

    @Test
    fun theExportGuideOpensFromTheHomeLinkAndFromTheEmptyHomeAndBackReturnsHome() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForText(s(R.string.home_empty))
        // 빈 홈의 입구는 카드의 버튼 하나뿐이다(아래 링크는 숨긴다)
        rule.onAllNodesWithTag("home-export-guide").assertCountEquals(0)
        rule.onNodeWithTag("home-empty-guide").performScrollTo().performClick()
        waitForText(s(R.string.guide_title))
        rule.onNodeWithText(s(R.string.guide_intro)).assertIsDisplayed()
        back()
        waitForText(s(R.string.home_empty))
        // 기록이 생기면 가져오기 아래의 링크로 간다
        assertTrue(app.importEntry.submit(BytesSource(synthBytes(SyntheticConfig(days = 3)).first)))
        waitForText(s(R.string.result_title_done))
        rule.onNodeWithText(s(R.string.import_ok)).performScrollTo().performClick()
        waitForText(s(R.string.home_summary_title))
        rule.onNodeWithTag("home-export-guide").performScrollTo().performClick()
        waitForText(s(R.string.guide_title))
        back()
        waitForText(s(R.string.home_summary_title))
    }

    @Test
    fun whatTheAppDoesOpensFromAllThreePlacesAndLeadsToTheExportGuide() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForText(s(R.string.home_empty))

        // 길 1: 빈 홈의 단추. 여기서 안내로 갔다가 뒤로 오면 설명 화면이다
        rule.onNodeWithTag("home-empty-what").performScrollTo().performClick()
        waitForTag("what-headline")
        rule.onNodeWithTag("what-guide").performScrollTo().performClick()
        waitForText(s(R.string.guide_title))
        back()
        waitForTag("what-guide")
        back()
        waitForText(s(R.string.home_empty))

        // 길 2: 정보 화면
        rule.onNodeWithText(s(R.string.home_open_about)).performScrollTo().performClick()
        waitForTag("about-version")
        rule.onNodeWithTag("about-what").performScrollTo().performClick()
        waitForTag("what-headline")
        back()
        waitForTag("about-version")
        back()
        waitForText(s(R.string.home_empty))

        // 길 3: 기록이 있는 홈
        assertTrue(app.importEntry.submit(BytesSource(synthBytes(SyntheticConfig(days = 3)).first, displayName = "x.json")))
        waitForText(s(R.string.result_title_done))
        rule.onNodeWithText(s(R.string.import_ok)).performClick()
        waitForTag("home-what")
        rule.onNodeWithTag("home-what").performScrollTo().performClick()
        waitForTag("what-headline")
        back()
        waitForText(s(R.string.home_summary_title))
    }
}
