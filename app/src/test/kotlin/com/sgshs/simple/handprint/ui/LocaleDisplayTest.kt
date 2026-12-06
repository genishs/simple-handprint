package com.sgshs.simple.handprint.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.VisitItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.TimeZone

/**
 * 날짜·시각·숫자는 **기기 언어(locale)** 를 따른다(0.1-plan.md T9b, decisions.md 13절). 한국어와 영어로 만들어 둘 다 알맞게 보이는지 본다.
 * 한국어 표기는 T9b 이전의 고정 문구(「2026년 12월 3일」·「2026년 12월」·「일 월 화 수 목 금 토」)와 같아야 한다 — 한국어 화면이 깨지지 않았다는 보증이다.
 * 값은 합성이다(2026-12-03 은 목요일).
 */
@RunWith(AndroidJUnit4::class)
class LocaleDisplayTest {
    @get:Rule
    val rule = createComposeRule()

    private val ko = Locale.forLanguageTag("ko-KR")
    private val en = Locale.forLanguageTag("en-US")
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** ICU 새 판은 「10:20 AM」 사이에 좁은 줄바꿈 없는 공백(U+202F)을 쓴다. 판마다 달라 보이는 공백만 같게 맞춘다. */
    private fun norm(text: String) = text.replace(' ', ' ').replace(' ', ' ')

    @Test
    fun koreanDatesKeepTheirUsualShape() {
        assertEquals("2026년 12월 3일", DisplayFormat.fullDate(20261203, ko))
        assertEquals("2026년 12월", DisplayFormat.monthYear(2026, 12, ko))
        assertEquals("12월 3일", DisplayFormat.monthDay(20261203, ko))
        assertEquals("2026년 12월 3일 (목)", norm(DisplayFormat.dayTitle(20261203, ko)))
        assertEquals(listOf("일", "월", "화", "수", "목", "금", "토"), (0..6).map { DisplayFormat.weekdayName(it, ko) })
        assertEquals("12. 3.", DisplayFormat.shortDate(20261203, ko))
    }

    @Test
    fun englishDatesFollowEnglishOrder() {
        assertEquals("December 3, 2026", DisplayFormat.fullDate(20261203, en))
        assertEquals("December 2026", DisplayFormat.monthYear(2026, 12, en))
        assertEquals("December 3", DisplayFormat.monthDay(20261203, en))
        assertEquals("Thu, December 3, 2026", DisplayFormat.dayTitle(20261203, en))
        assertEquals(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), (0..6).map { DisplayFormat.weekdayName(it, en) })
        assertEquals("12/3", DisplayFormat.shortDate(20261203, en))
    }

    @Test
    fun otherLanguagesAreNotKoreanShapedEither() {
        // 한국어·영어 고정이 아니라 언어를 따른다는 증거: 순서와 글자가 언어마다 다르다.
        assertEquals("2026年12月3日", DisplayFormat.fullDate(20261203, Locale.JAPAN))
        assertTrue(DisplayFormat.fullDate(20261203, Locale.GERMANY).let { it.startsWith("3. Dezember") && it.endsWith("2026") })
    }

    @Test
    fun theTwelveOrTwentyFourHourClockFollowsThePhoneSetting() {
        val utc = 1_741_132_800_000L // 2025-03-05T00:00Z → +9 시간대로 09:00, 같은 날 오후는 +14h
        assertEquals("09:00", DisplayFormat.clock(utc, 540, ko, true))
        assertEquals("09:00", DisplayFormat.clock(utc, 540, en, true))
        assertEquals("오전 9:00", norm(DisplayFormat.clock(utc, 540, ko, false)))
        assertEquals("9:00 AM", norm(DisplayFormat.clock(utc, 540, en, false)))
        val evening = utc + 14 * 3_600_000L // 서울 23:00
        assertEquals("23:00", DisplayFormat.clock(evening, 540, ko, true))
        assertEquals("오후 11:00", norm(DisplayFormat.clock(evening, 540, ko, false)))
        assertEquals("11:00 PM", norm(DisplayFormat.clock(evening, 540, en, false)))
    }

    @Test
    fun deviceDateTimeUsesThePhonesZoneAndLanguage() {
        val seoul = TimeZone.getTimeZone("Asia/Seoul")
        val utc = 1_741_132_800_000L + 20 * 60_000L // 2025-03-05T00:20Z = 서울 09:20 = 뉴욕 3월 4일 19:20
        assertEquals("2025년 3월 5일 09:20", norm(DisplayFormat.deviceDateTime(utc, ko, true, seoul)))
        assertEquals("March 5, 2025 at 09:20", norm(DisplayFormat.deviceDateTime(utc, en, true, seoul)))
        assertEquals("March 4, 2025 at 19:20", norm(DisplayFormat.deviceDateTime(utc, en, true, TimeZone.getTimeZone("America/New_York"))))
    }

    @Test
    fun theCalendarIsGregorianWhateverTheLanguageTagSays() {
        // 언어 태그의 달력 확장(-u-ca-)이나 언어의 기본 달력(태국어 불기 등)을 따르면 양력 달력 격자와 어긋난다(decisions.md 13절).
        val islamic = Locale.forLanguageTag("en-US-u-ca-islamic")
        assertEquals("December 3, 2026", DisplayFormat.fullDate(20261203, islamic))
        assertEquals("December 2026", DisplayFormat.monthYear(2026, 12, islamic))
        assertEquals("December 3", DisplayFormat.monthDay(20261203, islamic))
        assertEquals("12/3", DisplayFormat.shortDate(20261203, islamic))
        assertEquals("Thu, December 3, 2026", DisplayFormat.dayTitle(20261203, islamic))
        val seoul = TimeZone.getTimeZone("Asia/Seoul")
        assertEquals("March 5, 2025 at 09:20", norm(DisplayFormat.deviceDateTime(1_741_132_800_000L + 20 * 60_000L, islamic, true, seoul)))

        val buddhist = Locale.forLanguageTag("ko-KR-u-ca-buddhist")
        assertEquals("2026년 12월 3일", DisplayFormat.fullDate(20261203, buddhist))
        assertEquals("2026년 12월", DisplayFormat.monthYear(2026, 12, buddhist))
        assertEquals("2026년 12월 3일 (목)", norm(DisplayFormat.dayTitle(20261203, buddhist)))
        assertEquals("2026년 12월 3일", DisplayFormat.fullDate(20261203, Locale.forLanguageTag("ko-KR-u-ca-japanese")))

        for (tag in listOf("th-TH", "th-TH-u-ca-buddhist")) {
            val th = Locale.forLanguageTag(tag)
            assertTrue("$tag: ${DisplayFormat.fullDate(20261203, th)}", DisplayFormat.fullDate(20261203, th).endsWith("2026"))
            assertTrue(DisplayFormat.monthYear(2026, 12, th).endsWith("2026"))
        }
    }

    @Test
    fun theLanguageTagsOtherExtensionsAreKept() {
        // 달력 확장만 뺀다. 같은 태그의 다른 확장(숫자 체계 등)은 그대로 둔다.
        val en = Locale.forLanguageTag("en-US-u-ca-islamic-nu-arab")
        assertTrue(DisplayFormat.fullDate(20261203, en).contains("٢٠٢٦"))
        assertEquals("December", DisplayFormat.monthYear(2026, 12, en).substringBefore(' '))
    }

    // ---- 12/24시간제는 폰 설정에서 온다 ----

    private fun setClockSetting(value: String) {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, value)
    }

    @Test
    @Config(qualifiers = "ko")
    fun thePhonesTwelveOrTwentyFourHourSettingReachesTheDisplayStyle() {
        setClockSetting("12")
        assertFalse("폰이 12시간제면 is24Hour 는 거짓", context.displayStyle().is24Hour)
        setClockSetting("24")
        assertTrue("폰이 24시간제면 is24Hour 는 참", context.displayStyle().is24Hour)
        assertEquals(ko.language, context.displayStyle().locale.language)
    }

    @Test
    @Config(qualifiers = "ko")
    fun thePhonesClockSettingChangesWhatTheScreensShow() {
        val utc = 1_741_132_800_000L // 2025-03-05T00:00Z = 기록 현지(+9) 09:00
        setClockSetting("12")
        assertTrue(Labels.time(context, 20250305, utc, 540, 20250305).startsWith("오전 9:00"))
        assertTrue(deviceDateTimeLabel(context, utc).let { it.contains("오전") || it.contains("오후") })
        setClockSetting("24")
        assertTrue(Labels.time(context, 20250305, utc, 540, 20250305).startsWith("09:00"))
        assertFalse(deviceDateTimeLabel(context, utc).let { it.contains("오전") || it.contains("오후") })
    }

    @Test
    fun numbersAndDistancesFollowTheLanguage() {
        val res = context.resources
        assertEquals("1,234,567", count(1_234_567, ko))
        assertEquals("1.234.567", count(1_234_567, Locale.GERMANY))
        assertEquals("1,5 km", Labels.distance(res, 1500.0, Locale.GERMANY))
        assertEquals("1.5 km", Labels.distance(res, 1500.0, en))
        assertEquals("999 m", Labels.distance(res, 999.4, ko))
        assertEquals(null, Labels.distance(res, null))
    }

    @Test
    fun countsAndDurationsUseTheCountPluralsAndSayTheSameInKorean() {
        val res = context.resources
        assertEquals("방문 1,234건 · 이동 567건 · 경로 점 89,000개", Labels.counts(res, 1234, 567, 89_000, ko))
        assertEquals("방문 0건 · 이동 1건 · 경로 점 2개", Labels.counts(res, 0, 1, 2, ko))
        assertEquals("1시간 20분", Labels.duration(res, 80 * 60_000L))
        assertEquals("2시간", Labels.duration(res, 120 * 60_000L))
        assertEquals("35분", Labels.duration(res, 35 * 60_000L))
        assertEquals("1분 미만", Labels.duration(res, 59_000L))
        // 아주 큰 수도 Int 범위 안으로 눌러 복수형을 고른다(예외 없이)
        assertEquals("방문 9,000,000,000건", res.plural(R.plurals.count_visits, 9_000_000_000L, count(9_000_000_000L, ko)))
    }

    // ---- 화면: 같은 달력이 언어에 따라 다르게 보인다 ----

    private fun showCalendar() {
        rule.setContent { AppTheme { CalendarContent(2026, 12, setOf(20261203), false, true, false, true, true, true, {}, {}, {}, {}, {}, {}) } }
    }

    @Test
    @Config(qualifiers = "ko")
    fun theCalendarIsKoreanOnAKoreanPhone() {
        showCalendar()
        rule.onNodeWithText("2026년 12월").assertIsDisplayed()
        rule.onNodeWithText("목").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theCalendarFollowsAnEnglishPhone() {
        showCalendar()
        rule.onNodeWithText("December 2026").assertIsDisplayed()
        rule.onNodeWithText("Thu").assertIsDisplayed()
        // 한국어 고정 문구(「2026년 12월」)가 남아 있지 않다
        rule.onNodeWithText("2026년 12월").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theDayTitleAndTheMidnightDatePrefixFollowAnEnglishPhone() {
        val t0 = 1_741_132_800_000L
        val v = VisitItem(t0 - 3_600_000L, t0 + 3_600_000L, 540, 540, 20250304, 20250305, 0, "HOME")
        rule.setContent { AppTheme { DayContent(20250305, Load.Ready(DayData(20250305, listOf(v), 0)), true, true, {}, {}, {}) } }
        rule.onNodeWithText("Wed, March 5, 2025").assertIsDisplayed()
        rule.onNodeWithText("3/4", substring = true).assertIsDisplayed()
    }
}
