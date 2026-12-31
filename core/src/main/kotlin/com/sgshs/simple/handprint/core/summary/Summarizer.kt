package com.sgshs.simple.handprint.core.summary

/**
 * 「무엇을 세는가」(docs/tech/0.3-plan.md 「계산 규칙」)를 그대로 옮긴 순수 함수. 저장하는 것이 없고, 입력 순서와 상관없이 같은 결과를 낸다.
 * 자료를 시작 시각 순으로 한 번 훑어 하위 장소·겹침을 정하고, 날짜는 펼치지 않고 구간으로 센다.
 */
object Summarizer {
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_DAY = 86_400_000L

    /** 이보다 먼 거리는 거리 값이 아니라고 본다(100만 km). 합이 넘치지 않게도 한다. */
    private const val MAX_DISTANCE_METERS = 1e9

    /** 이보다 긴 이동은 다른 이동을 감싸지 못한다. 잘못된 구간 하나가 그 안의 거리를 모두 지우지 않게 한다. */
    private const val MAX_WRAPPING_RIDE_MS = 72 * 3_600_000L
    private const val NO_DISTANCE = -1L
    private const val FLYING = "FLYING"

    fun summarize(input: SummaryInput, period: SummaryPeriod): Summary {
        val places = places(input.visits, period, only = null)
        val ranked = places.byKey.mapNotNull { (key, acc) ->
            val days = acc.days.merge()
            if (days.count == 0) null else PlaceSummary(key, days.count, acc.stayMs, days.last)
        }.sortedWith(
            compareByDescending<PlaceSummary> { it.days }.thenByDescending { it.stayMs }
                .thenByDescending { it.lastDate }.thenBy { it.placeKey },
        )

        var distance = 0L
        var flight = 0L
        val byMode = LongArray(TravelMode.entries.size)
        forEachCountedActivity(input.activities) { a ->
            // 거리는 나눌 수 없어 시작한 날의 기간에 통째로 한 번 센다.
            if (a.startLocalDate < period.from || a.startLocalDate > period.to) return@forEachCountedActivity
            val meters = meters(a.distanceMeters)
            if (meters == NO_DISTANCE) return@forEachCountedActivity
            if (a.mode == FLYING) {
                flight += meters
            } else {
                distance += meters
                byMode[modeOf(a.mode).ordinal] += meters
            }
        }
        val modes = TravelMode.entries.filter { byMode[it.ordinal] > 0 }
            .map { ModeDistance(it, byMode[it.ordinal]) }
            .sortedByDescending { it.meters } // 안정 정렬이라 같으면 enum 순서다.

        return Summary(recordSpans(input, period).count, distance, flight, modes, ranked, places.unknown)
    }

    /**
     * 기록이 있는 날(오름차순). **달력의 표시(`monthMarks`)와 같은 규칙**이다: 지우지 않은 방문·이동이 걸친 날 모두와 경로 점이 있는 날.
     * 하위 장소나 감싸인 이동처럼 다른 숫자에서 빠지는 것도 날로는 센다.
     */
    fun recordDays(input: SummaryInput, period: SummaryPeriod): List<Int> = recordSpans(input, period).dates(descending = false)

    /** 그해 1월~12월의 「기록이 있는 날」 수. 자료는 [SummaryPeriod.Year] 를 계산할 때와 같다. */
    fun monthDayCounts(input: SummaryInput, year: Int): List<Int> {
        val days = recordSpans(input, SummaryPeriod.Year(year))
        return (1..12).map { SummaryPeriod.Month(year, it).let { m -> days.countIn(m.from, m.to) } }
    }

    /**
     * 한 장소의 날 목록과 머문 시간. [visits] 에는 이 장소의 방문과, 그 방문들과 시각이 겹치는 큰 장소(단계 0·-1) 방문이
     * 장소에 상관없이 들어 있어야 한다(전체 방문을 주어도 된다). 그래야 요약의 숫자와 같다.
     */
    fun placeDays(visits: List<SummaryVisit>, placeKey: String, period: SummaryPeriod = SummaryPeriod.All): PlaceDays {
        val acc = places(visits, period, only = placeKey).byKey[placeKey] ?: return PlaceDays(emptyList(), 0)
        return PlaceDays(acc.days.merge().dates(descending = true), acc.stayMs)
    }

    private fun recordSpans(input: SummaryInput, period: SummaryPeriod): MergedDays {
        val spans = DaySpans()
        for (date in input.pathDates) if (date >= period.from && date <= period.to) spans.add(date, date)
        for (v in input.visits) if (!v.deleted) spans.addWithin(period, v.startLocalDate, v.endLocalDate)
        for (a in input.activities) if (!a.deleted) spans.addWithin(period, a.startLocalDate, a.endLocalDate)
        return spans.merge()
    }

    /** 시작 날과 끝 날의 작은 쪽~큰 쪽을 기간 안으로 잘라 넣는다(날짜변경선을 넘으면 끝 날이 앞선다). */
    private fun DaySpans.addWithin(period: SummaryPeriod, startDate: Int, endDate: Int) {
        val first = maxOf(minOf(startDate, endDate), period.from)
        val last = minOf(maxOf(startDate, endDate), period.to)
        if (first <= last) add(first, last)
    }

    private class PlaceAcc {
        val days = DaySpans()
        var stayMs = 0L

        /** 지금까지 본 이 장소의 방문이 덮은 끝. 이 앞의 시간은 다시 더하지 않는다(합집합). */
        var coveredUntil = Long.MIN_VALUE
    }

    private class Places(val byKey: Map<String, PlaceAcc>, val unknown: Int)

    private val visitOrder: Comparator<SummaryVisit> =
        compareBy<SummaryVisit> { minOf(it.startUtcMs, it.endUtcMs) }
            .thenBy { it.hierarchyLevel >= 1 } // 같은 시각이면 큰 장소 먼저
            .thenBy { maxOf(it.startUtcMs, it.endUtcMs) }
            .thenBy { it.startOffsetMin }
            .thenBy { it.startLocalDate }
            .thenBy { it.endLocalDate }

    private fun places(visits: List<SummaryVisit>, period: SummaryPeriod, only: String?): Places {
        val byKey = HashMap<String, PlaceAcc>()
        var unknown = 0
        // 지금까지 시작한 큰 장소 방문의 가장 늦은 끝. 장소를 모르는 큰 방문은 아는 작은 장소를 가리지 못해 둘을 따로 든다.
        var knownBigUntil = Long.MIN_VALUE
        var anyBigUntil = Long.MIN_VALUE
        for (v in visits.filterNot { it.deleted }.sortedWith(visitOrder)) {
            val until = maxOf(v.startUtcMs, v.endUtcMs)
            val key = v.placeKey
            if (v.hierarchyLevel >= 1) {
                val bigUntil = if (key == null) anyBigUntil else knownBigUntil
                if (bigUntil >= until) continue // 큰 장소가 같은 시각을 덮는다
            } else {
                anyBigUntil = maxOf(anyBigUntil, until)
                if (key != null) knownBigUntil = maxOf(knownBigUntil, until)
            }
            if (key == null) {
                if (v.startLocalDate >= period.from && v.startLocalDate <= period.to) unknown++
                continue
            }
            if (only != null && key != only) continue
            val acc = byKey.getOrPut(key) { PlaceAcc() }
            acc.days.addWithin(period, v.startLocalDate, v.endLocalDate)

            val from = maxOf(v.startUtcMs, acc.coveredUntil)
            if (v.endUtcMs > from) {
                acc.stayMs += stayWithin(period, v, from, v.endUtcMs)
                acc.coveredUntil = v.endUtcMs
            }
        }
        return Places(byKey, unknown)
    }

    /**
     * [v] 의 시간 [from]~[to] 가운데 기간에 드는 몫. 자정은 **시작 오프셋**의 현지 자정이고, 그 기록의 날짜 구간 **안에서만** 자른다.
     * 그래서 한 순간은 어느 한 기간에만 들고(열두 달의 합 = 그해), 달력에 없는 날에 시간이 붙지 않는다.
     */
    private fun stayWithin(period: SummaryPeriod, v: SummaryVisit, from: Long, to: Long): Long {
        val first = minOf(v.startLocalDate, v.endLocalDate)
        val last = maxOf(v.startLocalDate, v.endLocalDate)
        if (last < period.from || first > period.to) return 0
        var a = from
        var b = to
        if (period.from > first) a = maxOf(a, midnight(epochDayOf(period.from), v.startOffsetMin))
        if (period.to < last) b = minOf(b, midnight(epochDayOf(period.to) + 1, v.startOffsetMin))
        return maxOf(0L, b - a)
    }

    private fun midnight(epochDay: Long, offsetMin: Int): Long = epochDay * MS_PER_DAY - offsetMin * MS_PER_MINUTE

    private class Ride(val activity: SummaryActivity) {
        val start = minOf(activity.startUtcMs, activity.endUtcMs)
        val end = maxOf(activity.startUtcMs, activity.endUtcMs)
        val meters = meters(activity.distanceMeters)
    }

    /** 시각이 똑같은 이동은 거리가 큰 것이 앞이다. 그 뒤의 열은 입력 순서에 기대지 않으려는 것이다. */
    private val rideOrder: Comparator<Ride> =
        compareBy<Ride> { it.start }
            .thenByDescending { it.end }
            .thenByDescending { it.meters }
            .thenBy { it.activity.mode.orEmpty() }
            .thenBy { it.activity.startLocalDate }
            .thenBy { it.activity.endLocalDate }

    /** 다른 이동의 시간 안에 완전히 들어가지 않는 이동. 감쌀 수 있는 것은 [MAX_WRAPPING_RIDE_MS] 이하의 이동뿐이고, 시각이 똑같은 것은 길이와 상관없이 하나다. */
    private inline fun forEachCountedActivity(activities: List<SummaryActivity>, action: (SummaryActivity) -> Unit) {
        var wrappedUntil = Long.MIN_VALUE
        var previous: Ride? = null
        for (ride in activities.filterNot { it.deleted }.map(::Ride).sortedWith(rideOrder)) {
            val sameTime = previous != null && previous.start == ride.start && previous.end == ride.end
            previous = ride
            if (sameTime || wrappedUntil >= ride.end) continue
            if (ride.end - ride.start <= MAX_WRAPPING_RIDE_MS) wrappedUntil = ride.end
            action(ride.activity)
        }
    }

    private fun meters(distance: Double?): Long =
        if (distance == null || distance.isNaN() || distance < 0 || distance > MAX_DISTANCE_METERS) NO_DISTANCE else Math.round(distance)

    private fun modeOf(mode: String?): TravelMode = TravelMode.entries.firstOrNull { it.name == mode } ?: TravelMode.OTHER
}
