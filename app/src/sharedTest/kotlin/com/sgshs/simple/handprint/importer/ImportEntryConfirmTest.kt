package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.DataWiper
import com.sgshs.simple.handprint.data.ImportStatus
import com.sgshs.simple.handprint.data.WipeReport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 외부 앱이 보낸 파일의 **확인 단계**와 **크기 상한**, 제출·취소 순서(0.1-plan.md T8, T7 검증 nit 2·3). JVM(Robolectric)과 에뮬레이터 둘 다 돈다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class ImportEntryConfirmTest {
    private lateinit var env: ImportEnv
    private lateinit var entry: ImportEntry
    private var changed = AtomicInteger()

    @Before
    fun setUp() {
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
        entry = ImportEntry(env.runner, env.scope, onDataChanged = { changed.incrementAndGet() })
    }

    @After
    fun tearDown() {
        env.close()
    }

    private val smallBytes by lazy { synthBytes(SyntheticConfig(days = 6)).first }

    private fun await(what: String, timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(2)
        }
        throw AssertionError("기다렸지만 안 됐다($what): ${entry.state.value}")
    }

    private fun awaitEnded(): ImportEnd {
        await("끝") { entry.state.value is ImportUiState.Ended }
        return (entry.state.value as ImportUiState.Ended).end
    }

    private fun assertNothingChanged() {
        assertTrue("기록 테이블 변화 0", env.db.snapshot().isEmpty)
        assertEquals("import_record 도 없다", 0L, env.db.importRecordDao().count())
        assertEquals(emptyList<String>(), env.copies.list())
        assertEquals(emptyList<String>(), env.partFiles())
    }

    // ---- 확인 단계 ----

    @Test
    fun aProposedFileIsNotOpenedOrImportedUntilTheUserConfirms() {
        val source = BytesSource(smallBytes, displayName = "from-another-app.json")
        assertTrue(entry.propose(source))
        await("확인 대기") { entry.state.value is ImportUiState.Confirm }
        val confirm = entry.state.value as ImportUiState.Confirm
        assertEquals("이름·크기를 보인다", "from-another-app.json", confirm.name)
        assertEquals(smallBytes.size.toLong(), confirm.sizeBytes)
        assertFalse(confirm.overLimit)
        // 시간을 조금 줘도 아무 일이 안 일어난다: 열지도 않고 DB 도 그대로다
        Thread.sleep(150)
        assertTrue("확인 전에는 대기 상태 그대로다", entry.state.value is ImportUiState.Confirm)
        assertEquals("확인 전에는 파일을 열지 않는다", 0, source.opened)
        assertNothingChanged()

        entry.confirm()
        assertTrue("확인하면 가져온다", awaitEnded() is ImportEnd.Done)
        assertEquals("한 번만 연다", 1, source.opened)
        assertEquals(ImportStatus.DONE.name, env.db.importRecordDao().all().single().status)
    }

    @Test
    fun cancelingAtTheConfirmScreenDropsTheFileWithoutOpeningIt() {
        val source = BytesSource(smallBytes)
        assertTrue(entry.propose(source))
        await("확인 대기") { entry.state.value is ImportUiState.Confirm }
        entry.cancel()
        assertEquals("끝 안내 없이 처음으로 돌아간다", ImportUiState.Idle, entry.state.value)
        assertEquals(0, source.opened)
        assertNothingChanged()
        // 취소한 파일은 다시 확인할 수 없다(confirm 은 아무것도 안 한다)
        entry.confirm()
        Thread.sleep(100)
        assertEquals(ImportUiState.Idle, entry.state.value)
        assertEquals(0, source.opened)
        // 그 뒤 새 파일은 평소처럼 된다
        assertTrue(entry.submit(BytesSource(smallBytes)))
        assertTrue(awaitEnded() is ImportEnd.Done)
    }

    @Test
    fun aDirectlyPickedFileSkipsTheConfirmStep() {
        val source = BytesSource(smallBytes)
        assertTrue(entry.submit(source))
        assertTrue("확인 없이 바로 가져온다", awaitEnded() is ImportEnd.Done)
        assertEquals(1, source.opened)
    }

    @Test
    fun confirmDoesNothingWhenNothingIsWaiting() {
        entry.confirm()
        Thread.sleep(50)
        assertEquals(ImportUiState.Idle, entry.state.value)
        assertNothingChanged()
    }

    @Test
    fun aNewProposalReplacesAWaitingOneAndOnlyTheLastIsEverOpened() {
        val first = BytesSource(smallBytes, displayName = "first.json")
        val second = BytesSource(smallBytes, displayName = "second.json")
        assertTrue(entry.propose(first))
        await("첫 확인 대기") { (entry.state.value as? ImportUiState.Confirm)?.name == "first.json" }
        assertTrue(entry.propose(second))
        await("둘째 확인 대기") { (entry.state.value as? ImportUiState.Confirm)?.name == "second.json" }
        entry.confirm()
        assertTrue(awaitEnded() is ImportEnd.Done)
        assertEquals(0, first.opened)
        assertEquals(1, second.opened)
    }

    @Test
    fun aProposalWhileSomethingIsRunningIsRefusedWithoutBeingTouched() {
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
        val other = BytesSource(bytes)
        assertFalse(entry.propose(other))
        assertEquals(0, other.opened)
        gate.countDown()
        assertTrue(awaitEnded() is ImportEnd.Done)
    }

    @Test
    fun cancelingWhileTheNameIsStillBeingLookedUpEndsWithoutAConfirmScreen() {
        val gate = CountDownLatch(1)
        val bytes = smallBytes
        val slowName = object : ImportSource {
            override val displayName: String? get() { gate.await(10, TimeUnit.SECONDS); return "slow.json" }
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): InputStream = bytes.inputStream()
        }
        assertTrue(entry.propose(slowName))
        assertEquals(ImportUiState.Opening(), entry.state.value)
        entry.cancel()
        gate.countDown()
        await("처음으로") { entry.state.value == ImportUiState.Idle }
        Thread.sleep(100)
        assertEquals("확인 화면이 뒤늦게 뜨지 않는다", ImportUiState.Idle, entry.state.value)
        assertNothingChanged()
    }

    @Test
    fun theConfirmStateHidesTheNameInItsStringForm() {
        assertTrue(entry.propose(BytesSource(smallBytes, displayName = "secret-name.json")))
        await("확인 대기") { entry.state.value is ImportUiState.Confirm }
        assertFalse(entry.state.value.toString().contains("secret-name"))
    }

    // ---- 크기 상한 ----

    @Test
    fun aProposedFileOverTheLimitCannotBeConfirmedOrOpened() {
        val limited = ImportEntry(env.runner, env.scope, maxBytes = 1000)
        val source = BytesSource(smallBytes) // 합성 파일은 1000바이트보다 크다
        assertTrue(smallBytes.size > 1000)
        assertTrue(limited.propose(source))
        await("확인 대기") { limited.state.value is ImportUiState.Confirm }
        assertTrue((limited.state.value as ImportUiState.Confirm).overLimit)
        limited.confirm()
        Thread.sleep(100)
        assertTrue("상한을 넘으면 가져오기가 시작되지 않는다", limited.state.value is ImportUiState.Confirm)
        assertEquals(0, source.opened)
        limited.cancel()
        assertEquals(ImportUiState.Idle, limited.state.value)
        assertNothingChanged()
    }

    @Test
    fun aDirectlyPickedFileWhoseDeclaredSizeIsOverTheLimitIsNotOpened() {
        val limited = ImportEntry(env.runner, env.scope, maxBytes = 1000)
        val source = BytesSource(smallBytes)
        assertTrue(limited.submit(source))
        await("끝") { limited.state.value is ImportUiState.Ended }
        assertEquals(ImportEnd.TooLarge, (limited.state.value as ImportUiState.Ended).end)
        assertEquals(0, source.opened)
        assertNothingChanged()
    }

    @Test
    fun aFileThatHidesItsSizeIsStoppedWhileReadingAndNothingIsKept() {
        val bytes = synthBytes(SyntheticConfig(targetBytes = 2L shl 20)).first
        val cap = 300_000L
        val capped = ImportEnv(ApplicationProvider.getApplicationContext<Context>(), maxBytes = cap)
        try {
            val capEntry = ImportEntry(capped.runner, capped.scope, maxBytes = cap)
            var read = 0L
            val source = BytesSource(bytes, reportSize = false) { read = it }
            assertTrue(capEntry.submit(source))
            await("끝") { capEntry.state.value is ImportUiState.Ended }
            assertEquals("크기를 속여도 읽다가 막는다", ImportEnd.TooLarge, (capEntry.state.value as ImportUiState.Ended).end)
            assertTrue("상한 근처에서 멈췄다(전부 읽지 않았다): $read", read < bytes.size / 2)
            assertTrue("기록 테이블 변화 0", capped.db.snapshot().isEmpty)
            assertEquals(emptyList<String>(), capped.copies.list())
            assertEquals(emptyList<String>(), capped.partFiles())
            assertEquals(ImportStatus.FAILED.name, capped.db.importRecordDao().all().single().status)
        } finally {
            capped.close()
        }
    }

    // ---- 제출·취소 순서 (T7 검증 nit 2) ----

    @Test
    fun aCancelThatLandsBetweenStartingAndRegisteringTheJobStillStopsIt() {
        // 가져오기를 시작한 뒤 잡아 두기 직전에 취소가 오는 순서를 훅으로 만든다. 취소가 빠지면 가져오기가 끝까지 가서 Done 이 된다.
        val big = synthBytes(SyntheticConfig(targetBytes = 3L shl 20)).first
        entry.beforeRegisterHook = { entry.cancel() }
        assertTrue(entry.submit(BytesSource(big)))
        assertEquals(ImportEnd.Cancelled, awaitEnded())
        assertTrue("기록 테이블 변화 0", env.db.snapshot().isEmpty)
        assertEquals(ImportStatus.CANCELLED.name, env.db.importRecordDao().all().single().status)
    }

    @Test
    fun aCancelBeforeANonJsonFileEndsDoesNotCancelTheNextImport() {
        // 열기 중 취소가 와도 JSON 이 아니라 가져오기가 시작되지 않으면 취소 표시를 쓸 데가 없다. 그 표시가 남아 다음 가져오기를 바로 취소하면 안 된다.
        val gate = CountDownLatch(1)
        val notJson = object : ImportSource {
            override val displayName: String? = "x.txt"
            override val sizeBytes: Long = 15
            override fun open(): InputStream {
                gate.await(10, TimeUnit.SECONDS)
                return "just some words".byteInputStream()
            }
        }
        assertTrue(entry.submit(notJson))
        entry.cancel()
        gate.countDown()
        assertEquals(ImportEnd.NotJson, awaitEnded())
        entry.dismiss()
        assertTrue(entry.submit(BytesSource(smallBytes)))
        assertTrue("다음 가져오기는 평소대로 끝까지 간다", awaitEnded() is ImportEnd.Done)
    }

    @Test
    fun aCancelWithNothingToCancelDoesNotAffectTheNextImport() {
        entry.cancel()
        entry.cancel()
        assertTrue(entry.submit(BytesSource(smallBytes)))
        assertTrue(awaitEnded() is ImportEnd.Done)
        entry.dismiss()
        entry.cancel() // 끝난 뒤의 취소도 다음 가져오기에 남지 않는다
        assertTrue(entry.submit(BytesSource(smallBytes)))
        assertTrue(awaitEnded() is ImportEnd.Done)
    }

    @Test
    fun aCancelDuringAProposalLookupDoesNotLeaveAStaleCancelForTheNextProposal() {
        val gate = CountDownLatch(1)
        val bytes = smallBytes
        val slowName = object : ImportSource {
            override val displayName: String? get() { gate.await(10, TimeUnit.SECONDS); return "slow.json" }
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): InputStream = bytes.inputStream()
        }
        assertTrue(entry.propose(slowName))
        entry.cancel()
        gate.countDown()
        await("처음으로") { entry.state.value == ImportUiState.Idle }
        assertTrue(entry.propose(BytesSource(bytes, displayName = "next.json")))
        await("다음 확인 대기") { (entry.state.value as? ImportUiState.Confirm)?.name == "next.json" }
        entry.confirm()
        assertTrue("취소 표시가 남지 않아 평소대로 끝난다", awaitEnded() is ImportEnd.Done)
    }

    // ---- 지우기가 입구를 막는다 ----

    @Test
    fun wipingBlocksNewFilesWhileItRunsAndEndsWithTheReport() {
        val gate = CountDownLatch(1)
        assertTrue(entry.startWipe { gate.await(10, TimeUnit.SECONDS); WipeReport(0, 0, 0) })
        assertEquals(ImportUiState.Wiping, entry.state.value)
        val during = BytesSource(smallBytes)
        assertFalse("지우는 중에는 가져오기를 받지 않는다", entry.submit(during))
        assertFalse(entry.propose(during))
        assertFalse("지우는 중에 또 지우기도 받지 않는다", entry.startWipe { WipeReport(0, 0, 0) })
        assertEquals(0, during.opened)
        gate.countDown()
        val end = awaitEnded() as ImportEnd.Wiped
        assertTrue(end.report.clean)
        assertTrue("끝나면 화면이 다시 읽도록 알린다", changed.get() >= 1)
    }

    @Test
    fun wipingIsRefusedWhileAnImportIsRunningOrWaitingForConfirmation() {
        assertTrue(entry.propose(BytesSource(smallBytes)))
        await("확인 대기") { entry.state.value is ImportUiState.Confirm }
        assertFalse("확인 대기 중에는 지우지 않는다", entry.startWipe { WipeReport(0, 0, 0) })
        entry.cancel()
        val gate = CountDownLatch(1)
        val bytes = smallBytes
        val slow = object : ImportSource {
            override val displayName: String? = "a.json"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): InputStream { gate.await(10, TimeUnit.SECONDS); return bytes.inputStream() }
        }
        assertTrue(entry.submit(slow))
        assertFalse("가져오는 중에는 지우지 않는다", entry.startWipe { WipeReport(0, 0, 0) })
        gate.countDown()
        assertTrue(awaitEnded() is ImportEnd.Done)
    }

    @Test
    fun wipingEverythingLeavesTablesCopiesAndCacheEmptyAndTheOwnerIdIsNewAfterwards() {
        val cache = java.io.File(env.dir, "cache").also { it.mkdirs() }
        java.io.File(cache, "tiles").also { it.mkdirs() }.let { java.io.File(it, "a.bin").writeBytes(byteArrayOf(1, 2, 3)) }
        java.io.File(cache, "b.bin").writeBytes(byteArrayOf(4))
        assertTrue(entry.submit(BytesSource(smallBytes)))
        assertTrue(awaitEnded() is ImportEnd.Done)
        entry.dismiss()
        val ownerBefore = com.sgshs.simple.handprint.data.MetaStore(env.db).ownerId()
        assertTrue(env.db.visitDao().count() > 0)
        assertTrue(env.copies.list().isNotEmpty())

        val wiper = DataWiper(env.db, env.copies, listOf(cache))
        assertTrue(entry.startWipe { wiper.wipe() })
        val end = awaitEnded() as ImportEnd.Wiped
        assertTrue("지운 뒤 확인: 남은 것이 없다 ${end.report}", end.report.clean)
        assertEquals(0L, env.db.visitDao().count())
        assertEquals(0L, env.db.activityDao().count())
        assertEquals(0L, env.db.pathPointDao().count())
        assertEquals(0L, env.db.placeDao().count())
        assertEquals(0L, env.db.importRecordDao().count())
        assertEquals(0L, env.db.metaDao().count())
        assertEquals(emptyList<String>(), env.copies.list())
        assertEquals(0, env.copies.fileCount())
        assertEquals(0, cache.listFiles()!!.size)
        val ownerAfter = com.sgshs.simple.handprint.data.MetaStore(env.db).ownerId()
        assertTrue("새로 설치한 것과 같다(ownerId 가 새로 만들어진다)", ownerAfter != ownerBefore)
    }

    @Test
    fun theWipeReportCountsWhatIsLeftSoAFailedWipeIsNotHidden() {
        assertTrue(WipeReport(0, 0, 0).clean)
        assertFalse(WipeReport(1, 0, 0).clean)
        assertFalse(WipeReport(0, 1, 0).clean)
        assertFalse(WipeReport(0, 0, 1).clean)
        // 지우기가 예외로 죽어도 끝 안내가 뜬다(실패)
        assertTrue(entry.startWipe { throw IllegalStateException("디스크 오류") })
        assertEquals(ImportEnd.Failed(FailureKind.OTHER), awaitEnded())
    }
}
