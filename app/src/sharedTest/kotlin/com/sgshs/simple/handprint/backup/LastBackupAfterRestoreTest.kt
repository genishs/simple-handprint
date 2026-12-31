package com.sgshs.simple.handprint.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.ImportRunner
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
 * 되살린 뒤의 「마지막 백업」 상태(0.2-plan.md T6). 마지막 백업 파일에 없는 기록이 늘었으면 「뒤에 새 기록」이고, 파일이 폰의 기록을 모두 담고 있으면
 * 그 파일이 마지막 백업이다. 가져오기가 더하거나 바꾼 기록도 같은 표시를 남기며, 폰의 시계가 어떻든 같아야 한다.
 */
@RunWith(AndroidJUnit4::class)
class LastBackupAfterRestoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var source: ImportEnv
    private lateinit var phone: ImportEnv
    private lateinit var dir: File

    private val hour = 3_600_000L
    private val t0 = 1_767_571_200_000L

    /** 옛 파일을 만든 때와, 그보다 뒤에 만든 마지막 백업의 때(둘 다 지난 시각). */
    private val old = System.currentTimeMillis() - 48 * hour
    private val newer = System.currentTimeMillis() - 24 * hour

    @Before
    fun setUp() {
        source = ImportEnv(context)
        phone = ImportEnv(context)
        dir = File(context.cacheDir, "after-restore-" + UUID.randomUUID()).also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        source.close()
        phone.close()
        dir.deleteRecursively()
    }

    private fun visit(env: ImportEnv, id: String, start: Long) = env.db.sql(
        "INSERT INTO visit (id,startUtcMs,endUtcMs,hierarchyLevel,startOffsetMin,endOffsetMin,startLocalDate,endLocalDate,placeRef,latE7,lngE7," +
            "semanticType,probability,candidateProbability,visibility,locationPrecision,firstImportId,lastImportId,createdAt,updatedAt,deletedAt) " +
            "VALUES (?,?,?,0,540,540,20260105,20260105,NULL,1,2,'UNKNOWN',NULL,NULL,'private','exact','i','i',1,2,NULL)",
        id, start, start + hour,
    )

    private fun restore(createdAt: Long) {
        val file = File(dir, "${UUID.randomUUID()}.handprint")
        writeBackup(source.db, file, createdAt = createdAt)
        val runner = RestoreRunner(
            phone.db, File(dir, "work"), phone.scope, {}, System::currentTimeMillis, UuidV7.shared, { Long.MAX_VALUE }, 2L shl 30, 500, RestoreHooks(),
        )
        val outcome = runBlocking {
            val preview = (runner.check(FileImportSource(file)).await() as CheckOutcome.Ready).preview
            runner.restore(preview).await()
        }
        assertTrue("$outcome", outcome is RestoreOutcome.Done)
    }

    private fun import(env: ImportEnv, days: Int, seed: Long = 1, clock: () -> Long = System::currentTimeMillis) {
        val runner = ImportRunner(env.db, env.copies, env.scope, clock = clock)
        val outcome = runBlocking { runner.start(BytesSource(synthBytes(SyntheticConfig(seed = seed, days = days)).first)).await() }
        assertTrue("$outcome", outcome is ImportOutcome.Done)
    }

    private fun backedUpAt(at: Long) = MetaStore(phone.db).noteBackupHoldsAll(at)

    private fun state() = phone.db.readLastBackup()

    @Test
    fun anEmptyPhoneThatRestoresIsBackedUpAsOfTheDayTheFileWasMade() {
        visit(source, "a", t0)
        restore(old)
        assertEquals(LastBackup.UpToDate(old), state())
    }

    @Test
    fun anOlderFileThatAddsRecordsToAPhoneWithOtherRecordsLeavesNewRecordsSinceTheLastBackup() {
        visit(phone, "mine", t0)
        backedUpAt(newer)
        visit(source, "old-one", t0 + 5 * hour)
        assertEquals(LastBackup.UpToDate(newer), state())

        restore(old)

        assertEquals("늘어난 기록은 마지막 백업 파일에 없다", LastBackup.NewRecordsSince(newer), state())
    }

    @Test
    fun anOlderFileThatHoldsEverythingButIsOlderThanTheLastBackupStillLeavesNewRecords() {
        visit(phone, "a", t0)
        backedUpAt(newer)
        visit(source, "a", t0)
        visit(source, "gone-since", t0 + 5 * hour)

        restore(old)

        assertEquals(LastBackup.NewRecordsSince(newer), state())
    }

    @Test
    fun aRestoreThatAddsNothingChangesNothing() {
        visit(phone, "mine", t0)
        visit(phone, "both", t0 + 5 * hour)
        backedUpAt(newer)
        visit(source, "both", t0 + 5 * hour)

        restore(old)

        assertEquals(LastBackup.UpToDate(newer), state())
    }

    @Test
    fun aPhoneThatNeverBackedUpStillHasNoBackupAfterAPartialRestore() {
        visit(phone, "mine", t0)
        visit(source, "other", t0 + 5 * hour)

        restore(old)

        assertEquals(LastBackup.Never, state())
    }

    @Test
    fun recordsImportedBeforeRestoringAFileThatHoldsThemAreNotCalledNew() {
        import(phone, days = 2)
        import(source, days = 4)

        restore(old)

        assertEquals("파일이 폰의 기록을 모두 담고 있다", LastBackup.UpToDate(old), state())
    }

    @Test
    fun recordsImportedAfterTheRestoreAreNewAgain() {
        import(source, days = 2)
        restore(old)
        assertEquals(LastBackup.UpToDate(old), state())

        import(phone, days = 3, seed = 7)

        assertEquals(LastBackup.NewRecordsSince(old), state())
    }

    @Test
    fun recordsImportedWithTheClockSetBackAreStillNew() {
        import(phone, days = 2)
        backedUpAt(newer)

        import(phone, days = 3, seed = 7, clock = { newer - 72 * hour })

        assertEquals("시계를 되돌려도 백업에 없는 기록이다", LastBackup.NewRecordsSince(newer), state())
    }

    @Test
    fun importingTheSameRecordsAgainLeavesTheBackupCurrent() {
        import(phone, days = 2)
        backedUpAt(newer)

        import(phone, days = 2)

        assertEquals(LastBackup.UpToDate(newer), state())
    }

    @Test
    fun aDatabaseThatOnlyKnowsTheBackupTimeIsNotCalledCurrent() {
        // 시각을 견주던 0.2 개발판이 남긴 모양: 백업한 때만 있고 표시가 없다. 그 뒤에 무엇이 들어왔는지 알 수 없다.
        visit(phone, "mine", t0)
        MetaStore(phone.db).put(MetaStore.LAST_BACKUP_AT, newer.toString())

        assertEquals(LastBackup.NewRecordsSince(newer), state())
    }
}
