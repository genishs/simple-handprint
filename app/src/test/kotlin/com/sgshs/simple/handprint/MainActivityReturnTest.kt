package com.sgshs.simple.handprint

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.ImportLimits
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.synthBytes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.File

/**
 * 외부 앱이 보낸 파일 때문에 **새로 만들어진** 화면은 취소·닫기 때 스스로 닫혀 보내던 앱으로 돌아간다(0.2-plan.md T8).
 * 이미 떠 있던 화면이 받은 경우([MainActivity.onNewIntent])와 「달력에서 보기」는 닫지 않는다.
 * `content://` 주소와 내용은 합성이다. 「닫힌다」는 `isFinishing` 으로 본다(보내던 앱이 앞에 오는 것은 에뮬레이터에서 확인한다).
 */
@RunWith(AndroidJUnit4::class)
class MainActivityReturnTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val uri: Uri = Uri.parse("content://com.example.synthetic.files/doc/1")

    private fun s(@StringRes id: Int) = app.getString(id)

    @Before
    fun clean() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
    }

    @After
    fun cleanAfter() = clean()

    private fun share(u: Uri = uri) =
        Intent(Intent.ACTION_SEND).setClass(app, MainActivity::class.java).setType("application/json").putExtra(Intent.EXTRA_STREAM, u)

    private fun view(u: Uri = uri) = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java).setDataAndType(u, "application/json")

    private fun serve(bytes: ByteArray) = shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

    private fun waitForText(text: String) {
        rule.waitUntil(30_000) {
            shadowOf(Looper.getMainLooper()).idle()
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun tap(@StringRes id: Int) {
        waitForText(s(id))
        rule.onNodeWithText(s(id)).performClick()
        rule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun activityOf(scenario: ActivityScenario<MainActivity>): MainActivity {
        lateinit var activity: MainActivity
        scenario.onActivity { activity = it }
        return activity
    }

    private fun back(activity: MainActivity) {
        rule.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun exists(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    // ---- 새로 만들어진 화면: 닫힌다 ----

    @Test
    fun cancelingASharedFileClosesTheScreenWithoutShowingHome() {
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            waitForText(s(R.string.confirm_title))
            assertFalse(activity.isFinishing)
            tap(R.string.confirm_cancel)
            assertTrue("취소하면 닫는다", activity.isFinishing)
            assertFalse("홈이 스쳐 보이지 않는다", exists(s(R.string.home_empty)))
        }
    }

    @Test
    fun backAtTheConfirmScreenClosesAScreenOpenedWithAFile() {
        ActivityScenario.launch<MainActivity>(view()).use {
            val activity = activityOf(it)
            waitForText(s(R.string.confirm_title))
            back(activity)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun itStillClosesAfterTheScreenIsRecreated() {
        ActivityScenario.launch<MainActivity>(share()).use {
            waitForText(s(R.string.confirm_title))
            it.recreate()
            val activity = activityOf(it)
            waitForText(s(R.string.confirm_title))
            assertFalse("다시 만든 것만으로는 닫지 않는다", activity.isFinishing)
            tap(R.string.confirm_cancel)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun closingATooLargeFileClosesTheScreen() {
        Robolectric.buildContentProvider(HugeFileProvider::class.java).create(HugeFileProvider.AUTHORITY)
        ActivityScenario.launch<MainActivity>(share(Uri.parse("content://${HugeFileProvider.AUTHORITY}/1"))).use {
            val activity = activityOf(it)
            tap(R.string.import_close)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun closingTheNoticeForABadFileClosesTheScreen() {
        serve("not a timeline".toByteArray())
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            tap(R.string.confirm_go)
            waitForText(s(R.string.import_not_json))
            assertFalse("안내를 보는 동안은 그대로", activity.isFinishing)
            tap(R.string.import_ok)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun backAtTheNoticeForABadFileClosesTheScreen() {
        serve("not a timeline".toByteArray())
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            tap(R.string.confirm_go)
            waitForText(s(R.string.import_not_json))
            back(activity)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun closingAGoodResultClosesTheScreen() {
        serve(synthBytes(SyntheticConfig(days = 3)).first)
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            tap(R.string.confirm_go)
            waitForText(s(R.string.result_title_done))
            tap(R.string.import_ok)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun openingTheCalendarFromTheResultKeepsTheScreen() {
        serve(synthBytes(SyntheticConfig(days = 3)).first)
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            tap(R.string.confirm_go)
            waitForText(s(R.string.result_title_done))
            tap(R.string.result_open_calendar)
            rule.waitUntil(30_000) { rule.onAllNodesWithTag("calendar-grid").fetchSemanticsNodes().isNotEmpty() }
            assertFalse("달력을 보러 남았다", activity.isFinishing)
            assertEquals(ImportUiState.Idle, app.importEntry.state.value)
        }
    }

    @Test
    fun aFileWaitingInTheInboxIsNotOfferedByAScreenThatIsReturningToTheSender() {
        val id = app.inbox.createStaged("saved.json")
        app.inbox.openStaged(id) { f -> f.writeText("{}") }
        assertTrue(app.inbox.writeClosed(id, ok = true))
        try {
            ActivityScenario.launch<MainActivity>(share()).use {
                val activity = activityOf(it)
                tap(R.string.confirm_cancel)
                assertTrue(activity.isFinishing)
                Thread.sleep(300)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals("받은 파일은 앱을 열 때 올린다", ImportUiState.Idle, app.importEntry.state.value)
                assertEquals(id, app.inbox.nextReady()?.id)
            }
        } finally {
            app.inbox.deleteAll()
        }
    }

    @Test
    fun aResultStaysWhenTheScreenComesBackWhileAFileWaitsInTheInbox() {
        // 결과를 보는 중에 다른 곳에 갔다 왔는데 받은 파일함에 파일이 있다. 보낸 앱으로 돌아갈 화면은 받은 파일함을 보지 않으므로
        // 결과가 그대로다(보았다면 안내를 닫고, 닫히면 화면이 통째로 꺼진다).
        serve(synthBytes(SyntheticConfig(days = 3)).first)
        try {
            ActivityScenario.launch<MainActivity>(share()).use {
                val activity = activityOf(it)
                tap(R.string.confirm_go)
                waitForText(s(R.string.result_title_done))
                it.moveToState(Lifecycle.State.CREATED)
                val id = app.inbox.createStaged("saved.json")
                app.inbox.openStaged(id) { f -> f.writeText("{}") }
                assertTrue(app.inbox.writeClosed(id, ok = true))
                it.moveToState(Lifecycle.State.RESUMED)
                repeat(10) {
                    Thread.sleep(50)
                    shadowOf(Looper.getMainLooper()).idle()
                }
                rule.waitForIdle()
                assertFalse("화면이 꺼지지 않는다", activity.isFinishing)
                assertTrue("결과가 그대로다", app.importEntry.state.value is ImportUiState.Ended)
                assertTrue(exists(s(R.string.result_title_done)))
                assertEquals(id, app.inbox.nextReady()?.id)
            }
        } finally {
            app.inbox.deleteAll()
        }
    }

    @Test
    fun whileTheScreenIsClosingItKeepsShowingTheLastScreenInsteadOfABlankOne() {
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            waitForText(s(R.string.confirm_title))
            tap(R.string.confirm_cancel)
            assertTrue(activity.isFinishing)
            assertEquals(ImportUiState.Idle, app.importEntry.state.value)
            rule.waitForIdle()
            assertTrue("닫히는 동안 빈 화면이 아니라 보던 화면이 남는다", exists(s(R.string.confirm_title)))
        }
    }

    // ---- 프로세스가 죽었다 살아난 경우, 같은 프로세스에서 되살아난 경우 ----

    /** [intent] 로 만든 화면의 저장 상태를 받고 그 화면을 없앤다. */
    private fun savedStateOf(intent: Intent): Bundle {
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        waitForText(s(R.string.confirm_title))
        val saved = Bundle()
        controller.saveInstanceState(saved).pause().stop().destroy()
        return saved
    }

    @Test
    fun afterTheProcessDiedTheConfirmScreenComesBackAndCancelCloses() {
        val saved = savedStateOf(share())
        // 프로세스가 죽었다: 입구의 상태는 사라지고, 저장 상태의 표식은 새 프로세스의 것과 다르다.
        app.importEntry.cancel()
        saved.putString(MainActivity.STATE_PROCESS, "an-earlier-process")

        val controller = Robolectric.buildActivity(MainActivity::class.java, share()).setup(saved)
        waitForText(s(R.string.confirm_title))
        assertFalse(controller.get().isFinishing)
        tap(R.string.confirm_cancel)
        assertTrue(controller.get().isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun aScreenRestoredAfterItsFileWasHandledElsewhereJustCloses() {
        val saved = savedStateOf(share())
        // 같은 프로세스: 다른 화면에서 취소했다. 되살아난 화면은 같은 파일을 다시 묻지 않고 닫는다.
        app.importEntry.cancel()

        val controller = Robolectric.buildActivity(MainActivity::class.java, share()).setup(saved)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().isFinishing)
        assertEquals(ImportUiState.Idle, app.importEntry.state.value)
        controller.pause().stop().destroy()
    }

    @Test
    fun afterTheProcessDiedANoticeAlreadyShownIsNotAskedAgainAndHomeShows() {
        serve("not a timeline".toByteArray())
        val first = Robolectric.buildActivity(MainActivity::class.java, share()).setup()
        tap(R.string.confirm_go)
        waitForText(s(R.string.import_not_json))
        val saved = Bundle()
        first.saveInstanceState(saved).pause().stop().destroy()
        // 프로세스가 죽었다: 결과를 이미 본 화면은 같은 파일을 다시 묻지 않는다. 잠깐 떴다 꺼지지 않고 홈을 보인다.
        app.importEntry.dismiss()
        saved.putString(MainActivity.STATE_PROCESS, "an-earlier-process")

        val controller = Robolectric.buildActivity(MainActivity::class.java, share()).setup(saved)
        waitForText(s(R.string.home_empty))
        assertFalse("닫지 않는다", controller.get().isFinishing)
        assertEquals(ImportUiState.Idle, app.importEntry.state.value)
        controller.pause().stop().destroy()
    }

    @Test
    fun closingAfterABrokenFileLeavesNoTemporaryCopy() {
        // 가져오기가 시작된 뒤 실패하는 파일(중간에 잘림): 사본 임시 파일이 생겼다가 지워져야 한다.
        val whole = synthBytes(SyntheticConfig(days = 3)).first
        serve(whole.copyOf(whole.size / 2))
        ActivityScenario.launch<MainActivity>(share()).use {
            val activity = activityOf(it)
            tap(R.string.confirm_go)
            waitForText(s(R.string.result_title_problem))
            tap(R.string.import_ok)
            assertTrue(activity.isFinishing)
            val left = File(app.filesDir, "originals").listFiles().orEmpty().filter { f -> f.name.endsWith(".part") }
            assertEquals(emptyList<File>(), left)
        }
    }

    // ---- 이미 떠 있던 화면: 지금 그대로 ----

    @Test
    fun aFileReceivedByAnAlreadyOpenAppReturnsToHomeAsBefore() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN).setClass(app, MainActivity::class.java)).setup()
        waitForText(s(R.string.home_empty))
        controller.newIntent(share())
        waitForText(s(R.string.confirm_title))
        tap(R.string.confirm_cancel)
        waitForText(s(R.string.home_empty))
        assertFalse(controller.get().isFinishing)
        controller.pause().stop().destroy()
    }

    /** 2GiB 를 넘는 크기를 알리는 합성 제공자. 내용은 열지 않는다. */
    class HugeFileProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>("huge.json", ImportLimits.MAX_BYTES + 1)) }

        override fun getType(uri: Uri): String = "application/json"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

        companion object {
            const val AUTHORITY = "com.example.synthetic.huge"
        }
    }
}
