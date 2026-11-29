package com.sgshs.simple.handprint.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Random

/** 현지 날짜 계산(0.1-plan.md T2). 기준은 java.time 이다. */
class LocalDatesTest {
    private fun javaDate(utcMs: Long, offsetMinutes: Int): Int {
        val d = Instant.ofEpochMilli(utcMs).atOffset(ZoneOffset.ofTotalSeconds(offsetMinutes * 60)).toLocalDate()
        return d.year * 10_000 + d.monthValue * 100 + d.dayOfMonth
    }

    private fun utc(text: String): Long = TimeParser.parse(text)!!.utcMs

    @Test
    fun justBeforeAndAfterLocalMidnight() {
        // 현지(+09:00) 자정은 UTC 15:00. 그 1ms 전후로 날짜가 바뀐다.
        val midnight = utc("2025-03-04T00:00:00.000+09:00")
        assertEquals(20250303, LocalDates.fromInstant(midnight - 1, 540))
        assertEquals(20250304, LocalDates.fromInstant(midnight, 540))
        assertEquals(20250304, LocalDates.fromInstant(midnight + 1, 540))
        // 문자열 쪽에서 곧바로: 23:59:59.999 와 00:00:00.000
        assertEquals(20250303, LocalDates.of(TimeParser.parse("2025-03-03T23:59:59.999+09:00")!!))
        assertEquals(20250304, LocalDates.of(TimeParser.parse("2025-03-04T00:00:00.000+09:00")!!))
    }

    @Test
    fun sameInstantDifferentOffsetsGiveDifferentDates() {
        val instant = utc("2025-03-03T15:30:00.000+00:00")
        assertEquals(20250304, LocalDates.fromInstant(instant, 540)) // 서울 00:30 다음날
        assertEquals(20250303, LocalDates.fromInstant(instant, 0))
        assertEquals(20250303, LocalDates.fromInstant(instant, -300)) // 뉴욕 10:30
        assertEquals(20250304, LocalDates.fromInstant(instant, 600)) // 시드니 01:30 다음날
    }

    @Test
    fun stringOffsetIsNotTheLocalOffset() {
        // 시각 문자열의 오프셋(+09:00)과 현지 오프셋 필드(-300, 뉴욕)가 다를 때 날짜는 필드로 정한다(decisions.md 7절).
        val t = TimeParser.parse("2025-03-04T04:00:00.000+09:00")!! // UTC 03-03 19:00
        assertEquals(20250304, LocalDates.of(t)) // 문자열 오프셋 기준
        assertEquals(20250303, LocalDates.fromInstant(t.utcMs, -300)) // 현지 오프셋 필드 기준: 뉴욕 14:00
    }

    @Test
    fun nearDateLineOffsets() {
        val noonUtc = utc("2025-03-03T12:00:00.000+00:00")
        assertEquals(20250304, LocalDates.fromInstant(noonUtc, 780)) // +13:00 → 03-04 01:00
        assertEquals(20250304, LocalDates.fromInstant(noonUtc, 840)) // +14:00 → 03-04 02:00
        assertEquals(20250303, LocalDates.fromInstant(noonUtc, -720)) // -12:00 → 03-03 00:00 (정각 = 그날)
        assertEquals(20250302, LocalDates.fromInstant(noonUtc - 1, -720)) // 1ms 전은 전날
        // 한계 ±18:00 도 계산은 멈추지 않는다
        assertEquals(20250304, LocalDates.fromInstant(noonUtc, 1080)) // 18:00 → 03-04 06:00
        assertEquals(javaDate(noonUtc, -1080), LocalDates.fromInstant(noonUtc, -1080))
    }

    @Test
    fun thirtyAndFortyFiveMinuteOffsets() {
        // 인도(+05:30), 네팔(+05:45), 채텀(+12:45): 현지 자정이 UTC 의 정각이 아니다.
        val localMidnightIndia = utc("2025-03-04T00:00:00.000+05:30")
        assertEquals(20250303, LocalDates.fromInstant(localMidnightIndia - 1, 330))
        assertEquals(20250304, LocalDates.fromInstant(localMidnightIndia, 330))
        val localMidnightNepal = utc("2025-03-04T00:00:00.000+05:45")
        assertEquals(20250303, LocalDates.fromInstant(localMidnightNepal - 1, 345))
        assertEquals(20250304, LocalDates.fromInstant(localMidnightNepal, 345))
        // 같은 순간을 정각 오프셋으로 보면 날짜가 다를 수 있다(그래서 분 단위 값을 그대로 쓴다)
        assertEquals(20250303, LocalDates.fromInstant(localMidnightNepal, 300))
        val localMidnightChatham = utc("2025-03-04T00:00:00.000+12:45")
        assertEquals(20250303, LocalDates.fromInstant(localMidnightChatham - 1, 765))
        assertEquals(20250304, LocalDates.fromInstant(localMidnightChatham, 765))
    }

    @Test
    fun beforeEpochAndLeapDays() {
        assertEquals(19700101, LocalDates.fromInstant(0, 0))
        assertEquals(19691231, LocalDates.fromInstant(-1, 0))
        assertEquals(19700101, LocalDates.fromInstant(-1, 540)) // UTC 12-31 23:59:59.999 → 서울 01-01
        assertEquals(20240229, LocalDates.fromInstant(utc("2024-02-29T12:00:00.000+00:00"), 0))
        assertEquals(20240301, LocalDates.fromInstant(utc("2024-02-29T12:00:00.000+00:00"), 720 + 60 * 3)) // +15 시간(계산만)
        assertEquals(20000229, LocalDates.fromInstant(utc("2000-02-29T00:00:00.000+00:00"), 0))
        assertEquals(19000301, LocalDates.fromInstant(utc("1900-02-28T23:59:59.999+00:00") + 1, 0)) // 1900 은 윤년 아님
        assertEquals(20991231, LocalDates.fromInstant(utc("2099-12-31T00:00:00.000+00:00"), 0))
    }

    @Test
    fun randomInstantsAndOffsetsMatchJavaTime() {
        val rnd = Random(20260104L)
        repeat(20_000) {
            // 연도 약 0200 ~ 9800
            val ms = (rnd.nextDouble() * 3.0e14).toLong() - 1.0e13.toLong()
            val off = rnd.nextInt(2161) - 1080
            assertEquals("ms=$ms off=$off", javaDate(ms, off), LocalDates.fromInstant(ms, off))
        }
    }

    @Test
    fun epochDayRoundTripOverWholeSupportedRange() {
        // 0000-01-01 ~ 9999-12-31 의 모든 날: java.time 의 날짜 번호와 같다.
        var d = LocalDate.of(0, 1, 1)
        val end = LocalDate.of(9999, 12, 31)
        while (!d.isAfter(end)) {
            val n = d.toEpochDay()
            val ymd = d.year * 10_000 + d.monthValue * 100 + d.dayOfMonth
            // 3.6백만 번 도는 반복이라, 틀렸을 때만 메시지를 만든다.
            if (n != LocalDates.daysFromCivil(d.year, d.monthValue, d.dayOfMonth) || ymd != LocalDates.fromEpochDay(n)) {
                fail("날짜 번호 불일치: $d")
            }
            d = d.plusDays(1)
        }
    }

    @Test
    fun daysInMonthAndLeapRule() {
        assertEquals(29, LocalDates.daysInMonth(2024, 2))
        assertEquals(28, LocalDates.daysInMonth(1900, 2))
        assertEquals(29, LocalDates.daysInMonth(2000, 2))
        assertEquals(28, LocalDates.daysInMonth(2100, 2))
        assertEquals(30, LocalDates.daysInMonth(2025, 4))
        assertEquals(31, LocalDates.daysInMonth(2025, 12))
    }
}
