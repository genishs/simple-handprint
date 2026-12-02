package com.sgshs.simple.handprint.core.parse

import com.sgshs.simple.handprint.core.synthetic.MiniJson
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.core.tools.KeyOverlapCounter
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.File

/**
 * 합성 대형 파일(150MB)을 **힙 64MB** 로 읽는 시험(0.1-plan.md 「합성 대형 파일 메모리 시험」).
 * 통째로 읽는 방식이면 여기서 죽는다 — 스트리밍인지 가르는 시험이다. 기본 `test` 에서는 빠지고 `:core:largeFileTest` 가 돌린다.
 *
 * 판정: 끝까지 돈다 / 종류별 건수가 생성기의 기대와 같다 / 파일 내 키 겹침 수도 같다(작은 구조로 모아도 64MB 안) /
 * **쓰레기 수집을 강제한 뒤**의 사용 힙(`totalMemory - freeMemory`) 최고치가 48MB 아래 / 묶음 크기 1·500·5000 에서 같은 결과.
 *
 * 사용 힙을 「마지막 수집 뒤 사용량」(`collectionUsage`)으로 재면 수집이 언제 일어났느냐에 따라 새는 메모리를 놓친다(누수 30MB 급이 통과했다).
 * 그래서 표본을 뜨기 직전에 `System.gc()` 를 부른다. 읽는 동안 [SAMPLE_EVERY_PROGRESS] 번에 한 번(약 4MB 읽을 때마다)과 끝에서 뜬다.
 */
class LargeFileTest {
    companion object {
        /** 진행률 알림(256KB 마다) 몇 번에 한 번 힙을 잴지. 16 이면 약 4MB 마다 — 강제 수집이라 너무 자주 재면 느리다. */
        private const val SAMPLE_EVERY_PROGRESS = 16

        private lateinit var file: File
        private lateinit var expected: Map<String, Any?>

        @BeforeClass
        @JvmStatic
        fun makeFile() {
            val dir = File("build/large-file-test").absoluteFile
            dir.mkdirs()
            file = File(dir, "large.fixture.json")
            val cfg = SyntheticConfig(seed = 20260101L, targetBytes = 150L shl 20)
            val stats = BufferedOutputStream(file.outputStream(), 1 shl 16).use { SyntheticExport(cfg).write(it) }
            File(dir, "large.fixture.expected.json").writeText(stats.toJson())
            @Suppress("UNCHECKED_CAST")
            expected = MiniJson.parse(stats.toJson()) as Map<String, Any?>
        }

        @AfterClass
        @JvmStatic
        fun removeFile() {
            file.parentFile.deleteRecursively()
        }
    }

    private fun n(key: String): Long = expected[key] as Long

    /** 쓰레기 수집을 강제한 뒤 살아 있는 힙(바이트). 수집이 안 된 쓰레기는 세지 않고, 새는 메모리는 그대로 남는다. */
    private fun liveHeapBytes(): Long {
        System.gc()
        val rt = Runtime.getRuntime()
        return rt.totalMemory() - rt.freeMemory()
    }

    private fun run(batch: Int): Pair<ExportSummary, Long> {
        var peak = 0L
        var calls = 0
        val counter = KeyOverlapCounter()
        val summary = file.inputStream().use {
            ExportReader(batch).read(it, counter, progress = { _, _ ->
                if (++calls % SAMPLE_EVERY_PROGRESS == 0) peak = maxOf(peak, liveHeapBytes())
            })
        }
        peak = maxOf(peak, liveHeapBytes()) // 끝난 시점(counter 가 아직 살아 있다)
        val o = counter.result()
        assertEquals("방문 겹침(같은 값)", n("visitDuplicates"), o.visitSame)
        assertEquals("방문 겹침(다른 값)", n("visitKeyConflicts"), o.visitDifferent)
        assertEquals("이동 겹침(같은 값)", n("activityDuplicates"), o.activitySame)
        assertEquals("이동 겹침(다른 값)", n("activityKeyConflicts"), o.activityDifferent)
        assertEquals("경로 점 겹침", n("pathPointDuplicates"), o.pathPointSame)
        return summary to peak
    }

    @Test
    fun streamsTheLargeFileWithinASmallHeap() {
        assertTrue("힙 상한이 64MB 다: ${Runtime.getRuntime().maxMemory()}", Runtime.getRuntime().maxMemory() <= 80L shl 20)
        val peaks = ArrayList<Long>()
        for (batch in listOf(1, 500, 5000)) {
            val (s, peak) = run(batch)
            peaks += peak
            assertEquals(ExportFormat.DEVICE_EXPORT, s.format)
            assertEquals("segments", n("segments"), s.segments)
            assertEquals("visits", n("visits"), s.visits)
            assertEquals("activities", n("activities"), s.activities)
            assertEquals("paths", n("paths"), s.paths)
            assertEquals("memories", n("memories"), s.memories)
            assertEquals("pathPoints", n("pathPoints"), s.pathPoints)
            assertEquals("visitsNoLevel", n("visitsNoLevel"), s.visitsNoLevel)
            assertEquals(file.length(), s.bytesRead)
            assertEquals(0L, s.skippedSegments + s.unknownKinds + s.skippedPathPoints + s.unknownFields)
            println("batch=$batch liveHeapPeakMB=${peak shr 20} segments=${s.segments} pathPoints=${s.pathPoints}")
        }
        for (p in peaks) assertTrue("살아 있는 힙 최고치 ${p shr 20}MB 는 48MB 아래여야 한다", p < 48L shl 20)
    }
}
