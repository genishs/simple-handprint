package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.PathPointEntity
import com.sgshs.simple.handprint.importer.snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.io.SequenceInputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 백업 만들기(0.2-plan.md T3). 고른 곳은 [FakeDocumentsProvider] 이고 DB 는 파일 DB(WAL)다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class BackupRunnerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var root: File
    private lateinit var workDir: File
    private lateinit var db: AppDatabase
    private lateinit var docs: FakeDocumentsProvider
    private lateinit var resolver: ContentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dbName = "backup-test-${UUID.randomUUID()}.db"

    @Before
    fun setUp() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        root = File(context.cacheDir, "backup-test-" + UUID.randomUUID()).also { it.mkdirs() }
        workDir = File(root, "backup-work")
        db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).allowMainThreadQueries().build()
        val (provider, wrapped) = FakeDocumentsProvider.create(context, File(root, "docs"))
        docs = provider
        resolver = wrapped
    }

    @After
    fun tearDown() {
        scope.cancel()
        if (::db.isInitialized) db.close()
        context.deleteDatabase(dbName)
        if (::root.isInitialized) root.deleteRecursively()
    }

    private fun runner(
        pageSize: Int = 3,
        ownAuthority: String = "${context.packageName}.documents",
        stepHook: (BackupStep) -> Unit = {},
        pageHook: () -> Unit = {},
        dir: File = workDir,
        confirmDelaysMs: List<Long> = listOf(1L, 2L, 3L),
    ) = BackupRunner(
        db = db, resolver = resolver, workDir = dir, ownAuthority = ownAuthority, appVersion = { "0.0-test" }, scope = scope,
        clock = { CREATED_AT }, pageSize = pageSize, stepHook = stepHook, pageHook = pageHook, confirmDelaysMs = confirmDelaysMs,
    )

    private fun run(runner: BackupRunner, uri: Uri): BackupResult = runBlocking { runner.start(uri).await() }

    private fun run(runner: BackupRunner, document: BackupDocument): BackupResult = runBlocking { runner.start(document).await() }

    private fun document(uri: Uri): BackupDocument = ResolverBackupDocument(resolver, uri)

    /** 폰 저장소의 문서. 가짜 제공자의 authority 는 「모르는 제공자」다. */
    private fun phone(uri: Uri): BackupDocument = NamedDocument(document(uri), DOWNLOADS)

    private fun lastBackupAt(): Long? = MetaStore(db).lastBackupAt()

    private fun tempFiles(): List<String> = workDir.list()?.toList().orEmpty()

    /** 이전에 성공한 백업이 있었던 것처럼 둔다: 실패가 이 값을 바꾸지 않아야 한다. */
    private fun rememberOldBackup() = MetaStore(db).put(MetaStore.LAST_BACKUP_AT, OLD_BACKUP.toString())

    // ---- 완료 ----

    /** 파일의 모든 행을 DB 를 `SELECT *` 한 것과 **열 이름으로** 견준다. 매핑 코드를 거치지 않고, 열이 늘면 스스로 실패한다. */
    private fun assertSameAsDatabase(read: ReadBackup) {
        val tables = mapOf<String, List<Any>>(
            "import_record" to read.imports, "place" to read.places, "visit" to read.visits,
            "activity" to read.activities, "path_point" to read.points,
        )
        for ((table, objects) in tables) {
            db.openHelper.readableDatabase.query("SELECT * FROM $table ORDER BY rowid").use { c ->
                assertEquals("$table 행 수", c.count, objects.size)
                var i = 0
                while (c.moveToNext()) {
                    val item = objects[i++]
                    for (column in 0 until c.columnCount) {
                        val name = c.getColumnName(column)
                        if (name in com.sgshs.simple.handprint.core.backup.BackupColumns.EXCLUDED.getValue(table)) continue
                        val field = item.javaClass.getDeclaredField(name).apply { isAccessible = true }
                        val actual = field.get(item)
                        val where = "$table[$i].$name"
                        if (c.isNull(column)) {
                            assertNull(where, actual)
                            continue
                        }
                        assertNotNull(where, actual)
                        when (actual) {
                            is Boolean -> assertEquals(where, c.getInt(column) != 0, actual)
                            is Double -> assertEquals(where, c.getDouble(column), actual, 0.0)
                            is Int, is Long -> assertEquals(where, c.getLong(column), (actual as Number).toLong())
                            else -> assertEquals(where, c.getString(column), actual)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun aCompletedBackupHoldsEveryRowAndColumnOfTheDatabaseInRowidOrder() {
        db.seedBackupRows(11)
        val before = db.snapshot()
        val uri = docs.createFile()
        val result = run(runner(pageSize = 3), uri)
        assertTrue("$result", result is BackupResult.Completed)
        result as BackupResult.Completed

        val read = readBackup(docs.bytes(uri)!!, root)
        assertSameAsDatabase(read)
        assertEquals(result.counts, read.manifest.counts)
        assertEquals(55L, result.counts.total)
        assertEquals(CREATED_AT, result.createdAtUtcMs)
        assertEquals(CREATED_AT, read.manifest.createdAtUtcMs)
        assertEquals("0.0-test", read.manifest.appVersion)
        assertEquals(MetaStore(db).ownerId(), read.manifest.ownerId)
        assertEquals(CREATED_AT, lastBackupAt())
        assertEquals(before, db.snapshot())
        assertEquals(emptyList<String>(), tempFiles())
        assertEquals("wt", docs.openModes.first { it.startsWith("w") })
    }

    @Test
    fun pageBoundariesNeitherDropNorRepeatRows() {
        db.seedBackupRows(6)
        for (size in listOf(1, 2, 3, 5, 6, 7)) {
            val uri = docs.createFile()
            assertTrue(run(runner(pageSize = size), uri) is BackupResult.Completed)
            assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
        }
    }

    @Test
    fun anEmptyDatabaseStillMakesAReadableFile() {
        val uri = docs.createFile()
        val result = run(runner(), uri) as BackupResult.Completed
        assertEquals(0L, result.counts.total)
        assertEquals(0L, readBackup(docs.bytes(uri)!!, root).manifest.counts.total)
    }

    @Test
    fun aVisitPointingAtAMissingPlaceIsWrittenWithoutTheReference() {
        db.seedBackupRows(3)
        db.openHelper.writableDatabase.execSQL("UPDATE visit SET placeRef = 'gone' WHERE id = 'visit-0'")
        val uri = docs.createFile()
        assertTrue(run(runner(), uri) is BackupResult.Completed)
        assertNull(readBackup(docs.bytes(uri)!!, root).visits.first { it.id == "visit-0" }.placeRef)
    }

    @Test
    fun theProgressGoesThroughTheFourStepsAndTheTempFileExistsOnlyWhileWorking() {
        db.seedBackupRows(8)
        val steps = ArrayList<BackupStep>()
        val seen = ArrayList<List<String>>()
        val runner = runner(stepHook = { steps.add(it); seen.add(tempFiles()) })
        assertTrue(run(runner, docs.createFile()) is BackupResult.Completed)
        assertEquals(listOf(BackupStep.CREATING, BackupStep.CHECKING, BackupStep.SAVING, BackupStep.CONFIRMING), steps)
        assertTrue("만드는 동안에는 임시 파일이 있다", seen.all { it.size == 1 })
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun theWholeDatabaseIsReadInOneTransactionSoAWriteInTheMiddleDoesNotGetIn() {
        db.seedBackupRows(6)
        val started = CountDownLatch(1)
        val done = CountDownLatch(1)
        var writer: Thread? = null
        var finishedDuringSnapshot = false
        val runner = runner(
            pageSize = 2,
            pageHook = {
                assertTrue(db.inTransaction())
                if (writer == null) {
                    writer = Thread {
                        started.countDown()
                        db.pathPointDao().insertIgnore(PathPointEntity(1L, 1, 1, 0, 20260101, "import-0"))
                        done.countDown()
                    }.also { it.start() }
                    started.await()
                    finishedDuringSnapshot = done.await(700, TimeUnit.MILLISECONDS)
                }
            },
        )
        val uri = docs.createFile()
        assertTrue(run(runner, uri) is BackupResult.Completed)
        writer!!.join(10_000)
        assertFalse("읽는 동안 다른 쓰기는 기다린다", finishedDuringSnapshot)
        assertEquals("끝난 뒤에는 들어간다", 7L, db.pathPointDao().count())
        assertEquals("파일에는 한 순간의 모습만", 6L, readBackup(docs.bytes(uri)!!, root).manifest.counts.pathPoints)
    }

    @Test
    fun aProviderThatRefusesWtIsWrittenWithW() {
        db.seedBackupRows(3)
        docs.refuseWt = true
        val uri = docs.createFile()
        assertTrue(run(runner(), uri) is BackupResult.Completed)
        assertEquals(listOf("wt", "w"), docs.openModes.filter { it.startsWith("w") })
        assertEquals(CREATED_AT, lastBackupAt())
    }

    @Test
    fun aDocumentThatAlreadyHadContentIsOverwrittenOnSuccess() {
        db.seedBackupRows(3)
        rememberOldBackup()
        val uri = docs.createFile(ByteArray(100_000) { 7 })
        assertTrue(run(runner(), uri) is BackupResult.Completed)
        assertEquals(CREATED_AT, lastBackupAt())
        assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
    }

    @Test
    fun everyVisitPointingAtAPlaceKeepsItsReferenceAcrossPageBoundaries() {
        db.seedBackupRows(12)
        // 방문이 다른 묶음에 있는 장소를 가리키게 섞는다(여러 방문이 한 장소를 가리키기도 한다).
        db.openHelper.writableDatabase.execSQL("UPDATE visit SET placeRef = 'place-' || ((rowid * 7) % 12) WHERE rowid % 4 <> 0")
        val expected = ArrayList<Pair<String, String>>()
        db.openHelper.readableDatabase.query("SELECT v.id, p.id FROM visit v JOIN place p ON p.id = v.placeRef ORDER BY v.rowid").use { c ->
            while (c.moveToNext()) expected.add(c.getString(0) to c.getString(1))
        }
        assertTrue(expected.size >= 9)
        for (size in listOf(1, 5, 100)) {
            val uri = docs.createFile()
            assertTrue(run(runner(pageSize = size), uri) is BackupResult.Completed)
            val kept = readBackup(docs.bytes(uri)!!, root).visits.mapNotNull { v -> v.placeRef?.let { v.id to it } }
            assertEquals(expected, kept)
        }
    }

    /** 파일 검사는 쓴 것끼리만 견주므로, DB 에 있던 행이 파일에 못 간 것은 DB 의 `COUNT(*)` 로만 드러난다. */
    @Test
    fun aRowThatNeverReachesTheFileFailsTheBackup() {
        db.seedBackupRows(4)
        rememberOldBackup()
        val before = db.snapshot()
        var pages = 0
        // 읽는 도중 아직 안 읽은 표의 행이 사라진 것처럼 만든다(실패하면 트랜잭션이 되돌아가 DB 는 그대로다).
        val runner = runner(pageSize = 100, pageHook = {
            if (++pages == 1) db.openHelper.writableDatabase.execSQL("DELETE FROM path_point WHERE rowid = (SELECT MIN(rowid) FROM path_point)")
        })
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner, uri), BackupFailure.CREATE, uri)
        assertTrue(docs.openModes.none { it.startsWith("w") })
        assertEquals(before, db.snapshot())
    }

    /** 건수는 다 맞는데 `placeRef` 만 빠지는 경우. */
    @Test
    fun aPlaceReferenceDroppedByTheWriterFailsTheBackup() {
        db.seedBackupRows(4)
        rememberOldBackup()
        var pages = 0
        // 장소를 다 넘긴 뒤(두 번째 묶음 뒤) 장소의 id 와 그것을 가리키는 방문을 함께 바꾼다: 쓰는 쪽은 새 id 를 몰라 참조를 뺀다.
        val runner = runner(pageSize = 100, pageHook = {
            if (++pages == 2) {
                val raw = db.openHelper.writableDatabase
                raw.execSQL("UPDATE place SET id = 'renamed' WHERE id = 'place-0'")
                raw.execSQL("UPDATE visit SET placeRef = 'renamed' WHERE placeRef = 'place-0'")
            }
        })
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner, uri), BackupFailure.CREATE, uri)
        assertTrue(docs.openModes.none { it.startsWith("w") })
    }

    /**
     * 읽는 쪽에는 기록 하나의 상한(4MiB)이 있고 쓰는 쪽에는 없다. 만든 파일을 검사하는 단계가 있어, 되살리지 못할 파일은 내보내지 않는다.
     * 제어 문자는 JSON 에서 6바이트가 되므로 DB 행은 작게 두고(기기의 `CursorWindow` 는 2MB) 파일 속 기록만 키운다.
     */
    @Test
    fun aRecordTooLargeToBeReadBackFailsBeforeAnythingIsWritten() {
        db.seedBackupRows(3)
        rememberOldBackup()
        fun label(chars: Int) =
            db.openHelper.writableDatabase.execSQL("UPDATE place SET userLabel = ? WHERE id = 'place-0'", arrayOf<Any>("\u0001".repeat(chars)))

        label(600_000) // 파일에서 3.6MB: 상한 아래.
        assertTrue(run(runner(), docs.createFile()) is BackupResult.Completed)

        rememberOldBackup()
        docs.openModes.clear()
        label(800_000) // 4.8MB: 상한 위.
        val before = db.snapshot()
        val steps = ArrayList<BackupStep>()
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(stepHook = { steps.add(it) }), uri), BackupFailure.CREATE, uri)
        assertEquals("DB 는 읽었고 검사에서 걸린다", listOf(BackupStep.CREATING, BackupStep.CHECKING), steps)
        assertTrue(docs.openModes.none { it.startsWith("w") })
        assertEquals(before, db.snapshot())
    }

    // ---- 실패: 쓰기 ----

    private fun assertFailedAndCleaned(result: BackupResult, reason: BackupFailure, uri: Uri) {
        assertEquals(BackupResult.Failed(reason, mayHaveLeftover = false), result)
        assertNull("만든 문서는 지운다", docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun aWriteErrorFailsAndDeletesTheNewDocument() {
        db.seedBackupRows(3)
        rememberOldBackup()
        val before = db.snapshot()
        docs.writeFails = true
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(), uri), BackupFailure.WRITE, uri)
        assertEquals(before, db.snapshot())
    }

    @Test
    fun aWriteThatBreaksHalfwayFailsAndDeletesThePartialDocument() {
        db.seedBackupRows(8)
        rememberOldBackup()
        val uri = docs.createFile()
        val document = HookedDocument(document(uri), beforeWrite = { if (it >= 256) throw IOException("synthetic") })
        assertFailedAndCleaned(run(runner(), document), BackupFailure.WRITE, uri)
    }

    @Test
    fun aDocumentThatCannotBeOpenedForWritingFails() {
        rememberOldBackup()
        docs.refuseWrite = true
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(), uri), BackupFailure.WRITE, uri)
    }

    @Test
    fun aSilentlyTruncatedWriteIsCaughtByReadingBack() {
        db.seedBackupRows(5)
        rememberOldBackup()
        docs.truncateWrites = true
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(), phone(uri)), BackupFailure.MISMATCH, uri)
    }

    @Test
    fun aByteChangedWithoutChangingTheLengthIsCaughtByReadingBack() {
        db.seedBackupRows(5)
        rememberOldBackup()
        docs.corruptWrites = true
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(), phone(uri)), BackupFailure.MISMATCH, uri)
    }

    @Test
    fun leftoverBytesFromAProviderThatDoesNotTruncateAreAMismatchAndTheOldDocumentIsKept() {
        db.seedBackupRows(3)
        rememberOldBackup()
        docs.refuseWt = true
        val uri = docs.createFile(ByteArray(200_000) { 7 })
        val result = run(runner(), phone(uri))
        assertEquals(BackupResult.Failed(BackupFailure.MISMATCH, mayHaveLeftover = true, overwroteExisting = true), result)
        assertEquals("지우지 않는다", 200_000, docs.bytes(uri)!!.size)
        assertNull(lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun aDocumentThatHadContentIsNeverDeletedWhenWritingFails() {
        rememberOldBackup()
        docs.writeFails = true
        val old = ByteArray(50) { 9 }
        val uri = docs.createFile(old)
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true, overwroteExisting = true), run(runner(), uri))
        assertNotNull(docs.bytes(uri))
        assertNull(lastBackupAt())
    }

    @Test
    fun contentIsNoticedEvenWhenTheProviderDoesNotReportASize() {
        docs.writeFails = true
        docs.reportSize = false
        val uri = docs.createFile(ByteArray(50) { 9 })
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true, overwroteExisting = true), run(runner(), uri))
        assertNotNull(docs.bytes(uri))
    }

    @Test
    fun aDocumentWhoseContentCannotBeKnownIsNotDeleted() {
        docs.refuseRead = true
        docs.reportSize = false
        docs.writeFails = true
        val uri = docs.createFile()
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true), run(runner(), uri))
        assertNotNull(docs.bytes(uri))
    }

    @Test
    fun aProviderThatCannotDeleteLeavesAWarning() {
        docs.writeFails = true
        docs.refuseDelete = true
        val uri = docs.createFile()
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true), run(runner(), uri))
        assertNotNull(docs.bytes(uri))
    }

    // ---- 실패: 만들기 ----

    /** 파일에 적을 수 없는 값(무한대)이 있으면 만들기 자체가 실패한다. */
    private fun breakTheDatabase() {
        db.seedBackupRows(3)
        db.openHelper.writableDatabase.execSQL("UPDATE visit SET probability = 9e999")
    }

    @Test
    fun aCreationFailureNeverTouchesTheDestinationAndDeletesTheEmptyDocument() {
        breakTheDatabase()
        rememberOldBackup()
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(), uri), BackupFailure.CREATE, uri)
        assertTrue("고른 곳을 쓰기로 연 적이 없다", docs.openModes.none { it.startsWith("w") })
    }

    @Test
    fun aCreationFailureLeavesAnExistingDocumentAsItWas() {
        breakTheDatabase()
        rememberOldBackup()
        val old = ByteArray(50) { 9 }
        val uri = docs.createFile(old)
        assertEquals(BackupResult.Failed(BackupFailure.CREATE, mayHaveLeftover = false), run(runner(), uri))
        assertArrayEquals(old, docs.bytes(uri))
        assertEquals("열지 않았으면 마지막 백업 날짜는 그대로", OLD_BACKUP, lastBackupAt())
    }

    @Test
    fun noRoomForTheTempFileIsACreationFailure() {
        rememberOldBackup()
        val notADirectory = File(root, "blocked").also { it.writeText("x") }
        val uri = docs.createFile()
        val result = run(runner(dir = File(notADirectory, "work")), uri)
        assertEquals(BackupResult.Failed(BackupFailure.CREATE, mayHaveLeftover = false), result)
        assertNull(docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
    }

    @Test
    fun savingIntoThisAppIsRefusedBeforeAnythingIsWritten() {
        db.seedBackupRows(3)
        rememberOldBackup()
        val uri = docs.createFile()
        val result = run(runner(ownAuthority = FakeDocumentsProvider.AUTHORITY), uri)
        assertFailedAndCleaned(result, BackupFailure.OWN_INBOX, uri)
        assertTrue(docs.openModes.none { it.startsWith("w") })
    }

    // ---- 확인하지 못함 ----

    // ---- 늦게 저장하는 제공자 ----

    @Test
    fun theDefaultWaitsGrowAndAddUpToAboutFifteenSeconds() {
        val waits = BackupRunner.CONFIRM_DELAYS_MS
        assertEquals(waits.sorted(), waits)
        assertTrue("${waits.sum()}", waits.sum() in 12_000L..18_000L)
    }

    @Test
    fun aDocumentThatIsSavedLateIsReadAgainUntilItMatches() {
        db.seedBackupRows(5)
        for (asPipe in listOf(false, true)) {
            rememberOldBackup()
            docs.staleReads = 2
            val uri = docs.createFile()
            val document = HookedDocument(document(uri), asPipe = asPipe)
            assertTrue(run(runner(), document) is BackupResult.Completed)
            assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
            assertEquals(CREATED_AT, lastBackupAt())
        }
    }

    @Test
    fun aDocumentThatCanBeReopenedOnlyAfterAWhileIsCompleted() {
        db.seedBackupRows(3)
        docs.refuseReopenTimes = 3
        val uri = docs.createFile()
        assertTrue(run(runner(), uri) is BackupResult.Completed)
        assertEquals(CREATED_AT, lastBackupAt())
    }

    @Test
    fun whatWentThroughAPipeAndNeverMatchesIsUnverifiedAndKept() {
        db.seedBackupRows(5)
        rememberOldBackup()
        docs.staleReads = Int.MAX_VALUE
        val uri = docs.createFile()
        val document = HookedDocument(phone(uri), asPipe = true)
        assertEquals(BackupResult.Unverified, run(runner(), document))
        // 쓴 뒤 처음 한 번과 쉴 때마다 한 번씩 읽는다(쓰기 전에 내용을 보는 열기는 여기 세지 않는다).
        assertEquals(1 + 3, document.opens)
        assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun whatPhoneStorageNeverReadsBackTheSameFailsAfterAllTheRetries() {
        db.seedBackupRows(5)
        rememberOldBackup()
        docs.staleReads = Int.MAX_VALUE
        val uri = docs.createFile()
        val document = HookedDocument(phone(uri))
        assertFailedAndCleaned(run(runner(), document), BackupFailure.MISMATCH, uri)
        assertEquals(1 + 3, document.opens)
    }

    @Test
    fun bothPhoneStorageProvidersDeleteTheNewDocumentOnAMismatch() {
        db.seedBackupRows(3)
        for (authority in listOf(EXTERNAL_STORAGE, DOWNLOADS)) {
            rememberOldBackup()
            docs.truncateWrites = true
            val uri = docs.createFile()
            assertFailedAndCleaned(run(runner(), NamedDocument(document(uri), authority)), BackupFailure.MISMATCH, uri)
        }
    }

    /** 파일로 받아 두었다가 닫은 뒤에 올리는 제공자: 보통 파일 디스크립터를 주지만, 직후에 읽은 것이 최종본이 아닐 수 있다. */
    @Test
    fun anUnknownProviderThatSavesAfterAllTheRetriesKeepsTheDocument() {
        db.seedBackupRows(5)
        rememberOldBackup()
        docs.staleReads = Int.MAX_VALUE
        val uri = docs.createFile()
        assertEquals(BackupResult.Unverified, run(runner(), uri))
        // 남은 문서는 온전한 백업이다.
        assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun anUnknownProviderWhoseContentNeverMatchesKeepsTheDocument() {
        db.seedBackupRows(5)
        rememberOldBackup()
        // 이름이 폰 저장소와 비슷해도 정확히 같지 않으면 모르는 제공자다.
        for (authority in listOf(FakeDocumentsProvider.AUTHORITY, "$DOWNLOADS.example")) {
            docs.truncateWrites = true
            val uri = docs.createFile()
            assertEquals(BackupResult.Unverified, run(runner(), NamedDocument(document(uri), authority)))
            assertNotNull("지우지 않는다", docs.bytes(uri))
            assertEquals(OLD_BACKUP, lastBackupAt())
            assertEquals(emptyList<String>(), tempFiles())
        }
    }

    @Test
    fun cancellingWhileWaitingToReadAgainStopsPromptly() {
        db.seedBackupRows(3)
        rememberOldBackup()
        docs.staleReads = Int.MAX_VALUE
        val uri = docs.createFile()
        val document = HookedDocument(document(uri), asPipe = true)
        val job = runner(confirmDelaysMs = listOf(120_000L)).start(document)
        val result = runBlocking {
            withTimeout(30_000) {
                // 첫 다시 읽기가 지나 쉬는 중일 때 취소한다.
                while (document.opens < 1) delay(5)
                delay(300)
                job.cancel()
                job.await()
            }
        }
        assertEquals(BackupResult.Cancelled(mayHaveLeftover = false), result)
        assertEquals(1, document.opens)
        assertNull(docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun whenTheDocumentCannotBeReopenedTheResultIsUnverifiedAndTheFileIsKept() {
        db.seedBackupRows(3)
        rememberOldBackup()
        docs.refuseReopen = true
        val uri = docs.createFile()
        assertEquals(BackupResult.Unverified, run(runner(), uri))
        assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
        assertEquals("확인하지 못하면 마지막 백업 날짜는 그대로", OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun aReadErrorWhileConfirmingIsUnverified() {
        db.seedBackupRows(8)
        rememberOldBackup()
        val uri = docs.createFile()
        val document = HookedDocument(document(uri), beforeRead = { if (it >= 256) throw IOException("synthetic") })
        assertEquals(BackupResult.Unverified, run(runner(), document))
        assertNotNull(docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    // ---- 취소 ----

    private fun assertCancelled(result: BackupResult, uri: Uri) {
        assertEquals(BackupResult.Cancelled(mayHaveLeftover = false), result)
        assertNull("만든 문서는 지운다", docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun cancellingWhileReadingTheDatabase() {
        db.seedBackupRows(8)
        rememberOldBackup()
        lateinit var runner: BackupRunner
        runner = runner(pageHook = { runner.activeJob!!.cancel() })
        val uri = docs.createFile()
        assertCancelled(run(runner, uri), uri)
        assertTrue(docs.openModes.none { it.startsWith("w") })
    }

    @Test
    fun cancellingBeforeAnythingIsWrittenToTheDestination() {
        for (at in listOf(BackupStep.CHECKING)) {
            db.seedBackupRows(8)
            rememberOldBackup()
            lateinit var runner: BackupRunner
            runner = runner(stepHook = { if (it == at) runner.activeJob!!.cancel() })
            val uri = docs.createFile()
            assertCancelled(run(runner, uri), uri)
            assertTrue(docs.openModes.none { it.startsWith("w") })
        }
    }

    @Test
    fun cancellingWhileSaving() {
        db.seedBackupRows(8)
        rememberOldBackup()
        val runner = runner()
        val uri = docs.createFile()
        val document = HookedDocument(document(uri), beforeWrite = { runner.activeJob!!.cancel() })
        assertCancelled(run(runner, document), uri)
    }

    @Test
    fun cancellingWhileConfirming() {
        db.seedBackupRows(8)
        rememberOldBackup()
        val runner = runner()
        val uri = docs.createFile()
        val document = HookedDocument(document(uri), beforeRead = { if (it > 0) runner.activeJob!!.cancel() })
        assertCancelled(run(runner, document), uri)
    }

    @Test
    fun cancellingNeverDeletesADocumentThatHadContent() {
        db.seedBackupRows(3)
        rememberOldBackup()
        val old = ByteArray(50) { 9 }
        val uri = docs.createFile(old)
        lateinit var runner: BackupRunner
        runner = runner(stepHook = { if (it == BackupStep.CHECKING) runner.activeJob!!.cancel() })
        assertEquals(BackupResult.Cancelled(mayHaveLeftover = false), run(runner, uri))
        assertArrayEquals(old, docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
    }

    @Test
    fun aCancelThatArrivesAfterTheLastReadKeepsTheCompletedBackup() {
        db.seedBackupRows(3)
        rememberOldBackup()
        val runner = runner()
        val uri = docs.createFile()
        val document = HookedDocument(phone(uri), afterRead = { runner.activeJob!!.cancel() })
        assertTrue(run(runner, document) is BackupResult.Completed)
        assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
        assertEquals(CREATED_AT, lastBackupAt())
    }

    // ---- 있던 파일을 덮어쓰다가 ----

    /** 저장을 시작하는 순간의 취소는 고른 곳을 열지 않는다: 있던 백업도 마지막 백업 날짜도 그대로다. */
    @Test
    fun cancellingAsSavingStartsLeavesTheExistingBackupAndItsDate() {
        db.seedBackupRows(8)
        lateinit var runner: BackupRunner
        runner = runner(stepHook = { if (it == BackupStep.SAVING) runner.activeJob!!.cancel() })
        rememberOldBackup()
        val old = ByteArray(50) { 9 }
        val uri = docs.createFile(old)

        val result = run(runner, document(uri))

        assertEquals(BackupResult.Cancelled(mayHaveLeftover = false, overwroteExisting = false), result)
        assertArrayEquals(old, docs.bytes(uri))
        assertEquals(OLD_BACKUP, lastBackupAt())
        assertEquals("쓰기로 열지 않는다", emptyList<String>(), docs.openModes.filter { it.startsWith("w") })
    }

    /** 내용이 있던 문서에 쓰다가 끝까지 가지 못하면 마지막 백업 날짜를 믿을 수 없다. */
    @Test
    fun overwritingAndNotCompletingForgetsTheLastBackupDate() {
        db.seedBackupRows(8)
        val runner = runner()
        // 지우는 것은 마지막 백업 날짜뿐이다. `meta` 의 다른 값이 함께 지워지면 백업의 주인과 설치 날짜가 바뀐다.
        val ownerId = MetaStore(db).ownerId()
        val createdAt = MetaStore(db).dbCreatedAt()!!
        fun overwrite(wrap: (Uri) -> BackupDocument): BackupResult {
            rememberOldBackup()
            val result = run(runner, wrap(docs.createFile(ByteArray(50) { 9 })))
            assertNull("$result", lastBackupAt())
            assertEquals("$result", ownerId, db.metaDao().get(MetaStore.OWNER_ID))
            assertEquals("$result", createdAt, MetaStore(db).dbCreatedAt())
            return result
        }
        assertEquals(
            BackupResult.Cancelled(mayHaveLeftover = true, overwroteExisting = true),
            overwrite { HookedDocument(document(it), beforeWrite = { runner.activeJob!!.cancel() }) },
        )
        assertEquals(
            BackupResult.Cancelled(mayHaveLeftover = true, overwroteExisting = true),
            overwrite { HookedDocument(document(it), beforeRead = { runner.activeJob!!.cancel() }) },
        )
        assertEquals(
            BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true, overwroteExisting = true),
            overwrite { HookedDocument(document(it), beforeWrite = { n -> if (n >= 256) throw IOException("synthetic") }) },
        )
        assertEquals(
            BackupResult.Unverified,
            overwrite { HookedDocument(document(it), beforeRead = { throw IOException("synthetic") }) },
        )
    }

    @Test
    fun theDateIsForgottenBeforeAnExistingDocumentIsOpenedButNotForANewOne() {
        db.seedBackupRows(3)
        for ((existing, during) in listOf(ByteArray(50) { 9 } to null, null to OLD_BACKUP)) {
            rememberOldBackup()
            val seen = HashSet<Long?>()
            val uri = docs.createFile(existing)
            assertTrue(run(runner(), HookedDocument(document(uri), beforeWrite = { seen.add(lastBackupAt()) })) is BackupResult.Completed)
            assertEquals(setOf(during), seen)
            assertEquals(CREATED_AT, lastBackupAt())
        }
    }

    /** 열지 못했으면 「있던 내용이 없어졌다」고 말하지 않는다. 날짜는 안전한 쪽으로 지운다. */
    @Test
    fun anExistingDocumentThatCannotBeOpenedIsNotReportedAsOverwritten() {
        rememberOldBackup()
        docs.refuseWrite = true
        val old = ByteArray(50) { 9 }
        val uri = docs.createFile(old)
        assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true, overwroteExisting = false), run(runner(), uri))
        assertArrayEquals(old, docs.bytes(uri))
        assertNull(lastBackupAt())
    }

    // ---- 지워도 되는 빈 문서인가 ----

    @Test
    fun aWrongReportedSizeNeverMakesADocumentWithContentLookEmpty() {
        docs.writeFails = true
        for (wrong in listOf(0L, -1L)) {
            docs.reportedSize = wrong
            val old = ByteArray(50) { 9 }
            val uri = docs.createFile(old)
            assertEquals(BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true, overwroteExisting = true), run(runner(), uri))
            assertArrayEquals("크기 $wrong", old, docs.bytes(uri))
        }
    }

    /** 크기와 읽기가 둘 다 「비었다」고 해야 지운다. */
    @Test
    fun aDocumentIsKeptUnlessBothItsSizeAndItsContentSayEmpty() {
        docs.writeFails = true
        fun kept(what: String) {
            rememberOldBackup()
            val uri = docs.createFile()
            assertEquals(what, BackupResult.Failed(BackupFailure.WRITE, mayHaveLeftover = true), run(runner(), uri))
            assertNotNull(what, docs.bytes(uri))
            assertNull(what, lastBackupAt())
        }
        docs.reportSize = false
        kept("크기를 모른다")
        docs.reportSize = true
        docs.reportedSize = -1L
        kept("크기 -1")
        docs.reportedSize = 0L
        docs.refuseRead = true
        kept("크기 0 인데 읽지 못한다")
    }

    @Test
    fun theOwnInboxDocumentIsDeletedEvenThoughItCannotBeRead() {
        rememberOldBackup()
        docs.refuseRead = true
        val uri = docs.createFile()
        assertFailedAndCleaned(run(runner(ownAuthority = FakeDocumentsProvider.AUTHORITY), uri), BackupFailure.OWN_INBOX, uri)
    }

    @Test
    fun theUserIdInFrontOfAnAuthorityIsNotPartOfIt() {
        fun authority(uri: String) = ResolverBackupDocument(resolver, Uri.parse(uri)).authority
        assertEquals(DOWNLOADS, authority("content://10@$DOWNLOADS/document/1"))
        assertEquals(DOWNLOADS, authority("content://$DOWNLOADS/document/1"))
    }

    // ---- 복사 ----

    /** 복사 묶음(64KiB)보다 큰 파일. */
    @Test
    fun aFileLargerThanOneCopyBufferIsCopiedWhole() {
        db.seedBackupRows(3)
        val random = java.util.Random(1)
        val label = String(CharArray(400_000) { 'a' + random.nextInt(26) })
        db.openHelper.writableDatabase.execSQL("UPDATE place SET userLabel = ? WHERE id = 'place-0'", arrayOf<Any>(label))
        val uri = docs.createFile()
        assertTrue(run(runner(), uri) is BackupResult.Completed)
        assertTrue("${docs.bytes(uri)!!.size}", docs.bytes(uri)!!.size > 3 * 64 * 1024)
        assertEquals(label, readBackup(docs.bytes(uri)!!, root).places.first { it.id == "place-0" }.userLabel)
    }

    @Test
    fun aCopyOfADifferentLengthThanTheTempFileFails() {
        db.seedBackupRows(5)
        for (change in listOf(-10L, 10L)) {
            rememberOldBackup()
            val uri = docs.createFile()
            // 길이를 잰 뒤, 옮기기 전에 임시 파일의 길이를 바꾼다.
            val runner = runner(stepHook = { step ->
                if (step == BackupStep.SAVING) RandomAccessFile(File(workDir, "backup.tmp"), "rw").use { it.setLength(it.length() + change) }
            })
            assertFailedAndCleaned(run(runner, uri), BackupFailure.WRITE, uri)
        }
    }

    // ---- 다시 읽기 ----

    @Test
    fun aDestinationLongerThanTheFileIsNotTheSame() {
        db.seedBackupRows(5)
        rememberOldBackup()
        val uri = docs.createFile()
        // 앞부분이 만든 파일과 똑같고 그 뒤에 한 바이트가 더 있다. 파일 끝에서 읽기가 끊기게 이어 붙인다.
        val longer = object : BackupDocument by phone(uri) {
            override fun openRead(): InputStream = SequenceInputStream(document(uri).openRead(), ByteArrayInputStream(byteArrayOf(0)))
        }
        assertFailedAndCleaned(run(runner(), longer), BackupFailure.MISMATCH, uri)
    }

    @Test
    fun phoneStorageThatCannotBeReadAgainKeepsTheDocument() {
        db.seedBackupRows(3)
        rememberOldBackup()
        docs.refuseReopen = true
        val uri = docs.createFile()
        assertEquals(BackupResult.Unverified, run(runner(), phone(uri)))
        assertSameAsDatabase(readBackup(docs.bytes(uri)!!, root))
        assertEquals(OLD_BACKUP, lastBackupAt())
    }

    // ---- 한 번에 하나, 남은 임시 파일 ----

    @Test
    fun onlyOneBackupRunsAtATimeAndClearingLeftoversDoesNotTouchTheRunningOne() {
        db.seedBackupRows(3)
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val runner = runner(stepHook = {
            if (it == BackupStep.CHECKING) {
                inside.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        })
        val first = docs.createFile()
        val job = runner.start(first)
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        val second = docs.createFile()
        try {
            runner.start(second)
            fail("두 번째가 시작됐다")
        } catch (_: IllegalStateException) {
        }
        assertNotNull("거절한 문서는 건드리지 않는다", docs.bytes(second))
        runner.clearLeftovers()
        assertEquals("도는 일의 임시 파일은 남는다", 1, tempFiles().size)
        release.countDown()
        assertTrue(runBlocking { job.await() } is BackupResult.Completed)
        assertNull(runner.activeJob)
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun filesLeftByADeadProcessAreRemovedByTheCleanupAndByTheNextBackup() {
        workDir.mkdirs()
        File(workDir, "backup.tmp").writeText("synthetic leftover")
        File(workDir, "other").mkdirs()
        runner().clearLeftovers()
        assertEquals(emptyList<String>(), tempFiles())

        File(workDir, "stale").writeText("synthetic leftover")
        val atStart = ArrayList<List<String>>()
        val runner = runner(stepHook = { if (it == BackupStep.CREATING) atStart.add(tempFiles()) })
        assertTrue(run(runner, docs.createFile()) is BackupResult.Completed)
        assertEquals(listOf(listOf("backup.tmp")), atStart)
        assertEquals(emptyList<String>(), tempFiles())
    }

    @Test
    fun resultsDoNotCarryValuesInToString() {
        db.seedBackupRows(2)
        val result = run(runner(), docs.createFile())
        assertFalse(result.toString().contains(CREATED_AT.toString()))
    }

    private companion object {
        const val CREATED_AT = 1_798_156_800_000L
        const val OLD_BACKUP = 1_700_000_000_000L
    }
}
