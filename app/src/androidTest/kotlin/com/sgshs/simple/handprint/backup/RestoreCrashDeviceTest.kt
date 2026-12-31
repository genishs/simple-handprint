package com.sgshs.simple.handprint.backup

import android.content.Context
import android.os.Bundle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.core.backup.BackupFormat
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.ImportRunner
import com.sgshs.simple.handprint.importer.OriginalCopies
import com.sgshs.simple.handprint.importer.fixtureBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedOutputStream
import java.io.File

/**
 * 되살리는 중 **앱 프로세스를 죽인** 뒤의 상태(0.2 T4 완료 기준 「강제 종료」). `CrashRecoveryDeviceTest` 와 같은 두 단계이고
 * 평소에는 건너뛴다. 앱의 진짜 DB 를 쓰므로 **시험용 에뮬레이터에서만** 돌린다.
 *
 *     adb shell am instrument -w -e restoreCrash start -e at batch|commit -e class com.sgshs.simple.handprint.backup.RestoreCrashDeviceTest <러너>
 *     (crash.ready=1 이 나오면) adb shell am force-stop com.sgshs.simple.handprint
 *     adb shell am instrument -w -e restoreCrash check -e class ... <러너>
 */
@RunWith(AndroidJUnit4::class)
class RestoreCrashDeviceTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext<Context>() as HandprintApp
    private val backupFile: File get() = File(app.cacheDir, "crash-backup.handprint")
    private val beforeFile: File get() = File(app.cacheDir, "crash-before.txt")

    private fun arg(name: String) = InstrumentationRegistry.getArguments().getString(name)

    private fun report(key: String, value: Any) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "crash.$key=$value\n") })
    }

    /** 다른 설치에서 만든 백업(합성 60MB). */
    private fun makeBackup() {
        val context = app
        val synthetic = File(context.cacheDir, "crash-source.fixture.json")
        BufferedOutputStream(synthetic.outputStream(), 1 shl 16).use { SyntheticExport(SyntheticConfig(seed = 20260404L, targetBytes = 60L shl 20)).write(it) }
        context.deleteDatabase("crash-source.db")
        val db = Room.databaseBuilder(context, AppDatabase::class.java, "crash-source.db").build()
        try {
            val copies = File(context.cacheDir, "crash-originals")
            val runner = ImportRunner(db, OriginalCopies(copies), CoroutineScope(SupervisorJob() + Dispatchers.Default))
            assertTrue(runBlocking { runner.start(FileImportSource(synthetic)).await() } is ImportOutcome.Done)
            MetaStore(db).ownerId()
            writeBackup(db, backupFile)
            copies.deleteRecursively()
        } finally {
            db.close()
            context.deleteDatabase("crash-source.db")
            synthetic.delete()
        }
    }

    @Test
    fun startARestoreAndWaitToBeKilled() {
        assumeTrue(arg("restoreCrash") == "start")
        val atCommit = arg("at") == "commit"
        val db = app.database
        db.wipeAllData()
        app.originalCopies.deleteAll()
        makeBackup()
        report("backupBytes", backupFile.length())
        // 폰에는 다른 기록이 이미 있다.
        val small = File(app.cacheDir, "crash-phone.fixture.json").apply { writeBytes(fixtureBytes("segments-timezones")) }
        assertTrue(runBlocking { app.importRunner.start(FileImportSource(small)).await() } is ImportOutcome.Done)
        beforeFile.writeText(db.digest())

        var percent = 0
        fun waitForever() {
            report("percent", percent)
            report("dbBytes", app.getDatabasePath(AppDatabase.FILE_NAME).length())
            report("walBytes", File(app.getDatabasePath(AppDatabase.FILE_NAME).path + "-wal").length())
            report("workFiles", app.restoreWorkDir.list()?.size ?: 0)
            report("ready", 1)
            Thread.sleep(10 * 60_000L)
        }
        var job: RestoreJob<RestoreOutcome>? = null
        val gate = java.util.concurrent.CountDownLatch(1)
        var fired = false
        val runner = RestoreRunner(
            db, app.restoreWorkDir, app.appScope, {}, System::currentTimeMillis, UuidV7.shared, { app.restoreWorkDir.usableSpace },
            BackupFormat.MAX_BYTES, BackupReader.DEFAULT_BATCH_SIZE,
            RestoreHooks(
                afterBatch = {
                    gate.await()
                    percent = ((job!!.progress.value.fraction ?: 0f) * 100).toInt()
                    if (!atCommit && !fired && percent >= 60) {
                        fired = true
                        waitForever()
                    }
                },
                beforeCommit = {
                    percent = 100
                    if (atCommit) waitForever()
                },
            ),
        )
        val preview = (runBlocking { runner.check(FileImportSource(backupFile)).await() } as CheckOutcome.Ready).preview
        report("toAdd", preview.toAdd.total)
        job = runner.restore(preview)
        gate.countDown()
        runBlocking { job.await() }
        report("finishedWithoutBeingKilled", 1)
    }

    @Test
    fun afterTheKillTheDatabaseIsAsItWasAndTheCopyIsGone() {
        assumeTrue(arg("restoreCrash") == "check")
        val db = app.database
        // 앱 시작 때의 정리가 비동기로 돈다.
        val until = System.currentTimeMillis() + 10_000
        while (!app.restoreWorkDir.list().isNullOrEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)

        assertEquals("모든 표(meta·이력 포함)가 되살리기 전과 같다", beforeFile.readText(), db.digest())
        assertEquals(emptyList<String>(), app.restoreWorkDir.list()?.toList() ?: emptyList<String>())
        report("tablesUntouched", 1)

        val runner = app.restoreRunner
        val preview = (runBlocking { runner.check(FileImportSource(backupFile)).await() } as CheckOutcome.Ready).preview
        val outcome = runBlocking { runner.restore(preview).await() }
        assertTrue("다시 되살리면 정상이다: $outcome", outcome is RestoreOutcome.Done)
        assertEquals(preview.toAdd, (outcome as RestoreOutcome.Done).result.added)
        report("restoreAgainOk", 1)

        db.wipeAllData()
        app.originalCopies.deleteAll()
        backupFile.delete()
        beforeFile.delete()
    }
}
