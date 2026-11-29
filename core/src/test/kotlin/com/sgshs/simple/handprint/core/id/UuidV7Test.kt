package com.sgshs.simple.handprint.core.id

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class UuidV7Test {
    private fun timestampOf(u: UUID): Long = u.mostSignificantBits ushr 16

    private fun isAscending(list: List<UUID>): Boolean =
        list.zipWithNext().all { (a, b) -> a.toString() < b.toString() }

    @Test
    fun versionAndVariantBits() {
        val gen = UuidV7()
        repeat(2_000) {
            val u = gen.next()
            assertEquals(7, u.version())
            assertEquals("변형 비트는 10(RFC)", 2, u.variant())
            val s = u.toString()
            assertEquals('7', s[14])
            assertTrue("변형 자리는 8~b: $s", s[19] in "89ab")
        }
    }

    @Test
    fun leading48BitsAreTheClockMilliseconds() {
        val t = 1_740_960_000_123L
        val gen = UuidV7(clock = { t }, random = Random(1))
        assertEquals(t, timestampOf(gen.next()))
        // 문자열의 앞 12자리(48비트)가 그 값의 16진수
        assertEquals(java.lang.Long.toHexString(t).padStart(12, '0'), gen.next().toString().replace("-", "").substring(0, 12))
    }

    @Test
    fun increasesWithinTheSameMillisecondAndAcrossCounterOverflow() {
        val t = 1_740_960_000_000L
        val gen = UuidV7(clock = { t }, random = Random(7))
        val list = List(10_000) { gen.next() } // 한 밀리초에 4096 을 넘겨 시각이 앞으로 당겨지는 구간을 포함한다
        assertTrue("같은 시각에서도 문자열 순서가 늘어나야 함", isAscending(list))
        assertEquals("중복 없음", 10_000, list.toSet().size)
        assertTrue("카운터가 넘치면 시각이 앞당겨진다", timestampOf(list.last()) > t)
        assertTrue("시각은 줄지 않는다", list.zipWithNext().all { (a, b) -> timestampOf(a) <= timestampOf(b) })
    }

    @Test
    fun neverGoesBackwardsWhenTheClockDoes() {
        val times = longArrayOf(1000, 1000, 999, 500, 1001, 1001, 900, 2000)
        var i = 0
        val gen = UuidV7(clock = { times[i++] }, random = Random(3))
        val list = List(times.size) { gen.next() }
        assertTrue(isAscending(list))
        assertTrue(list.zipWithNext().all { (a, b) -> timestampOf(a) <= timestampOf(b) })
        assertEquals(2000L, timestampOf(list.last()))
    }

    @Test
    fun realClockTenThousandUniqueAndAscending() {
        val gen = UuidV7()
        val list = List(10_000) { gen.next() }
        assertEquals(10_000, list.toSet().size)
        assertTrue(isAscending(list))
    }

    @Test
    fun uniqueAcrossThreads() {
        val gen = UuidV7()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = List(4) { pool.submit(Callable { List(5_000) { gen.next() } }) }
            val all = futures.flatMap { it.get() }
            assertEquals(20_000, all.toSet().size)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun sharedInstanceWorks() {
        val a = UuidV7.shared.next()
        val b = UuidV7.shared.next()
        assertTrue(a.toString() < b.toString())
        assertEquals(7, a.version())
    }
}
