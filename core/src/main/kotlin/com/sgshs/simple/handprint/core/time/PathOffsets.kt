package com.sgshs.simple.handprint.core.time

import java.util.PriorityQueue

/** 방문·이동 하나(= 「구간」)의 시각과 오프셋. 지움 표시가 있는 구간도 넣는다. */
class OffsetSegment(
    val startUtcMs: Long,
    val endUtcMs: Long,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    val isActivity: Boolean,
) {
    /** 시각이 로그·예외 메시지로 새지 않게 값을 싣지 않는다(decisions.md 11절). */
    override fun toString(): String = "OffsetSegment(<redacted>)"
}

/**
 * 경로 점의 오프셋(decisions.md 7절). 경로 점에는 오프셋 필드가 없어 방문·이동의 시각과 오프셋으로 정한다.
 * 점의 시각 t 에 대해 위에서부터 처음 맞는 것을 쓴다.
 *
 * 1. t 를 포함하는 구간(시작 ≤ t ≤ 끝). 여럿이면 가장 늦게 시작한 것, 같으면 먼저 끝나는 것, 또 같으면 이동.
 *    시작·끝 오프셋이 다르면 지나간 시간만큼 고르게 옮겨 간 값(분 단위 반올림), 길이가 0이면 끝 오프셋.
 * 2. t 앞에서 가장 늦게 끝난 구간의 끝 오프셋.
 * 3. t 뒤에서 가장 먼저 시작하는 구간의 시작 오프셋.
 * 4. 구간이 하나도 없으면 지금 값 그대로.
 *
 * 구간의 순서는 값만으로 정한다(넣은 순서에 기대지 않는다). 그래서 같은 구간이면 DB 가 달라도 같은 값이 나온다.
 * [offsetAt] 은 **시각순으로** 불러야 한다(한 번 훑기). 스레드 안전하지 않다.
 */
class PathOffsets(segments: List<OffsetSegment>) {
    private val byStart = segments.sortedWith(BY_START)
    private val byEnd = segments.sortedWith(BY_END)

    /** 이미 시작한 구간들. 맨 위가 규칙 1에서 고를 구간이다. 끝난 구간은 맨 위에 올라올 때 버린다(t 는 줄지 않는다). */
    private val started = PriorityQueue(maxOf(1, segments.size / 16), CONTAINING)
    private var nextByStart = 0
    private var endedCount = 0
    private var lastUtcMs = Long.MIN_VALUE

    fun offsetAt(utcMs: Long, currentOffsetMin: Int): Int {
        check(utcMs >= lastUtcMs) { "경로 점은 시각순으로 넘겨야 한다" }
        lastUtcMs = utcMs
        while (nextByStart < byStart.size && byStart[nextByStart].startUtcMs <= utcMs) started.add(byStart[nextByStart++])
        while (started.isNotEmpty() && started.peek()!!.endUtcMs < utcMs) started.poll()
        started.peek()?.let { return within(it, utcMs) }

        while (endedCount < byEnd.size && byEnd[endedCount].endUtcMs < utcMs) endedCount++
        if (endedCount > 0) return byEnd[endedCount - 1].endOffsetMin
        if (nextByStart < byStart.size) return byStart[nextByStart].startOffsetMin
        return currentOffsetMin
    }

    /**
     * 구간 안의 점. 고르게 옮겨 간 현지 시각은 시작과 끝의 현지 시각 사이에 있지만, 오프셋을 분으로 반올림하면 자정에 붙은 점이
     * 30초까지 밖으로 나갈 수 있다. 그때는 반올림을 반대쪽으로 해서 **날짜가 구간의 시작 날~끝 날을 벗어나지 않게** 한다.
     * 날짜만 고치지 않고 오프셋을 고치는 것은 「`localDate` = 순간 + `offsetMin` 의 날짜」를 지키려는 것이다.
     */
    private fun within(s: OffsetSegment, utcMs: Long): Int {
        if (s.startOffsetMin == s.endOffsetMin) return s.startOffsetMin
        val length = s.endUtcMs - s.startUtcMs
        if (length == 0L) return s.endOffsetMin
        val moved = (s.endOffsetMin - s.startOffsetMin).toLong() * (utcMs - s.startUtcMs)
        val nearest = s.startOffsetMin + Math.floorDiv(2 * moved + length, 2 * length).toInt()

        val startDate = LocalDates.fromInstant(s.startUtcMs, s.startOffsetMin)
        val endDate = LocalDates.fromInstant(s.endUtcMs, s.endOffsetMin)
        val date = LocalDates.fromInstant(utcMs, nearest)
        return when {
            date < minOf(startDate, endDate) -> nearest + 1
            date > maxOf(startDate, endDate) -> nearest - 1
            else -> nearest
        }
    }

    private companion object {
        /** 규칙 1: 늦게 시작 → 먼저 끝남 → 이동. 그래도 같으면 오프셋 값으로 정한다. */
        val CONTAINING: Comparator<OffsetSegment> = Comparator { a, b ->
            var c = b.startUtcMs.compareTo(a.startUtcMs)
            if (c == 0) c = a.endUtcMs.compareTo(b.endUtcMs)
            if (c == 0) c = b.isActivity.compareTo(a.isActivity)
            if (c == 0) c = b.startOffsetMin.compareTo(a.startOffsetMin)
            if (c == 0) c = b.endOffsetMin.compareTo(a.endOffsetMin)
            c
        }

        /** 규칙 3은 앞에서부터 처음 것을 쓴다: 먼저 시작 → 먼저 끝남 → 이동. */
        val BY_START: Comparator<OffsetSegment> = Comparator { a, b ->
            var c = a.startUtcMs.compareTo(b.startUtcMs)
            if (c == 0) c = a.endUtcMs.compareTo(b.endUtcMs)
            if (c == 0) c = b.isActivity.compareTo(a.isActivity)
            if (c == 0) c = b.startOffsetMin.compareTo(a.startOffsetMin)
            if (c == 0) c = b.endOffsetMin.compareTo(a.endOffsetMin)
            c
        }

        /** 규칙 2는 뒤에서부터 처음 것을 쓴다: 늦게 끝남 → 늦게 시작 → 이동. */
        val BY_END: Comparator<OffsetSegment> = Comparator { a, b ->
            var c = a.endUtcMs.compareTo(b.endUtcMs)
            if (c == 0) c = a.startUtcMs.compareTo(b.startUtcMs)
            if (c == 0) c = a.isActivity.compareTo(b.isActivity)
            if (c == 0) c = a.endOffsetMin.compareTo(b.endOffsetMin)
            if (c == 0) c = a.startOffsetMin.compareTo(b.startOffsetMin)
            c
        }
    }
}
