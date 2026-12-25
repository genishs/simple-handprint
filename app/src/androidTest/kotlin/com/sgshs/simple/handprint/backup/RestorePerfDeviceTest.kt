package com.sgshs.simple.handprint.backup

import android.content.Context
import android.os.Bundle
import android.os.Debug
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.recalculatePathDates
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.ImportRunner
import com.sgshs.simple.handprint.importer.OriginalCopies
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 대형 합성 자료(150MB 내보내기 규모)의 **확인·되살리기** 시간·힙·디스크(0.2-plan.md 「규모 목표」). 평소에는 건너뛴다.
 *
 *     adb shell am instrument -w -e perf 1 [-e sizeMb 150] -e class com.sgshs.simple.handprint.backup.RestorePerfDeviceTest <러너>
 *
 * 백업 파일은 「만들기」를 거치지 않고 시험 도구가 DB 에서 바로 쓴다(만들기 시간은 여기서 재지 않는다).
 */
@RunWith(AndroidJUnit4::class)
class RestorePerfDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Sampler(private val files: () -> Triple<Long, Long, Long>) : Thread() {
        @Volatile var javaUsedPeak = 0L
        @Volatile var javaPssPeakKb = 0L
        @Volatile var copyPeak = 0L
        @Volatile var dbPeak = 0L
        @Volatile var walPeak = 0L
        @Volatile var diskPeak = 0L
        private val stop = AtomicBoolean(false)

        override fun run() {
            val mi = Debug.MemoryInfo()
            while (!stop.get()) {
                val rt = Runtime.getRuntime()
                javaUsedPeak = maxOf(javaUsedPeak, rt.totalMemory() - rt.freeMemory())
                Debug.getMemoryInfo(mi)
                javaPssPeakKb = maxOf(javaPssPeakKb, mi.getMemoryStat("summary.java-heap")?.toLongOrNull() ?: 0L)
                val (copy, db, wal) = files()
                copyPeak = maxOf(copyPeak, copy)
                dbPeak = maxOf(dbPeak, db)
                walPeak = maxOf(walPeak, wal)
                diskPeak = maxOf(diskPeak, copy + db + wal)
                try {
                    sleep(100)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }

        fun finish() {
            stop.set(true)
            interrupt()
            join()
        }
    }

    private fun report(key: String, value: Any) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "perf.$key=$value\n") })
    }

    private val workDir = File(context.noBackupFilesDir, "perf-backup-work")

    private fun <T> measure(label: String, dbName: String, block: () -> T): T {
        val dbFile = context.getDatabasePath(dbName)
        val walFile = File(dbFile.path + "-wal")
        System.gc()
        val sampler = Sampler { Triple(workDir.listFiles()?.sumOf { it.length() } ?: 0L, dbFile.length(), walFile.length()) }.also { it.start() }
        val started = System.nanoTime()
        val result = block()
        report("$label.ms", (System.nanoTime() - started) / 1_000_000)
        sampler.finish()
        report("$label.javaUsedPeakMb", sampler.javaUsedPeak shr 20)
        report("$label.javaPssPeakMb", sampler.javaPssPeakKb shr 10)
        report("$label.copyPeakKb", sampler.copyPeak shr 10)
        report("$label.dbPeakMb", sampler.dbPeak shr 20)
        report("$label.walPeakMb", sampler.walPeak shr 20)
        report("$label.copyDbWalPeakMb", sampler.diskPeak shr 20)
        return result
    }

    @Test
    fun checkAndRestoreTheLargeData() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("perf=1 일 때만 돈다", args.getString("perf") == "1")
        val sizeMb = args.getString("sizeMb")?.toLong() ?: 150L
        report("javaHeapLimitMb", Runtime.getRuntime().maxMemory() shr 20)

        val synthetic = File(context.cacheDir, "perf-restore.fixture.json")
        BufferedOutputStream(synthetic.outputStream(), 1 shl 16).use { SyntheticExport(SyntheticConfig(seed = 20260101L, targetBytes = sizeMb shl 20)).write(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val backup = File(context.cacheDir, "perf.handprint")
        val names = listOf("perf-source.db", "perf-phone.db")
        names.forEach { context.deleteDatabase(it) }
        workDir.deleteRecursively()

        val source = Room.databaseBuilder(context, AppDatabase::class.java, names[0]).build()
        val phone = Room.databaseBuilder(context, AppDatabase::class.java, names[1]).build()
        try {
            val copies = File(context.cacheDir, "perf-originals")
            val importer = ImportRunner(source, OriginalCopies(copies), scope)
            val imported = measure("sourceImport", names[0]) { runBlocking { importer.start(FileImportSource(synthetic)).await() } }
            assertTrue(imported is ImportOutcome.Done)
            synthetic.delete()
            copies.deleteRecursively()
            MetaStore(source).ownerId()
            val manifest = writeBackup(source, backup)
            report("backup.fileKb", backup.length() shr 10)
            report("backup.recordsBytes", manifest.recordsBytes)
            report("rows.visit", manifest.counts.visits)
            report("rows.activity", manifest.counts.activities)
            report("rows.pathPoint", manifest.counts.pathPoints)

            val runner = RestoreRunner(phone, workDir, scope)
            fun check(label: String) = measure(label, names[1]) {
                (runBlocking { runner.check(FileImportSource(backup)).await() } as CheckOutcome.Ready).preview
            }

            val empty = check("checkOnEmptyPhone")
            val restored = measure("restoreIntoEmpty", names[1]) { runBlocking { runner.restore(empty).await() } }
            assertEquals(manifest.counts.pathPoints, (restored as RestoreOutcome.Done).result.added.pathPoints)
            report("restoreIntoEmpty.dbAfterMb", context.getDatabasePath(names[1]).length() shr 20)

            val full = check("checkAndCompareOnFullPhone")
            assertTrue(full.comparison!!.allPhoneRecordsInFile)
            assertEquals(0L, full.comparison!!.changedOnPhone)
            assertEquals(0L, full.toAdd.total)
            val again = measure("restoreOnFullPhone", names[1]) { runBlocking { runner.restore(full).await() } }
            assertEquals(0L, (again as RestoreOutcome.Done).result.added.total)

            val changed = measure("recalculatePathDates", names[1]) { phone.recalculatePathDates() }
            report("recalculatePathDates.changed", changed)
            report("workFilesAfter", workDir.list()?.size ?: 0)
            // 검사만(폰 조회 없이)의 시간: 읽기·해시가 차지하는 몫.
            measure("readOnly", names[1]) { BackupReader().read(backup) }
        } finally {
            source.close()
            phone.close()
            names.forEach { context.deleteDatabase(it) }
            workDir.deleteRecursively()
            backup.delete()
            synthetic.delete()
        }
    }
}
