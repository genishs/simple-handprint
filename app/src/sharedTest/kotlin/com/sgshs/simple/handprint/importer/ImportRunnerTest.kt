package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.parse.ExportFormat
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.ImportStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * 가져오기 파이프라인(0.1-plan.md T6)을 **진짜 SQLite(Room 메모리 DB)와 진짜 파일** 위에서 시험한다. JVM(Robolectric)과 에뮬레이터 계측 시험 둘 다 돈다.
 * 완료 기준: 잘린 파일·취소 → 기록 테이블 변화 0, `import_record` FAILED/CANCELLED, 사본 임시 파일 없음 / 진행률 / 같은 해시 알림 /
 * 인수 기준 2·3·4·10. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class ImportRunnerTest {
    private lateinit var env: ImportEnv

    @Before
    fun setUp() {
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
    }

    @After
    fun tearDown() {
        env.close()
    }

    private val small = SyntheticConfig(days = 6)
    private val smallBytes by lazy { synthBytes(small) }

    private fun done(o: ImportOutcome): ImportResult {
        if (o !is ImportOutcome.Done) fail("Done 이어야 한다: ${o::class.simpleName}")
        return (o as ImportOutcome.Done).result
    }

    private fun records(): List<ImportRecordEntity> = env.db.importRecordDao().all()

    private fun gunzip(f: File): ByteArray = GZIPInputStream(f.inputStream()).use { it.readBytes() }

    // ---- 잘 끝남 ----

    @Test
    fun aFirstImportMergesRecordsDoneAndKeepsAGzipCopyEqualToTheOriginal() {
        val (bytes, stats) = smallBytes
        val r = done(env.importAndWait(BytesSource(bytes)))

        assertEquals(stats.uniqueVisits.toLong(), r.visits.new)
        assertEquals(stats.uniqueActivities.toLong(), r.activities.new)
        assertEquals(stats.uniquePathPoints.toLong(), r.pathPoints.new)
        assertEquals(stats.visitDuplicates.toLong(), r.visits.inFileDup)
        assertEquals(stats.pathPointDuplicates.toLong(), r.pathPoints.inFileDup)
        assertEquals(stats.uniqueVisits.toLong(), env.db.visitDao().count())
        assertEquals(stats.uniquePathPoints.toLong(), env.db.pathPointDao().count())
        assertFalse(r.alreadyImported)
        assertNull(r.previousRange)
        assertNotNull(r.range)
        assertEquals(bytes.size.toLong(), r.sizeBytes)
        assertEquals(sha256Hex(bytes), r.sha256)

        val rec = records().single()
        assertEquals(ImportStatus.DONE.name, rec.status)
        assertEquals(r.importId, rec.id)
        assertEquals(sha256Hex(bytes), rec.sha256)
        assertEquals(bytes.size.toLong(), rec.sizeBytes)
        assertEquals(ExportFormat.DEVICE_EXPORT.name, rec.formatKind)
        assertEquals("synthetic.json", rec.sourceName)
        assertEquals(r.visits.new, rec.visitsNew)
        assertEquals(r.pathPoints.inFileDup, rec.pathPointsInFileDup)
        assertEquals(r.summary.memories, rec.memoriesSeen)

        // 사본: 커밋 뒤에 확정된 이름, 풀면 원본과 바이트까지 같다, 임시 파일은 없다.
        assertEquals(rec.originalCopyName, env.copies.finalName(r.importId))
        assertEquals(listOf(rec.originalCopyName), env.copies.list())
        assertTrue(gunzip(env.copies.file(rec.originalCopyName!!)).contentEquals(bytes))
        assertEquals(emptyList<String>(), env.partFiles())
    }

    @Test
    fun theSameFileTwiceChangesNothingAndTheSecondResultSaysAlreadyImported() {
        val (bytes, _) = smallBytes
        val first = done(env.importAndWait(BytesSource(bytes)))
        val ids = env.db.visitDao().all().map { it.id }
        val before = env.db.snapshot()

        val second = done(env.importAndWait(BytesSource(bytes)))
        assertFalse(first.alreadyImported)
        assertTrue("같은 해시의 DONE 기록이 있으면 결과에 알린다", second.alreadyImported)
        for ((a, b) in listOf(first.visits to second.visits, first.activities to second.activities, first.pathPoints to second.pathPoints)) {
            assertEquals(0L, b.new); assertEquals(0L, b.updated)
            assertEquals(a.new, b.unchanged)
            assertEquals(a.inFileDup, b.inFileDup); assertEquals(a.keyConflict, b.keyConflict)
        }
        assertEquals("합치기는 그대로 탄다 — 건수·id 불변", ids, env.db.visitDao().all().map { it.id })
        assertEquals(before.visits.size, env.db.snapshot().visits.size)
        assertEquals(before.points.size, env.db.snapshot().points.size)
        assertEquals(2, records().size)
        assertEquals("직전 기록의 기간을 함께 준다", first.range, second.previousRange)
    }

    @Test
    fun theKeyOverlapSampleImportsTheSameWayTwice() {
        // 인수 기준 2 ②: 키가 겹치는 파일도 두 번째는 새로 0·갱신 0, 파일 내 중복·키 충돌 건수는 같다. 남은 것은 파일에 먼저 나온 기록이다.
        val bytes = fixtureBytes("key-overlap")
        val first = done(env.importAndWait(BytesSource(bytes)))
        assertTrue(first.visits.inFileDup > 0 && first.visits.keyConflict > 0)
        val second = done(env.importAndWait(BytesSource(bytes)))
        for ((a, b) in listOf(first.visits to second.visits, first.activities to second.activities, first.pathPoints to second.pathPoints)) {
            assertEquals(0L, b.new); assertEquals(0L, b.updated)
            assertEquals(a.inFileDup, b.inFileDup); assertEquals(a.keyConflict, b.keyConflict)
        }
        assertTrue(second.alreadyImported)
    }

    @Test
    fun aShorterFileImportedLaterKeepsEveryExistingRecord() {
        // 인수 기준 3: 앞쪽만 담은 파일을 나중에 넣어도 기존 기록이 사라지지 않는다. 직전 기간을 함께 줘서 화면이 「기간이 줄었다」를 알린다.
        val full = done(env.importAndWait(BytesSource(synthBytes(SyntheticConfig(days = 10)).first)))
        val visitIds = env.db.visitDao().all().map { it.id }.toSet()
        val activityIds = env.db.activityDao().all().map { it.id }.toSet()
        val counts = Triple(env.db.visitDao().count(), env.db.activityDao().count(), env.db.pathPointDao().count())

        val short = done(env.importAndWait(BytesSource(synthBytes(SyntheticConfig(days = 4)).first)))
        assertTrue("기존 방문·이동이 모두 그대로 남아 있다", env.db.visitDao().all().map { it.id }.containsAll(visitIds))
        assertTrue(env.db.activityDao().all().map { it.id }.containsAll(activityIds))
        assertTrue(env.db.visitDao().count() >= counts.first && env.db.activityDao().count() >= counts.second && env.db.pathPointDao().count() >= counts.third)
        assertTrue("이번 기간이 직전보다 짧다", short.range!!.endUtcMs - short.range!!.startUtcMs < full.range!!.endUtcMs - full.range!!.startUtcMs)
        assertEquals(full.range, short.previousRange)
    }

    // ---- 실패 ----

    private fun assertNothingWritten(prior: TableSnapshot) {
        assertEquals("기록 테이블 변화 0", prior, env.db.snapshot())
        assertEquals("사본 임시 파일 없음", emptyList<String>(), env.partFiles())
    }

    @Test
    fun aTruncatedFileFailsLeavesTablesUntouchedAndLeavesOnlyAFailedRecord() {
        val (good, _) = smallBytes
        done(env.importAndWait(BytesSource(good))) // 앞서 가져온 기록이 있어도 건드리지 않는다
        val prior = env.db.snapshot()
        val copiesBefore = env.copies.list()

        val cut = good.copyOf(good.size * 6 / 10)
        val o = env.importAndWait(BytesSource(cut))
        assertTrue(o is ImportOutcome.Failed)
        o as ImportOutcome.Failed
        assertTrue("잘린 파일: TRUNCATED(또는 SYNTAX)", o.kind == FailureKind.TRUNCATED || o.kind == FailureKind.SYNTAX)
        assertNotNull(o.jsonPath)
        assertNothingWritten(prior)
        assertEquals("실패한 가져오기는 사본을 남기지 않는다", copiesBefore, env.copies.list())

        val failed = records().single { it.id == o.importId }
        assertEquals(ImportStatus.FAILED.name, failed.status)
        assertNull(failed.sha256)
        assertNull(failed.originalCopyName)
        assertEquals(0L, failed.visitsNew + failed.pathPointsNew)
        // 그리고 같은 파일을 온전히 다시 넣으면 정상이다
        val again = done(env.importAndWait(BytesSource(good)))
        assertEquals(0L, again.visits.new)
    }

    @Test
    fun aTruncatedFirstImportLeavesEmptyTablesAndNoCopy() {
        val (good, _) = smallBytes
        val o = env.importAndWait(BytesSource(good.copyOf(good.size / 2)))
        assertTrue(o is ImportOutcome.Failed)
        assertTrue(env.db.snapshot().isEmpty)
        assertEquals(emptyList<String>(), env.copies.list())
        assertEquals(emptyList<String>(), env.partFiles())
        assertEquals(ImportStatus.FAILED.name, records().single().status)
    }

    @Test
    fun brokenOrEmptyInputFailsWithAKindAndNoValues() {
        for ((bytes, kinds) in listOf(
            ByteArray(0) to setOf(FailureKind.EMPTY),
            "hello".toByteArray() to setOf(FailureKind.SYNTAX, FailureKind.EMPTY),
            """{"semanticSegments":[{"startTime":}]}""".toByteArray() to setOf(FailureKind.SYNTAX),
        )) {
            val o = env.importAndWait(BytesSource(bytes))
            assertTrue(o is ImportOutcome.Failed)
            assertTrue("${(o as ImportOutcome.Failed).kind}", o.kind in kinds)
        }
        assertTrue(env.db.snapshot().isEmpty)
        assertEquals(emptyList<String>(), env.partFiles())
        assertEquals(3, records().size)
        assertTrue(records().all { it.status == ImportStatus.FAILED.name })
    }

    @Test
    fun aSourceThatCannotBeOpenedFailsAsIo() {
        val broken = object : ImportSource {
            override val displayName: String? = null
            override val sizeBytes: Long? = null
            override fun open() = throw java.io.IOException("열 수 없음")
        }
        val o = env.importAndWait(broken)
        assertTrue(o is ImportOutcome.Failed)
        assertEquals(FailureKind.IO, (o as ImportOutcome.Failed).kind)
        assertEquals(emptyList<String>(), env.partFiles())
        assertEquals(ImportStatus.FAILED.name, records().single().status)
    }

    // ---- 지원하지 않는 형식(인수 기준 10) ----

    @Test
    fun unsupportedFormatsOnlyGetGuidanceAndNeverTouchTheTables() {
        val (good, _) = smallBytes
        done(env.importAndWait(BytesSource(good)))
        val prior = env.db.snapshot()
        val cases = listOf(
            """{"locations":[]}""" to ExportFormat.TAKEOUT_RECORDS,
            """{"timelineObjects":[]}""" to ExportFormat.TAKEOUT_SEMANTIC,
            """[]""" to ExportFormat.IPHONE,
            """{"settings":{}}""" to ExportFormat.UNKNOWN,
        )
        for ((json, format) in cases) {
            val o = env.importAndWait(BytesSource(json.toByteArray()))
            assertTrue(json, o is ImportOutcome.UnsupportedFormat)
            assertEquals(format, (o as ImportOutcome.UnsupportedFormat).format)
            val rec = records().single { it.id == o.importId }
            assertEquals(ImportStatus.FAILED.name, rec.status)
            assertEquals(format.name, rec.formatKind)
        }
        assertEquals(prior, env.db.snapshot())
        assertEquals(1, env.copies.list().size)
        assertEquals(emptyList<String>(), env.partFiles())
    }

    // ---- 취소 ----

    @Test
    fun cancelingMidImportRollsBackTheWholeFileAndRecordsCancelled() {
        // 묶음을 작게(20건) 해서 취소 시점까지 이미 많은 행이 트랜잭션 안에 합쳐져 있게 한다.
        env.close()
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>(), batchSize = 20)
        val (good, _) = synthBytes(SyntheticConfig(days = 40))
        done(env.importAndWait(BytesSource(smallBytes.first)))
        val before = env.db.snapshot()

        lateinit var job: ImportJob
        var visitsWhenCancelled = -1L
        var requested = false
        val source = BytesSource(good) { read ->
            if (!requested && read > good.size / 2) {
                requested = true
                // 같은 스레드(= 트랜잭션 안)에서 세므로 이미 합쳐 넣은 행이 보인다 → 되돌릴 것이 실제로 있다.
                visitsWhenCancelled = env.db.visitDao().count()
                job.cancel()
            }
        }
        job = env.runner.start(source)
        val o = kotlinx.coroutines.runBlocking { job.await() }
        assertTrue(o is ImportOutcome.Cancelled)
        assertTrue("취소 시점에 트랜잭션 안에는 새 행이 있었다", visitsWhenCancelled > before.visits.size)
        assertEquals("기록 테이블 변화 0", before, env.db.snapshot())
        assertEquals(emptyList<String>(), env.partFiles())
        assertEquals("사본은 앞서 가져온 것 하나뿐", 1, env.copies.list().size)
        val rec = records().single { it.id == o.importId }
        assertEquals(ImportStatus.CANCELLED.name, rec.status)
        assertNull(rec.originalCopyName)
        assertNull(env.runner.activeJob)

        // 취소 뒤 같은 파일을 다시 넣으면 정상이다
        val again = done(env.importAndWait(BytesSource(good)))
        assertTrue(again.visits.new > 0)
    }

    @Test
    fun cancelingBeforeAnythingIsReadStillEndsCancelled() {
        val (bytes, _) = smallBytes
        lateinit var job: ImportJob
        val gate = CountDownLatch(1)
        val source = object : ImportSource {
            override val displayName: String? = "x.json"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): java.io.InputStream {
                gate.await(5, TimeUnit.SECONDS)
                return bytes.inputStream()
            }
        }
        job = env.runner.start(source)
        job.cancel()
        gate.countDown()
        val o = kotlinx.coroutines.runBlocking { job.await() }
        assertTrue(o is ImportOutcome.Cancelled)
        assertTrue(env.db.snapshot().isEmpty)
        assertEquals(emptyList<String>(), env.partFiles())
    }

    // ---- 진행률 ----

    @Test
    fun progressRisesFromZeroToOneAndNeverDrops() {
        val (bytes, _) = synthBytes(SyntheticConfig(targetBytes = 3L shl 20))
        val seen = java.util.Collections.synchronizedList(ArrayList<ImportProgress>())
        val source = BytesSource(bytes)
        val job = env.runner.start(source)
        val watcher = Thread {
            var last: ImportProgress? = null
            while (job.outcome.isActive) {
                val p = job.progress.value
                if (p != last) seen += p
                last = p
                Thread.sleep(1)
            }
        }.also { it.start() }
        kotlinx.coroutines.runBlocking { job.await() }
        watcher.join()
        val all = seen + job.progress.value
        assertEquals(ImportProgress.Phase.FINISHED, all.last().phase)
        assertEquals(1f, all.last().fraction!!, 0f)
        var prev = -1f
        for (p in all) {
            val f = p.fraction!!
            assertTrue("줄지 않는다: $prev → $f", f >= prev)
            assertTrue(f in 0f..1f)
            prev = f
        }
        assertTrue("읽는 중 값이 하나 이상 보였다", all.any { it.phase == ImportProgress.Phase.READING && it.bytesRead > 0 })
        var bytesPrev = -1L
        for (p in all) { assertTrue(p.bytesRead >= bytesPrev); bytesPrev = p.bytesRead }
    }

    @Test
    fun withoutAKnownSizeProgressHasNoFractionButCountsSegments() {
        val (bytes, stats) = synthBytes(SyntheticConfig(targetBytes = 2L shl 20))
        val job = env.runner.start(BytesSource(bytes, reportSize = false))
        val during = java.util.Collections.synchronizedList(ArrayList<ImportProgress>())
        val watcher = Thread {
            while (job.outcome.isActive) { during += job.progress.value; Thread.sleep(1) }
        }.also { it.start() }
        val r = done(kotlinx.coroutines.runBlocking { job.await() })
        watcher.join()
        assertTrue("읽는 동안 비율은 없다", during.filter { it.phase != ImportProgress.Phase.FINISHED }.all { it.fraction == null })
        assertEquals(1f, job.progress.value.fraction!!, 0f)
        assertEquals("끝난 뒤 건수가 남는다", stats.segments.toLong(), job.progress.value.segmentsRead)
        assertEquals(stats.segments.toLong(), r.summary.segments)
        assertTrue("건수는 줄지 않는다", during.map { it.segmentsRead }.zipWithNext().all { (a, b) -> b >= a })
    }

    // ---- 사본 규칙 ----

    @Test
    fun onlyTheNewestThreeCopiesAreKeptAndPrunedNamesAreClearedFromTheRecords() {
        val ids = ArrayList<String>()
        for (seed in 1..5) {
            val bytes = synthBytes(SyntheticConfig(seed = seed.toLong(), days = 3)).first
            ids += done(env.importAndWait(BytesSource(bytes))).importId
        }
        assertEquals(ids.takeLast(3).map { env.copies.finalName(it) }, env.copies.list())
        val byId = records().associateBy { it.id }
        for (id in ids.take(2)) assertNull("지운 사본의 이름은 기록에서 비운다", byId.getValue(id).originalCopyName)
        for (id in ids.takeLast(3)) assertEquals(env.copies.finalName(id), byId.getValue(id).originalCopyName)
    }

    @Test
    fun leftoverTempFilesAreRevivedWhenTheirImportCommittedAndDeletedOtherwise() {
        val (bytes, _) = smallBytes
        val r = done(env.importAndWait(BytesSource(bytes)))
        val dir = File(env.dir, "originals")
        // 앱이 죽어 남은 임시 파일을 흉내 낸다: ① 커밋된 가져오기의 것(이름만 못 바꾸고 죽음) ② 커밋 안 된 가져오기의 것
        val committed = File(dir, env.copies.finalName(r.importId))
        val data = committed.readBytes()
        committed.delete()
        File(dir, committed.name + OriginalCopies.PART_SUFFIX).writeBytes(data)
        File(dir, "ffffffff-ffff-7fff-bfff-ffffffffffff.json.gz" + OriginalCopies.PART_SUFFIX).writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(2, env.partFiles().size)

        env.runner.recoverLeftovers()
        assertEquals(emptyList<String>(), env.partFiles())
        assertEquals(listOf(committed.name), env.copies.list())
        assertTrue(gunzip(committed).contentEquals(bytes))
    }

    // ---- 동시 실행 ----

    @Test
    fun aSecondImportWhileOneIsRunningIsRefusedAndTheFirstStillFinishes() {
        val (bytes, _) = smallBytes
        val gate = CountDownLatch(1)
        val slow = object : ImportSource {
            override val displayName: String? = "a.json"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun open(): java.io.InputStream {
                gate.await(10, TimeUnit.SECONDS)
                return bytes.inputStream()
            }
        }
        val job = env.runner.start(slow)
        assertNotNull(env.runner.activeJob)
        try {
            env.runner.start(BytesSource(bytes))
            fail("이미 도는 중이면 거부해야 한다")
        } catch (_: IllegalStateException) {
        }
        gate.countDown()
        done(kotlinx.coroutines.runBlocking { job.await() })
        assertNull(env.runner.activeJob)
        done(env.importAndWait(BytesSource(bytes))) // 끝난 뒤에는 다시 시작할 수 있다
    }

    // ---- URI(ContentResolver) ----

    @Test
    fun aUriIsOpenedOnceThroughTheContentResolverAndImportedLikeAFile() {
        val (bytes, stats) = smallBytes
        val file = File(env.dir, "picked.json").also { it.writeBytes(bytes) }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = UriImportSource(context.contentResolver, android.net.Uri.fromFile(file))
        // file:// 는 이름·크기를 물어도 답이 없다 → 「크기 모름」(진행률이 건수 표시로 바뀐다). 가져오기는 그대로 된다.
        assertNull(source.sizeBytes)
        val r = done(env.importAndWait(source))
        assertEquals(stats.uniqueVisits.toLong(), r.visits.new)
        assertEquals(sha256Hex(bytes), r.sha256)
        assertEquals(bytes.size.toLong(), r.sizeBytes)
        // 없는 URI 는 열 수 없다 → IO 실패, 값 없는 결과
        val missing = UriImportSource(context.contentResolver, android.net.Uri.fromFile(File(env.dir, "none.json")))
        val o = env.importAndWait(missing)
        assertEquals(FailureKind.IO, (o as ImportOutcome.Failed).kind)
        assertEquals(emptyList<String>(), env.partFiles())
    }

    // ---- 값 가리기 ----

    @Test
    fun resultAndOutcomeStringFormsCarryNoPeriodOrValues() {
        val (bytes, _) = smallBytes
        val r = done(env.importAndWait(BytesSource(bytes)))
        val shown = listOf(r.toString(), r.summary.toString(), r.range.toString(), r.previousRange.toString(), ImportOutcome.Done(r).toString()).joinToString(" ")
        for (leak in listOf(r.range!!.startUtcMs.toString(), r.range!!.endUtcMs.toString(), r.summary.firstLocalDate.toString(), "SYNTH", "2025")) {
            assertFalse("$leak in $shown", shown.contains(leak))
        }
    }
}
