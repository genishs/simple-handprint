package com.sgshs.simple.handprint.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Random

/** 시각 문자열 해석(0.1-plan.md T2). 날짜·시각은 전부 지어낸 값이다. */
class TimeParserTest {
    private fun javaTime(text: String): ParsedTime? = try {
        val odt = OffsetDateTime.parse(text)
        ParsedTime(odt.toInstant().toEpochMilli(), odt.offset.totalSeconds / 60)
    } catch (_: Exception) {
        null
    }

    private fun parsed(text: String): ParsedTime = TimeParser.parse(text) ?: error("해석돼야 함(길이 ${text.length})")

    @Test
    fun standardFormKnownValues() {
        // 2025-03-03T09:00:00.000+09:00 == 2025-03-03T00:00:00Z == 1740960000000
        assertEquals(ParsedTime(1_740_960_000_000L, 540), parsed("2025-03-03T09:00:00.000+09:00"))
        assertEquals(ParsedTime(1_740_960_000_123L, 540), parsed("2025-03-03T09:00:00.123+09:00"))
        assertEquals(ParsedTime(1_740_960_000_000L, 0), parsed("2025-03-03T00:00:00.000+00:00"))
        assertEquals(ParsedTime(1_740_960_000_000L, -300), parsed("2025-03-02T19:00:00.000-05:00"))
        assertEquals(ParsedTime(0L, 0), parsed("1970-01-01T00:00:00.000+00:00"))
        assertEquals(ParsedTime(-1L, 0), parsed("1969-12-31T23:59:59.999+00:00"))
    }

    @Test
    fun fractionDigitsZeroThreeNine() {
        val base = 1_740_960_000_000L
        assertEquals(ParsedTime(base, 540), parsed("2025-03-03T09:00:00+09:00")) // 0자리
        assertEquals(ParsedTime(base + 123, 540), parsed("2025-03-03T09:00:00.123+09:00")) // 3자리
        assertEquals(ParsedTime(base + 123, 540), parsed("2025-03-03T09:00:00.123456789+09:00")) // 9자리: 밀리초 아래는 버림
        assertEquals(ParsedTime(base + 999, 540), parsed("2025-03-03T09:00:00.999999999+09:00")) // 올리지 않는다
        assertEquals(ParsedTime(base + 500, 540), parsed("2025-03-03T09:00:00.5+09:00")) // 1자리
        assertEquals(ParsedTime(base + 120, 540), parsed("2025-03-03T09:00:00.12+09:00")) // 2자리
        assertEquals(ParsedTime(base + 123, 540), parsed("2025-03-03T09:00:00.123456+09:00")) // 6자리
    }

    @Test
    fun zuluAndNumericOffsets() {
        val base = 1_740_960_000_000L
        assertEquals(ParsedTime(base, 0), parsed("2025-03-03T00:00:00Z"))
        assertEquals(ParsedTime(base + 7, 0), parsed("2025-03-03T00:00:00.007Z"))
        assertEquals(ParsedTime(base + 7, 0), parsed("2025-03-03T00:00:00.007000000Z"))
        assertEquals(ParsedTime(base, 0), parsed("2025-03-03T00:00:00.000z")) // 소문자 z·t 도 ISO 가 받는다
        assertEquals(ParsedTime(base, 540), parsed("2025-03-03t09:00:00+09:00"))
        assertEquals(ParsedTime(base, 345), parsed("2025-03-03T05:45:00+05:45"))
        assertEquals(ParsedTime(base, -210), parsed("2025-03-02T20:30:00-03:30"))
    }

    @Test
    fun extremeAndOddOffsets() {
        val base = 1_740_960_000_000L
        assertEquals(ParsedTime(base, 840), parsed("2025-03-03T14:00:00.000+14:00")) // 날짜변경선 건너편
        assertEquals(ParsedTime(base, -720), parsed("2025-03-02T12:00:00.000-12:00"))
        assertEquals(ParsedTime(base, 780), parsed("2025-03-03T13:00:00.000+13:00"))
        assertEquals(ParsedTime(base, 1080), parsed("2025-03-03T18:00:00.000+18:00")) // 한계
        assertEquals(ParsedTime(base, -1080), parsed("2025-03-02T06:00:00.000-18:00"))
        assertEquals(ParsedTime(base, 765), parsed("2025-03-03T12:45:00.000+12:45")) // 45분 단위
        assertEquals(ParsedTime(base, 330), parsed("2025-03-03T05:30:00.000+05:30")) // 30분 단위
        assertNull(TimeParser.parse("2025-03-03T18:01:00.000+18:01")) // 한계 밖
        assertNull(TimeParser.parse("2025-03-03T00:00:00.000+19:00"))
        assertNull(TimeParser.parse("2025-03-03T00:00:00.000+09:60")) // 분이 60
        assertNull(TimeParser.parse("2025-03-03T00:00:00.000+09:00:30")) // 초 단위 오프셋은 분으로 못 나타냄
    }

    @Test
    fun invalidStringsAreNullNotThrown() {
        val bad = listOf(
            "", " ", "T", "null", "2025-03-03", "2025-03-03T09:00:00", // 오프셋 없음
            "2025-03-03 09:00:00.000+09:00", // T 대신 공백
            "2025-13-03T09:00:00.000+09:00", "2025-00-03T09:00:00.000+09:00",
            "2025-02-29T09:00:00.000+09:00", "2025-04-31T09:00:00.000+09:00", "2025-03-00T09:00:00.000+09:00",
            "2025-03-03T24:00:00.000+09:00", "2025-03-03T09:60:00.000+09:00", "2025-03-03T09:00:60.000+09:00",
            "2025-03-03T09:00:00.000", "2025-03-03T09:00:00.000+0900", "2025-03-03T09:00:00.000 +09:00",
            "2025-03-03T09:00:00.000+09:00 ", " 2025-03-03T09:00:00.000+09:00",
            "2025-03-03T09:00:00.00x+09:00", "20250303T090000.000+09:00", "2025-03-03T09:00:00,000+09:00",
            "2025-03-03T0９:00:00.000+09:00", // 전각 숫자
            "37.5°, 127.5°", "SYNTH-NOT-A-TIME",
        )
        for (s in bad) assertNull("값 없는 오류여야 함(길이 ${s.length})", TimeParser.parse(s))
    }

    @Test
    fun leapDays() {
        assertNotNull(TimeParser.parse("2024-02-29T00:00:00.000+09:00"))
        assertNotNull(TimeParser.parse("2000-02-29T00:00:00.000+09:00"))
        assertNull(TimeParser.parse("1900-02-29T00:00:00.000+09:00"))
        assertNull(TimeParser.parse("2100-02-29T00:00:00.000+09:00"))
        assertNull(TimeParser.parse("2023-02-29T00:00:00.000+09:00"))
    }

    @Test
    fun fastPathAgreesWithJavaTimeOnTenThousandRandomStrings() {
        val rnd = Random(20260102L)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx")
        val offsets = intArrayOf(0, 540, -300, -240, 60, 330, 345, 765, 780, 840, -720, -600, 1080, -1080, 30, -30, 1, -1)
        var fastHits = 0
        repeat(10_000) {
            // 연도 0001~9999 에 걸쳐 임의의 순간 + 임의 오프셋(고정 목록 절반, 나머지는 ±18시간 분 단위 임의)
            val offMin = if (rnd.nextBoolean()) offsets[rnd.nextInt(offsets.size)] else rnd.nextInt(2161) - 1080
            val epochSec = (rnd.nextDouble() * 253_402_300_799.0).toLong() - 62_135_596_800L + 86_400 * 2
            val odt = OffsetDateTime.ofInstant(Instant.ofEpochSecond(epochSec, rnd.nextInt(1000) * 1_000_000L), ZoneOffset.ofTotalSeconds(offMin * 60))
            if (odt.year !in 0..9999) return@repeat
            val text = odt.format(fmt)
            assertEquals("길이", 29, text.length)
            val expected = javaTime(text)
            assertEquals(expected, TimeParser.parse(text))
            val fast = TimeParser.parseFast(text)
            assertNotNull("빠른 경로가 29자 꼴을 못 읽음", fast)
            assertEquals(expected, fast)
            assertEquals(expected, TimeParser.parseWithJavaTime(text))
            fastHits++
        }
        assertTrue("대조 건수가 너무 적음: $fastHits", fastHits > 9_000)
    }

    @Test
    fun fastPathNeverDisagreesWithJavaTimeOnMutatedStrings() {
        // 유효한 문자열의 글자 하나를 바꾸거나 길이를 바꿔도, 빠른 경로는 null 이거나 java.time 과 같아야 하고,
        // 최종 parse 는 java.time 과 똑같아야 한다(참/거짓 모두).
        val rnd = Random(20260103L)
        val alphabet = "0123456789-+:.TZtz x°"
        var nullCount = 0
        repeat(20_000) {
            val sb = StringBuilder("2025-03-03T09:00:00.123+09:00")
            when (rnd.nextInt(4)) {
                0 -> sb.setCharAt(rnd.nextInt(sb.length), alphabet[rnd.nextInt(alphabet.length)])
                1 -> sb.setCharAt(rnd.nextInt(sb.length), alphabet[rnd.nextInt(10)]) // 숫자만 바꿈 → 날짜·시각 값이 이상해진다
                2 -> sb.deleteCharAt(rnd.nextInt(sb.length))
                else -> sb.insert(rnd.nextInt(sb.length + 1), alphabet[rnd.nextInt(alphabet.length)])
            }
            val text = sb.toString()
            val expected = javaTime(text)
            val fast = TimeParser.parseFast(text)
            if (fast != null) assertEquals("빠른 경로 불일치", expected, fast)
            assertEquals("parse 불일치", expected, TimeParser.parse(text))
            if (expected == null) nullCount++
        }
        assertTrue("거부 사례가 너무 적어 시험이 약하다: $nullCount", nullCount > 1_000)
    }

    @Test
    fun everyCalendarDayInEveryOffsetStyleMatches() {
        // 1900~2100 의 모든 날짜 정오, 오프셋 세 가지 — 윤년·세기 규칙을 빠짐없이 훑는다.
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx")
        var d = java.time.LocalDate.of(1900, 1, 1)
        val end = java.time.LocalDate.of(2100, 12, 31)
        while (!d.isAfter(end)) {
            for (off in intArrayOf(540, -330, 840)) {
                val odt = OffsetDateTime.of(d.atTime(12, 34, 56, 789_000_000), ZoneOffset.ofTotalSeconds(off * 60))
                val text = odt.format(fmt)
                assertEquals(text, javaTime(text), TimeParser.parseFast(text))
            }
            d = d.plusDays(7) // 7일 간격이면 모든 요일·달 조합을 충분히 지난다
        }
        // 윤일 자체는 따로 모두 확인
        for (y in 1900..2100) {
            if (!LocalDates.isLeapYear(y)) continue
            val text = "%04d-02-29T00:00:00.000+09:00".format(y)
            assertEquals(javaTime(text), TimeParser.parseFast(text))
            assertNotNull(TimeParser.parseFast(text))
        }
    }

    @Test
    fun offsetValidityHelper() {
        assertTrue(TimeParser.isValidOffsetMinutes(0))
        assertTrue(TimeParser.isValidOffsetMinutes(540))
        assertTrue(TimeParser.isValidOffsetMinutes(-1080))
        assertTrue(TimeParser.isValidOffsetMinutes(1080))
        assertTrue(!TimeParser.isValidOffsetMinutes(1081))
        assertTrue(!TimeParser.isValidOffsetMinutes(-1081))
        assertTrue(!TimeParser.isValidOffsetMinutes(Int.MAX_VALUE))
    }
}
