package com.sgshs.simple.handprint

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.backup.writeBackup
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportSource
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 백업 파일이 진짜 화면의 네 길로 들어오는 것과 저장 화면(0.2-plan.md T5·T8). `content://` 주소와 내용은 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityBackupTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val uri: Uri = Uri.parse("content://com.example.synthetic.files/doc/7")

    private fun s(@StringRes id: Int) = app.getString(id)

    @Before
    fun clean() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
    }

    @After
    fun cleanAfter() = clean()

    private val backup: ByteArray by lazy {
        val env = ImportEnv(app)
        try {
            env.importAndWait(BytesSource(synthBytes(SyntheticConfig(days = 3)).first))
            val file = File(env.dir, "synthetic.handprint")
            writeBackup(env.db, file)
            file.readBytes()
        } finally {
            env.close()
        }
    }

    private fun serve(bytes: ByteArray) = shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

    private fun share() = Intent(Intent.ACTION_SEND).setClass(app, MainActivity::class.java).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri)

    private fun view() = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java).setDataAndType(uri, "application/octet-stream")

    private fun idle() {
        rule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitUntil(cond: () -> Boolean) = rule.waitUntil(30_000) {
        shadowOf(Looper.getMainLooper()).idle()
        cond()
    }

    private fun exists(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitForText(text: String) = waitUntil { exists(text) }

    private fun tap(@StringRes id: Int) {
        waitForText(s(id))
        rule.onNodeWithText(s(id)).performScrollTo().performClick()
        idle()
    }

    private fun tapTag(tag: String) {
        waitUntil { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        idle()
    }

    private fun activityOf(scenario: ActivityScenario<MainActivity>): MainActivity {
        lateinit var activity: MainActivity
        scenario.onActivity { activity = it }
        return activity
    }

    private fun records() = runBlocking(Dispatchers.IO) { app.database.visitDao().count() }

    private fun noCopies() = waitUntil { app.restoreWorkDir.list().orEmpty().isEmpty() }

    // ---- 밖에서 온 백업 파일 ----

    @Test
    fun aSharedBackupFileShowsThePreviewAndClosingItReturnsToTheSender() {
        serve(backup)
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            waitForText(s(R.string.confirm_title))
            tap(R.string.confirm_go)
            waitForText(s(R.string.preview_title))
            assertFalse(activity.isFinishing)
            assertEquals("미리 보기까지는 바뀌지 않는다", 0L, records())
            tap(R.string.import_close)
            assertTrue("닫으면 보내던 앱으로", activity.isFinishing)
            noCopies()
        }
    }

    @Test
    fun restoringAViewedBackupAndOpeningTheCalendarStaysInTheApp() {
        serve(backup)
        ActivityScenario.launch<MainActivity>(view()).use {
            val activity = activityOf(it)
            tap(R.string.confirm_go)
            tap(R.string.preview_restore)
            waitForText(s(R.string.restore_done_title))
            assertTrue(records() > 0)
            tap(R.string.result_open_calendar)
            assertEquals(ImportUiState.Idle, app.importEntry.state.value)
            assertFalse(activity.isFinishing)
        }
    }

    @Test
    fun aBackupFileSavedIntoTheAppGoesTheSameWayAndTheStagedFileIsRemoved() {
        val id = app.inbox.createStaged("synthetic.handprint")
        app.inbox.writeOpened(id)
        app.inbox.stagedFile(id)!!.writeBytes(backup)
        assertTrue(app.inbox.writeClosed(id, ok = true))
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText(s(R.string.confirm_title))
            tap(R.string.confirm_go)
            waitForText(s(R.string.preview_title))
            waitUntil { app.inbox.fileOf(id) == null }
            tap(R.string.import_close)
            noCopies()
        }
    }

    // ---- 홈의 두 단추와 저장 화면 ----

    @Test
    fun theHomeRestoreButtonOpensTheFilePickerAndThereIsNoBackupButtonWithoutRecords() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val activity = activityOf(it)
            tapTag("home-restore")
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, shadowOf(activity).nextStartedActivityForResult.intent.action)
            assertTrue(rule.onAllNodesWithTag("home-backup").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun theSaveScreenIsAskedForAHandprintFileAndClosingItChangesNothing() {
        runBlocking { app.importRunner.start(BytesSource(synthBytes(SyntheticConfig(days = 3)).first)).await() }
        ActivityScenario.launch(MainActivity::class.java).use {
            val activity = activityOf(it)
            tapTag("home-backup")
            waitForText(s(R.string.backup_intro))
            assertEquals(ImportUiState.BackupReady, app.importEntry.state.value)
            tap(R.string.backup_choose_target)
            val started = shadowOf(activity).nextStartedActivityForResult
            val intent = started.intent
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
            assertEquals("application/octet-stream", intent.type)
            assertTrue(intent.categories.contains(Intent.CATEGORY_OPENABLE))
            assertTrue("저장 위치 목록에서 이 앱을 뺀다", intent.getBooleanExtra(DocumentsContract.EXTRA_EXCLUDE_SELF, false))
            assertEquals("${s(R.string.app_name)} ${LocalDate.now()}.handprint", intent.getStringExtra(Intent.EXTRA_TITLE))

            shadowOf(activity).receiveResult(intent, Activity.RESULT_CANCELED, null)
            waitUntil { app.importEntry.state.value == ImportUiState.Idle }
            waitUntil { rule.onAllNodesWithTag("home-backup").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    // ---- 응답 없는 제공자 ----

    /** 첫 네 바이트만 주고 [open] 이 될 때까지 멈춘다. */
    private fun stuck(bytes: ByteArray, open: CountDownLatch) = object : ImportSource {
        override val displayName = "stuck.handprint"
        override val sizeBytes: Long? = null
        override fun open(): InputStream = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            var given = 0

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (given >= 4) open.await(30, TimeUnit.SECONDS)
                val n = super.read(b, off, if (given < 4) minOf(len, 4 - given) else len)
                if (n > 0) given += n
                return n
            }
        }
    }

    private fun tagExists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun leavingAStuckCheckShowsItOnTheHomeScreenAndLeadsBack() {
        val open = CountDownLatch(1)
        val bytes = backup
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntil { tagExists("home-restore") }
                assertTrue(app.importEntry.submit(stuck(bytes, open)))
                waitForText(s(R.string.restore_checking))
                tap(R.string.import_cancel)
                tap(R.string.working_leave)
                waitUntil { tagExists("home-left-behind") }
                assertTrue(exists(s(R.string.home_check_cancelling)))

                tap(R.string.home_return_to_work)
                waitForText(s(R.string.working_cancelling))
                tap(R.string.working_leave)
                waitUntil { tagExists("home-left-behind") }

                open.countDown()
                waitUntil { app.importEntry.state.value == ImportUiState.Idle }
                waitUntil { tagExists("home-restore") && !tagExists("home-left-behind") }
                noCopies()
            }
        } finally {
            open.countDown()
        }
    }

    // ---- 앱이 하나로 잇는 것 ----

    @Test
    fun theAppTellsWhenTheLastBackupWas() {
        runBlocking {
            withTimeout(20_000) {
                assertEquals(LastBackup.Never, app.lastBackup.first())
            }
        }
    }
}
