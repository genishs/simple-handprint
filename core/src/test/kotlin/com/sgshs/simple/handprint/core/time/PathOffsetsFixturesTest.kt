package com.sgshs.simple.handprint.core.time

import com.sgshs.simple.handprint.core.merge.mergeKey
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 고정 표본에 새 규칙을 적용한 검산표(docs/tech/0.2-plan.md 「경로 점의 날짜」). 옛 값은 파서가 매긴 임시값(0.1 이 저장하던 값)이다.
 */
class PathOffsetsFixturesTest {
    private class Moved(val old: PathPoint, val newDate: Int)

    private class Result(val points: List<Moved>, val activities: List<Activity>) {
        val changes: Map<Pair<Int, Int>, Int> = points.filter { it.old.localDate != it.newDate }.groupingBy { it.old.localDate to it.newDate }.eachCount()
        val crossing = activities.filter { it.startOffsetMinutes != it.endOffsetMinutes }
        val inCrossing = points.filter { p -> crossing.any { p.old.timeUtcMs in it.startUtcMs..it.endUtcMs } }
        val outsideCrossingDates = inCrossing.count { p ->
            crossing.filter { p.old.timeUtcMs in it.startUtcMs..it.endUtcMs }
                .any { p.newDate !in minOf(it.startLocalDate, it.endLocalDate)..maxOf(it.startLocalDate, it.endLocalDate) }
        }
    }

    private fun load(name: String): Result {
        val visits = ArrayList<Visit>()
        val activities = ArrayList<Activity>()
        val points = ArrayList<PathPoint>()
        javaClass.getResourceAsStream("/fixtures/$name.fixture.json")!!.use { input ->
            ExportReader().read(input, object : ExportSink {
                override fun onVisits(batch: List<Visit>) { visits += batch }
                override fun onActivities(batch: List<Activity>) { activities += batch }
                override fun onPathPoints(batch: List<PathPoint>) { points += batch }
            })
        }
        // DB 와 같이 키가 겹치면 먼저 나온 것을 쓴다.
        val uniqueVisits = visits.distinctBy { it.mergeKey() }
        val uniqueActivities = activities.distinctBy { it.mergeKey() }
        val segments = uniqueVisits.map { OffsetSegment(it.startUtcMs, it.endUtcMs, it.startOffsetMinutes, it.endOffsetMinutes, false) } +
            uniqueActivities.map { OffsetSegment(it.startUtcMs, it.endUtcMs, it.startOffsetMinutes, it.endOffsetMinutes, true) }
        val offsets = PathOffsets(segments)
        val moved = points.distinctBy { it.mergeKey() }.sortedBy { it.timeUtcMs }
            .map { Moved(it, LocalDates.fromInstant(it.timeUtcMs, offsets.offsetAt(it.timeUtcMs, it.offsetMinutes))) }
        return Result(moved, uniqueActivities)
    }

    @Test
    fun segmentsBasicMatchesTheCheckTable() {
        val r = load("segments-basic")
        assertEquals(387, r.points.size)
        assertEquals(mapOf((20250303 to 20250304) to 33, (20250307 to 20250306) to 38, (20250309 to 20250308) to 19), r.changes)
        assertEquals(293, r.inCrossing.size)
        assertEquals(0, r.outsideCrossingDates)
        assertEquals("3/3 지도의 점", 62, r.points.count { it.old.localDate == 20250303 })
        assertEquals("그중 3/4 로 가는 점", 33, r.points.count { it.old.localDate == 20250303 && it.newDate == 20250304 })
    }

    @Test
    fun segmentsTimezonesMatchesTheCheckTable() {
        val r = load("segments-timezones")
        assertEquals(784, r.points.size)
        assertEquals(54, r.changes.values.sum())
        assertEquals(662, r.inCrossing.size)
        assertEquals(0, r.outsideCrossingDates)
    }
}
