package com.sgshs.simple.handprint.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.FailureKind
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * DB 가 **정말로** 가득 차면(`SQLITE_FULL`) 「공간이 모자람」으로 끝난다. 예외를 끼워 넣지 않고 `PRAGMA max_page_count` 로 채운다:
 * SQLite 가 스스로 되돌린 뒤의 `cannot rollback - no transaction is active` 가 원래 예외를 덮지 않아야 한다.
 */
@RunWith(AndroidJUnit4::class)
class DiskFullTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var source: ImportEnv
    private lateinit var phone: ImportEnv
    private lateinit var dir: File

    private val big by lazy { synthBytes(SyntheticConfig(seed = 3, days = 60)).first }

    @Before
    fun setUp() {
        source = ImportEnv(context, dbName = "full-source-${UUID.randomUUID()}.db")
        phone = ImportEnv(context, dbName = "full-phone-${UUID.randomUUID()}.db")
        dir = File(context.cacheDir, "disk-full-" + UUID.randomUUID()).also { it.mkdirs() }
        assertTrue(phone.importAndWait(BytesSource(synthBytes(SyntheticConfig(days = 2)).first)) is ImportOutcome.Done)
    }

    @After
    fun tearDown() {
        source.close()
        phone.close()
        dir.deleteRecursively()
    }

    private fun AppDatabase.number(pragma: String): Long = openHelper.writableDatabase.query(pragma).use {
        it.moveToFirst()
        it.getLong(0)
    }

    /** 지금 크기에서 [extra] 쪽까지만 자라게 한다. 연결마다의 설정이라 쓰기 연결(트랜잭션 안)에서 건다. */
    private fun AppDatabase.capPages(extra: Long) = runInTransaction {
        number("PRAGMA max_page_count = ${number("PRAGMA page_count") + extra}")
    }

    private fun AppDatabase.uncapPages() = runInTransaction { number("PRAGMA max_page_count = 1073741823") }

    @Test
    fun aDatabaseThatFillsUpDuringARestoreSaysNoSpaceAndKeepsTheRecords() {
        assertTrue(source.importAndWait(BytesSource(big)) is ImportOutcome.Done)
        val file = File(dir, "big.handprint")
        writeBackup(source.db, file)
        val runner = RestoreRunner(
            phone.db, File(dir, "work"), phone.scope, {}, System::currentTimeMillis, UuidV7.shared, { Long.MAX_VALUE }, 2L shl 30, 500, RestoreHooks(),
        )
        val preview = (runBlocking { runner.check(com.sgshs.simple.handprint.importer.FileImportSource(file)).await() } as CheckOutcome.Ready).preview
        val before = phone.db.dumpAll(RECORD_TABLES)

        phone.db.capPages(extra = 4)
        val outcome = try {
            runBlocking { runner.restore(preview).await() }
        } finally {
            phone.db.uncapPages()
        }

        assertEquals(RestoreOutcome.Failed(RestoreError.NO_SPACE), outcome)
        assertEquals("기록은 그대로다", before, phone.db.dumpAll(RECORD_TABLES))
    }

    @Test
    fun aDatabaseThatFillsUpDuringAnImportSaysNoSpaceAndKeepsTheRecords() {
        val before = phone.db.dumpAll(RECORD_TABLES)

        phone.db.capPages(extra = 4)
        val outcome = try {
            phone.importAndWait(BytesSource(big))
        } finally {
            phone.db.uncapPages()
        }

        assertTrue("$outcome", outcome is ImportOutcome.Failed && outcome.kind == FailureKind.NO_SPACE)
        assertEquals("기록은 그대로다", before, phone.db.dumpAll(RECORD_TABLES))
    }
}
