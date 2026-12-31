package com.sgshs.simple.handprint.core.summary

import com.sgshs.simple.handprint.core.merge.mergeKey
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.core.synthetic.SyntheticMain
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기준 계산([NaiveSummary])과의 대조. 무작위 자료 수천 벌과 합성 내보내기 파일. */
class SummaryReferenceTest {
    private val keys = listOf("a", "b", "c")

    /** 입력 하나를 여러 기간으로 견준다. 돌려주는 값은 견준 요약의 수다. */
    private fun check(input: SummaryInput, months: List<SummaryPeriod.Month>, rnd: Random, label: String): Int {
        val naive = NaiveSummary(input)
        val years = months.map { it.year }.distinct()
        val periods: List<SummaryPeriod> = months + years.map { SummaryPeriod.Year(it) } + SummaryPeriod.All
        val shuffled = SummaryInput(
            input.visits.shuffled(rnd),
            input.activities.shuffled(rnd),
            input.pathDates.toList().shuffled(rnd),
        )
        for (period in periods) {
            val at = "$label ${period.from}~${period.to}"
            val got = Summarizer.summarize(input, period)
            assertEquals(at, naive.summarize(period), got)
            assertEquals("$at 순서", got, Summarizer.summarize(shuffled, period))
            assertEquals("$at 읽는 범위", got, Summarizer.summarize(readFor(period, input), period))
            assertEquals("$at 날", naive.recordDays(period), Summarizer.recordDays(input, period))
            for (key in keys) {
                val days = naive.placeDays(key, period)
                assertEquals("$at 장소", days, Summarizer.placeDays(input.visits, key, period))
                assertEquals("$at 장소 읽는 범위", days, Summarizer.placeDays(readFor(period, input).visits, key, period))
            }
        }
        for (year in years) {
            assertEquals(
                "$label 달별 날",
                (1..12).map { naive.recordDays(SummaryPeriod.Month(year, it)).size },
                Summarizer.monthDayCounts(input, year),
            )
        }
        return periods.size
    }

    /** 앱이 날짜 색인으로 읽는 것처럼, 읽는 범위에 걸친 행만 남긴다. */
    private fun readFor(period: SummaryPeriod, input: SummaryInput): SummaryInput {
        fun overlaps(a: Int, b: Int) = minOf(a, b) <= period.readTo && maxOf(a, b) >= period.readFrom
        return SummaryInput(
            input.visits.filter { overlaps(it.startLocalDate, it.endLocalDate) },
            input.activities.filter { overlaps(it.startLocalDate, it.endLocalDate) },
            input.pathDates.filter { overlaps(it, it) },
        )
    }

    /** 열두 달의 합 = 그해, 해의 합 = 전체. 간 곳은 서로 다른 장소의 수라 합이 아니라 합집합이다. */
    private fun checkSums(input: SummaryInput, years: IntRange, label: String) {
        val perYear = years.map { year ->
            val months = (1..12).map { Summarizer.summarize(input, SummaryPeriod.Month(year, it)) }
            val whole = Summarizer.summarize(input, SummaryPeriod.Year(year))
            assertSum("$label $year", whole, months)
            whole
        }
        assertSum("$label 전체", Summarizer.summarize(input, SummaryPeriod.All), perYear)
    }

    private fun assertSum(at: String, whole: Summary, parts: List<Summary>) {
        assertEquals("$at 날", whole.recordDays, parts.sumOf { it.recordDays })
        assertEquals("$at 거리", whole.distanceMeters, parts.sumOf { it.distanceMeters })
        assertEquals("$at 비행", whole.flightMeters, parts.sumOf { it.flightMeters })
        assertEquals("$at 장소 없음", whole.unknownPlaceVisits, parts.sumOf { it.unknownPlaceVisits })
        for (mode in TravelMode.entries) {
            fun of(s: Summary) = s.modes.filter { it.mode == mode }.sumOf { it.meters }
            assertEquals("$at $mode", of(whole), parts.sumOf(::of))
        }
        val summed = parts.flatMap { it.places }.groupBy { it.placeKey }.map { (key, list) ->
            PlaceSummary(key, list.sumOf { it.days }, list.sumOf { it.stayMs }, list.maxOf { it.lastDate })
        }.toSet()
        assertEquals("$at 장소", whole.places.toSet(), summed)
    }

    // ---- 무작위 ----

    private val offsets = listOf(-1080, -720, -600, -300, 0, 60, 120, 330, 345, 540, 600, 780, 840, 1080)
    private val modes = listOf("WALKING", "IN_PASSENGER_VEHICLE", "IN_BUS", "CYCLING", "FLYING", "UNKNOWN_ACTIVITY_TYPE", "A_NEW_KIND", null)

    private class Span(val start: Long, val end: Long, val startOffset: Int, val endOffset: Int)

    private fun span(rnd: Random, base: Long, earlier: List<Span>): Span {
        val startOffset = if (rnd.nextInt(3) == 0) offsets[rnd.nextInt(offsets.size)] else KST
        val endOffset = if (rnd.nextInt(8) == 0) offsets[rnd.nextInt(offsets.size)] else startOffset
        // 겹침·똑같은 시각·안에 들어감이 자주 나오게 앞의 시각을 다시 쓴다.
        if (earlier.isNotEmpty() && rnd.nextInt(3) == 0) {
            val e = earlier[rnd.nextInt(earlier.size)]
            val shrink = if (rnd.nextBoolean()) 0L else rnd.nextInt(30) * 60_000L
            val start = e.start + if (rnd.nextBoolean()) shrink else 0L
            return Span(start, maxOf(start, e.end - shrink), startOffset, endOffset)
        }
        val start = base + rnd.nextInt(8 * 1440) * 60_000L
        val minutes = when (rnd.nextInt(20)) {
            0 -> 0
            1 -> -rnd.nextInt(600)
            2 -> 1440 + rnd.nextInt(5 * 1440)
            3 -> 4320 + rnd.nextInt(3) - 1 // 72시간 언저리
            in 4..9 -> 120 + rnd.nextInt(1320)
            else -> 1 + rnd.nextInt(120)
        }
        return Span(start, start + minutes * 60_000L, startOffset, endOffset)
    }

    private fun randomInput(rnd: Random, base: Long): SummaryInput {
        val spans = ArrayList<Span>()
        val visits = List(rnd.nextInt(14)) {
            val s = span(rnd, base, spans).also { s -> spans += s }
            SummaryVisit(
                s.start, s.end, s.startOffset, localDate(s.start, s.startOffset), localDate(s.end, s.endOffset),
                hierarchyLevel = listOf(-1, 0, 0, 1, 1, 2)[rnd.nextInt(6)],
                placeKey = (keys + null)[rnd.nextInt(keys.size + 1)],
                deleted = rnd.nextInt(10) == 0,
            )
        }
        val rideSpans = ArrayList<Span>()
        val rides = List(rnd.nextInt(12)) {
            val s = span(rnd, base, rideSpans).also { s -> rideSpans += s }
            val meters = when (rnd.nextInt(12)) {
                0 -> null
                1 -> -5.0
                2 -> Double.NaN
                3 -> Double.POSITIVE_INFINITY
                4 -> 2e12
                5 -> 0.0
                6 -> 500.0 // 똑같은 거리도 나오게
                else -> rnd.nextInt(10_000_000) / 10.0
            }
            SummaryActivity(
                s.start, s.end, localDate(s.start, s.startOffset), localDate(s.end, s.endOffset),
                meters, modes[rnd.nextInt(modes.size)], rnd.nextInt(10) == 0,
            )
        }
        val paths = List(rnd.nextInt(4)) { localDate(base + rnd.nextInt(10 * 1440) * 60_000L, KST) }
        return SummaryInput(visits, rides, paths)
    }

    @Test
    fun randomInputsMatchTheNaiveCalculation() {
        // 해가 바뀌는 곳과 윤년 2월 말.
        val windows = listOf(
            "2024-12-28T00:00" to listOf(SummaryPeriod.Month(2024, 12), SummaryPeriod.Month(2025, 1)),
            "2024-02-25T00:00" to listOf(SummaryPeriod.Month(2024, 2), SummaryPeriod.Month(2024, 3)),
        )
        var compared = 0
        for (seed in 0 until SEEDS) {
            val rnd = Random(seed.toLong())
            val (from, months) = windows[seed % windows.size]
            val input = randomInput(rnd, utc(from, KST))
            compared += check(input, months, rnd, "seed=$seed")
            checkSums(input, months.first().year - 1..months.last().year + 1, "seed=$seed")
        }
        assertTrue(compared >= SEEDS * 4)
    }

    @Test
    fun aWrongSegmentSpanningYearsMatchesTheNaiveCalculation() {
        val visits = listOf(
            visit("2022-06-15T12:00", "2026-02-03T04:00", place = "a"),
            visit("2024-03-01T10:00", "2024-03-01T11:00", place = "b", level = 1),
            visit("2027-03-01T10:00", "2027-03-01T11:00", place = "b", level = 1),
            visit("2023-01-01T00:00", "2023-01-05T00:00", place = "a"),
        )
        val rides = listOf(
            ride("2023-05-01T00:00", "2025-05-01T00:00", meters = 12.0),
            ride("2024-03-01T12:00", "2024-03-01T13:00"),
            ride("2025-05-01T00:00", "2025-05-01T01:00"),
        )
        val input = SummaryInput(visits, rides, listOf(20210101))
        check(input, listOf(SummaryPeriod.Month(2022, 6), SummaryPeriod.Month(2024, 3), SummaryPeriod.Month(2026, 2)), Random(1), "긴 구간")
        checkSums(input, 2020..2028, "긴 구간")
    }

    // ---- 합성 내보내기 ----

    @Test
    fun syntheticExportsMatchTheNaiveCalculation() {
        val files = listOf("segments-basic", "segments-timezones").map { name ->
            name to javaClass.getResourceAsStream("/fixtures/$name.fixture.json")!!.use { it.readBytes() }
        } + listOf(1L, 2L, 3L).map { seed ->
            val out = ByteArrayOutputStream()
            SyntheticExport(SyntheticConfig(seed = seed, days = 130, tripEveryDays = 20, longStayEveryEpisodes = 25)).write(out)
            "seed$seed" to out.toByteArray()
        } + ("minimal" to ByteArrayOutputStream().also { SyntheticMain.generateFixture("segments-minimal", it) }.toByteArray())

        for ((name, bytes) in files) {
            val input = inputOf(bytes)
            val dates = input.visits.map { it.startLocalDate }
            val months = dates.map { SummaryPeriod.Month(it / 10_000, it / 100 % 100) }.distinct()
            check(input, months, Random(7), name)
            checkSums(input, dates.min() / 10_000..dates.max() / 10_000, name)
            val all = Summarizer.summarize(input, SummaryPeriod.All)
            assertTrue(name, all.recordDays > 0 && all.places.isNotEmpty() && all.distanceMeters > 0)
        }
    }

    /** 파서가 낸 기록을 합치기 키로 한 번만 남기고 입력으로 바꾼다. 장소 ID 는 지어낸 번호로 바꾸고 시각은 분으로 내린다. */
    private fun inputOf(bytes: ByteArray): SummaryInput {
        val visits = ArrayList<Visit>()
        val rides = ArrayList<Activity>()
        val points = ArrayList<PathPoint>()
        ExportReader().read(ByteArrayInputStream(bytes), object : ExportSink {
            override fun onVisits(batch: List<Visit>) { visits += batch }
            override fun onActivities(batch: List<Activity>) { rides += batch }
            override fun onPathPoints(batch: List<PathPoint>) { points += batch }
        })
        val numbers = HashMap<String, String>()
        fun minute(ms: Long) = Math.floorDiv(ms, 60_000L) * 60_000L
        // 기준 계산의 장소별 대조는 keys 를 돈다. 처음 세 장소가 그 이름을 갖는다.
        fun keyOf(id: String) = numbers.getOrPut(id) { keys.getOrElse(numbers.size) { "p${numbers.size}" } }
        return SummaryInput(
            visits.distinctBy { it.mergeKey() }.map {
                SummaryVisit(
                    minute(it.startUtcMs), minute(it.endUtcMs), it.startOffsetMinutes, it.startLocalDate, it.endLocalDate,
                    it.hierarchyLevel, it.placeId?.let(::keyOf),
                )
            },
            rides.distinctBy { it.mergeKey() }.map {
                SummaryActivity(minute(it.startUtcMs), minute(it.endUtcMs), it.startLocalDate, it.endLocalDate, it.distanceMeters, it.mode)
            },
            points.map { it.localDate },
        )
    }

    private companion object {
        const val SEEDS = 4000
    }
}
