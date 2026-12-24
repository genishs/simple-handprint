package com.sgshs.simple.handprint.inbox

import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.MainActivity
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.synthBytes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * 받은 파일함에 다 쓰인 파일이 있으면 앱을 열었을 때 **확인 화면에서 멈추고**(바로 가져오지 않는다), 「가져오기」를 누르면 가져온 뒤 파일이 지워진다.
 * 취소하면 가져오지 않고 파일이 지워진다. 전부 지우기는 받은 파일함도 비운다. 값은 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class InboxHandoffTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val bytes by lazy { synthBytes(SyntheticConfig(days = 3)).first }

    @Before
    fun clean() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
        app.inbox.deleteAll()
    }

    @After
    fun cleanAfter() = clean()

    // Room 은 메인 스레드에서 DB 를 만지지 않는다.
    private fun <T> onBackground(block: () -> T): T {
        var out: Result<T>? = null
        val t = Thread { out = runCatching(block) }
        t.start()
        t.join()
        return out!!.getOrThrow()
    }

    private fun recordCount(): Long = onBackground { app.database.importRecordDao().count() }

    private fun receive(name: String = "Timeline.json", content: ByteArray = bytes): String {
        val id = app.inbox.createStaged(name)
        app.inbox.writeOpened(id)
        app.inbox.stagedFile(id)!!.writeBytes(content)
        assertTrue(app.inbox.writeClosed(id, ok = true))
        return id
    }

    // 화면이 다음 파일을 올리는 일은 메인 루퍼에서 돈다. 잠만 자면 루퍼가 멈춘 채라 기다리는 것이 영영 오지 않을 수 있다.
    private fun awaitUntil(what: String, ms: Long = 20_000, pred: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (pred()) return
            Thread.sleep(20)
        }
        error("$what 에 이르지 못함: ${app.importEntry.state.value::class.simpleName}")
    }

    @Test
    fun openingTheAppStopsAtTheConfirmScreenAndNothingIsImportedYet() {
        val id = receive()
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUntil("확인 화면") { app.importEntry.state.value is ImportUiState.Confirm }
            val c = app.importEntry.state.value as ImportUiState.Confirm
            assertEquals("Timeline.json", c.name)
            assertEquals(bytes.size.toLong(), c.sizeBytes)
            assertTrue("저장해 들어온 파일이라고 알린다", c.savedInApp)
            Thread.sleep(200)
            assertTrue("확인 전에는 가져오지 않는다", app.importEntry.state.value is ImportUiState.Confirm)
            assertTrue("확인 전에는 파일이 그대로 있다", app.inbox.fileOf(id) != null)
            assertEquals(0L, recordCount())
        }
    }

    @Test
    fun confirmingImportsAndThenDeletesTheInboxFile() {
        val id = receive()
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUntil("확인 화면") { app.importEntry.state.value is ImportUiState.Confirm }
            app.importEntry.confirm()
            awaitUntil("끝") { app.importEntry.state.value is ImportUiState.Ended }
            assertTrue((app.importEntry.state.value as ImportUiState.Ended).end is ImportEnd.Done)
            awaitUntil("파일 삭제") { app.inbox.fileOf(id) == null }
            assertNull(app.inbox.nextReady())
            assertEquals(1L, recordCount())
        }
    }

    @Test
    fun cancellingAtTheConfirmScreenDiscardsTheFile() {
        val id = receive()
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUntil("확인 화면") { app.importEntry.state.value is ImportUiState.Confirm }
            app.importEntry.cancel()
            awaitUntil("파일 삭제") { app.inbox.fileOf(id) == null }
            assertEquals(0L, recordCount())
        }
    }

    @Test
    fun aFileThatIsNotJsonIsDiscardedToo() {
        val id = receive(content = "not json at all".toByteArray())
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUntil("확인 화면") { app.importEntry.state.value is ImportUiState.Confirm }
            app.importEntry.confirm()
            awaitUntil("끝") { app.importEntry.state.value is ImportUiState.Ended }
            assertEquals(ImportEnd.NotJson, (app.importEntry.state.value as ImportUiState.Ended).end)
            awaitUntil("파일 삭제") { app.inbox.fileOf(id) == null }
        }
    }

    @Test
    fun theNextFileComesUpAfterTheFirstIsDismissed() {
        val first = receive("one.json")
        Thread.sleep(5)
        val second = receive("two.json")
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUntil("첫 확인") { (app.importEntry.state.value as? ImportUiState.Confirm)?.name == "one.json" }
            app.importEntry.cancel()
            awaitUntil("둘째 확인") { (app.importEntry.state.value as? ImportUiState.Confirm)?.name == "two.json" }
            assertNull(app.inbox.fileOf(first))
            assertTrue(app.inbox.fileOf(second) != null)
        }
    }

    @Test
    fun wipeAllAlsoClearsTheInbox() {
        receive()
        app.inbox.createStaged("writing.json") // 쓰는 중인 것도
        val report = onBackground { app.dataWiper.wipe() }
        assertTrue("지운 뒤 남은 것이 없다: $report", report.clean)
        assertNull(app.inbox.nextReady())
        assertEquals(0, app.inbox.dir.listFiles()?.size ?: 0)
    }
}
