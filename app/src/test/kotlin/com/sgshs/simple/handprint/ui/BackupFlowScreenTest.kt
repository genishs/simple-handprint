package com.sgshs.simple.handprint.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.backup.BackupCounts
import com.sgshs.simple.handprint.backup.BackupFailure
import com.sgshs.simple.handprint.backup.BackupProgress
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.backup.BackupStep
import com.sgshs.simple.handprint.backup.RecordCounts
import com.sgshs.simple.handprint.backup.RestoreComparison
import com.sgshs.simple.handprint.backup.RestoreError

import com.sgshs.simple.handprint.backup.RestorePreview
import com.sgshs.simple.handprint.backup.RestoreProgress
import com.sgshs.simple.handprint.backup.RestoreResult
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 백업·되살리기 상태마다 화면이 비지 않고, 할 수 있는 일의 단추와 뒤로 가기가 상태에 맞는가(0.2-plan.md T5). 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class BackupFlowScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = ArrayList<String>()
    private val state = mutableStateOf<ImportUiState>(ImportUiState.Idle)

    private fun show() = rule.setContent {
        AppTheme {
            ImportFlowScreen(
                state.value,
                onConfirm = { calls += "confirm" },
                onCancel = { calls += "cancel" },
                onDismiss = { calls += "dismiss" },
                onOpenCalendar = { calls += "calendar" },
                onChooseBackupTarget = { calls += "target" },
                onRestore = { calls += "restore" },
                onLeave = { calls += "leave" },
                onPickFile = { calls += "pick" },
            )
        }
    }

    private fun to(next: ImportUiState) {
        rule.runOnUiThread {
            state.value = next
            calls.clear()
        }
        rule.waitForIdle()
    }

    private fun s(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun has(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun click(id: Int) = rule.onNodeWithText(s(id)).performScrollTo().performClick()

    private fun back(): List<String> {
        calls.clear()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        return calls.toList()
    }

    private val nothing = RecordCounts(0, 0, 0)

    private fun preview(toAdd: Long, onlyOnPhone: Long = 0, changed: Long = 0, otherOwner: Boolean = false, toFill: Long = 0) = RestorePreview(
        createdAtUtcMs = 1_767_000_000_000L, range = null, inFile = RecordCounts(3, 2, 1),
        comparison = RestoreComparison(RecordCounts(toAdd, 0, 0), RecordCounts(onlyOnPhone, 0, 0), changed),
        differentOwner = otherOwner, file = File("synthetic"), sourceName = null, recordsBytes = 0, namesToFill = toFill,
    )

    @Test
    fun theSaveNoticeAndTheWorkingScreens() {
        show()
        to(ImportUiState.BackupReady)
        assertEquals(true, has(s(R.string.backup_privacy)))
        click(R.string.backup_choose_target)
        assertEquals(listOf("target"), calls)
        assertEquals(listOf("cancel"), back())

        to(ImportUiState.BackingUp(BackupProgress(BackupStep.CREATING, 1, 10)))
        assertEquals(true, has(s(R.string.backup_creating)))
        assertEquals("만드는 중에는 뒤로 가기를 막는다", emptyList<String>(), back())
        click(R.string.import_cancel)
        assertEquals(listOf("cancel"), calls)

        to(ImportUiState.BackingUp(BackupProgress(BackupStep.CONFIRMING, 1, 10)))
        assertEquals(true, has(s(R.string.backup_confirming)))

        to(ImportUiState.BackingUp(BackupProgress(BackupStep.SAVING, 1, 10), cancelling = true))
        assertEquals(true, has(s(R.string.working_cancelling)))
        assertEquals(false, has(s(R.string.import_cancel)))
        click(R.string.working_leave)
        assertEquals(listOf("leave"), calls)
        assertEquals(listOf("leave"), back())

        to(ImportUiState.CheckingBackup(RestoreProgress(RestoreProgress.Phase.COPYING, 0, null)))
        assertEquals(true, has(s(R.string.restore_checking)))
        assertEquals(emptyList<String>(), back())
        to(ImportUiState.CheckingBackup(RestoreProgress(RestoreProgress.Phase.CHECKING, 1, 2), cancelling = true))
        assertEquals(listOf("leave"), back())

        to(ImportUiState.Restoring(RestoreProgress(RestoreProgress.Phase.RESTORING, 1, 2)))
        assertEquals(true, has(s(R.string.restore_running)))
        assertEquals(emptyList<String>(), back())
        click(R.string.import_cancel)
        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun thePreviewOffersRestoreOnlyWhenThereIsSomethingToAdd() {
        show()
        to(ImportUiState.Preview(preview(toAdd = 4, onlyOnPhone = 2, changed = 1, otherOwner = true)))
        assertEquals(true, has(rule.activity.resources.getQuantityString(R.plurals.preview_to_add, 4, "4")))
        assertEquals(true, has(rule.activity.resources.getQuantityString(R.plurals.preview_only_on_phone, 2, "2")))
        assertEquals(true, has(rule.activity.resources.getQuantityString(R.plurals.preview_changed, 1, "1")))
        assertEquals(true, has(s(R.string.preview_different_owner)))
        click(R.string.preview_restore)
        assertEquals(listOf("restore"), calls)
        assertEquals(listOf("cancel"), back())

        to(ImportUiState.Preview(preview(toAdd = 0)))
        assertEquals(true, has(s(R.string.preview_all_in_file)))
        assertEquals(false, has(s(R.string.preview_restore)))
        click(R.string.import_close)
        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun everyEndHasATitleAWordAndAWayOut() {
        show()
        val counts = BackupCounts(1, 1, 1, 1, 1)
        val ends = listOf(
            ImportEnd.BackupEnded(BackupResult.Completed(1L, counts)) to s(R.string.backup_done_drive),
            ImportEnd.BackupEnded(BackupResult.Unverified) to s(R.string.backup_unverified_body),
            ImportEnd.BackupEnded(BackupResult.Failed(BackupFailure.OWN_INBOX, false)) to s(R.string.backup_own_inbox),
            ImportEnd.BackupEnded(BackupResult.Failed(BackupFailure.WRITE, true, true)) to s(R.string.backup_overwrote),
            ImportEnd.BackupEnded(BackupResult.Cancelled(true)) to s(R.string.backup_leftover),
            ImportEnd.Restored(RestoreResult(nothing, nothing, false)) to s(R.string.restore_done_body, "0", "0", "0"),
            ImportEnd.RestoreCancelled to s(R.string.restore_cancelled_body),
            ImportEnd.CheckFailed(RestoreError.NOT_OURS) to s(R.string.restore_not_ours),
            ImportEnd.CheckFailed(RestoreError.BROKEN) to s(R.string.restore_broken),
            ImportEnd.CheckFailed(RestoreError.TOO_NEW) to s(R.string.restore_too_new),
            ImportEnd.CheckFailed(RestoreError.TOO_LARGE) to s(R.string.restore_too_large),
            ImportEnd.CheckFailed(RestoreError.IO) to s(R.string.import_cannot_open),
            ImportEnd.RestoreFailed(RestoreError.NO_SPACE) to s(R.string.restore_no_space),
            ImportEnd.RestoreFailed(RestoreError.OTHER) to s(R.string.restore_other),
        )
        for ((end, text) in ends) {
            to(ImportUiState.Ended(end))
            assertEquals("$end", true, has(text))
            click(R.string.import_ok)
            assertEquals("$end", listOf("dismiss"), calls)
            assertEquals("$end", listOf("dismiss"), back())
        }
        to(ImportUiState.Ended(ImportEnd.BackupEnded(BackupResult.Unverified)))
        click(R.string.backup_open_saved)
        assertEquals(listOf("pick"), calls)
        assertEquals("「백업했습니다」는 완료에만", false, has(s(R.string.backup_done_title)))
    }

    private fun mark(name: String) = rule.onAllNodesWithTag("mark-$name").fetchSemanticsNodes().size

    private fun marks() = listOf("done", "unsure", "problem", "stopped").filter { mark(it) > 0 }

    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    private fun topOf(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    /** 완료·확인 못 함·실패·취소는 색이 아니라 기호와 제목이 서로 다르다. */
    @Test
    fun theEndsAreToldApartByTheirMarkAndTitle() {
        show()
        val counts = BackupCounts(1, 1, 1, 1, 1)
        val ends = listOf(
            Triple(ImportEnd.BackupEnded(BackupResult.Completed(1L, counts)), "done", R.string.backup_done_title),
            Triple(ImportEnd.BackupEnded(BackupResult.Unverified), "unsure", R.string.backup_unverified_title),
            Triple(ImportEnd.BackupEnded(BackupResult.Failed(BackupFailure.WRITE, false)), "problem", R.string.backup_failed_title),
            Triple(ImportEnd.BackupEnded(BackupResult.Cancelled(false)), "stopped", R.string.backup_cancelled_title),
            Triple(ImportEnd.Restored(RestoreResult(nothing, nothing, false)), "done", R.string.restore_done_title),
            Triple(ImportEnd.RestoreFailed(RestoreError.OTHER), "problem", R.string.restore_failed_title),
            Triple(ImportEnd.RestoreCancelled, "stopped", R.string.restore_cancelled_title),
            Triple(ImportEnd.CheckFailed(RestoreError.BROKEN), "problem", R.string.preview_failed_title),
        )
        for ((end, expected, title) in ends) {
            to(ImportUiState.Ended(end))
            assertEquals("$end", listOf(expected), marks())
            assertEquals("$end", true, has(s(title)))
        }
    }

    @Test
    fun theSaveNoticeStandsOut() {
        show()
        to(ImportUiState.BackupReady)
        rule.onNodeWithTag("backup-privacy").assertIsDisplayed()
        assertEquals(1, mark("problem"))
        assertEquals(true, topOf(s(R.string.backup_intro)) < top("backup-privacy"))
    }

    @Test
    fun thePreviewSaysWhatTheFileIsThenWhatItAddsThenOffersRestore() {
        show()
        to(ImportUiState.Preview(preview(toAdd = 4)))
        val add = rule.activity.resources.getQuantityString(R.plurals.preview_to_add, 4, "4")
        assertEquals(true, top("preview-file") < topOf(add))
        assertEquals(true, topOf(add) < topOf(s(R.string.preview_restore)))
        assertEquals(true, topOf(s(R.string.preview_restore)) < topOf(s(R.string.import_close)))
        assertEquals("더할 것이 있으면 표시는 없다", emptyList<String>(), marks())
    }

    @Test
    fun withNothingToAddTheVerdictIsTheMainLine() {
        show()
        to(ImportUiState.Preview(preview(toAdd = 0)))
        assertEquals(listOf("done"), marks())
        assertEquals(true, has(s(R.string.preview_all_in_file)))
        assertEquals(false, has(s(R.string.preview_restore)))

        to(ImportUiState.Preview(preview(toAdd = 0, onlyOnPhone = 3)))
        assertEquals(listOf("problem"), marks())
        assertEquals(true, has(rule.activity.resources.getQuantityString(R.plurals.preview_only_on_phone, 3, "3")))
        assertEquals(false, has(s(R.string.preview_all_in_file)))
        assertEquals(false, has(s(R.string.preview_restore)))

        to(ImportUiState.Preview(preview(toAdd = 0, changed = 2)))
        assertEquals(listOf("problem"), marks())
        assertEquals(true, has(rule.activity.resources.getQuantityString(R.plurals.preview_changed, 2, "2")))
    }

    /** 채울 이름이 있으면 폰과 파일의 이름이 다르다. 폰의 것이 모두 파일에 있어도 「모두 있습니다」는 말하지 않는다. */
    @Test
    fun withANameToFillThePreviewDoesNotSayEverythingIsInTheFile() {
        show()
        for (toAdd in listOf(0L, 4L)) {
            to(ImportUiState.Preview(preview(toAdd = toAdd, toFill = 1)))
            assertEquals("toAdd=$toAdd", true, has(rule.activity.resources.getQuantityString(R.plurals.preview_names_to_fill, 1, "1")))
            assertEquals("toAdd=$toAdd", false, has(s(R.string.preview_all_in_file)))
            assertEquals("toAdd=$toAdd", true, has(s(R.string.preview_restore)))
            assertEquals("toAdd=$toAdd", emptyList<String>(), marks())
        }
    }

    @Test
    fun anOpenThatIsBeingCancelledCanBeLeft() {
        show()
        to(ImportUiState.Opening())
        assertEquals(true, has(s(R.string.import_opening)))
        assertEquals(emptyList<String>(), back())
        click(R.string.import_cancel)
        assertEquals(listOf("cancel"), calls)

        to(ImportUiState.Opening(cancelling = true))
        assertEquals(true, has(s(R.string.working_cancelling)))
        assertEquals(true, has(s(R.string.working_blocks_others)))
        assertEquals(false, has(s(R.string.import_cancel)))
        click(R.string.working_leave)
        assertEquals(listOf("leave"), calls)
        assertEquals(listOf("leave"), back())
    }
}
