package com.sgshs.simple.handprint.importer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.backup.BackupFailure
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.backup.BackupRunner
import com.sgshs.simple.handprint.backup.FakeDocumentsProvider
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.backup.RestoreError
import com.sgshs.simple.handprint.backup.RestoreHooks
import com.sgshs.simple.handprint.backup.RestoreRunner
import com.sgshs.simple.handprint.backup.UriGrants
import com.sgshs.simple.handprint.backup.discardUnusedDocument
import com.sgshs.simple.handprint.backup.readLastBackup
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.DataWiper
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.RenameResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 입구가 백업 만들기·백업 파일 확인·되살리기를 잇는 것(0.2-plan.md T5). 실행기는 진짜([BackupRunner]·[RestoreRunner]), 저장할 곳은
 * [FakeDocumentsProvider], DB 는 파일 DB(WAL)다. JVM(Robolectric)과 에뮬레이터 둘 다 돈다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class ImportEntryBackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "entry-backup-${UUID.randomUUID()}.db"
    private lateinit var env: ImportEnv
    private lateinit var root: File
    private lateinit var backupDir: File
    private lateinit var restoreDir: File
    private lateinit var docs: FakeDocumentsProvider
    private lateinit var resolver: ContentResolver
    private lateinit var entry: ImportEntry
    private val changed = AtomicInteger()

    /** 지속 권한을 잡고 놓은 기록. */
    private val held: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val grants = UriGrants { uri ->
        held += "hold ${uri.lastPathSegment}"
        val release: () -> Unit = { held += "release ${uri.lastPathSegment}" }
        release
    }

    /** 걸어 두면 되살리기가 확정 직전에 선다. */
    @Volatile private var restoreGate: CountDownLatch? = null
    @Volatile private var afterCheck: () -> Unit = {}
    private val gates = ArrayList<CountDownLatch>()

    @Before
    fun setUp() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        env = ImportEnv(context, dbName = dbName)
        root = File(context.cacheDir, "entry-backup-" + UUID.randomUUID()).also { it.mkdirs() }
        backupDir = File(root, "backup-work")
        restoreDir = File(root, "restore-work")
        val (provider, wrapped) = FakeDocumentsProvider.create(context, File(root, "docs"))
        docs = provider
        resolver = wrapped
        entry = newEntry()
    }

    private fun newEntry(ownAuthority: String = "${context.packageName}.documents"): ImportEntry {
        val backups = BackupRunner(env.db, resolver, backupDir, ownAuthority, { "0.0-test" }, env.scope, confirmDelaysMs = listOf(1L, 2L, 3L))
        val restores = RestoreRunner(
            env.db, restoreDir, env.scope, { changed.incrementAndGet() }, System::currentTimeMillis, UuidV7.shared, { Long.MAX_VALUE },
            2L shl 30, BackupReader.DEFAULT_BATCH_SIZE,
            RestoreHooks(beforeCommit = { restoreGate?.await(20, TimeUnit.SECONDS) }, afterCheck = { afterCheck() }),
        )
        // ImportTestSupport 의 시계는 가짜(작은 값)라 「마지막 백업 뒤」를 견줄 수 없다. 진짜 시계의 실행기를 쓴다.
        val imports = ImportRunner(env.db, env.copies, env.scope)
        return ImportEntry(
            imports, env.scope, onDataChanged = { changed.incrementAndGet() }, backups = backups, restores = restores, grants = grants,
            discardUnused = { discardUnusedDocument(resolver, it, ownAuthority) },
        )
    }

    @After
    fun tearDown() {
        gates.forEach { it.countDown() }
        if (::env.isInitialized) env.close()
        if (::root.isInitialized) root.deleteRecursively()
    }

    // ---- 도구 ----

    private fun gate() = CountDownLatch(1).also { gates += it }

    private val timeline by lazy { synthBytes(SyntheticConfig(days = 4)).first }
    private val timeline2 by lazy { synthBytes(SyntheticConfig(seed = 2, days = 9)).first }

    private val state get() = entry.state.value

    private fun await(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(2)
        }
        throw AssertionError("기다렸지만 안 됐다($what): $state")
    }

    private fun awaitEnded(): ImportEnd {
        await("끝") { state is ImportUiState.Ended }
        return (state as ImportUiState.Ended).end
    }

    private fun awaitPreview(): ImportUiState.Preview {
        await("미리 보기") { state is ImportUiState.Preview }
        return state as ImportUiState.Preview
    }

    private fun tempFiles(): List<String> = backupDir.list().orEmpty().toList() + restoreDir.list().orEmpty().toList()

    /** 임시 파일은 실행기가 마무리하며 지운다. 상태보다 조금 늦을 수 있어 기다린다. */
    private fun assertNoTempFiles() = await("임시 파일 0: ${tempFiles()}") { tempFiles().isEmpty() }

    private fun import(bytes: ByteArray) {
        assertTrue(entry.submit(BytesSource(bytes)))
        assertTrue(awaitEnded() is ImportEnd.Done)
        entry.dismiss()
    }

    private fun backup(uri: Uri = docs.createFile()): BackupResult {
        assertTrue(entry.prepareBackup())
        assertTrue(entry.startBackup(uri))
        return (awaitEnded() as ImportEnd.BackupEnded).result.also { entry.dismiss() }
    }

    /** 합성 기록을 가져와 백업 파일 하나를 만든 바이트. */
    private fun backupBytes(): ByteArray {
        import(timeline)
        val uri = docs.createFile()
        assertTrue(backup(uri) is BackupResult.Completed)
        return docs.bytes(uri)!!
    }

    private fun wipe() {
        assertTrue(entry.startWipe { DataWiper(env.db, env.copies, listOf(backupDir, restoreDir)).wipe() })
        assertTrue((awaitEnded() as ImportEnd.Wiped).report.clean)
        entry.dismiss()
    }

    private fun counts() = Triple(env.db.visitDao().count(), env.db.activityDao().count(), env.db.pathPointDao().count())

    private fun otherZip(): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use {
            it.putNextEntry(ZipEntry("memo.txt"))
            it.write("synthetic".toByteArray())
            it.closeEntry()
        }
    }.toByteArray()

    private class SavedSource(private val bytes: ByteArray, override val displayName: String) : ImportSource {
        override val sizeBytes: Long get() = bytes.size.toLong()
        override val savedInApp = true
        var released = 0
        var abandoned = 0
        override fun open(): InputStream = ByteArrayInputStream(bytes)
        override fun release() {
            released++
        }

        override fun abandon() {
            abandoned++
        }
    }

    /** 첫 [head] 바이트만 주고 [open] 이 될 때까지 멈춘다(응답 없는 제공자). */
    private class StuckSource(private val bytes: ByteArray, private val head: Int, private val open: CountDownLatch) : ImportSource {
        override val displayName = "stuck.handprint"
        override val sizeBytes: Long? = null
        override fun open(): InputStream = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            var given = 0

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (given >= head) open.await(20, TimeUnit.SECONDS)
                val n = super.read(b, off, if (given < head) minOf(len, head - given) else len)
                if (n > 0) given += n
                return n
            }
        }
    }

    // ---- 네 입구 × 내용 ----

    /** 앱 안 파일 고르기, 공유·「다른 앱으로 열기」(확인을 거친다), 「이 앱에 저장」(확인을 거치고, 끝나면 받아 둔 파일을 지운다). */
    private fun enter(way: String, bytes: ByteArray, name: String) {
        when (way) {
            "고르기" -> assertTrue(entry.submit(BytesSource(bytes, name)))
            "공유·열기" -> {
                val source = BytesSource(bytes, name)
                assertTrue(entry.propose(source))
                await("확인") { state is ImportUiState.Confirm }
                assertEquals("확인 전에는 열지 않는다", 0, source.opened)
                entry.confirm()
            }
            else -> {
                val source = SavedSource(bytes, name)
                assertTrue(entry.propose(source))
                await("확인") { (state as? ImportUiState.Confirm)?.savedInApp == true }
                entry.confirm()
                await("받아 둔 파일을 지운다") { source.released == 1 }
            }
        }
    }

    @Test
    fun everyWayInReadsTheContentsNotTheName() {
        val backup = backupBytes()
        val truncated = backup.copyOf(backup.size / 2)
        val before = counts()
        for (way in listOf("고르기", "공유·열기", "저장")) {
            // 타임라인 파일(이름이 백업이어도): 지금처럼 가져온다(다시 가져와 변화 없음).
            for (name in listOf("timeline.json", "renamed.handprint")) {
                enter(way, timeline, name)
                assertTrue("$way $name", awaitEnded() is ImportEnd.Done)
                entry.dismiss()
                assertEquals("$way $name", before, counts())
            }
            // 백업 파일(이름이 타임라인이어도): 미리 보기까지만 가고 아무것도 바뀌지 않는다.
            for (name in listOf("backup.handprint", "renamed.json", "no-extension")) {
                enter(way, backup, name)
                val preview = awaitPreview().preview
                assertEquals("$way $name", before.first, preview.inFile.visits)
                assertEquals(0L, preview.toAdd.total)
                entry.cancel()
                assertEquals(ImportUiState.Idle, state)
                assertNoTempFiles()
            }
            enter(way, otherZip(), "other.handprint")
            assertEquals("$way 다른 ZIP", ImportEnd.CheckFailed(RestoreError.NOT_OURS), awaitEnded())
            entry.dismiss()
            enter(way, truncated, "broken.handprint")
            assertEquals("$way 깨진 백업", ImportEnd.CheckFailed(RestoreError.BROKEN), awaitEnded())
            entry.dismiss()
            enter(way, "GIF89a synthetic".toByteArray(), "picture.json")
            assertEquals("$way 둘 다 아님", ImportEnd.NotJson, awaitEnded())
            entry.dismiss()
            enter(way, "{\"broken\":".toByteArray(), "half.json")
            val end = awaitEnded()
            assertTrue("$way 깨진 타임라인 $end", end is ImportEnd.UnsupportedFormat || end is ImportEnd.Failed)
            entry.dismiss()
            assertEquals(before, counts())
            assertNoTempFiles()
        }
    }

    @Test
    fun aWaitingBackupFileIsNotOpenedUntilConfirmedAndCancelLeavesNoCopy() {
        val source = BytesSource(backupBytes(), "from-another-app.handprint")
        assertTrue(entry.propose(source))
        await("확인") { state is ImportUiState.Confirm }
        Thread.sleep(100)
        assertEquals(0, source.opened)
        entry.cancel()
        assertEquals(ImportUiState.Idle, state)
        assertEquals(0, source.opened)
        assertNoTempFiles()
    }

    // ---- 한 바퀴 ----

    @Test
    fun backUpWipeAndRestoreBringsTheSameRecords() {
        import(timeline)
        val before = counts()
        val uri = docs.createFile()
        val result = backup(uri) as BackupResult.Completed
        assertEquals(before, Triple(result.counts.visits, result.counts.activities, result.counts.pathPoints))
        wipe()
        assertEquals(Triple(0L, 0L, 0L), counts())

        assertTrue(entry.submit(BytesSource(docs.bytes(uri)!!, "backup.handprint")))
        val preview = awaitPreview().preview
        assertEquals(before.first + before.second + before.third, preview.toAdd.total)
        assertEquals("미리 보기까지는 바뀌지 않는다", Triple(0L, 0L, 0L), counts())
        val changedBefore = changed.get()
        assertTrue(entry.confirmRestore())
        val restored = (awaitEnded() as ImportEnd.Restored).result
        assertEquals(before, Triple(restored.added.visits, restored.added.activities, restored.added.pathPoints))
        assertEquals(before, counts())
        await("화면이 다시 읽게 알린다") { changed.get() > changedBefore }
        assertNoTempFiles()
    }

    @Test
    fun aPreviewWithNothingToAddCannotBeRestored() {
        val backup = backupBytes()
        assertTrue(entry.submit(BytesSource(backup)))
        awaitPreview()
        assertFalse(entry.confirmRestore())
        assertTrue(state is ImportUiState.Preview)
    }

    @Test
    fun cancellingARestoreLeavesTheRecordsAsTheyWere() {
        val backup = backupBytes()
        wipe()
        assertTrue(entry.submit(BytesSource(backup)))
        awaitPreview()
        val gate = gate().also { restoreGate = it }
        assertTrue(entry.confirmRestore())
        await("되살리는 중") { state is ImportUiState.Restoring }
        entry.cancel()
        assertTrue((state as ImportUiState.Restoring).cancelling)
        entry.leave()
        assertTrue("되살리기는 떠날 수 없다", state is ImportUiState.Restoring)
        gate.countDown()
        assertEquals(ImportEnd.RestoreCancelled, awaitEnded())
        assertEquals(Triple(0L, 0L, 0L), counts())
        assertNoTempFiles()
    }

    // ---- 저장 화면과 지속 권한 ----

    @Test
    fun theGrantIsHeldFromTheMomentTheTargetArrivesUntilTheWorkEnds() {
        import(timeline)
        val uri = docs.createFile()
        val id = uri.lastPathSegment
        docs.hang = gate()
        assertTrue(entry.prepareBackup())
        assertTrue(entry.startBackup(uri))
        assertEquals("부른 자리에서 잡는다", listOf("hold $id"), held.toList())
        docs.hang!!.countDown()
        assertTrue((awaitEnded() as ImportEnd.BackupEnded).result is BackupResult.Completed)
        assertEquals(listOf("hold $id", "release $id"), held.toList())
    }

    @Test
    fun theGrantIsReleasedWhenTheBackupFailsOrIsCancelled() {
        import(timeline)
        docs.refuseWrite = true
        val failed = docs.createFile()
        assertTrue(backup(failed) is BackupResult.Failed)
        docs.refuseWrite = false
        val cancelled = docs.createFile()
        docs.hang = gate()
        assertTrue(entry.startBackup(cancelled))
        entry.cancel()
        docs.hang!!.countDown()
        awaitEnded()
        assertEquals(
            listOf(failed, failed, cancelled, cancelled).zip(listOf("hold", "release", "hold", "release")).map { (u, w) -> "$w ${u.lastPathSegment}" },
            held.toList(),
        )
    }

    @Test
    fun savingIntoTheOwnInboxIsBlockedAndTheEmptyDocumentIsRemoved() {
        entry = newEntry(ownAuthority = FakeDocumentsProvider.AUTHORITY)
        import(timeline)
        val uri = docs.createFile()
        val result = backup(uri) as BackupResult.Failed
        assertEquals(BackupFailure.OWN_INBOX, result.reason)
        assertFalse(result.mayHaveLeftover)
        assertNull("빈 문서를 지운다", docs.bytes(uri))
    }

    @Test
    fun closingTheSaveScreenIsAsIfNothingHappened() {
        import(timeline)
        assertTrue(entry.prepareBackup())
        assertEquals(ImportUiState.BackupReady, state)
        entry.leaveBackupReady()
        assertEquals(ImportUiState.Idle, state)
        assertTrue(held.isEmpty())
        assertNoTempFiles()
        assertEquals(LastBackup.Never, env.db.readLastBackup())
    }

    @Test
    fun aTargetThatArrivesAfterAProcessRestartIsStillUsed() {
        import(timeline)
        assertTrue("「저장 전」 상태가 사라진 뒤에 온 결과", entry.startBackup(docs.createFile()))
        assertTrue((awaitEnded() as ImportEnd.BackupEnded).result is BackupResult.Completed)
    }

    @Test
    fun aTargetThatArrivesWhileSomethingElseIsOpenIsDiscardedOnlyIfEmpty() {
        val backup = backupBytes()
        assertTrue(entry.submit(BytesSource(backup)))
        awaitPreview()
        held.clear()
        val empty = docs.createFile()
        val full = docs.createFile(byteArrayOf(1, 2, 3))
        assertFalse(entry.startBackup(empty))
        assertFalse(entry.startBackup(full))
        await("빈 문서는 지운다") { docs.bytes(empty) == null }
        Thread.sleep(100)
        assertArrayEquals("있던 파일은 그대로", byteArrayOf(1, 2, 3), docs.bytes(full))
        assertTrue("권한을 잡지 않는다", held.isEmpty())
        assertTrue(state is ImportUiState.Preview)
    }

    @Test
    fun theSameTargetDeliveredTwiceIsNotDeletedUnderTheRunningBackup() {
        import(timeline)
        val uri = docs.createFile()
        docs.hang = gate()
        assertTrue(entry.startBackup(uri))
        assertFalse(entry.startBackup(uri))
        Thread.sleep(100)
        assertTrue("도는 백업의 대상은 그대로", docs.bytes(uri) != null)
        docs.hang!!.countDown()
        assertTrue((awaitEnded() as ImportEnd.BackupEnded).result is BackupResult.Completed)
    }

    // ---- 장소 이름 ----

    @Test
    fun aNameIsNotSavedWhileOtherWorkRunsAndNothingStartsWhileANameIsSaved() {
        import(timeline)
        var called = 0
        fun refused(what: String) = runBlocking {
            assertEquals(what, RenameResult.BUSY, entry.rename { called++; RenameResult.SAVED }.await())
        }
        val uri = docs.createFile()
        docs.hang = gate()
        assertTrue(entry.startBackup(uri))
        refused("백업 중")
        entry.cancel()
        entry.leave()
        refused("취소하는 중")
        docs.hang!!.countDown()
        await("백업 끝") { state is ImportUiState.Ended || state is ImportUiState.Idle }
        entry.dismiss()
        docs.hang = null
        assertEquals("다른 일이 도는 중에는 저장을 부르지 않는다", 0, called)

        val before = changed.get()
        val hold = gate()
        val saving = entry.rename { hold.await(20, TimeUnit.SECONDS); RenameResult.SAVED }
        assertEverythingIsRefused("이름 저장 중")
        runBlocking { assertEquals(RenameResult.BUSY, entry.rename { called++; RenameResult.SAVED }.await()) }
        assertEquals(ImportUiState.Idle, state)
        hold.countDown()
        runBlocking { assertEquals(RenameResult.SAVED, saving.await()) }
        assertEquals("저장했으면 화면이 다시 읽는다", before + 1, changed.get())
        runBlocking {
            assertEquals(RenameResult.UNCHANGED, entry.rename { RenameResult.UNCHANGED }.await())
            assertEquals(RenameResult.FAILED, entry.rename { throw IllegalStateException("synthetic") }.await())
        }
        assertEquals("바뀐 것이 없으면 알리지 않는다", before + 1, changed.get())
        assertTrue("실패한 뒤에도 입구가 풀린다", entry.prepareBackup())
        entry.leaveBackupReady()

        // 「열기」를 기다리는 동안에는 저장할 수 있고, 저장이 끝나기 전의 「열기」는 시작하지 않는다.
        assertTrue(entry.propose(BytesSource(timeline2)))
        await("확인") { state is ImportUiState.Confirm }
        val held = gate()
        val again = entry.rename { held.await(20, TimeUnit.SECONDS); RenameResult.UNCHANGED }
        entry.confirm()
        assertTrue("저장 중에는 열지 않는다: $state", state is ImportUiState.Confirm)
        held.countDown()
        runBlocking { assertEquals(RenameResult.UNCHANGED, again.await()) }
        entry.confirm()
        assertTrue(awaitEnded() is ImportEnd.Done)
    }

    // ---- 겹치지 않는다 ----

    private fun assertEverythingIsRefused(what: String) {
        val before = state
        val source = BytesSource(timeline)
        assertFalse("$what: 고르기", entry.submit(source))
        assertFalse("$what: 공유", entry.propose(source))
        assertFalse("$what: 전부 지우기", entry.startWipe { throw AssertionError("지우면 안 된다") })
        assertFalse("$what: 백업 준비", entry.prepareBackup())
        assertFalse("$what: 백업 시작", entry.startBackup(docs.createFile()))
        if (before !is ImportUiState.Preview) assertFalse("$what: 되살리기", entry.confirmRestore())
        entry.confirm()
        entry.dismiss()
        entry.dismissOldNotice()
        entry.leaveBackupReady()
        assertEquals("$what: 열지 않는다", 0, source.opened)
        assertEquals("$what: 상태 종류 그대로", before.javaClass, state.javaClass)
    }

    @Test
    fun nothingStartsWhileImporting() {
        val gate = gate()
        assertTrue(entry.submit(BytesSource(timeline2, onRead = { if (it > 0) gate.await(20, TimeUnit.SECONDS) })))
        await("가져오는 중") { state is ImportUiState.Running || state is ImportUiState.Opening }
        assertEverythingIsRefused("가져오기")
        gate.countDown()
        awaitEnded()
    }

    @Test
    fun nothingStartsWhileWiping() {
        val gate = gate()
        assertTrue(entry.startWipe { gate.await(20, TimeUnit.SECONDS); DataWiper(env.db, env.copies, emptyList()).wipe() })
        assertEverythingIsRefused("지우기")
        gate.countDown()
        awaitEnded()
    }

    @Test
    fun nothingStartsWhileBackingUp() {
        import(timeline)
        docs.hang = gate()
        assertTrue(entry.startBackup(docs.createFile()))
        assertEverythingIsRefused("백업")
        docs.hang!!.countDown()
        awaitEnded()
    }

    @Test
    fun nothingStartsWhileCheckingPreviewingOrRestoring() {
        val backup = backupBytes()
        wipe()
        val copy = gate()
        assertTrue(entry.submit(StuckSource(backup, head = 4, open = copy)))
        await("확인 중") { state is ImportUiState.CheckingBackup }
        assertEverythingIsRefused("확인")
        copy.countDown()
        awaitPreview()
        assertEverythingIsRefused("미리 보기")
        val commit = gate().also { restoreGate = it }
        assertTrue(entry.confirmRestore())
        assertEverythingIsRefused("되살리기")
        commit.countDown()
        assertTrue(awaitEnded() is ImportEnd.Restored)
    }

    @Test
    fun theTwoWaitingStatesGiveWayToAFileButNotToAWipe() {
        import(timeline)
        assertTrue(entry.prepareBackup())
        assertFalse("저장 전: 전부 지우기는 안 받는다", entry.startWipe { throw AssertionError() })
        assertTrue("저장 전: 파일은 자리를 대신한다", entry.propose(BytesSource(timeline)))
        await("확인") { state is ImportUiState.Confirm }
        assertFalse(entry.prepareBackup())
        assertFalse(entry.startWipe { throw AssertionError() })
        assertFalse(entry.startBackup(docs.createFile()))
        assertFalse(entry.confirmRestore())
        assertTrue(state is ImportUiState.Confirm)
    }

    // ---- 응답 없는 제공자 ----

    @Test
    fun aStuckBackupCanBeLeftAndStillBlocksOtherWorkUntilItEnds() {
        import(timeline)
        docs.hang = gate()
        assertTrue(entry.startBackup(docs.createFile()))
        await("제공자에서 멈춤") { docs.hanging }
        entry.leave()
        assertFalse("취소하기 전에는 떠날 수 없다", state.isAway)
        entry.cancel()
        assertTrue((state as ImportUiState.BackingUp).cancelling)
        Thread.sleep(100)
        assertTrue("제공자가 멈춰 있으면 끝나지 않는다", state is ImportUiState.BackingUp)
        entry.leave()
        assertTrue(state.isAway)
        assertTrue("진행이 와도 「취소하는 중」과 떠난 것이 남는다", (state as ImportUiState.BackingUp).cancelling)
        assertEverythingIsRefused("떠난 백업")
        entry.comeBack()
        assertFalse(state.isAway)
        entry.leave()
        docs.hang!!.countDown()
        assertTrue((awaitEnded() as ImportEnd.BackupEnded).result is BackupResult.Cancelled)
        assertFalse(state.isAway)
        entry.dismiss()
        assertNoTempFiles()
        docs.hang = null
        assertTrue("풀리면 다시 시작할 수 있다", entry.prepareBackup())
    }

    @Test
    fun aStuckCheckCanBeCancelledAndLeftAndEndsWithNothing() {
        val backup = backupBytes()
        val open = gate()
        assertTrue(entry.submit(StuckSource(backup, head = 4, open = open)))
        await("확인 중") { state is ImportUiState.CheckingBackup }
        entry.cancel()
        entry.leave()
        assertTrue(state.isAway)
        assertEverythingIsRefused("떠난 확인")
        open.countDown()
        await("끝") { state == ImportUiState.Idle }
        assertNoTempFiles()
    }

    @Test
    fun aCancelThatArrivesAfterTheCheckFinishedShowsNoPreview() {
        val backup = backupBytes()
        // 확인이 끝까지 마친 뒤에 온 취소: 실행기는 「준비됨」을 돌려주지만 사용자는 이미 「취소」를 눌렀다.
        afterCheck = { entry.cancel() }
        assertTrue(entry.submit(BytesSource(backup)))
        await("끝") { state !is ImportUiState.Opening && state !is ImportUiState.CheckingBackup }
        assertEquals(ImportUiState.Idle, state)
        assertNoTempFiles()
    }

    // ---- 끝 안내 ----

    @Test
    fun aNewlySavedFileDoesNotSwallowTheBackupResult() {
        import(timeline)
        assertTrue(entry.startBackup(docs.createFile()))
        awaitEnded()
        entry.dismissOldNotice()
        assertTrue(state is ImportUiState.Ended)
        entry.dismiss()
        assertTrue(entry.submit(BytesSource(timeline)))
        awaitEnded()
        entry.dismissOldNotice()
        assertEquals("가져오기의 묵은 안내는 닫는다", ImportUiState.Idle, state)
    }

    // ---- 마지막 백업 ----

    @Test
    fun lastBackupFollowsImportsWipesAndRestores() {
        assertEquals(LastBackup.Never, env.db.readLastBackup())
        import(timeline)
        assertEquals("확인된 백업 전", LastBackup.Never, env.db.readLastBackup())
        val uri = docs.createFile()
        val changedBefore = changed.get()
        val at = (backup(uri) as BackupResult.Completed).createdAtUtcMs
        await("백업 뒤에도 알린다") { changed.get() > changedBefore }
        assertEquals(LastBackup.UpToDate(at), env.db.readLastBackup())
        Thread.sleep(5)
        import(timeline)
        assertEquals("변화 없는 재가져오기", LastBackup.UpToDate(at), env.db.readLastBackup())
        import(timeline2)
        assertEquals(LastBackup.NewRecordsSince(at), env.db.readLastBackup())
        wipe()
        assertEquals(LastBackup.Never, env.db.readLastBackup())
        Thread.sleep(5)
        assertTrue(entry.submit(BytesSource(docs.bytes(uri)!!)))
        awaitPreview()
        assertTrue(entry.confirmRestore())
        awaitEnded()
        assertEquals("빈 앱에 되살린 직후는 파일을 만든 날", LastBackup.UpToDate(at), env.db.readLastBackup())
        assertEquals(at, MetaStore(env.db).lastBackupAt())
    }

    @Test
    fun theStateNamesCarryNoValues() {
        assertFalse(LastBackup.UpToDate(1_234_567L).toString().contains("1234567"))
        assertFalse(LastBackup.NewRecordsSince(1_234_567L).toString().contains("1234567"))
    }
}
