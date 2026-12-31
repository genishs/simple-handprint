package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.importer.ImportUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.GregorianCalendar

/** 홈의 배치와 백업 카드, 설정의 묶음, 전부 지우기의 추가 줄(0.2-plan.md T6). 값은 전부 합성이다. */
@RunWith(AndroidJUnit4::class)
class HomeAndSettingsUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private val records = Overview(12, 8, 300, 20250301, 20250305, null)
    private val empty = Overview(0, 0, 0, null, null, null)

    /** 올해의 어느 날 한낮(폰의 시간대). */
    private val thisYear = GregorianCalendar().apply { set(get(GregorianCalendar.YEAR), 0, 15, 12, 0) }.timeInMillis
    private val longAgo = GregorianCalendar(2021, 11, 25, 12, 0).timeInMillis

    private fun dayLabel(utcMs: Long) = backupDayLabel(context, utcMs)

    private class Calls {
        val list = ArrayList<String>()
    }

    private fun home(
        overview: () -> Load<Overview>,
        lastBackup: () -> LastBackup?,
        calls: Calls = Calls(),
        leftBehind: ImportUiState.Leavable? = null,
    ) = rule.setContent {
        AppTheme {
            HomeScreen(
                overview = overview(),
                onPickFile = { calls.list += "pick" },
                onOpenCalendar = { calls.list += "calendar" },
                onOpenSettings = { calls.list += "settings" },
                onOpenAbout = { calls.list += "about" },
                onOpenExportGuide = { calls.list += "guide" },
                onOpenWhatItDoes = { calls.list += "what" },
                lastBackup = lastBackup(),
                onMakeBackup = { calls.list += "backup" },
                onRestoreBackup = { calls.list += "restore" },
                leftBehind = leftBehind,
                onReturnToWork = { calls.list += "return" },
            )
        }
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()

    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    @Test
    fun theBackupCardHasThreeStatesAndOnlyOneButton() {
        var state by mutableStateOf<LastBackup?>(LastBackup.Never)
        val calls = Calls()
        home({ Load.Ready(records) }, { state }, calls)

        rule.onNodeWithTag("home-backup-status").assertTextEquals(s(R.string.backup_status_never))
        click("home-backup")

        state = LastBackup.UpToDate(thisYear)
        rule.onNodeWithTag("home-backup-status").assertTextEquals(s(R.string.backup_status_latest, dayLabel(thisYear)))
        click("home-backup")

        state = LastBackup.NewRecordsSince(longAgo)
        rule.onNodeWithTag("home-backup-status").assertTextEquals(s(R.string.backup_status_new, dayLabel(longAgo)))
        click("home-backup")

        assertEquals(listOf("backup", "backup", "backup"), calls.list)
        // 닫기·미루기 단추는 없다
        for (word in listOf("닫기", "나중에", "다음에")) rule.onAllNodesWithText(word, substring = true).assertCountEquals(0)
    }

    @Test
    fun theCardIsNotShownWhileTheStateIsStillBeingRead() {
        home({ Load.Ready(records) }, { null })
        rule.onAllNodesWithTag("home-backup-card").assertCountEquals(0)
    }

    @Test
    fun thisYearShowsOnlyMonthAndDayAndAnotherYearShowsTheYearToo() {
        val locale = context.displayStyle().locale
        assertEquals(DisplayFormat.monthDay(DisplayFormat.deviceDate(thisYear), locale), dayLabel(thisYear))
        assertEquals(DisplayFormat.fullDate(20211225, locale), dayLabel(longAgo))
        assertTrue(dayLabel(longAgo).contains("2021"))
    }

    @Test
    fun withRecordsTheOrderIsCalendarThenBackupThenPickThenTheSmallLinks() {
        val calls = Calls()
        home({ Load.Ready(records) }, { LastBackup.Never }, calls)
        assertTrue(top("home-calendar") < top("home-backup-card"))
        assertTrue(top("home-backup-card") < top("home-export-guide"))
        assertTrue(top("home-export-guide") < top("home-links"))
        rule.onNodeWithText(s(R.string.import_pick_file)).performScrollTo().assertIsDisplayed()

        val calendar = rule.onNodeWithTag("home-calendar").fetchSemanticsNode().size.height
        val backup = rule.onNodeWithTag("home-backup").fetchSemanticsNode().size.height
        assertTrue("「날짜별로 보기」가 가장 큰 단추다: $calendar / $backup", calendar > backup)

        click("home-calendar")
        click("home-export-guide")
        click("home-settings")
        click("home-about")
        click("home-what")
        assertEquals(listOf("calendar", "guide", "settings", "about", "what"), calls.list)

        rule.onAllNodesWithTag("home-restore").assertCountEquals(0)
        rule.onAllNodesWithText(s(R.string.home_open_history)).assertCountEquals(0)
    }

    @Test
    fun theEmptyHomeHasNoCalendarAndNoBackupCardAndOffersRestoreUnderThePicker() {
        val calls = Calls()
        home({ Load.Ready(empty) }, { LastBackup.Never }, calls)
        rule.onAllNodesWithTag("home-calendar").assertCountEquals(0)
        rule.onAllNodesWithTag("home-backup-card").assertCountEquals(0)
        rule.onAllNodesWithText(s(R.string.backup_make)).assertCountEquals(0)
        assertTrue(top("home-empty-guide") < top("home-restore"))
        assertTrue(top("home-restore") < top("home-links"))
        click("home-restore")
        click("home-settings")
        assertEquals(listOf("restore", "settings"), calls.list)
    }

    @Test
    fun aStuckOpenThatWasLeftIsAnnouncedWithAWayBack() {
        val calls = Calls()
        home({ Load.Ready(records) }, { LastBackup.Never }, calls, leftBehind = ImportUiState.Opening(cancelling = true, away = true))
        rule.onNodeWithText(s(R.string.home_open_cancelling)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.home_return_to_work)).performScrollTo().performClick()
        assertEquals(listOf("return"), calls.list)
    }

    // ---- 설정 ----

    private fun settings(lastBackup: () -> LastBackup?, hasRecords: () -> Boolean?, calls: Calls = Calls()) = rule.setContent {
        AppTheme {
            SettingsContent(
                mapEnabled = true,
                onMapEnabledChange = {},
                onBack = {},
                lastBackup = lastBackup(),
                hasRecords = hasRecords(),
                onMakeBackup = { calls.list += "backup" },
                onOpenBackup = { calls.list += "open" },
                onOpenHistory = { calls.list += "history" },
            )
        }
    }

    @Test
    fun theSettingsHaveMapThenBackupThenHistory() {
        val calls = Calls()
        settings({ LastBackup.UpToDate(thisYear) }, { true }, calls)
        rule.onNodeWithText(s(R.string.settings_map_section)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.settings_backup_section)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings-backup-status").performScrollTo().assertTextEquals(s(R.string.backup_status_latest, dayLabel(thisYear)))
        assertTrue(top("settings-map-row") < top("settings-backup-status"))
        assertTrue(top("settings-backup") < top("settings-restore"))
        assertTrue(top("settings-restore") < top("settings-history"))
        click("settings-backup")
        click("settings-restore")
        click("settings-history")
        assertEquals(listOf("backup", "open", "history"), calls.list)
    }

    @Test
    fun theSettingsOfAnEmptyAppCanOpenABackupButNotMakeOne() {
        settings({ LastBackup.Never }, { false })
        rule.onNodeWithText(s(R.string.home_empty)).performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithTag("settings-backup").assertCountEquals(0)
        rule.onAllNodesWithTag("settings-backup-status").assertCountEquals(0)
        rule.onNodeWithTag("settings-restore").performScrollTo().assertIsDisplayed()
    }

    // ---- 전부 지우기 ----

    private fun wipeDialog(unbacked: Boolean) {
        rule.setContent { AppTheme { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, unbackedRecords = unbacked) } }
        click("about-wipe")
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("wipe-step1-next").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theFirstWipeQuestionSaysWhenRecordsAreNotBackedUp() {
        wipeDialog(unbacked = true)
        rule.onNodeWithTag("wipe-unbacked").assertIsDisplayed().assertTextEquals(s(R.string.wipe_confirm1_unbacked))
    }

    @Test
    fun theFirstWipeQuestionAddsNothingWhenTheBackupIsCurrent() {
        wipeDialog(unbacked = false)
        rule.onNodeWithText(s(R.string.wipe_confirm1_body)).assertIsDisplayed()
        rule.onAllNodesWithTag("wipe-unbacked").assertCountEquals(0)
    }

    @Test
    fun theLastWipeQuestionRepeatsThatRecordsAreNotBackedUp() {
        wipeDialog(unbacked = true)
        rule.onNodeWithTag("wipe-step1-next").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("wipe-step2-go").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("wipe-unbacked").assertIsDisplayed().assertTextEquals(s(R.string.wipe_confirm2_unbacked))
    }

    @Test
    fun theLastWipeQuestionAddsNothingWhenTheBackupIsCurrent() {
        wipeDialog(unbacked = false)
        rule.onNodeWithTag("wipe-step1-next").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("wipe-step2-go").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(s(R.string.wipe_confirm2_body)).assertIsDisplayed()
        rule.onAllNodesWithTag("wipe-unbacked").assertCountEquals(0)
    }
}
