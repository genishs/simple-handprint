package com.sgshs.simple.handprint.core.summary

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** 시험에서 현지 시각 글자(`2025-03-01T10:00`)와 오프셋으로 입력을 만든다. 값은 모두 지어낸 것이다. */

internal const val KST = 540
internal const val HOUR = 3_600_000L

internal fun utc(local: String, offsetMin: Int): Long =
    LocalDateTime.parse(local).toEpochSecond(ZoneOffset.ofTotalSeconds(offsetMin * 60)) * 1000

internal fun ymd(date: LocalDate): Int = date.year * 10_000 + date.monthValue * 100 + date.dayOfMonth

internal fun toDate(value: Int): LocalDate = LocalDate.of(value / 10_000, value / 100 % 100, value % 100)

internal fun localDate(utcMs: Long, offsetMin: Int): Int =
    ymd(LocalDate.ofEpochDay(Math.floorDiv(utcMs + offsetMin * 60_000L, 86_400_000L)))

internal fun visit(
    start: String,
    end: String,
    place: String? = "a",
    level: Int = 0,
    offset: Int = KST,
    endOffset: Int = offset,
    deleted: Boolean = false,
): SummaryVisit {
    val s = utc(start, offset)
    val e = utc(end, endOffset)
    return SummaryVisit(s, e, offset, localDate(s, offset), localDate(e, endOffset), level, place, deleted)
}

internal fun ride(
    start: String,
    end: String,
    meters: Double? = 1000.0,
    mode: String? = "WALKING",
    offset: Int = KST,
    endOffset: Int = offset,
    deleted: Boolean = false,
): SummaryActivity {
    val s = utc(start, offset)
    val e = utc(end, endOffset)
    return SummaryActivity(s, e, localDate(s, offset), localDate(e, endOffset), meters, mode, deleted)
}
