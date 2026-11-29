package com.sgshs.simple.handprint.core.tools

import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.core.synthetic.MiniJson
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random

/** 파일 내 키 겹침 세기(`inspectFile` 의 핵심). 생성기가 센 기대값, 그리고 단순한 맵 방식과 맞는지 본다. */
class KeyOverlapCounterTest {
    private val dir: File = File(KeyOverlapCounterTest::class.java.getResource("/fixtures")!!.toURI())

    @Suppress("UNCHECKED_CAST")
    private fun sidecar(name: String): Map<String, Any?> =
        MiniJson.parse(File(dir, "$name.fixture.expected.json").readText()) as Map<String, Any?>

    private fun count(bytes: ByteArray): KeyOverlapCounter.Result {
        val counter = KeyOverlapCounter()
        ExportReader(7).read(ByteArrayInputStream(bytes), counter)
        return counter.result()
    }

    @Test
    fun fixturesMatchTheGeneratorsExpectedOverlaps() {
        for (name in listOf("segments-minimal", "segments-basic", "segments-timezones", "key-overlap")) {
            val e = sidecar(name)
            val r = count(File(dir, "$name.fixture.json").readBytes())
            fun n(key: String) = e[key] as Long
            assertEquals("$name visit same", n("visitDuplicates"), r.visitSame)
            assertEquals("$name visit different", n("visitKeyConflicts"), r.visitDifferent)
            assertEquals("$name activity same", n("activityDuplicates"), r.activitySame)
            assertEquals("$name activity different", n("activityKeyConflicts"), r.activityDifferent)
            assertEquals("$name path point same", n("pathPointDuplicates"), r.pathPointSame)
        }
    }

    @Test
    fun keyOverlapSampleHasTheDocumentedNonZeroCounts() {
        val r = count(File(dir, "key-overlap.fixture.json").readBytes())
        // ① 같은 값 visit ② 키 같고 placeId 다른 visit ③ 거리 다른 activity ⑤ 같은 값 activity, 경로 점 되풀이
        assertEquals(1L, r.visitSame)
        assertEquals(1L, r.visitDifferent)
        assertEquals(1L, r.activitySame)
        assertEquals(1L, r.activityDifferent)
        assertEquals(2L, r.pathPointSame)
    }

    @Test
    fun otherSeedsAndShapesMatchTheGeneratorsCounts() {
        for (seed in 1L..4L) {
            val out = ByteArrayOutputStream()
            val st = SyntheticExport(SyntheticConfig(seed = seed, days = 6, tripEveryDays = 2, twinChancePercent = 30, overlapChancePercent = 25)).write(out)
            val r = count(out.toByteArray())
            assertEquals(st.visitDuplicates.toLong(), r.visitSame)
            assertEquals(st.pathPointDuplicates.toLong(), r.pathPointSame)
        }
    }

    /** 기준: 해시 대신 객체를 통째로 맵에 넣는 단순한 방식. */
    private class Naive : ExportSink {
        val visits = HashMap<Triple<Long, Long, Int>, Visit>()
        val activities = HashMap<Pair<Long, Long>, Activity>()
        val points = HashSet<Triple<Long, Int, Int>>()
        var vs = 0L
        var vd = 0L
        var a_s = 0L
        var ad = 0L
        var ps = 0L
        override fun onVisits(batch: List<Visit>) {
            for (v in batch) {
                val first = visits.putIfAbsent(Triple(v.startUtcMs, v.endUtcMs, v.hierarchyLevel), v) ?: continue
                if (first == v) vs++ else vd++
            }
        }

        override fun onActivities(batch: List<Activity>) {
            for (a in batch) {
                val first = activities.putIfAbsent(a.startUtcMs to a.endUtcMs, a) ?: continue
                if (first == a) a_s++ else ad++
            }
        }

        override fun onPathPoints(batch: List<PathPoint>) {
            for (p in batch) if (!points.add(Triple(p.timeUtcMs, p.latE7, p.lngE7))) ps++
        }
    }

    @Test
    fun randomizedAgainstTheNaiveMapApproach() {
        val rnd = Random(99)
        repeat(5) { round ->
            val (bytes, _) = run {
                val out = ByteArrayOutputStream()
                val st = SyntheticExport(SyntheticConfig(seed = 100L + round, days = 5, twinChancePercent = 20, overlapChancePercent = 20)).write(out)
                out.toByteArray() to st
            }
            // 같은 기록 묶음을 여러 번 되풀이해 먹여, 같은 값 겹침과(일부는 값을 바꿔) 다른 값 겹침을 많이 만든다.
            val naive = Naive()
            val counter = KeyOverlapCounter()
            val both = object : ExportSink {
                var visits = ArrayList<Visit>()
                override fun onVisits(batch: List<Visit>) {
                    visits.addAll(batch)
                }
            }
            ExportReader(50).read(ByteArrayInputStream(bytes), both)
            val vs = both.visits
            val repeated = ArrayList<Visit>()
            repeat(3) {
                for (v in vs) {
                    val roll = rnd.nextInt(10)
                    repeated += if (roll < 3) v.copy(placeId = (v.placeId ?: "") + "x") else v
                }
            }
            naive.onVisits(repeated)
            counter.onVisits(repeated)
            val r = counter.result()
            assertEquals(naive.vs, r.visitSame)
            assertEquals(naive.vd, r.visitDifferent)
        }
    }

    @Test
    fun firstOccurrenceIsTheReferenceInStableOrder() {
        fun v(placeId: String) = Visit(1, 2, 540, 540, 20250310, 20250310, 0, placeId, 1, 2, null, null, null)
        val c = KeyOverlapCounter()
        // A, B(다름), C(A 와 같음), D(B 와 같지만 기준은 A 라 다름)
        c.onVisits(listOf(v("A"), v("B"), v("A"), v("B")))
        val r = c.result()
        assertEquals(1L, r.visitSame)
        assertEquals(2L, r.visitDifferent)
    }

    @Test
    fun thousandsOfKeysSortCorrectly() {
        val c = KeyOverlapCounter()
        val rnd = Random(5)
        val points = ArrayList<PathPoint>()
        var expectedDup = 0L
        val seen = HashSet<Long>()
        repeat(50_000) {
            val t = rnd.nextInt(30_000).toLong()
            if (!seen.add(t)) expectedDup++
            points += PathPoint(t, 1, 2, 540, 20250310)
        }
        c.onPathPoints(points)
        assertEquals(expectedDup, c.result().pathPointSame)
    }
}
