package com.sgshs.simple.handprint.backup

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Debug
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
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
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * 에뮬레이터에서 **큰 합성 자료의 백업 만들기**를 진짜 시스템 저장 화면과 다운로드 폴더로 잰다(0.2-plan.md 「규모 목표」, T3 의 몫).
 * 평소 계측 시험에서는 건너뛴다 — 켜는 법:
 *
 *     adb shell am instrument -w -e perf 1 [-e sizeMb 150] -e class com.sgshs.simple.handprint.backup.BackupPerfDeviceTest \
 *         com.sgshs.simple.handprint.test/androidx.test.runner.AndroidJUnitRunner
 *
 * 파일 DB(WAL)에 가져온 뒤, 저장 화면에서 「저장」을 눌러 받은 문서에 [BackupRunner] 를 돈다. 결과는 `perf.*` 줄로 나온다.
 * 만든 파일은 다운로드 폴더에 남는다(`perf.documentName`). 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class BackupPerfDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun report(key: String, value: Any) {
        inst.sendStatus(2, Bundle().apply { putString("stream", "perf.$key=$value\n") })
    }

    private class Sampler(private val workDir: File) : Thread() {
        @Volatile var javaUsedPeak = 0L
        @Volatile var javaPssPeakKb = 0L
        @Volatile var nativePeak = 0L
        @Volatile var tempPeak = 0L
        private val stop = AtomicBoolean(false)

        override fun run() {
            val mi = Debug.MemoryInfo()
            while (!stop.get()) {
                val rt = Runtime.getRuntime()
                javaUsedPeak = maxOf(javaUsedPeak, rt.totalMemory() - rt.freeMemory())
                nativePeak = maxOf(nativePeak, Debug.getNativeHeapAllocatedSize())
                Debug.getMemoryInfo(mi)
                javaPssPeakKb = maxOf(javaPssPeakKb, mi.getMemoryStat("summary.java-heap")?.toLongOrNull() ?: 0L)
                tempPeak = maxOf(tempPeak, workDir.listFiles()?.sumOf { it.length() } ?: 0L)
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

    /** 시스템 저장 화면을 열고(다운로드 폴더에서 시작) 「저장」을 눌러 문서 하나를 받는다. */
    private fun createInDownloads(scenario: ActivityScenario<ComponentActivity>, name: String): Uri {
        val got = CountDownLatch(1)
        var result: Uri? = null
        scenario.onActivity { activity ->
            val contract = object : ActivityResultContracts.CreateDocument("application/octet-stream") {
                override fun createIntent(context: Context, input: String) = super.createIntent(context, input).putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri("com.android.providers.downloads.documents", "downloads"),
                )
            }
            activity.activityResultRegistry.register("backup-perf", contract) { uri ->
                result = uri
                got.countDown()
            }.launch(name)
        }
        val dev = UiDevice.getInstance(inst)
        val docs = Pattern.compile("com\\.(google\\.)?android\\.documentsui")
        assertTrue("저장 화면이 떠야 한다", dev.wait(Until.hasObject(By.pkg(docs)), 20_000))
        dev.waitForIdle()
        // 저장 화면이 뜬 직후의 첫 눌림은 먹히지 않는 일이 있어(SaveIntoAppDeviceTest 와 같다) 돌려받을 때까지 몇 번 누른다.
        var returned = false
        var attempt = 0
        while (!returned && attempt++ < 5) {
            val bar = dev.wait(Until.findObject(By.pkg(docs).res(dev.currentPackageName, "container_save")), 10_000)
            bar?.findObject(By.res("android:id/button1"))?.click()
            returned = got.await(8, TimeUnit.SECONDS)
        }
        if (!returned) {
            val out = java.io.ByteArrayOutputStream()
            dev.dumpWindowHierarchy(out)
            val texts = Regex("""(?:text|content-desc)="([^"]+)"""").findAll(out.toString(Charsets.UTF_8.name())).map { it.groupValues[1] }.distinct()
            fail("저장 화면이 돌려주어야 한다. 화면: " + texts.take(40).joinToString(" | "))
        }
        report("saveTaps", attempt)
        return checkNotNull(result) { "문서를 받지 못했다" }
    }

    @Test
    fun backUpTheLargeSyntheticDataIntoDownloads() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("perf=1 일 때만 돈다", args.getString("perf") == "1")
        val sizeMb = args.getString("sizeMb")?.toLong() ?: 150L
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dbName = "backup-perf.db"
        context.deleteDatabase(dbName)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        val file = File(context.cacheDir, "perf-large.fixture.json")
        val copiesDir = File(context.cacheDir, "perf-originals").also { it.deleteRecursively() }
        // 앱이 쓰는 폴더 그대로다: 도중에 프로세스를 죽이면 다음 시작의 정리가 지워야 한다.
        val workDir = File(context.noBackupFilesDir, "backup-work")
        try {
            BufferedOutputStream(file.outputStream(), 1 shl 16).use { SyntheticExport(SyntheticConfig(seed = 20260101L, targetBytes = sizeMb shl 20)).write(it) }
            val imported = runBlocking { ImportRunner(db, OriginalCopies(copiesDir), scope).start(FileImportSource(file)).await() }
            assertTrue(imported is ImportOutcome.Done)
            db.checkpointTruncate()
            file.delete()
            report("rows.visit", db.visitDao().count())
            report("rows.activity", db.activityDao().count())
            report("rows.pathPoint", db.pathPointDao().count())
            report("javaHeapLimitMb", Runtime.getRuntime().maxMemory() shr 20)

            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                val name = "synthetic-perf-${System.currentTimeMillis()}.handprint"
                val uri = createInDownloads(scenario, name)
                report("documentAuthority", uri.authority.orEmpty())
                report("documentName", name)

                val marks = LinkedHashMap<BackupStep, Long>()
                val runner = BackupRunner(
                    db = db, resolver = context.contentResolver, workDir = workDir, ownAuthority = "${context.packageName}.documents",
                    appVersion = { "perf" }, scope = scope, stepHook = { marks[it] = System.nanoTime() },
                )
                System.gc()
                val before = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
                val sampler = Sampler(workDir).also { it.start() }
                val started = System.nanoTime()
                val result = runBlocking { runner.start(uri).await() }
                val ended = System.nanoTime()
                sampler.finish()
                assertTrue("완료여야 한다: $result", result is BackupResult.Completed)
                report("totalMs", (ended - started) / 1_000_000)
                val steps = marks.entries.toList()
                for (i in steps.indices) {
                    val end = if (i + 1 < steps.size) steps[i + 1].value else ended
                    report("ms.${steps[i].key}", (end - steps[i].value) / 1_000_000)
                }
                report("javaUsedBeforeMb", before shr 20)
                report("javaUsedPeakMb", sampler.javaUsedPeak shr 20)
                report("javaPssPeakMb", sampler.javaPssPeakKb shr 10)
                report("nativePeakMb", sampler.nativePeak shr 20)
                report("tempDiskPeakBytes", sampler.tempPeak)
                report("workDirAfter", workDir.listFiles()?.size ?: 0)

                // 저장 폴더의 파일을 따로 복사해 다시 읽는다.
                val copy = File(context.cacheDir, "perf-copy.zip")
                context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                report("fileBytes", copy.length())
                val manifest = BackupReader().read(copy)
                report("recordsBytes", manifest.recordsBytes)
                report("counts", manifest.counts)
                assertEquals(db.pathPointDao().count(), manifest.counts.pathPoints)
                assertEquals(db.visitDao().count(), manifest.counts.visits)
                assertTrue(MetaStore(db).lastBackupAt() != null)
                copy.delete()
            }
        } finally {
            db.close()
            context.deleteDatabase(dbName)
            copiesDir.deleteRecursively()
            file.delete()
        }
    }
}
