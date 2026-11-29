package com.sgshs.simple.handprint.core.time

/**
 * 「어느 날짜의 기록인가」(decisions.md 7절). 순간(UTC 밀리초)에 그 기록의 현지 오프셋을 더해 현지 날짜를 `yyyyMMdd` 정수로 낸다.
 * 날짜는 양력(그레고리력) 그대로 센다. 서머타임 같은 시간대 규칙은 쓰지 않고 오프셋 분 값 하나만 쓴다.
 *
 * 오프셋 분 값이 이상한지(범위 밖)는 여기서 따지지 않는다 — 계산은 어떤 값에도 멈추지 않는다.
 * 파일에서 읽은 값은 [TimeParser.isValidOffsetMinutes] 로 먼저 거른다.
 */
object LocalDates {
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_DAY = 86_400_000L

    /** 순간 + 오프셋 → 현지 `yyyyMMdd`. 연도는 0~9999 를 가정한다(그 밖은 값이 무의미하다). */
    fun fromInstant(utcMs: Long, offsetMinutes: Int): Int {
        val localMs = utcMs + offsetMinutes * MS_PER_MINUTE
        return fromEpochDay(Math.floorDiv(localMs, MS_PER_DAY))
    }

    /** 해석한 시각 자신의 오프셋으로 본 현지 날짜. */
    fun of(time: ParsedTime): Int = fromInstant(time.utcMs, time.offsetMinutes)

    fun isLeapYear(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        2 -> if (isLeapYear(year)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    /** 1970-01-01 을 0 으로 센 날짜 번호(H. Hinnant 의 civil 알고리즘). */
    fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = Math.floorDiv(y, 400L)
        val yoe = y - era * 400 // [0, 399]
        val mp = (month + 9) % 12 // 3월=0 … 2월=11
        val doy = (153 * mp + 2) / 5 + day - 1 // [0, 365]
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy // [0, 146096]
        return era * 146_097 + doe - 719_468
    }

    /** [daysFromCivil] 의 거꾸로. 결과는 `yyyyMMdd`. */
    fun fromEpochDay(epochDay: Long): Int {
        val z = epochDay + 719_468
        val era = Math.floorDiv(z, 146_097L)
        val doe = z - era * 146_097 // [0, 146096]
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365 // [0, 399]
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100) // [0, 365]
        val mp = (5 * doy + 2) / 153 // [0, 11]
        val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val year = (yoe + era * 400 + (if (month <= 2) 1 else 0)).toInt()
        return year * 10_000 + month * 100 + day
    }
}
