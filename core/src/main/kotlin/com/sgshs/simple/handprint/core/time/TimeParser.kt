package com.sgshs.simple.handprint.core.time

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/** 해석한 시각: 순간(UTC 밀리초)과, 그 문자열이 쓴 오프셋(분). */
data class ParsedTime(val utcMs: Long, val offsetMinutes: Int)

/**
 * 시각 문자열을 순간으로 바꾼다(decisions.md 7절 「순간」).
 *
 * 내보내기 파일의 시각은 `yyyy-MM-ddTHH:mm:ss.SSS±hh:mm` (29자)로 고정이라 그 꼴은 자릿수를 직접 읽는 빠른 경로로 처리하고,
 * 그 밖의 꼴(밀리초 0·9자리, `Z` 등 ISO-8601 오프셋 날짜시각)은 `java.time.OffsetDateTime.parse` 로 처리한다.
 * 두 경로는 같은 결과를 내야 하며 단위 시험이 대조한다.
 *
 * 못 읽으면 `null`(예외·메시지에 입력 값을 싣지 않는다). 밀리초보다 가는 자리는 버린다(내림).
 * 초 단위가 아닌 오프셋(`+05:30:15`)은 분으로 나타낼 수 없어 `null`.
 */
object TimeParser {
    /** java.time 의 `ZoneOffset` 한계와 같다(±18:00). */
    const val MAX_OFFSET_MINUTES = 18 * 60

    fun isValidOffsetMinutes(minutes: Int): Boolean = minutes in -MAX_OFFSET_MINUTES..MAX_OFFSET_MINUTES

    fun parse(text: CharSequence): ParsedTime? = parseFast(text) ?: parseWithJavaTime(text)

    /** 29자 고정 꼴만 읽는다. 다른 꼴이거나 값이 틀리면 `null`(그때는 [parse] 가 느린 길로 넘긴다). */
    internal fun parseFast(text: CharSequence): ParsedTime? {
        if (text.length != 29) return null
        if (text[4] != '-' || text[7] != '-' || text[10] != 'T' || text[13] != ':' ||
            text[16] != ':' || text[19] != '.' || text[26] != ':'
        ) {
            return null
        }
        val sign = when (text[23]) {
            '+' -> 1
            '-' -> -1
            else -> return null
        }
        val year = digits4(text, 0)
        val month = digits2(text, 5)
        val day = digits2(text, 8)
        val hour = digits2(text, 11)
        val minute = digits2(text, 14)
        val second = digits2(text, 17)
        val milli = digits3(text, 20)
        val offHour = digits2(text, 24)
        val offMinute = digits2(text, 27)
        // 어느 하나라도 숫자가 아니면 -1 이라 비트 합이 음수가 된다.
        if ((year or month or day or hour or minute or second or milli or offHour or offMinute) < 0) return null
        if (month !in 1..12 || day < 1 || day > LocalDates.daysInMonth(year, month)) return null
        if (hour > 23 || minute > 59 || second > 59) return null
        if (offMinute > 59) return null
        val offsetMinutes = sign * (offHour * 60 + offMinute)
        if (!isValidOffsetMinutes(offsetMinutes)) return null
        val days = LocalDates.daysFromCivil(year, month, day)
        val seconds = days * 86_400L + hour * 3_600L + minute * 60L + second
        return ParsedTime((seconds - offsetMinutes * 60L) * 1000L + milli, offsetMinutes)
    }

    /** 느린 길. 예외 객체는 입력 값을 품으므로 잡아서 버리고 밖으로 내보내지 않는다. */
    internal fun parseWithJavaTime(text: CharSequence): ParsedTime? {
        val odt = try {
            OffsetDateTime.parse(text)
        } catch (_: DateTimeParseException) {
            return null
        }
        val offsetSeconds = odt.offset.totalSeconds
        if (offsetSeconds % 60 != 0) return null
        return ParsedTime(odt.toInstant().toEpochMilli(), offsetSeconds / 60)
    }

    private fun digit(c: Char): Int = if (c in '0'..'9') c - '0' else -1

    private fun digits2(t: CharSequence, at: Int): Int {
        val a = digit(t[at])
        val b = digit(t[at + 1])
        return if ((a or b) < 0) -1 else a * 10 + b
    }

    private fun digits3(t: CharSequence, at: Int): Int {
        val a = digit(t[at])
        val b = digit(t[at + 1])
        val c = digit(t[at + 2])
        return if ((a or b or c) < 0) -1 else a * 100 + b * 10 + c
    }

    private fun digits4(t: CharSequence, at: Int): Int {
        val a = digit(t[at])
        val b = digit(t[at + 1])
        val c = digit(t[at + 2])
        val d = digit(t[at + 3])
        return if ((a or b or c or d) < 0) -1 else a * 1000 + b * 100 + c * 10 + d
    }
}
