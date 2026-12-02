package com.sgshs.simple.handprint.ui

import com.sgshs.simple.handprint.core.time.LocalDates
import java.util.TimeZone

/**
 * 화면에 보일 날짜·시각을 만드는 순수 함수들(안드로이드 없이 시험한다).
 *
 * - 기록의 시각은 **그 기록의 현지 오프셋**으로 보인다(구글 타임라인과 같다, decisions.md 7절). 폰의 현재 시간대로 바꾸지 않는다.
 * - 가져오기 기간처럼 오프셋이 따로 없는 UTC 시각은 **폰의 시간대**로 본다.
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

    /** 현지 시각 `HH:mm`. */
    fun clock(utcMs: Long, offsetMin: Int): String {
        val localMs = utcMs + offsetMin * MS_PER_MINUTE
        val minuteOfDay = Math.floorMod(Math.floorDiv(localMs, MS_PER_MINUTE), 24L * 60).toInt()
        return String.format(java.util.Locale.ROOT, "%02d:%02d", minuteOfDay / 60, minuteOfDay % 60)
    }

    /** 그 순간에 폰의 시간대가 가진 오프셋(분). */
    fun deviceOffsetMin(utcMs: Long, zone: TimeZone = TimeZone.getDefault()): Int = zone.getOffset(utcMs) / 60_000

    /** 폰의 시간대로 본 날짜. */
    fun deviceDate(utcMs: Long, zone: TimeZone = TimeZone.getDefault()): Int = LocalDates.fromInstant(utcMs, deviceOffsetMin(utcMs, zone))

    /** 폰의 시간대로 본 `HH:mm`. */
    fun deviceClock(utcMs: Long, zone: TimeZone = TimeZone.getDefault()): String = clock(utcMs, deviceOffsetMin(utcMs, zone))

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
