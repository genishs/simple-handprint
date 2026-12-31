package com.sgshs.simple.handprint.core.summary

import com.sgshs.simple.handprint.core.time.LocalDates

/*
 * 요약 계산의 입력과 출력(docs/tech/0.3-plan.md 「계산 규칙」). 입력에는 **좌표도 구글의 장소 ID 도 없다.**
 * 장소는 앱이 스스로 붙인 번호(`place.id`)로만 가리킨다. 날짜는 현지 `yyyyMMdd` 정수, 시각은 UTC 밀리초, 오프셋은 분이다.
 * 값이 로그·예외 메시지로 새지 않게 모든 `toString` 은 값을 싣지 않는다.
 */

/** 방문 하나. [placeKey] 가 `null` 이면 장소를 알 수 없는 방문이다. */
data class SummaryVisit(
    val startUtcMs: Long,
    val endUtcMs: Long,
    /** 시작 때의 오프셋. 머문 시간을 현지 자정에서 자를 때 쓴다. */
    val startOffsetMin: Int,
    val startLocalDate: Int,
    val endLocalDate: Int,
    /** `-1`(모름)·`0` 은 큰 장소, `1` 이상은 그 안의 작은 장소. */
    val hierarchyLevel: Int,
    val placeKey: String?,
    val deleted: Boolean = false,
) {
    override fun toString() = "SummaryVisit(<redacted>)"
}

/** 이동 하나. [mode] 는 받은 문자열 그대로다. */
data class SummaryActivity(
    val startUtcMs: Long,
    val endUtcMs: Long,
    val startLocalDate: Int,
    val endLocalDate: Int,
    val distanceMeters: Double?,
    val mode: String?,
    val deleted: Boolean = false,
) {
    override fun toString() = "SummaryActivity(<redacted>)"
}

/**
 * 계산에 넣는 자료. 순서는 상관없다. 기간보다 넓게 주어도 결과는 같다.
 * 기간만 읽을 때는 방문·이동을 [SummaryPeriod.readFrom]~[SummaryPeriod.readTo] 에 걸친 것까지 **모두** 넣는다.
 * [pathDates] 는 경로 점이 있는 날이다(겹쳐 있어도 된다).
 */
class SummaryInput(
    val visits: List<SummaryVisit> = emptyList(),
    val activities: List<SummaryActivity> = emptyList(),
    val pathDates: Collection<Int> = emptyList(),
) {
    override fun toString() = "SummaryInput(visits=${visits.size}, activities=${activities.size})"
}

/** 요약의 기간. [from]~[to] 는 현지 날짜(`yyyyMMdd`, 양 끝 포함)다. */
sealed class SummaryPeriod(val from: Int, val to: Int) {
    data class Month(val year: Int, val month: Int) :
        SummaryPeriod(year * 10_000 + month * 100 + 1, year * 10_000 + month * 100 + LocalDates.daysInMonth(year, month)) {
        init {
            require(month in 1..12)
        }
    }

    data class Year(val year: Int) : SummaryPeriod(year * 10_000 + 101, year * 10_000 + 1231)

    data object All : SummaryPeriod(Int.MIN_VALUE, Int.MAX_VALUE)

    /**
     * 이 기간을 계산하려면 읽어야 하는 날짜의 처음. 기간 밖의 행도 「큰 장소」·「감싸는 이동」·「먼저 시작한 겹친 방문」으로
     * 결과를 바꿀 수 있고, 그런 행은 기록마다 다른 오프셋 때문에 날짜가 [READ_MARGIN_DAYS] 일까지 어긋날 수 있다.
     */
    val readFrom: Int get() = if (this == All) from else shift(from, -READ_MARGIN_DAYS)

    /** [readFrom] 의 끝. */
    val readTo: Int get() = if (this == All) to else shift(to, READ_MARGIN_DAYS)

    companion object {
        /** 오프셋은 ±18시간이라 같은 순간의 현지 날짜는 많아야 이틀 다르다. */
        const val READ_MARGIN_DAYS = 2

        private fun shift(date: Int, days: Int) = LocalDates.fromEpochDay(epochDayOf(date) + days)
    }
}

internal fun epochDayOf(date: Int): Long = LocalDates.daysFromCivil(date / 10_000, date / 100 % 100, date % 100)

/**
 * 이동 거리를 묶는 수단. 이름은 받은 문자열과 같고, 표에 없는 값·`UNKNOWN_ACTIVITY_TYPE`·없음은 [OTHER](「기타」)다.
 * 비행은 여기에 없다([Summary.flightMeters]).
 */
enum class TravelMode {
    WALKING,
    IN_PASSENGER_VEHICLE,
    IN_SUBWAY,
    IN_BUS,
    IN_TRAIN,
    CYCLING,
    MOTORCYCLING,
    IN_FERRY,
    OTHER,
}

data class ModeDistance(val mode: TravelMode, val meters: Long)

/** 자주 간 곳의 한 줄. [days]·[stayMs]·[lastDate] 는 모두 그 기간 안의 값이다. */
data class PlaceSummary(val placeKey: String, val days: Int, val stayMs: Long, val lastDate: Int) {
    override fun toString() = "PlaceSummary(<redacted>)"
}

/** 한 기간의 요약. */
data class Summary(
    /** 기록이 있는 날의 수. 0 이면 그 기간에는 기록이 없다. */
    val recordDays: Int,
    /** 비행을 뺀 이동 거리(m). */
    val distanceMeters: Long,
    val flightMeters: Long,
    /** 거리가 0보다 큰 수단만, 많은 순. 비행은 없다. */
    val modes: List<ModeDistance>,
    /** 자주 간 곳 전부, 순서대로(날 수 → 머문 시간 → 마지막 날 → 번호). 화면은 앞의 10곳을 쓴다. */
    val places: List<PlaceSummary>,
    /** 장소를 알 수 없어 [places] 에서 뺀 방문의 수. */
    val unknownPlaceVisits: Int,
) {
    /** 「간 곳」. */
    val placeCount: Int get() = places.size

    override fun toString() = "Summary(<redacted>)"
}

/** 한 장소의 날 목록. [days] 는 최근 날부터다. 펼치지 않고 들고 있어 긴 목록도 가볍다. */
data class PlaceDays(val days: List<Int>, val stayMs: Long) {
    override fun toString() = "PlaceDays(<redacted>)"
}
