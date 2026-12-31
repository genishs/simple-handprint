package com.sgshs.simple.handprint.ui

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * **실기기(에뮬레이터) ICU 가 실제로 만드는 날짜·시각 표기를 못박는다**(0.1-plan.md T9b, decisions.md 13절).
 * JVM(Robolectric)의 ICU 는 실기기 판과 달라서(예: 한국어 요일 제목의 괄호) JVM 시험만으로는 화면의 글자를 보증하지 못한다.
 * 아래 값은 안드로이드 16(API 36) 에뮬레이터에서 읽은 값이다. ICU(CLDR)가 판마다 패턴을 바꾸므로 **다른 API 수준의 기기에서는 달라질 수 있다** —
 * 그때는 이 시험이 실패하는 것이 맞고, 값을 확인한 뒤 decisions.md 13절의 표와 함께 고친다.
 * 값은 합성이다(2026-12-03 은 목요일, 1_741_132_800_000 = 2025-03-05T00:00Z).
 */
@RunWith(AndroidJUnit4::class)
class DisplayFormatDeviceTest {
    private val ko = Locale.forLanguageTag("ko-KR")
    private val en = Locale.forLanguageTag("en-US")
    private val utc = 1_741_132_800_000L

    /** 판마다 다른 공백(NBSP·U+202F)만 보통 공백으로 맞춘다. */
    private fun norm(text: String) = text.replace('\u00A0', ' ').replace('\u202F', ' ')

    @Test
    fun koreanKeepsTheT9ShapeOnTheRealIcu() {
        assertEquals("2026년 12월 3일", DisplayFormat.fullDate(20261203, ko))
        assertEquals("2026년 12월", DisplayFormat.monthYear(2026, 12, ko))
        assertEquals("12월 3일", DisplayFormat.monthDay(20261203, ko))
        // 실기기 ICU 의 yMMMMEd 는 괄호 없는 「2026년 12월 3일 목」을 주지만, 화면은 T9 의 「(목)」 꼴이다(DisplayFormat.dayTitle 이 직접 만든다).
        assertEquals("2026년 12월 3일 (목)", DisplayFormat.dayTitle(20261203, ko))
        assertEquals("2026년 12월 4일 (금)", DisplayFormat.dayTitle(20261204, ko))
        assertEquals(listOf("일", "월", "화", "수", "목", "금", "토"), (0..6).map { DisplayFormat.weekdayName(it, ko) })
        assertEquals("12. 3.", DisplayFormat.shortDate(20261203, ko))
    }

    @Test
    fun koreanTimesOnTheRealIcu() {
        assertEquals("09:00", DisplayFormat.clock(utc, 540, ko, true))
        assertEquals("오전 9:00", norm(DisplayFormat.clock(utc, 540, ko, false)))
        assertEquals("23:00", DisplayFormat.clock(utc + 14 * 3_600_000L, 540, ko, true))
        assertEquals("오후 11:00", norm(DisplayFormat.clock(utc + 14 * 3_600_000L, 540, ko, false)))
        assertEquals("2025년 3월 5일 09:20", norm(DisplayFormat.deviceDateTime(utc + 20 * 60_000L, ko, true, java.util.TimeZone.getTimeZone("Asia/Seoul"))))
    }

    @Test
    fun englishOnTheRealIcu() {
        assertEquals("December 3, 2026", DisplayFormat.fullDate(20261203, en))
        assertEquals("December 2026", DisplayFormat.monthYear(2026, 12, en))
        assertEquals("December 3", DisplayFormat.monthDay(20261203, en))
        assertEquals("Thu, December 3, 2026", DisplayFormat.dayTitle(20261203, en))
        assertEquals(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), (0..6).map { DisplayFormat.weekdayName(it, en) })
        assertEquals("12/3", DisplayFormat.shortDate(20261203, en))
        assertEquals("09:00", DisplayFormat.clock(utc, 540, en, true))
        assertEquals("9:00 AM", norm(DisplayFormat.clock(utc, 540, en, false)))
        assertEquals("11:00 PM", norm(DisplayFormat.clock(utc + 14 * 3_600_000L, 540, en, false)))
    }

    @Test
    fun otherLanguagesFollowTheirOwnOrderOnTheRealIcu() {
        assertEquals("2026年12月3日(木)", DisplayFormat.dayTitle(20261203, Locale.JAPAN))
        assertEquals("12/3", DisplayFormat.shortDate(20261203, Locale.JAPAN))
        assertEquals("3. Dezember 2026", DisplayFormat.fullDate(20261203, Locale.GERMANY))
        assertEquals("Do., 3. Dezember 2026", DisplayFormat.dayTitle(20261203, Locale.GERMANY))
        assertEquals("3.12.", DisplayFormat.shortDate(20261203, Locale.GERMANY))
    }

    // ---- 달력은 어떤 언어 태그여도 그레고리력(양력) ----

    @Test
    fun theCalendarExtensionOfTheLanguageTagDoesNotChangeTheCalendar() {
        val islamic = Locale.forLanguageTag("en-US-u-ca-islamic")
        assertEquals("December 3, 2026", DisplayFormat.fullDate(20261203, islamic))
        assertEquals("December 2026", DisplayFormat.monthYear(2026, 12, islamic))
        assertEquals("December 3", DisplayFormat.monthDay(20261203, islamic))
        assertEquals("12/3", DisplayFormat.shortDate(20261203, islamic))
        assertEquals("Thu, December 3, 2026", DisplayFormat.dayTitle(20261203, islamic))
        // API 26 의 언어 자료는 날짜와 시각 사이에 「at」 대신 쉼표를 넣는다.
        val dateTime = if (Build.VERSION.SDK_INT <= 26) "March 5, 2025, 09:20" else "March 5, 2025 at 09:20"
        assertEquals(dateTime, norm(DisplayFormat.deviceDateTime(utc + 20 * 60_000L, islamic, true, java.util.TimeZone.getTimeZone("Asia/Seoul"))))

        val buddhist = Locale.forLanguageTag("ko-KR-u-ca-buddhist")
        assertEquals("2026년 12월 3일", DisplayFormat.fullDate(20261203, buddhist))
        assertEquals("2026년 12월", DisplayFormat.monthYear(2026, 12, buddhist))
        assertEquals("2026년 12월 3일 (목)", DisplayFormat.dayTitle(20261203, buddhist))

        val japanese = Locale.forLanguageTag("ko-KR-u-ca-japanese")
        assertEquals("2026년 12월 3일", DisplayFormat.fullDate(20261203, japanese))
    }

    @Test
    fun thaiShowsGregorianYearsNotBuddhistOnes() {
        for (tag in listOf("th-TH", "th-TH-u-ca-buddhist", "th-TH-u-ca-gregory")) {
            val th = Locale.forLanguageTag(tag)
            // API 26 의 언어 자료는 연도 앞에 서력 표시(ค.ศ.)를 붙인다. 연도는 같은 양력이다.
            val era = if (Build.VERSION.SDK_INT <= 26) "ค.ศ. " else ""
            assertEquals("$tag 날짜", "3 ธันวาคม ${era}2026", DisplayFormat.fullDate(20261203, th))
            assertEquals("$tag 달력 제목", "ธันวาคม ${era}2026", DisplayFormat.monthYear(2026, 12, th))
            assertFalse("$tag 하루 제목에 불기 연도가 없다", DisplayFormat.dayTitle(20261203, th).contains("2569"))
        }
    }

    @Test
    fun theNumberingSystemStillFollowsTheLanguage() {
        // 숫자 체계(아랍·페르시아 숫자)는 일부러 언어가 주는 대로 둔다(decisions.md 13절). 달력만 양력으로 못박는다.
        val ar = DisplayFormat.fullDate(20261203, Locale.forLanguageTag("ar-SA"))
        assertTrue("아랍어는 아랍 숫자: $ar", ar.contains("٢٠٢٦") && ar.contains("٣") && !ar.contains("2026"))
        val arIslamic = DisplayFormat.fullDate(20261203, Locale.forLanguageTag("ar-SA-u-ca-islamic-umalqura"))
        assertEquals("달력 확장이 있어도 같은 양력 날짜", ar, arIslamic)
        val fa = DisplayFormat.fullDate(20261203, Locale.forLanguageTag("fa-IR"))
        assertTrue("페르시아어는 페르시아 숫자: $fa", fa.contains("۲۰۲۶") && !fa.contains("2026"))
    }

    @Test
    fun theLegacyThaiVariantShowsAGregorianYearInThaiDigits() {
        // 자바의 옛 변형 th_TH_TH 는 태국 숫자를 부른다. 숫자는 언어가 주는 대로(๒๐๒๖), 연도는 양력이다(불기 ๒๕๖๙ 가 아니다).
        val th = Locale("th", "TH", "TH")
        val text = DisplayFormat.fullDate(20261203, th)
        assertTrue(text, text.endsWith("๒๐๒๖"))
        assertFalse(text, text.contains("๒๕๖๙"))
        assertTrue(DisplayFormat.monthYear(2026, 12, th).endsWith("๒๐๒๖"))
    }
}
