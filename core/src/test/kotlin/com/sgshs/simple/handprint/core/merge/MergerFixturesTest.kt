package com.sgshs.simple.handprint.core.merge

import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.core.synthetic.MiniJson
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 합성 표본을 **파서로 읽어 합치기에 흘려** 0.1 인수 기준 2(같은 파일을 두 번 넣어도 건수가 그대로다)를 JVM 에서 시험한다.
 * 키 겹침 표본(T3)의 기대 건수는 생성기의 사이드카가 정한다.
 */
class MergerFixturesTest {
    private val dir = File(MergerFixturesTest::class.java.getResource("/fixtures")!!.toURI())

    private fun fixture(name: String): ByteArray = File(dir, "$name.fixture.json").readBytes()

    @Suppress("UNCHECKED_CAST")
    private fun expected(name: String): Map<String, Any?> =
        MiniJson.parse(File(dir, "$name.fixture.expected.json").readText()) as Map<String, Any?>

    /** 파일에 나온 그대로(겹침 포함) 모은다. */
    private class All : ExportSink {
        val visits = ArrayList<Visit>()
        val activities = ArrayList<Activity>()
        val points = ArrayList<PathPoint>()
        override fun onVisits(batch: List<Visit>) { visits += batch }
        override fun onActivities(batch: List<Activity>) { activities += batch }
        override fun onPathPoints(batch: List<PathPoint>) { points += batch }
    }

    private fun import(db: InMemoryDb, bytes: ByteArray, batch: Int = 500): Merger =
        db.import { m -> ExportReader(batch).read(ByteArrayInputStream(bytes), m.asSink()) }

    private fun n(e: Map<String, Any?>, key: String) = e[key] as Long

    @Test
    fun keyOverlapSampleCountsMatchTheGeneratorAndASecondImportChangesNothing() {
        val bytes = fixture("key-overlap")
        val e = expected("key-overlap")
        val db = InMemoryDb()

        val first = import(db, bytes)
        assertEquals(n(e, "uniqueVisits"), first.visits.new)
        assertEquals(n(e, "visitDuplicates"), first.visits.inFileDup)
        assertEquals(n(e, "visitKeyConflicts"), first.visits.keyConflict)
        assertEquals(n(e, "uniqueActivities"), first.activities.new)
        assertEquals(n(e, "activityDuplicates"), first.activities.inFileDup)
        assertEquals(n(e, "activityKeyConflicts"), first.activities.keyConflict)
        assertEquals(n(e, "uniquePathPoints"), first.pathPoints.new)
        assertEquals(n(e, "pathPointDuplicates"), first.pathPoints.inFileDup)
        assertEquals(0L, first.pathPoints.keyConflict)
        assertEquals(0L, first.visits.updated + first.activities.updated + first.pathPoints.updated)
        assertTrue("표본에 겹침이 실제로 있다", first.visits.inFileDup > 0 && first.visits.keyConflict > 0 && first.activities.keyConflict > 0)

        // 같은 파일을 다시: 새로 0·갱신 0, 겹침 수는 같다, 전체 건수 불변
        val before = Triple(db.visits.size, db.activities.size, db.pathPoints.size)
        val second = import(db, bytes)
        for ((a, b) in listOf(first.visits to second.visits, first.activities to second.activities, first.pathPoints to second.pathPoints)) {
            assertEquals(0L, b.new); assertEquals(0L, b.updated)
            assertEquals(a.new, b.unchanged)
            assertEquals(a.inFileDup, b.inFileDup); assertEquals(a.keyConflict, b.keyConflict)
        }
        assertEquals(before, Triple(db.visits.size, db.activities.size, db.pathPoints.size))
    }

    @Test
    fun whatRemainsIsTheFirstOccurrenceInTheFile() {
        val bytes = fixture("key-overlap")
        val all = All()
        ExportReader().read(ByteArrayInputStream(bytes), all)
        val db = InMemoryDb()
        import(db, bytes)
        import(db, bytes) // 두 번째 가져오기 뒤에도 같다
        assertEquals(all.visits.distinctBy { it.mergeKey() }, db.visits.values)
        assertEquals(all.activities.distinctBy { it.mergeKey() }, db.activities.values)
        assertEquals(all.points.distinctBy { it.mergeKey() }, db.pathPoints.values)
    }

    @Test
    fun resultsDoNotDependOnTheBatchSize() {
        val bytes = fixture("key-overlap")
        val results = listOf(1, 2, 7, 500).map { batch ->
            val db = InMemoryDb()
            val m = import(db, bytes, batch)
            Triple(m.visits.toString() + m.activities + m.pathPoints, db.visits.values, db.pathPoints.values)
        }
        for (r in results.drop(1)) assertEquals(results[0], r)
    }

    @Test
    fun everyFixtureImportedTwiceIsStableAndHalfAFileLosesNothing() {
        for (name in listOf("segments-minimal", "segments-basic", "segments-timezones", "key-overlap")) {
            val bytes = fixture(name)
            val db = InMemoryDb()
            val first = import(db, bytes)
            val sizes = Triple(db.visits.size, db.activities.size, db.pathPoints.size)
            val second = import(db, bytes)
            assertEquals(name, 0L, second.visits.new + second.activities.new + second.pathPoints.new)
            assertEquals(name, 0L, second.visits.updated + second.activities.updated + second.pathPoints.updated)
            assertEquals(name, first.visits.new, second.visits.unchanged)
            assertEquals(name, sizes, Triple(db.visits.size, db.activities.size, db.pathPoints.size))
        }
    }

    @Test
    fun aLargerGeneratedFileIsStableAcrossRepeatedImportsAndAHalfFileLosesNothing() {
        val bos = ByteArrayOutputStream()
        SyntheticExport(SyntheticConfig(seed = 20260301L, targetBytes = 3L shl 20)).write(bos)
        val bytes = bos.toByteArray()
        val all = All()
        ExportReader().read(ByteArrayInputStream(bytes), all)

        val db = InMemoryDb()
        val first = import(db, bytes)
        assertEquals(all.visits.distinctBy { it.mergeKey() }.size.toLong(), first.visits.new)
        assertEquals(all.points.distinctBy { it.mergeKey() }.size.toLong(), first.pathPoints.new)
        val sizes = Triple(db.visits.size, db.activities.size, db.pathPoints.size)
        val second = import(db, bytes)
        assertEquals(0L, second.visits.new + second.visits.updated + second.activities.new + second.activities.updated + second.pathPoints.new + second.pathPoints.updated)
        assertEquals(sizes, Triple(db.visits.size, db.activities.size, db.pathPoints.size))

        // 인수 기준 3: 앞쪽 절반만 담은 파일을 나중에 넣어도 기존 기록이 사라지지 않는다
        val halfVisits = all.visits.take(all.visits.size / 2)
        val m = db.import { it.mergeVisits(halfVisits) }
        assertEquals(0L, m.visits.new + m.visits.updated)
        assertEquals(sizes, Triple(db.visits.size, db.activities.size, db.pathPoints.size))
    }
}
