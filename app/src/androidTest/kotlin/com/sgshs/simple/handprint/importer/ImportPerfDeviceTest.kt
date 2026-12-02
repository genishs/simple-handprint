package com.sgshs.simple.handprint.importer

import android.content.Context
import android.os.Bundle
import android.os.Debug
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.data.AppDatabase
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
 * 에뮬레이터에서 **대형 합성 파일 가져오기**의 시간·힙·WAL 을 잰다(0.1-plan.md T6 완료 기준 마지막 항목, T4 후속 #9-3).
 * 평소 계측 시험(`connectedDebugAndroidTest`)에서는 건너뛴다 — 켜는 법:
 *
 *     adb shell am instrument -w -e perf 1 [-e sizeMb 150] -e class com.sgshs.simple.handprint.importer.ImportPerfDeviceTest \
 *         com.sgshs.simple.handprint.test/androidx.test.runner.AndroidJUnitRunner
 *
 * 합성 파일을 기기 안에서 만들고(생성기는 힙 64MB 로도 스트리밍한다), **파일 DB**(WAL)에 첫 가져오기 → 같은 파일 재가져오기를 돈다. 결과는
 * `INSTRUMENTATION_STATUS` 줄(`perf.*`)로 나온다. 값은 전부 합성이다 — 실제 파일은 에뮬레이터에 옮기지 않는다.
 */
@RunWith(AndroidJUnit4::class)
class ImportPerfDeviceTest {
    private class Sampler(private val db: File, private val wal: File) : Thread() {
        @Volatile var javaUsedPeak = 0L
        @Volatile var javaPssPeakKb = 0L
        @Volatile var nativePeak = 0L
        @Volatile var walPeak = 0L
        @Volatile var dbPeak = 0L
        private val stop = AtomicBoolean(false)

        override fun run() {
            val mi = Debug.MemoryInfo()
            while (!stop.get()) {
                val rt = Runtime.getRuntime()
                javaUsedPeak = maxOf(javaUsedPeak, rt.totalMemory() - rt.freeMemory())
                nativePeak = maxOf(nativePeak, Debug.getNativeHeapAllocatedSize())
                Debug.getMemoryInfo(mi)
                javaPssPeakKb = maxOf(javaPssPeakKb, mi.getMemoryStat("summary.java-heap")?.toLongOrNull() ?: 0L)
                walPeak = maxOf(walPeak, wal.length())
                dbPeak = maxOf(dbPeak, db.length())
                try {
                    sleep(250)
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

    @Test
    fun importTheLargeSyntheticFileTwice() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("perf=1 일 때만 돈다", args.getString("perf") == "1")
        val sizeMb = args.getString("sizeMb")?.toLong() ?: 150L
        val context = ApplicationProvider.getApplicationContext<Context>()

        val file = File(context.cacheDir, "perf-large.fixture.json")
        val t0 = System.nanoTime()
        val stats = BufferedOutputStream(file.outputStream(), 1 shl 16).use { SyntheticExport(SyntheticConfig(seed = 20260101L, targetBytes = sizeMb shl 20)).write(it) }
        report("generateMs", (System.nanoTime() - t0) / 1_000_000)
        report("fileBytes", file.length())
        report("javaHeapLimitMb", Runtime.getRuntime().maxMemory() shr 20)
        report("segments", stats.segments)
        report("pathPointsInFile", stats.pathPoints)

        val dbName = "perf.db"
        for (suffix in listOf("", "-wal", "-shm", "-journal")) context.getDatabasePath(dbName + suffix).delete()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        val copiesDir = File(context.cacheDir, "perf-originals").also { it.deleteRecursively() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runner = ImportRunner(db, OriginalCopies(copiesDir), scope)
        val dbFile = context.getDatabasePath(dbName)
        val walFile = File(dbFile.path + "-wal")
        try {
            var firstResult: ImportResult? = null
            for (round in 1..2) {
                System.gc()
                val sampler = Sampler(dbFile, walFile).also { it.start() }
                val started = System.nanoTime()
                val outcome = runBlocking { runner.start(FileImportSource(file)).await() }
                val ms = (System.nanoTime() - started) / 1_000_000
                sampler.finish()
                assertTrue("Done 이어야 한다: ${outcome::class.simpleName}", outcome is ImportOutcome.Done)
                val r = (outcome as ImportOutcome.Done).result
                report("r$round.importMs", ms)
                report("r$round.javaUsedPeakMb", sampler.javaUsedPeak shr 20)
                report("r$round.javaPssPeakMb", sampler.javaPssPeakKb shr 10)
                report("r$round.nativePeakMb", sampler.nativePeak shr 20)
                report("r$round.walPeakMb", sampler.walPeak shr 20)
                report("r$round.dbPeakMb", sampler.dbPeak shr 20)
                report("r$round.walAfterMb", walFile.length() shr 20)
                report("r$round.dbAfterMb", dbFile.length() shr 20)
                report("r$round.visits", "new=${r.visits.new} upd=${r.visits.updated} same=${r.visits.unchanged} dup=${r.visits.inFileDup} conf=${r.visits.keyConflict}")
                report("r$round.activities", "new=${r.activities.new} upd=${r.activities.updated} same=${r.activities.unchanged} dup=${r.activities.inFileDup} conf=${r.activities.keyConflict}")
                report("r$round.points", "new=${r.pathPoints.new} upd=${r.pathPoints.updated} same=${r.pathPoints.unchanged} dup=${r.pathPoints.inFileDup}")
                report("r$round.alreadyImported", r.alreadyImported)
                report("r$round.copyMb", OriginalCopies(copiesDir).list().sumOf { File(copiesDir, it).length() } shr 20)
                if (round == 1) {
                    firstResult = r
                    assertEquals(stats.uniqueVisits.toLong(), r.visits.new)
                    assertEquals(stats.uniqueActivities.toLong(), r.activities.new)
                    assertEquals(stats.uniquePathPoints.toLong(), r.pathPoints.new)
                } else {
                    assertEquals("재가져오기: 새로 0", 0L, r.visits.new + r.activities.new + r.pathPoints.new)
                    assertEquals("재가져오기: 갱신 0", 0L, r.visits.updated + r.activities.updated + r.pathPoints.updated)
                    assertEquals(firstResult!!.visits.new, r.visits.unchanged)
                    assertEquals(firstResult.pathPoints.new, r.pathPoints.unchanged)
                    assertTrue(r.alreadyImported)
                }
            }
            report("rows.visit", db.visitDao().count())
            report("rows.activity", db.activityDao().count())
            report("rows.pathPoint", db.pathPointDao().count())
        } finally {
            db.close()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) context.getDatabasePath(dbName + suffix).delete()
            copiesDir.deleteRecursively()
            file.delete()
        }
    }
}
