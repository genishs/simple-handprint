package com.sgshs.simple.handprint.ui

import android.content.Context
import android.icu.text.DateTimePatternGenerator
import android.icu.text.SimpleDateFormat
import android.icu.util.GregorianCalendar as IcuGregorianCalendar
import android.icu.util.TimeZone as IcuTimeZone
import android.text.format.DateFormat
import com.sgshs.simple.handprint.core.time.LocalDates
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * 화면에 보일 날짜·시각을 만드는 함수들(안드로이드 없이 시험하는 산수 + 기기 언어로 만드는 표기).
 *
 * - 기록의 시각은 **그 기록의 현지 오프셋**으로 보인다(구글 타임라인과 같다, decisions.md 7절). 폰의 현재 시간대로 바꾸지 않는다.
 * - 가져오기 기간처럼 오프셋이 따로 없는 UTC 시각은 **폰의 시간대**로 본다.
 * - **표기(연·월·일·요일·시각의 순서와 글자)는 기기 언어(locale)를 따른다**(decisions.md 13절). 고정 패턴(`yyyy년 M월`)을 쓰지 않고,
 *   ICU 의 「뼈대(skeleton)」로 그 언어의 가장 알맞은 패턴을 얻는다(`yMMMMd` → 한국어 「2026년 12월 3일」, 영어 「December 3, 2026」).
 *   시각의 12/24시간제는 [DisplayStyle.is24Hour](폰 설정)를 따른다.
 * 날짜는 `yyyyMMdd` 정수다.
 */
object DisplayFormat {
    private const val MS_PER_MINUTE = 60_000L

    fun year(date: Int) = date / 10_000
    fun month(date: Int) = date / 100 % 100
    fun day(date: Int) = date % 100

    fun epochDay(date: Int): Long = LocalDates.daysFromCivil(year(date), month(date), day(date))

    /** `date` 에서 [days] 일 뒤(음수면 앞)의 날짜. */
    fun addDays(date: Int, days: Int): Int = LocalDates.fromEpochDay(epochDay(date) + days)

    /** 0 = 일요일 … 6 = 토요일. */
    fun weekday(date: Int): Int = Math.floorMod(epochDay(date) + 4, 7L).toInt() // 1970-01-01 은 목요일(4)

    /** 그 달 1일의 날짜. [month] 는 1~12. */
    fun firstOfMonth(year: Int, month: Int) = year * 10_000 + month * 100 + 1

    /** `year`·`month` 에 [delta] 달을 더한 (연, 월). */
    fun shiftMonth(year: Int, month: Int, delta: Int): Pair<Int, Int> {
        val index = year * 12 + (month - 1) + delta
        return Math.floorDiv(index, 12) to Math.floorMod(index, 12) + 1
    }

    // ---- 기기 언어로 만드는 표기 ----

    /**
     * 언어 태그의 달력 확장(`-u-ca-islamic`·`-u-ca-buddhist` 등)을 뺀 언어. 앱의 달력·기록은 **언제나 양력(그레고리력)** 이다(decisions.md 13절).
     * 확장이 남으면 ICU 가 그 달력의 연·월·일(예: 「Jumada II 24, 1448 AH」·「불기 2569년」)로 읽어, 양력 달력 격자와 어긋난다.
     * 숫자 체계(`-u-nu-`·아랍 숫자)는 일부러 건드리지 않는다 — 언어가 주는 대로 보인다.
     */
    private fun gregorianLocale(locale: Locale): Locale =
        if (locale.getUnicodeLocaleType("ca") == null) locale
        else runCatching { Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("ca", null).build() }.getOrDefault(locale)

    /** 뼈대 → 그 언어의 패턴. 패턴 생성기를 매번 만들면 느려서(하루 목록은 시각을 수십 번 만든다) (뼈대, 언어)별로 한 번만 얻는다. [locale] 은 [gregorianLocale] 을 거친 것이다. */
    private val patterns = ConcurrentHashMap<Pair<String, Locale>, String>()

    private fun pattern(skeleton: String, locale: Locale): String =
        patterns.getOrPut(skeleton to locale) { DateTimePatternGenerator.getInstance(locale).getBestPattern(skeleton) }

    /**
     * [skeleton] 을 [locale] 로 [instantMs] 에 대해 만든다. [zone] 은 순간을 어느 시간대의 달력으로 읽을지다(문서의 날짜는 `GMT` 로 읽는다).
     * 달력은 **그레고리력으로 못박는다**: 언어의 기본 달력(태국어의 불기 등)이나 `-u-ca-` 확장을 따르지 않는다.
     */
    private fun format(skeleton: String, locale: Locale, instantMs: Long, zone: String = "GMT"): String {
        val gregorian = gregorianLocale(locale)
        val calendar = IcuGregorianCalendar(IcuTimeZone.getTimeZone(zone), gregorian).apply { gregorianChange = Date(Long.MIN_VALUE) } // 먼 과거도 날짜 산수(LocalDates)처럼 양력
        return SimpleDateFormat(pattern(skeleton, gregorian), gregorian).apply { this.calendar = calendar }.format(Date(instantMs))
    }

    /** 달력 날짜 `yyyyMMdd` 의 한낮이 아니라 자정(GMT)의 순간. 날짜만 읽으므로 시간대에 영향받지 않게 GMT 로 읽는다. */
    private fun civilMs(date: Int): Long = epochDay(date) * 86_400_000L

    /** 「2026년 12월 3일」·「December 3, 2026」 꼴의 날짜. */
    fun fullDate(date: Int, locale: Locale): String = format("yMMMMd", locale, civilMs(date))

    /** 「2026년 12월」·「December 2026」. 달력 제목. */
    fun monthYear(year: Int, month: Int, locale: Locale): String = format("yMMMM", locale, civilMs(firstOfMonth(year, month)))

    /** 「2026년」·「2026」. 해 요약의 제목. */
    fun yearTitle(year: Int, locale: Locale): String = format("y", locale, civilMs(firstOfMonth(year, 1)))

    /** 「3월」·「March」. 해 요약의 달 줄. */
    fun monthName(month: Int, locale: Locale): String = format("LLLL", locale, civilMs(firstOfMonth(1970, month)))

    /** 「12월 3일」·「December 3」. 연도가 필요 없는 곳(달력 칸의 읽기 설명). */
    fun monthDay(date: Int, locale: Locale): String = format("MMMMd", locale, civilMs(date))

    /** 「12. 3.」·「12/3」. 하루 목록에서 보는 날과 다른 날의 시각 앞에 붙는 짧은 날짜. */
    fun shortDate(date: Int, locale: Locale): String = format("Md", locale, civilMs(date))

    /**
     * 하루 화면 제목: 날짜와 요일(「2026년 12월 3일 (목)」·「Thu, December 3, 2026」).
     * **한국어는 ICU 에 맡기지 않고 T9 의 꼴 「날짜 (요일)」을 직접 만든다.** ICU 데이터(CLDR)가 새 판에서 괄호를 뺀 「2026년 12월 3일 목」을 주기 때문이다
     * (실기기 판에서 확인, decisions.md 13절). 다른 언어는 ICU 의 패턴을 따른다.
     */
    fun dayTitle(date: Int, locale: Locale): String =
        if (locale.language == "ko") fullDate(date, locale) + " (" + weekdayName(weekday(date), locale) + ")"
        else format("yMMMMEd", locale, civilMs(date))

    /** [weekday] 0 = 일요일 … 6 = 토요일 의 짧은 이름(「일」·「Sun」). 달력 머리줄. */
    fun weekdayName(weekday: Int, locale: Locale): String = format("EEE", locale, civilMs(19700104) + weekday * 86_400_000L) // 1970-01-04 는 일요일

    private fun timeSkeleton(is24Hour: Boolean) = if (is24Hour) "Hm" else "hm"

    /** 현지 시각(「09:00」·12시간제면 「9:00 AM」). [utcMs] 에 [offsetMin] 을 더한 순간을 읽는다. */
    fun clock(utcMs: Long, offsetMin: Int, locale: Locale = Locale.ROOT, is24Hour: Boolean = true): String =
        format(timeSkeleton(is24Hour), locale, utcMs + offsetMin * MS_PER_MINUTE)

    /** 그 순간에 폰의 시간대가 가진 오프셋(분). */
    fun deviceOffsetMin(utcMs: Long, zone: TimeZone = TimeZone.getDefault()): Int = zone.getOffset(utcMs) / 60_000

    /** 폰의 시간대로 본 날짜. */
    fun deviceDate(utcMs: Long, zone: TimeZone = TimeZone.getDefault()): Int = LocalDates.fromInstant(utcMs, deviceOffsetMin(utcMs, zone))

    /** 폰의 시간대로 본 시각. */
    fun deviceClock(utcMs: Long, zone: TimeZone = TimeZone.getDefault(), locale: Locale = Locale.ROOT, is24Hour: Boolean = true): String =
        clock(utcMs, deviceOffsetMin(utcMs, zone), locale, is24Hour)

    /** 폰의 시간대로 본 날짜와 시각(「2026년 12월 3일 10:20」). */
    fun deviceDateTime(utcMs: Long, locale: Locale, is24Hour: Boolean, zone: TimeZone = TimeZone.getDefault()): String =
        format("yMMMMd" + timeSkeleton(is24Hour), locale, utcMs, zone.id)

    /** 기록의 오프셋이 폰의 그 순간 오프셋과 다른가(다르면 화면에 `UTC+9` 같은 표시를 붙인다). */
    fun differsFromDevice(utcMs: Long, offsetMin: Int, zone: TimeZone = TimeZone.getDefault()): Boolean = offsetMin != deviceOffsetMin(utcMs, zone)

    /** `+9`, `-5`, `+5:30` 꼴의 오프셋 표기(앞에 `UTC` 는 문구가 붙인다). */
    fun offsetLabel(offsetMin: Int): String {
        val sign = if (offsetMin < 0) "-" else "+"
        val abs = Math.abs(offsetMin)
        val h = abs / 60
        val m = abs % 60
        return if (m == 0) "$sign$h" else String.format(java.util.Locale.ROOT, "%s%d:%02d", sign, h, m)
    }

    /** 머문·이동한 시간을 (시간, 분)으로. 1분 미만은 (0, 0). 음수는 0 으로 본다. */
    fun hoursMinutes(durationMs: Long): Pair<Int, Int> {
        val minutes = (durationMs.coerceAtLeast(0) / MS_PER_MINUTE)
        return (minutes / 60).toInt() to (minutes % 60).toInt()
    }
}

/** 화면에 날짜·시각을 보일 때 쓰는 기기 설정: 언어와 12/24시간제. */
data class DisplayStyle(val locale: Locale, val is24Hour: Boolean)

/** 지금 화면의 언어(구성의 첫 언어 — 앱별 언어를 정하면 그것)와 폰의 12/24시간제 설정. */
fun Context.displayStyle(): DisplayStyle = DisplayStyle(resources.configuration.locales[0], DateFormat.is24HourFormat(this))
