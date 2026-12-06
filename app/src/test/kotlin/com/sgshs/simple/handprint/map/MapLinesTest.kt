package com.sgshs.simple.handprint.map

import com.sgshs.simple.handprint.core.parse.PathPoint
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** 경로 점 → 선 규칙. 순수 함수라 JVM 에서 돈다. 좌표는 합성이다. */
class MapLinesTest {
    private fun p(timeMs: Long, lng: Int, lat: Int) = PathPoint(timeMs, lat, lng, 540, 20250304)

    @Test
    fun consecutivePointsBecomeOneLineInOrder() {
        val lines = MapLines.fromPath(listOf(p(0, 10, 20), p(60_000, 11, 21), p(120_000, 12, 22)))
        assertEquals(1, lines.size)
        assertArrayEquals(intArrayOf(10, 20, 11, 21, 12, 22), lines[0])
    }

    @Test
    fun aLongGapBreaksTheLineAndALonePointIsDropped() {
        val gap = MapLines.GAP_MS + 1
        val lines = MapLines.fromPath(listOf(p(0, 1, 1), p(1_000, 2, 2), p(1_000 + gap, 3, 3), p(2_000 + gap, 4, 4), p(10_000_000_000, 9, 9)))
        assertEquals(2, lines.size)
        assertArrayEquals(intArrayOf(1, 1, 2, 2), lines[0])
        assertArrayEquals(intArrayOf(3, 3, 4, 4), lines[1])
    }

    @Test
    fun aGapOfExactlyTheLimitDoesNotBreak() {
        val lines = MapLines.fromPath(listOf(p(0, 1, 1), p(MapLines.GAP_MS, 2, 2)))
        assertEquals(1, lines.size)
    }

    @Test
    fun repeatedPositionsAreKeptOnce() {
        val lines = MapLines.fromPath(listOf(p(0, 1, 1), p(1_000, 1, 1), p(2_000, 2, 2)))
        assertArrayEquals(intArrayOf(1, 1, 2, 2), lines[0])
    }

    @Test
    fun noPointsMeansNoLines() {
        assertEquals(0, MapLines.fromPath(emptyList()).size)
    }

    @Test
    fun withoutPathPointsEachActivityIsAStraightStartToEndLine() {
        val lines = MapLines.fromActs(listOf(MapAct(1, 10, 20, 30, 40), MapAct(4, 50, 60, 70, 80)))
        assertEquals(2, lines.size)
        assertArrayEquals(intArrayOf(10, 20, 30, 40), lines[0])
        assertArrayEquals(intArrayOf(50, 60, 70, 80), lines[1])
    }

    @Test
    fun thinningKeepsEveryLinesEndsAndTheTotalUnderTheCap() {
        val n = 1000
        val line = IntArray(n * 2) { it }
        val thinned = MapLines.thin(listOf(line, line.copyOf()), maxPoints = 200)
        val total = thinned.sumOf { it.size / 2 }
        assert(total <= 200 + 2) { "total=$total" }
        for (t in thinned) {
            assertEquals(0, t[0]); assertEquals(1, t[1])
            assertEquals(2 * (n - 1), t[t.size - 2]); assertEquals(2 * (n - 1) + 1, t[t.size - 1])
        }
    }

    @Test
    fun underTheCapNothingChanges() {
        val lines = listOf(intArrayOf(1, 2, 3, 4))
        assertEquals(lines, MapLines.thin(lines, maxPoints = 10))
    }
}
