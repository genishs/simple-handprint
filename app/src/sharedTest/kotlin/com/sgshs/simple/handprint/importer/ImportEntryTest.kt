package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.ImportStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 가져오기 입구(0.1-plan.md T7): 받은 파일의 첫머리 확인 → [ImportRunner] 연결, 진행·취소·끝 상태. JVM(Robolectric)과 에뮬레이터 둘 다 돈다. 값은 전부 합성이다.
 * 완료 기준: JSON 이 아닌 파일은 안내만 뜨고 DB 변화 0(`import_record` 도 없다).
 */
@RunWith(AndroidJUnit4::class)
class ImportEntryTest {
    private lateinit var env: ImportEnv
    private lateinit var entry: ImportEntry

    @Before
    fun setUp() {
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
        entry = ImportEntry(env.runner, env.scope)
    }

    @After
    fun tearDown() {
        env.close()
    }

    private val smallBytes by lazy { synthBytes(SyntheticConfig(days = 6)).first }

    private fun awaitEnded(timeoutMs: Long = 30_000): ImportEnd {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val s = entry.state.value
            if (s is ImportUiState.Ended) return s.end
            Thread.sleep(2)
        }
        throw AssertionError("끝나지 않았다: ${entry.state.value}")
    }

    private fun assertNothingChanged() {
        assertTrue("기록 테이블 변화 0", env.db.snapshot().isEmpty)
        assertEquals("import_record 도 없다", 0L, env.db.importRecordDao().count())
        assertEquals(emptyList<String>(), env.copies.list())
        assertEquals(emptyList<String>(), env.partFiles())
    }

    @Test
    fun aValidFileIsOpenedOnceImportedAndEndsDone() {
        val source = BytesSource(smallBytes)
        assertTrue(entry.submit(source))
        val end = awaitEnded()
        assertTrue("$end", end is ImportEnd.Done)
        end as ImportEnd.Done
        assertTrue(end.added > 0)
        assertFalse(end.alreadyImported)
        assertEquals("받은 파일은 한 번만 연다(첫머리 확인과 가져오기가 같은 스트림)", 1, source.opened)
        assertEquals(ImportStatus.DONE.name, env.db.importRecordDao().all().single().status)
        assertTrue(env.db.visitDao().count() > 0)
    }

    @Test
    fun theSameFileAgainSaysAlreadyImportedAndAddsNothing() {
        assertTrue(entry.submit(BytesSource(smallBytes)))
        awaitEnded()
        entry.dismiss()
        assertEquals(ImportUiState.Idle, entry.state.value)
        assertTrue(entry.submit(BytesSource(smallBytes)))
        val end = awaitEnded() as ImportEnd.Done
        assertTrue(end.alreadyImported)
        assertEquals(0L, end.added)
        assertTrue(end.unchanged > 0)
    }

    @Test
    fun filesThatAreNotJsonGetGuidanceOnlyAndNothingChanges() {
        val cases = mapOf(
            "gzip" to byteArrayOf(0x1F, 0x8B.toByte(), 8, 0, 0, 0, 0, 0),
            "zip" to "PK\u0003\u0004abc".toByteArray(),
            "text" to "just some words".toByteArray(),
            "html" to "<html></html>".toByteArray(),
            "png" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
        )
        for ((name, bytes) in cases) {
            assertTrue(name, entry.submit(BytesSource(bytes)))
            assertEquals(name, ImportEnd.NotJson, awaitEnded())
            assertNothingChanged()
            entry.dismiss()
        }
    }

    @Test
    fun emptyAndWhitespaceOnlyFilesAreRefusedWithoutARecord() {
        for (bytes in listOf(ByteArray(0), "  \n ".toByteArray())) {
            assertTrue(entry.submit(BytesSource(bytes)))
            assertEquals(ImportEnd.EmptyFile, awaitEnded())
            assertNothingChanged()
            entry.dismiss()
        }
    }

    @Test
    fun aSourceThatCannotBeOpenedEndsAsCannotOpenWithoutARecord() {
        val broken = object : ImportSource {
            override val displayName: String? = null
            override val sizeBytes: Long? = null
            override fun open(): InputStream = throw IOException("열 수 없음")
        }
        assertTrue(entry.submit(broken))
        assertEquals(ImportEnd.CannotOpen, awaitEnded())
        assertNothingChanged()
        // 권한이 풀린 경우(SecurityException)도 같다
        entry.dismiss()
        val denied = object : ImportSource {
            override val displayName: String? = null
            override val sizeBytes: Long? = null
            override fun open(): InputStream = throw SecurityException("권한 없음")
        }
        assertTrue(entry.submit(denied))
        assertEquals(ImportEnd.CannotOpen, awaitEnded())
        assertNothingChanged()
    }

    @Test
    fun jsonOfAnUnsupportedFormatGetsGuidanceAndNoTableChange() {
        assertTrue(entry.submit(BytesSource("""{"locations":[]}""".toByteArray())))
        assertEquals(ImportEnd.UnsupportedFormat, awaitEnded())
        assertTrue(env.db.snapshot().isEmpty)
        assertEquals(emptyList<String>(), env.copies.list())
    }

    @Test
    fun aBrokenJsonFileFailsWithoutChangingTables() {
        val good = smallBytes
        assertTrue(entry.submit(BytesSource(good.copyOf(good.size / 2))))
        val end = awaitEnded()
        assertTrue("$end", end is ImportEnd.Failed)
        assertTrue(env.db.snapshot().isEmpty)
        assertEquals(emptyList<String>(), env.partFiles())
    }

    @Test
    fun cancelingWhileRunningEndsCancelledAndChangesNothing() {
        val (big, _) = synthBytes(SyntheticConfig(targetBytes = 4L shl 20))
        var cancelled = false
        val source = BytesSource(big) { read ->
            if (!cancelled && read > big.size / 3) {
                cancelled = true
                entry.cancel()
            }
        }
        assertTrue(entry.submit(source))
        assertEquals(ImportEnd.Cancelled, awaitEnded())
        assertTrue("취소가 불렸다", cancelled)
        assertTrue(env.db.snapshot().isEmpty)
        assertEquals(emptyList<String>(), env.partFiles())
        assertEquals(ImportStatus.CANCELLED.name, env.db.importRecordDao().all().single().status)
        // 취소 뒤 다시 받으면 된다
        entry.dismiss()
        assertTrue(entry.submit(BytesSource(smallBytes)))
        assertTrue(awaitEnded() is ImportEnd.Done)
    }

    @Test
    fun cancelingWhileTheFileIsStillOpeningStopsBeforeAnythingIsRead() {
        val gate = CountDownLatch(1)
        val opened = java.util.concurrent.atomic.AtomicInteger()
        val bytes = smallBytes
        val slow = object : ImportSource {
            override val displayName: String? = "slow.json"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): InputStream {
                opened.incrementAndGet()
                gate.await(10, TimeUnit.SECONDS)
                return bytes.inputStream()
            }
        }
        assertTrue(entry.submit(slow))
        assertEquals(ImportUiState.Opening(), entry.state.value)
        entry.cancel()
        gate.countDown()
        assertEquals(ImportEnd.Cancelled, awaitEnded())
        assertEquals(1, opened.get())
        assertNothingChanged() // 아직 가져오기를 시작하지 않았으니 기록도 없다
    }

    @Test
    fun aSecondFileWhileOneIsInProgressIsRefusedWithoutBeingOpened() {
        val gate = CountDownLatch(1)
        val bytes = smallBytes
        val slow = object : ImportSource {
            override val displayName: String? = "a.json"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): InputStream {
                gate.await(10, TimeUnit.SECONDS)
                return bytes.inputStream()
            }
        }
        assertTrue(entry.submit(slow))
        val second = BytesSource(bytes)
        assertFalse("하나가 도는 중이면 거부한다", entry.submit(second))
        assertEquals("거부한 파일은 열지도 않는다", 0, second.opened)
        gate.countDown()
        assertTrue(awaitEnded() is ImportEnd.Done)
        assertEquals(ImportStatus.DONE.name, env.db.importRecordDao().all().single().status)
    }

    @Test
    fun theSourceIsOpenedOffTheCallingThreadAndProgressIsObserved() {
        val caller = Thread.currentThread()
        val (bytes, _) = synthBytes(SyntheticConfig(targetBytes = 3L shl 20))
        var openedOn: Thread? = null
        val source = object : ImportSource {
            override val displayName: String? = "t.json"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): InputStream { openedOn = Thread.currentThread(); return bytes.inputStream() }
        }
        val seen = java.util.Collections.synchronizedList(ArrayList<ImportUiState>())
        val watcher = Thread {
            var last: ImportUiState? = null
            while (entry.state.value !is ImportUiState.Ended) {
                val s = entry.state.value
                if (s != last) seen += s
                last = s
                Thread.sleep(1)
            }
        }
        // 감시를 먼저 띄워 두면 Idle 에서 끝나 버리므로, 제출한 뒤 띄운다(제출 직후 상태는 Opening 이상이다).
        assertTrue(entry.submit(source))
        watcher.start()
        awaitEnded()
        watcher.join()
        assertTrue("호출 스레드에서 열지 않았다", openedOn != null && openedOn !== caller)
        val running = seen.filterIsInstance<ImportUiState.Running>()
        assertTrue("진행 상태가 보였다", running.isNotEmpty())
        var prev = 0L
        for (r in running) { assertTrue(r.progress.bytesRead >= prev); prev = r.progress.bytesRead }
    }

    @Test
    fun endedStateCarriesNoValuesInItsStringForm() {
        assertTrue(entry.submit(BytesSource(smallBytes)))
        val s = entry.state.value
        awaitEnded()
        val shown = listOf(s.toString(), entry.state.value.toString()).joinToString(" ")
        for (leak in listOf("SYNTH", "2025")) assertFalse("$leak in $shown", shown.contains(leak))
    }
}
