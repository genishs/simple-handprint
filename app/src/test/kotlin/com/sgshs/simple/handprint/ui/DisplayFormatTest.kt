package com.sgshs.simple.handprint.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.data.ImportRecordEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.TimeZone

/**
 * 화면 문구를 만드는 함수(0.1-plan.md T8). 값은 전부 합성이다. 시각·날짜 표기가 ICU(`android.icu`)를 쓰므로 Robolectric 에서 돈다.
 * 언어별 표기는 [LocaleDisplayTest] 가 따로 시험한다 — 여기의 시각은 언어 없이(`Locale.ROOT`, 24시간제) 만든 값이다.
 */
@RunWith(AndroidJUnit4::class)
class DisplayFormatTest {
    private val seoul = TimeZone.getTimeZone("Asia/Seoul")
    private val newYork = TimeZone.getTimeZone("America/New_York")

    @Test
    fun weekdayAndDayArithmeticAcrossMonthsAndYears() {
        assertEquals("2026-12-03 은 목요일", 4, DisplayFormat.weekday(20261203))
        assertEquals("1970-01-01 은 목요일", 4, DisplayFormat.weekday(19700101))
        assertEquals("2000-02-29 는 화요일", 2, DisplayFormat.weekday(20000229))
        assertEquals("2024-03-10 은 일요일", 0, DisplayFormat.weekday(20240310))
        assertEquals(20250301, DisplayFormat.addDays(20250228, 1))
        assertEquals(20240229, DisplayFormat.addDays(20240228, 1))
        assertEquals(20260101, DisplayFormat.addDays(20251231, 1))
        assertEquals(20251231, DisplayFormat.addDays(20260101, -1))
        assertEquals(20250228, DisplayFormat.addDays(20250301, -1))
        assertEquals(20250305, DisplayFormat.addDays(20250305, 0))
    }

    @Test
    fun shiftingMonthsWrapsTheYear() {
        assertEquals(2026 to 1, DisplayFormat.shiftMonth(2025, 12, 1))
        assertEquals(2024 to 12, DisplayFormat.shiftMonth(2025, 1, -1))
        assertEquals(2025 to 7, DisplayFormat.shiftMonth(2025, 1, 6))
        assertEquals(2024 to 1, DisplayFormat.shiftMonth(2025, 1, -12))
        assertEquals(20250301, DisplayFormat.firstOfMonth(2025, 3))
    }

    @Test
    fun clockShowsTheRecordsOwnLocalTimeIncludingNegativeOffsetsAndMidnight() {
        val utc = 1_741_132_800_000L // 2025-03-05T00:00:00Z
        assertEquals("09:00", DisplayFormat.clock(utc, 540))
        assertEquals("00:00", DisplayFormat.clock(utc, 0))
        assertEquals("19:00", DisplayFormat.clock(utc, -300))
        assertEquals("05:30", DisplayFormat.clock(utc, 330))
        assertEquals("23:59", DisplayFormat.clock(utc - 60_000, 0))
        assertEquals("23:59", DisplayFormat.clock(0L - 60_000, 0)) // 1970 이전도 맞는다
    }

    @Test
    fun offsetLabelsAndDifferencesFromTheDevice() {
        assertEquals("+9", DisplayFormat.offsetLabel(540))
        assertEquals("-5", DisplayFormat.offsetLabel(-300))
        assertEquals("+5:30", DisplayFormat.offsetLabel(330))
        assertEquals("-3:30", DisplayFormat.offsetLabel(-210))
        assertEquals("+0", DisplayFormat.offsetLabel(0))
        val utc = 1_741_132_800_000L
        assertFalse(DisplayFormat.differsFromDevice(utc, 540, seoul))
        assertTrue(DisplayFormat.differsFromDevice(utc, -300, seoul))
        // 서머타임: 뉴욕은 3월 5일엔 -5시간, 7월엔 -4시간(기록이 폰의 그 순간 오프셋과 같으면 표시를 붙이지 않는다)
        assertFalse(DisplayFormat.differsFromDevice(utc, -300, newYork))
        val july = 1_752_000_000_000L
        assertFalse(DisplayFormat.differsFromDevice(july, -240, newYork))
        assertTrue(DisplayFormat.differsFromDevice(july, -300, newYork))
    }

    @Test
    fun deviceDateAndClockUseThePhonesZone() {
        val utc = 1_741_132_800_000L // 2025-03-05T00:00:00Z = 서울 09:00
        assertEquals(20250305, DisplayFormat.deviceDate(utc, seoul))
        assertEquals("09:00", DisplayFormat.deviceClock(utc, seoul))
        assertEquals("뉴욕은 전날 저녁", 20250304, DisplayFormat.deviceDate(utc, newYork))
        assertEquals("19:00", DisplayFormat.deviceClock(utc, newYork))
    }

    @Test
    fun durationsSplitIntoHoursAndMinutes() {
        assertEquals(0 to 0, DisplayFormat.hoursMinutes(59_999))
        assertEquals(0 to 1, DisplayFormat.hoursMinutes(60_000))
        assertEquals(1 to 20, DisplayFormat.hoursMinutes(80 * 60_000L))
        assertEquals(26 to 0, DisplayFormat.hoursMinutes(26 * 3_600_000L))
        assertEquals("음수는 0 으로 본다", 0 to 0, DisplayFormat.hoursMinutes(-5))
    }

    @Test
    fun historyKindSeparatesUnsupportedFormatsFromRealFailuresByFormatKind() {
        fun rec(status: String, format: String?) = ImportRecordEntity(
            id = "x", startedAt = 1, finishedAt = 2, status = status, sourceName = null, sizeBytes = null, sha256 = null, formatKind = format,
            rangeStartUtcMs = null, rangeEndUtcMs = null,
        )
        assertEquals(HistoryKind.DONE, historyKindOf(rec("DONE", "DEVICE_EXPORT")))
        assertEquals(HistoryKind.CANCELLED, historyKindOf(rec("CANCELLED", "DEVICE_EXPORT")))
        assertEquals(HistoryKind.CANCELLED, historyKindOf(rec("CANCELLED", null)))
        for (format in listOf("TAKEOUT_RECORDS", "TAKEOUT_SEMANTIC", "IPHONE", "UNKNOWN")) {
            assertEquals(format, HistoryKind.UNSUPPORTED, historyKindOf(rec("FAILED", format)))
        }
        assertEquals("형식을 알아보고 읽다 깨진 것", HistoryKind.FAILED, historyKindOf(rec("FAILED", "DEVICE_EXPORT")))
        assertEquals("백업 되살리기의 실패는 「지원하지 않는 형식」이 아니다", HistoryKind.FAILED, historyKindOf(rec("FAILED", "HANDPRINT_BACKUP")))
        assertEquals(HistoryKind.CANCELLED, historyKindOf(rec("CANCELLED", "HANDPRINT_BACKUP")))
        assertEquals(HistoryKind.DONE, historyKindOf(rec("DONE", "HANDPRINT_BACKUP")))
        assertEquals("형식을 알아보기 전에 실패한 것", HistoryKind.FAILED, historyKindOf(rec("FAILED", null)))
        assertEquals("모르는 상태 문자열", HistoryKind.FAILED, historyKindOf(rec("???", null)))
    }
}
