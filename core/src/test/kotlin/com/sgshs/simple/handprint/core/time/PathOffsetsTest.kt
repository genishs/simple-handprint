package com.sgshs.simple.handprint.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 경로 점의 오프셋 규칙(decisions.md 7절). 값은 전부 합성이다. */
class PathOffsetsTest {
    private val minute = 60_000L
    private val hour = 60 * minute

    /** 2025-03-10 00:00 UTC. */
    private val t0 = 1_741_564_800_000L

    private fun visit(start: Long, end: Long, offset: Int, endOffset: Int = offset) = OffsetSegment(start, end, offset, endOffset, isActivity = false)

    private fun move(start: Long, end: Long, from: Int, to: Int = from) = OffsetSegment(start, end, from, to, isActivity = true)

    /** 시각 하나만 묻는다(지금 값 7). */
    private fun at(t: Long, vararg segments: OffsetSegment) = PathOffsets(segments.toList()).offsetAt(t, 7)

    // ---- 규칙 1: 포함하는 구간 ----

    @Test
    fun aPointInsideASegmentTakesItsOffsetIncludingBothEnds() {
        val s = visit(t0, t0 + hour, 540)
        assertEquals(540, at(t0, s))
        assertEquals(540, at(t0 + hour / 2, s))
        assertEquals(540, at(t0 + hour, s))
    }

    @Test
    fun amongOverlappingSegmentsTheLatestStartThenTheEarliestEndThenTheActivityWins() {
        val long = visit(t0, t0 + 10 * hour, 60)
        val later = visit(t0 + hour, t0 + 5 * hour, 120)
        assertEquals("늦게 시작한 것", 120, at(t0 + 2 * hour, long, later))
        assertEquals("늦게 시작한 것(넣은 순서와 무관)", 120, at(t0 + 2 * hour, later, long))
        val shorter = visit(t0 + hour, t0 + 3 * hour, 180)
        assertEquals("같이 시작하면 먼저 끝나는 것", 180, at(t0 + 2 * hour, later, shorter))
        assertEquals("같이 시작하면 먼저 끝나는 것(넣은 순서와 무관)", 180, at(t0 + 2 * hour, shorter, later))
        val moving = move(t0 + hour, t0 + 3 * hour, 240)
        assertEquals("시각까지 같으면 이동", 240, at(t0 + 2 * hour, shorter, moving))
        assertEquals("시각까지 같으면 이동(넣은 순서와 무관)", 240, at(t0 + 2 * hour, moving, shorter))
    }

    @Test
    fun aSegmentThatEndedIsDroppedAndTheOneStillRunningIsUsedAgain() {
        val offsets = PathOffsets(listOf(visit(t0, t0 + 10 * hour, 60), visit(t0 + hour, t0 + 2 * hour, 120)))
        assertEquals(60, offsets.offsetAt(t0, 7))
        assertEquals(120, offsets.offsetAt(t0 + hour, 7))
        assertEquals("짧은 구간이 끝나면 긴 구간", 60, offsets.offsetAt(t0 + 3 * hour, 7))
    }

    // ---- 규칙 1: 시간대를 넘는 구간 ----

    @Test
    fun anEastboundSegmentMovesTheOffsetEvenlyWithTheElapsedTime() {
        val s = move(t0, t0 + 4 * hour, 0, 240)
        assertEquals(0, at(t0, s))
        assertEquals(60, at(t0 + hour, s))
        assertEquals(120, at(t0 + 2 * hour, s))
        assertEquals(240, at(t0 + 4 * hour, s))
    }

    @Test
    fun aWestboundSegmentMovesTheOffsetDown() {
        val s = move(t0, t0 + 4 * hour, 540, -300)
        assertEquals(540, at(t0, s))
        assertEquals(330, at(t0 + hour, s))
        assertEquals(-300, at(t0 + 4 * hour, s))
    }

    @Test
    fun theOffsetIsRoundedToTheNearestMinute() {
        // 100분 동안 +0 → +10분: 1분마다 0.1분. 정오라 날짜 보정은 끼지 않는다.
        val east = move(t0 + 12 * hour, t0 + 12 * hour + 100 * minute, 0, 10)
        val start = t0 + 12 * hour
        assertEquals(0, at(start + 4 * minute, east))
        assertEquals("딱 절반은 올림", 1, at(start + 5 * minute, east))
        assertEquals(1, at(start + 14 * minute, east))
        assertEquals(2, at(start + 15 * minute, east))
        val west = move(start, start + 100 * minute, 0, -10)
        assertEquals(0, at(start + 4 * minute, west))
        assertEquals("음수의 절반도 위쪽", 0, at(start + 5 * minute, west))
        assertEquals(-1, at(start + 6 * minute, west))
    }

    @Test
    fun aZeroLengthSegmentUsesItsEndOffset() {
        assertEquals(120, at(t0, move(t0, t0, 540, 120)))
        assertEquals(540, at(t0, move(t0, t0, 540, 540)))
    }

    // ---- 규칙 1 의 날짜 보정 ----

    @Test
    fun roundingNeverPushesAPointBeforeTheDayOfTheSegment() {
        // 현지 3/10 00:00:00 에 서쪽으로 떠난다(540 → 480). 1초 뒤의 현지 시각은 00:00:00.x 인데, 오프셋을 가장 가까운 분(539)으로 하면 3/9 23:59:01 이 된다.
        val start = t0 - 9 * hour
        val s = move(start, start + 80 * minute, 540, 480)
        val t = start + 50_000L
        assertEquals(539, 540 - Math.round(60.0 * 50_000 / (80 * minute)).toInt()) // 가장 가까운 분
        val offset = at(t, s)
        assertEquals("반대쪽으로 반올림", 540, offset)
        assertEquals(20250310, LocalDates.fromInstant(t, offset))
    }

    @Test
    fun roundingNeverPushesAPointAfterTheDayOfTheSegment() {
        // +13 → -10 으로 날짜변경선을 넘는 1시간 이동: 현지 3/10 23:59:59.500 에 떠나 3/10 01:59:59.500 에 닿는다(두 날 모두 3/10).
        // 1초 뒤의 오프셋은 가장 가까운 분이 아직 780 이라, 그대로면 현지 날짜가 3/11 이 된다.
        val start = t0 + 24 * hour - 780 * minute - 500L
        val s = move(start, start + hour, 780, -600)
        val t = start + 1_000L
        assertEquals("가장 가까운 분이면 다음 날", 20250311, LocalDates.fromInstant(t, 780))
        val offset = at(t, s)
        assertEquals("반대쪽으로 반올림", 779, offset)
        assertEquals(20250310, LocalDates.fromInstant(t, offset))
    }

    @Test
    fun aPointOfATimeZoneCrossingSegmentStaysBetweenItsDepartureAndArrivalDates() {
        // 여러 출발 시각·길이·오프셋 쌍을 훑는다: 날짜가 늘 시작 날~끝 날(작은 쪽~큰 쪽) 안이다.
        val offsets = intArrayOf(-720, -300, 0, 345, 540, 780)
        for (from in offsets) for (to in offsets) for (startMin in 0 until 1440 step 97) for (lengthMin in intArrayOf(1, 7, 61, 723)) {
            val start = t0 + startMin * minute + 59_000L
            val end = start + lengthMin * minute
            val s = move(start, end, from, to)
            val calc = PathOffsets(listOf(s))
            val a = LocalDates.fromInstant(start, from)
            val b = LocalDates.fromInstant(end, to)
            var t = start
            while (t <= end) {
                val date = LocalDates.fromInstant(t, calc.offsetAt(t, 0))
                assertEquals("from=$from to=$to start=$startMin length=$lengthMin at=${t - start}", date.coerceIn(minOf(a, b), maxOf(a, b)), date)
                t += 13_000L
            }
        }
    }

    // ---- 규칙 2·3·4 ----

    @Test
    fun betweenSegmentsThePreviousEndOffsetIsUsed() {
        val before = move(t0, t0 + hour, 60, 180)
        val after = visit(t0 + 5 * hour, t0 + 6 * hour, 540)
        assertEquals(180, at(t0 + 2 * hour, before, after))
    }

    @Test
    fun amongEarlierSegmentsTheOneThatEndedLastIsUsed() {
        val long = visit(t0, t0 + 3 * hour, 60)
        val inner = visit(t0 + hour, t0 + 2 * hour, 120)
        assertEquals("늦게 시작했어도 먼저 끝났으면 아니다", 60, at(t0 + 4 * hour, long, inner))
        val sameEnd = visit(t0 + hour, t0 + 3 * hour, 180)
        assertEquals("같이 끝나면 늦게 시작한 것", 180, at(t0 + 4 * hour, sameEnd, long))
        val sameBoth = move(t0 + hour, t0 + 3 * hour, 200, 240)
        assertEquals("시각까지 같으면 이동", 240, at(t0 + 4 * hour, sameBoth, sameEnd))
        assertEquals("시각까지 같으면 이동(넣은 순서와 무관)", 240, at(t0 + 4 * hour, sameEnd, sameBoth))
    }

    @Test
    fun beforeEverySegmentTheFirstStartOffsetIsUsed() {
        val first = move(t0 + hour, t0 + 2 * hour, 60, 180)
        val second = visit(t0 + 3 * hour, t0 + 4 * hour, 540)
        assertEquals(60, at(t0, second, first))
    }

    @Test
    fun withoutAnySegmentTheCurrentValueStays() {
        assertEquals(7, at(t0))
    }

    @Test
    fun aSegmentThatEndsBeforeItStartsContainsNothingAndDoesNotBreakTheOrder() {
        val broken = move(t0 + 2 * hour, t0 + hour, 60, 120)
        assertEquals("끝이 앞이면 지난 구간으로 본다", 120, at(t0 + 90 * minute, broken))
        assertEquals(60, at(t0, broken))
    }

    @Test
    fun pointsMustComeInTimeOrder() {
        val offsets = PathOffsets(listOf(visit(t0, t0 + hour, 540)))
        offsets.offsetAt(t0 + 10, 0)
        offsets.offsetAt(t0 + 10, 0) // 같은 시각은 된다
        val e = assertThrows(IllegalStateException::class.java) { offsets.offsetAt(t0 + 9, 0) }
        assertEquals("값을 싣지 않는다", false, e.message!!.any { it.isDigit() })
    }
}
