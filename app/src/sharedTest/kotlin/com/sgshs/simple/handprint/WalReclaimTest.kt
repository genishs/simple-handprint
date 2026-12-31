package com.sgshs.simple.handprint

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportStatus
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.PathPointEntity
import com.sgshs.simple.handprint.data.recalculatePathDatesOnce
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.FailureKind
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.TableSnapshot
import com.sgshs.simple.handprint.importer.snapshot
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

/**
 * 큰 트랜잭션이 **되돌아간 뒤에도** 자란 WAL 파일이 남아 폰의 공간을 차지하지 않는지를 **파일 DB** 에서 본다
 * (메모리 DB 에는 WAL 파일이 없다). JVM(Robolectric)과 에뮬레이터 계측 시험 둘 다 돈다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class WalReclaimTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "wal-test-${UUID.randomUUID()}.db"

    private var beforePathDates: () -> Unit = {}
    private var inTransaction: () -> Unit = {}
    private var maxBytes = Long.MAX_VALUE
    private val env by lazy {
        ImportEnv(
            context,
            inTransactionHook = { inTransaction() },
            beforePathDatesHook = { beforePathDates() },
            maxBytes = maxBytes,
            dbName = dbName,
        )
    }

    private val big by lazy {
        synthBytes(SyntheticConfig(seed = 7L, startDate = LocalDate.of(2023, 1, 2), targetBytes = BIG_FILE_BYTES)).first
    }

    @Before
    fun setUp() {
        beforePathDates = {}
        inTransaction = {}
        maxBytes = Long.MAX_VALUE
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun walOf(db: AppDatabase): Long = File(db.openHelper.writableDatabase.path!! + "-wal").length()

    /** 먼저 작은 파일 하나를 넣어 「이전 내용」을 만든다. 성공한 가져오기는 WAL 을 비우고 끝난다. */
    private fun seed(): TableSnapshot {
        env.db.query("PRAGMA journal_mode", null).use {
            it.moveToFirst()
            assertEquals("wal", it.getString(0))
        }
        assertTrue(env.importAndWait(BytesSource(synthBytes(SyntheticConfig(days = 6)).first)) is ImportOutcome.Done)
        assertEquals(0L, walOf(env.db))
        return env.db.snapshot()
    }

    /** 되돌아간 뒤: WAL 은 이력 한 줄만큼만, 기록 테이블은 이전 그대로, 이력은 남는다. */
    private fun assertReclaimed(grown: Long, prior: TableSnapshot, status: ImportStatus) {
        assertTrue("되돌리기 전에는 WAL 이 자라 있어야 시험이 성립한다: $grown", grown > GROWN_BYTES)
        val left = walOf(env.db)
        assertTrue("WAL 이 남았다: $left (자랐던 크기 $grown)", left <= HISTORY_ROW_BYTES)
        assertEquals(prior, env.db.snapshot())
        assertEquals(listOf(ImportStatus.DONE.name, status.name), env.db.importRecordDao().all().sortedBy { it.startedAt }.map { it.status })
    }

    @Test
    fun cancelingAfterManyRowsWereMergedLeavesNoGrownWal() {
        val prior = seed()
        var grown = 0L
        beforePathDates = {
            grown = walOf(env.db)
            env.runner.activeJob!!.cancel()
        }

        val outcome = env.importAndWait(BytesSource(big))

        assertTrue(outcome is ImportOutcome.Cancelled)
        assertReclaimed(grown, prior, ImportStatus.CANCELLED)
    }

    @Test
    fun failingAfterManyRowsWereMergedLeavesNoGrownWal() {
        val prior = seed()
        var grown = 0L
        inTransaction = {
            grown = walOf(env.db)
            throw IOException("synthetic")
        }

        val outcome = env.importAndWait(BytesSource(big))

        assertEquals(FailureKind.IO, (outcome as ImportOutcome.Failed).kind)
        assertReclaimed(grown, prior, ImportStatus.FAILED)
    }

    @Test
    fun goingOverTheSizeLimitAfterManyRowsWereMergedLeavesNoGrownWal() {
        maxBytes = big.size * 6L / 10
        val prior = seed()
        var grown = 0L

        val outcome = env.importAndWait(BytesSource(big, onRead = { grown = maxOf(grown, walOf(env.db)) }))

        assertEquals(FailureKind.TOO_LARGE, (outcome as ImportOutcome.Failed).kind)
        assertReclaimed(grown, prior, ImportStatus.FAILED)
    }

    @Test
    fun anUnsupportedFileAlsoEmptiesTheWalBeforeItsHistoryRow() {
        seed()
        // 지원하지 않는 파일은 아무것도 합치지 않아 WAL 을 키우지 않는다. 앞선 쓰기로 자라 있는 것을 두고 이 길도 비우는지 본다.
        env.db.runInTransaction {
            for (i in 0 until STORED_POINTS) env.db.pathPointDao().insertIgnore(PathPointEntity(1_000L + i, 1, 2, 0, 19700101, "i"))
        }
        val prior = env.db.snapshot()
        val grown = walOf(env.db)

        val outcome = env.importAndWait(BytesSource("""{"locations":[{}]}""".toByteArray()))

        assertTrue(outcome is ImportOutcome.UnsupportedFormat)
        assertReclaimed(grown, prior, ImportStatus.FAILED)
    }

    @Test
    fun aReaderThatKeepsTheWalFromBeingEmptiedChangesNeitherTheOutcomeNorTheData() {
        val prior = seed()
        // WAL 에 확정된 쓰기를 하나 두고 다른 연결이 그 시점을 읽고 있으면, 그동안에는 WAL 을 처음으로 되감을 수 없다.
        MetaStore(env.db).put("walTest", "1")
        val reader = SQLiteDatabase.openDatabase(
            env.db.openHelper.writableDatabase.path!!,
            null,
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
        )
        try {
            // SAVEPOINT 뒤의 첫 읽기부터 RELEASE 까지가 한 읽기 시점이다. SELECT 로 시작하지 않는 문장이라 SAVEPOINT 와 같은 연결에서 돈다.
            reader.execSQL("SAVEPOINT hold")
            reader.rawQuery("WITH t AS (SELECT 1) SELECT count(*) FROM path_point", null).use { it.moveToFirst() }
            inTransaction = { throw IOException("synthetic") }

            val outcome = env.importAndWait(BytesSource(big))

            assertEquals(FailureKind.IO, (outcome as ImportOutcome.Failed).kind)
            assertTrue("읽는 연결이 있어 다 비우지 못한 상황이어야 한다", walOf(env.db) > GROWN_BYTES)
            env.db.checkpointTruncate() // 오류가 아니다
            assertEquals(prior, env.db.snapshot())
            assertEquals(ImportStatus.FAILED.name, env.db.importRecordDao().all().maxBy { it.startedAt }.status)
            reader.execSQL("RELEASE hold")
        } finally {
            reader.close()
        }
        env.db.checkpointTruncate()
        assertEquals(0L, walOf(env.db))
    }

    @Test
    fun aPathDateRecalculationThatFailsAfterManyUpdatesLeavesNoGrownWal() {
        val app = ApplicationProvider.getApplicationContext<HandprintApp>()
        runBlocking { app.pathDatesJob!!.join() }
        // 앱의 DB 는 메인 스레드(시험 스레드)에서 못 읽는다.
        runBlocking(Dispatchers.IO) {
            val db = app.database
            db.wipeAllData()
            val sql = db.openHelper.writableDatabase
            val t = 1_741_564_800_000L
            db.runInTransaction {
                for (i in 0 until DATE_POINTS) db.pathPointDao().insertIgnore(PathPointEntity(t + i * 60_000L, 1, 2, 540, 19990101, "i"))
            }
            // 시각 순으로 고치므로 마지막 점에서 실패하면 나머지를 다 고친 뒤에 되돌아간다(공간 부족 등을 흉내 낸다).
            val last = t + (DATE_POINTS - 1) * 60_000L
            sql.execSQL("CREATE TRIGGER fail_dates BEFORE UPDATE ON path_point WHEN OLD.timeUtcMs = $last BEGIN SELECT RAISE(ABORT, 'x'); END")
            try {
                db.checkpointTruncate()
                val prior = db.snapshot()
                assertTrue(runCatching { db.recalculatePathDatesOnce() }.isFailure)
                val grown = walOf(db)
                assertTrue("되돌린 뒤에 WAL 이 자라 있어야 시험이 성립한다: $grown", grown > GROWN_BYTES)

                app.fixStoredPathDates()

                val left = walOf(db)
                assertTrue("WAL 이 남았다: $left (자랐던 크기 $grown)", left <= HISTORY_ROW_BYTES)
                assertEquals(prior, db.snapshot())
                assertNull(MetaStore(db).pathOffsetRule())
            } finally {
                sql.execSQL("DROP TRIGGER fail_dates")
                db.wipeAllData()
            }
        }
    }

    private companion object {
        const val BIG_FILE_BYTES = 8_000_000L
        const val STORED_POINTS = 40_000

        /** 고친 쪽이 SQLite 의 페이지 캐시를 넘어야 확정 전에 WAL 로 흘러나온다. 4만 점은 캐시 안에서 끝나 WAL 이 0 이었다. */
        const val DATE_POINTS = 200_000
        const val GROWN_BYTES = 1L shl 20

        /** 이력 한 줄을 쓰며 WAL 에 새로 생기는 몇 페이지의 여유 있는 상한. */
        const val HISTORY_ROW_BYTES = 64L shl 10
    }
}
