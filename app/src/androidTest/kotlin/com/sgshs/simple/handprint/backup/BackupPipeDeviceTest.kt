package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.backup.FakeDocumentsProvider.Pipe
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * 문서 제공자가 **진짜 통로**(reliable pipe)로 받거나 주는 경우. Robolectric 의 통로는 파일이라 기기·에뮬레이터에서만 돈다.
 */
@RunWith(AndroidJUnit4::class)
class BackupPipeDeviceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var root: File
    private lateinit var db: AppDatabase
    private lateinit var docs: FakeDocumentsProvider
    private lateinit var resolver: ContentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dbName = "backup-pipe-${UUID.randomUUID()}.db"

    @Before
    fun setUp() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        root = File(context.cacheDir, "backup-pipe-" + UUID.randomUUID()).also { it.mkdirs() }
        db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).allowMainThreadQueries().build()
        val (provider, wrapped) = FakeDocumentsProvider.create(context, File(root, "docs"))
        docs = provider
        resolver = wrapped
        db.seedBackupRows(5)
        MetaStore(db).put(MetaStore.LAST_BACKUP_AT, OLD_BACKUP.toString())
    }

    @After
    fun tearDown() {
        scope.cancel()
        if (::db.isInitialized) db.close()
        context.deleteDatabase(dbName)
        if (::root.isInitialized) root.deleteRecursively()
    }

    private fun backup(uri: Uri): BackupResult {
        val runner = BackupRunner(
            db = db, resolver = resolver, workDir = File(root, "work"), ownAuthority = "${context.packageName}.documents",
            appVersion = { "0.0-test" }, scope = scope, confirmDelaysMs = listOf(200L, 400L, 800L, 1_600L),
        )
        // 폰 저장소인 것처럼 둔다: 그래야 「지우지 않는다」가 제공자가 아니라 통로 때문임이 시험된다.
        val document = NamedDocument(ResolverBackupDocument(resolver, uri), DOWNLOADS)
        return runBlocking { withTimeout(60_000) { runner.start(document).await() } }
    }

    private fun lastBackupAt() = MetaStore(db).lastBackupAt()

    private fun assertCompleted(uri: Uri, result: BackupResult) {
        assertTrue("$result", result is BackupResult.Completed)
        assertEquals((result as BackupResult.Completed).counts, readBackup(docs.bytes(uri)!!, root).manifest.counts)
        assertEquals(result.createdAtUtcMs, lastBackupAt())
    }

    private fun assertKeptButUnverified(uri: Uri, result: BackupResult) {
        assertEquals(BackupResult.Unverified, result)
        assertNotNull("지우지 않는다", docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
    }

    private fun assertWriteFailure(uri: Uri, result: BackupResult) {
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = false), result)
        assertNull(docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
    }

    @Test
    fun aPipeThatSavesLateEndsCompleted() {
        docs.pipe = Pipe.LATE
        val uri = docs.createFile()
        assertCompleted(uri, backup(uri))
    }

    @Test
    fun aPipeThatStoresSomethingElseIsUnverifiedNotDeleted() {
        docs.pipe = Pipe.STORES_HALF
        val uri = docs.createFile()
        assertKeptButUnverified(uri, backup(uri))
    }

    @Test
    fun aPipeThatTakesEverythingAndDropsItIsUnverifiedNotDeleted() {
        docs.pipe = Pipe.ABANDONS
        val uri = docs.createFile()
        assertKeptButUnverified(uri, backup(uri))
    }

    @Test
    fun aPipeThatIsSlowerThanAllTheRetriesIsUnverifiedNotDeleted() {
        docs.pipe = Pipe.LATE
        docs.pipeDelayMs = 20_000
        val uri = docs.createFile()
        assertKeptButUnverified(uri, backup(uri))
    }

    @Test
    fun aPipeThatClosesWithoutTakingTheBytesIsAWriteFailure() {
        docs.pipe = Pipe.REFUSES_BYTES
        val uri = docs.createFile()
        assertWriteFailure(uri, backup(uri))
    }

    @Test
    fun anErrorReportedByTheReaderBeforeWeCloseIsAWriteFailure() {
        docs.pipe = Pipe.REPORTS_ERROR
        val uri = docs.createFile()
        assertWriteFailure(uri, backup(uri))
    }

    @Test
    fun aReaderThatDetachesTheDescriptorIsNotAFailure() {
        docs.pipe = Pipe.DETACHES
        val uri = docs.createFile()
        assertCompleted(uri, backup(uri))
    }

    @Test
    fun aReadThatEndsInAnErrorIsUnverifiedNotAMismatch() {
        docs.readEndsInError = true
        val uri = docs.createFile()
        val result = backup(uri)
        assertEquals(BackupResult.Unverified, result)
        assertNotNull("지우지 않는다", docs.bytes(uri))
        // 쓰기 전의 읽기도 오류라 빈 문서임이 확인되지 않았다: 마지막 백업 날짜는 지워져 있다.
        assertNull(lastBackupAt())
    }

    @Test
    fun aDocumentWithContentWhoseReadFailsIsNeverTakenForAnEmptyOne() {
        docs.readEndsInError = true
        docs.reportSize = false
        docs.writeFails = true
        // 한 바이트면 절반이 0바이트라, 오류를 보지 않으면 「비어 있다」로 읽힌다.
        val old = byteArrayOf(9)
        val uri = docs.createFile(old)
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true), backup(uri))
        assertArrayEquals(old, docs.bytes(uri))
    }

    private companion object {
        const val OLD_BACKUP = 1_000L
    }
}
