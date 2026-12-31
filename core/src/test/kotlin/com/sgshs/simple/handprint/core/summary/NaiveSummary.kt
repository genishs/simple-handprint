package com.sgshs.simple.handprint.core.summary

import java.time.LocalDate
import java.util.BitSet

/**
 * 느리지만 뻔한 기준 계산. 본 코드와 아무것도 나눠 쓰지 않는다: 날은 `java.time` 으로 하루씩 넘기고,
 * 머문 시간은 1분씩 「이 분을 누가 먼저 덮었나」를 적고, 겹침은 모든 쌍을 견준다. 시각이 **분 단위**인 입력에만 맞다.
 */
internal class NaiveSummary(private val input: SummaryInput) {
    private class Place {
        val days = HashSet<Int>()

        /** 날짜별 머문 시간. */
        val stay = HashMap<Int, Long>()
    }

    private val recordDates = HashSet<Int>()
    private val places = HashMap<String, Place>()
    private val unknownDates = ArrayList<Int>()
    private val rides = ArrayList<SummaryActivity>()

    init {
        val visits = input.visits.filter { !it.deleted }
        val activities = input.activities.filter { !it.deleted }
        recordDates += input.pathDates
        for (v in visits) recordDates += days(v.startLocalDate, v.endLocalDate)
        for (a in activities) recordDates += days(a.startLocalDate, a.endLocalDate)

        val big = visits.filter { it.hierarchyLevel < 1 }
        val counted = visits.filter { v ->
            v.hierarchyLevel < 1 ||
                big.none { (v.placeKey == null || it.placeKey != null) && low(it) <= low(v) && high(it) >= high(v) }
        }
        val order = counted.sortedWith(
            compareBy<SummaryVisit>({ low(it) }, { it.hierarchyLevel >= 1 }, { high(it) }, { it.startOffsetMin })
                .thenBy { it.startLocalDate }.thenBy { it.endLocalDate },
        )
        val firstMinute = (visits.minOfOrNull { low(it) } ?: 0) / 60_000
        val taken = HashMap<String, BitSet>()
        for (v in order) {
            val key = v.placeKey
            if (key == null) {
                unknownDates += v.startLocalDate
                continue
            }
            val place = places.getOrPut(key) { Place() }
            val span = days(v.startLocalDate, v.endLocalDate)
            place.days += span
            val minutes = taken.getOrPut(key) { BitSet() }
            var t = v.startUtcMs
            while (t < v.endUtcMs) {
                val index = (t / 60_000 - firstMinute).toInt()
                if (!minutes[index]) {
                    minutes.set(index)
                    val day = localDate(t, v.startOffsetMin).coerceIn(span.first(), span.last())
                    place.stay.merge(day, 60_000L, Long::plus)
                }
                t += 60_000
            }
        }

        for ((i, a) in activities.withIndex()) {
            val inside = activities.withIndex().any { (j, b) ->
                if (i == j || low(b) > low(a) || high(b) < high(a)) {
                    false
                } else if (low(a) != low(b) || high(a) != high(b)) {
                    high(b) - low(b) <= 259_200_000L
                } else {
                    ahead(b, j, a, i)
                }
            }
            if (!inside) rides += a
        }
    }

    private fun low(v: SummaryVisit) = minOf(v.startUtcMs, v.endUtcMs)

    private fun high(v: SummaryVisit) = maxOf(v.startUtcMs, v.endUtcMs)

    private fun low(a: SummaryActivity) = minOf(a.startUtcMs, a.endUtcMs)

    private fun high(a: SummaryActivity) = maxOf(a.startUtcMs, a.endUtcMs)

    private fun meters(a: SummaryActivity): Long {
        val d = a.distanceMeters ?: return -1
        return if (d >= 0.0 && d <= 1e9) Math.round(d) else -1
    }

    private fun ahead(b: SummaryActivity, j: Int, a: SummaryActivity, i: Int): Boolean {
        val order = compareBy<SummaryActivity>({ -meters(it) }, { it.mode.orEmpty() }, { it.startLocalDate }, { it.endLocalDate })
        val c = order.compare(b, a)
        return c < 0 || (c == 0 && j < i)
    }

    /** 작은 날부터 큰 날까지 하루씩. */
    private fun days(a: Int, b: Int): List<Int> {
        val out = ArrayList<Int>()
        var day: LocalDate = toDate(minOf(a, b))
        val last = toDate(maxOf(a, b))
        while (!day.isAfter(last)) {
            out += ymd(day)
            day = day.plusDays(1)
        }
        return out
    }

    fun recordDays(period: SummaryPeriod): List<Int> = recordDates.filter { it >= period.from && it <= period.to }.sorted()

    fun summarize(period: SummaryPeriod): Summary {
        fun inside(date: Int) = date >= period.from && date <= period.to
        val counted = rides.filter { inside(it.startLocalDate) && meters(it) >= 0 }
        val (flights, ground) = counted.partition { it.mode == "FLYING" }
        val modes = ground.groupBy { a -> TravelMode.entries.firstOrNull { it.name == a.mode } ?: TravelMode.OTHER }
            .map { (mode, list) -> ModeDistance(mode, list.sumOf { meters(it) }) }
            .filter { it.meters > 0 }
            .sortedWith(compareBy({ -it.meters }, { it.mode.ordinal }))
        val ranked = places.mapNotNull { (key, place) ->
            val days = place.days.filter(::inside)
            if (days.isEmpty()) {
                null
            } else {
                PlaceSummary(key, days.size, place.stay.filterKeys(::inside).values.sum(), days.max())
            }
        }.sortedWith(compareBy({ -it.days }, { -it.stayMs }, { -it.lastDate }, { it.placeKey }))
        return Summary(
            recordDays(period).size,
            ground.sumOf { meters(it) },
            flights.sumOf { meters(it) },
            modes,
            ranked,
            unknownDates.count(::inside),
        )
    }

    fun placeDays(key: String, period: SummaryPeriod): PlaceDays {
        val place = places[key] ?: return PlaceDays(emptyList(), 0)
        val days = place.days.filter { it >= period.from && it <= period.to }.sortedDescending()
        return PlaceDays(days, place.stay.filterKeys { it >= period.from && it <= period.to }.values.sum())
    }
}
