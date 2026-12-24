package com.sgshs.simple.handprint.inbox

import android.content.pm.ProviderInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.HandprintApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 「확인한 뒤 열기 전에 파일이 완성돼 버린다」는 순간을 **진짜 `ParcelFileDescriptor`·진짜 파일 시스템**으로 본다
 * (JVM 의 가짜는 `MODE_CREATE` 가 없어도 파일을 만들어 이 시험을 못 한다). 시스템 화면을 쓰지 않으니 UiAutomator 가 필요 없다.
 * 제공자를 앱 프로세스 안에서 직접 부른다(`MANAGE_DOCUMENTS` 검사는 Binder 를 거칠 때만 있다). 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class InboxOpenRaceDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app: HandprintApp get() = inst.targetContext.applicationContext as HandprintApp
    private lateinit var provider: HandprintDocumentsProvider

    @Before
    fun setUp() {
        app.inbox.deleteAll()
        provider = HandprintDocumentsProvider()
        provider.attachInfo(app, ProviderInfo().apply {
            authority = "${app.packageName}.documents"
            exported = true
            grantUriPermissions = true
            readPermission = "android.permission.MANAGE_DOCUMENTS"
            writePermission = "android.permission.MANAGE_DOCUMENTS"
        })
    }

    @After
    fun tearDown() {
        app.inbox.afterStagedCheck = null
        app.inbox.deleteAll()
    }

    private fun <T> withCheckHook(hook: () -> Unit, body: () -> T): T {
        val once = AtomicBoolean(false)
        app.inbox.afterStagedCheck = { if (once.compareAndSet(false, true)) hook() }
        try {
            return body()
        } finally {
            app.inbox.afterStagedCheck = null
        }
    }

    @Test
    fun aFileFinishedBetweenTheCheckAndTheOpenIsNotReopenedNorRecreated() {
        for (mode in listOf("w", "wt", "rw", "rwt")) {
            app.inbox.deleteAll()
            val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "Timeline.json")
            val dir = app.inbox.dir
            app.inbox.writeOpened(id)
            app.inbox.stagedFile(id)!!.writeText("first")
            try {
                withCheckHook(hook = {
                    // 확인 직후, 같은 스레드에서 파일이 `.ready` 로 바뀐다(잠금과 상관없이 그 틈이 생기는 경우).
                    assertTrue(File(dir, "$id.part").renameTo(File(dir, "$id.ready")))
                }) { provider.openDocument(id, mode, null) }
                fail("$mode: 완성된 문서가 다시 열렸다")
            } catch (_: FileNotFoundException) {
            }
            assertFalse("$mode: 빈 .part 가 새로 생기면 나중에 .ready 를 덮어쓴다", File(dir, "$id.part").exists())
            assertEquals("$mode", "first", File(dir, "$id.ready").readText())
        }
    }

    @Test
    fun aCloseRacingTheOpenNeverLetsTheOpenLoseNorLeavesAStrayPart() {
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "Timeline.json")
        val box = app.inbox
        val dir = box.dir
        box.writeOpened(id) // 첫째 통로
        box.stagedFile(id)!!.writeText("first")
        var closer: Thread? = null
        var readyAtHookEnd = false
        val pfd = withCheckHook(hook = {
            closer = Thread { box.writeClosed(id, ok = true) }.also { it.start() }
            val end = System.currentTimeMillis() + 10_000
            while (closer!!.state != Thread.State.BLOCKED && closer!!.state != Thread.State.TERMINATED && System.currentTimeMillis() < end) Thread.sleep(1)
            readyAtHookEnd = File(dir, "$id.ready").exists()
        }) { provider.openDocument(id, "w", null) }
        closer!!.join(10_000)
        assertFalse("열리기 전에 파일이 완성돼 있었다", readyAtHookEnd)
        FileOutputStream(pfd.fileDescriptor).use { it.write("second".toByteArray()) }
        pfd.close()
        val end = System.currentTimeMillis() + 10_000
        while (box.nextReady() == null && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals("second", box.nextReady()!!.file.readText())
        assertEquals(listOf("$id.name", "$id.ready").sorted(), dir.list()!!.toList().sorted())
    }
}
