package com.sgshs.simple.handprint.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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

    private fun preview(toAdd: Long, onlyOnPhone: Long = 0, changed: Long = 0, otherOwner: Boolean = false) = RestorePreview(
        createdAtUtcMs = 1_767_000_000_000L, range = null, inFile = RecordCounts(3, 2, 1),
        comparison = RestoreComparison(RecordCounts(toAdd, 0, 0), RecordCounts(onlyOnPhone, 0, 0), changed),
        differentOwner = otherOwner, file = File("synthetic"), sourceName = null, recordsBytes = 0,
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
}
