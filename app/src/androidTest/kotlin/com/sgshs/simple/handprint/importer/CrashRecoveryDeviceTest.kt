package com.sgshs.simple.handprint.importer

import android.content.Context
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream

/**
 * 가져오는 중 **앱 프로세스를 죽인** 뒤의 상태를 확인한다(0.1-plan.md T6 완료 기준 2번째 줄, 인수 기준 4 「강제 종료」). 두 단계다.
 * 평소 계측 시험에서는 건너뛴다. 둘 다 앱의 **진짜 DB 파일**(`handprint.db`)과 `files/originals` 를 쓴다(앱 데이터가 비어 있어도 된다 — 시작 때 지운다).
 *
 * 1. `-e crash start`: 대형 합성 파일을 가져오기 시작하고, 사본 임시 파일이 생기고 읽기가 진행되면 `perf.crash.ready=1` 을 알린다. 이 시험은 끝나지 않고
 *    기다린다 — 바깥에서 `adb shell am force-stop com.sgshs.simple.handprint` 로 프로세스를 죽인다.
 * 2. `-e crash check`: 다시 열었을 때 기록 테이블 변화 0, 남은 임시 파일 없음(앱 시작 때 [HandprintApp.onCreate] 가 정리한다), `import_record` 없음을 확인하고,
 *    같은 파일을 다시 가져오면 정상(건수 일치)임을 본다.
 *
 *     adb shell am instrument -w -e crash start -e class com.sgshs.simple.handprint.importer.CrashRecoveryDeviceTest com.sgshs.simple.handprint.test/androidx.test.runner.AndroidJUnitRunner
 *     (ready 가 나오면) adb shell am force-stop com.sgshs.simple.handprint
 *     adb shell am instrument -w -e crash check -e class ... (같은 러너)
 */
@RunWith(AndroidJUnit4::class)
class CrashRecoveryDeviceTest {
    private val cfg = SyntheticConfig(seed = 20260303L, targetBytes = 60L shl 20)

    private fun report(key: String, value: Any) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "crash.$key=$value\n") })
    }

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext<Context>() as HandprintApp
    private val file: File get() = File(app.cacheDir, "crash-large.fixture.json")
    private val originals: File get() = File(app.filesDir, "originals")

    private fun parts(): List<String> = originals.listFiles { f -> f.name.endsWith(OriginalCopies.PART_SUFFIX) }?.map { it.name } ?: emptyList()

    @Test
    fun startAnImportAndWaitToBeKilled() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("crash") == "start")
        app.database.wipeAllData()
        app.originalCopies.deleteAll()
        BufferedOutputStream(file.outputStream(), 1 shl 16).use { SyntheticExport(cfg).write(it) }
        report("fileBytes", file.length())

        val job = app.importRunner.start(FileImportSource(file))
        var announced = false
        val deadline = System.currentTimeMillis() + 10 * 60_000L
        while (System.currentTimeMillis() < deadline && job.outcome.isActive) {
            val p = job.progress.value
            if (!announced && parts().isNotEmpty() && (p.fraction ?: 0f) > 0.3f) {
                announced = true
                report("partFilesWhileRunning", parts().size)
                report("progressPercent", ((p.fraction ?: 0f) * 100).toInt())
                report("ready", 1)
            }
            Thread.sleep(50)
        }
        // 여기에 닿았다면 죽이지 못한 것이다(너무 빨리 끝남).
        report("finishedWithoutBeingKilled", 1)
    }

    @Test
    fun afterTheKillTablesAreUntouchedLeftoversAreGoneAndReimportWorks() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("crash") == "check")
        val db = app.database
        // (앱 시작 때 recoverLeftovers 가 비동기로 돈다 → 끝나길 잠깐 기다린다)
        val until = System.currentTimeMillis() + 5_000
        while (parts().isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)

        assertEquals("방문 변화 0", 0L, db.visitDao().count())
        assertEquals("이동 변화 0", 0L, db.activityDao().count())
        assertEquals("경로 점 변화 0", 0L, db.pathPointDao().count())
        assertEquals(0L, db.placeDao().count())
        assertEquals("죽었으므로 import_record 도 없다", 0L, db.importRecordDao().count())
        assertEquals("남은 임시 파일이 지워졌다", emptyList<String>(), parts())
        assertEquals("사본도 없다", emptyList<String>(), app.originalCopies.list())
        report("tablesUntouched", 1)
        report("leftoverParts", parts().size)

        // 다시 가져오면 정상이다
        val stats = SyntheticExport(cfg).write(NullOut)
        val src = if (file.exists()) file else File(app.cacheDir, "crash-large.fixture.json").also { f ->
            BufferedOutputStream(f.outputStream(), 1 shl 16).use { SyntheticExport(cfg).write(it) }
        }
        val outcome = runBlocking { app.importRunner.start(FileImportSource(src)).await() }
        assertTrue("Done: ${outcome::class.simpleName}", outcome is ImportOutcome.Done)
        val r = (outcome as ImportOutcome.Done).result
        assertEquals(stats.uniqueVisits.toLong(), r.visits.new)
        assertEquals(stats.uniqueActivities.toLong(), r.activities.new)
        assertEquals(stats.uniquePathPoints.toLong(), r.pathPoints.new)
        assertEquals(1, app.originalCopies.list().size)
        assertEquals(emptyList<String>(), parts())
        report("reimportOk", 1)

        db.wipeAllData()
        app.originalCopies.deleteAll()
        src.delete()
    }

    private object NullOut : OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }
}
