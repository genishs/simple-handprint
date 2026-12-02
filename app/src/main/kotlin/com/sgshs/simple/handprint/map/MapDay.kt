package com.sgshs.simple.handprint.map

import com.sgshs.simple.handprint.core.parse.PathPoint

/**
 * 하루 지도에 그리는 것: 경로 선들과 방문·이동의 점. 좌표(도 × 10⁷ 정수)가 들어 있다 — **이 모델은 앱 안에서 WebView 로만 간다.**
 * 로그·예외 메시지로 새지 않게 `toString` 은 값을 싣지 않는다(decisions.md 11절). 목록 화면 모델([com.sgshs.simple.handprint.data.DayData])에는 좌표가 없다.
 *
 * [MapVisit.index]·[MapAct.index] 는 그날 목록([com.sgshs.simple.handprint.data.DayData.items])의 번호다. 목록 항목을 누르면 그 번호로 날아간다.
 */
class MapDay(
    val lines: List<IntArray>,
    val visits: List<MapVisit>,
    val acts: List<MapAct>,
) {
    val isEmpty: Boolean get() = lines.isEmpty() && visits.isEmpty() && acts.isEmpty()

    override fun toString() = "MapDay(<redacted>)"
}

class MapVisit(val index: Int, val lngE7: Int, val latE7: Int) {
    override fun toString() = "MapVisit(<redacted>)"
}

/** 이동 하나의 시작·끝. 경로 점이 없는 날은 이것을 직선으로 이어 그린다. */
class MapAct(val index: Int, val startLngE7: Int, val startLatE7: Int, val endLngE7: Int, val endLatE7: Int) {
    override fun toString() = "MapAct(<redacted>)"
}

/** 경로 점을 선으로 만드는 규칙. 순수 함수라 JVM 에서 시험한다. */
object MapLines {
    /** 이 시간 넘게 점이 끊기면 선을 끊는다(데이터 없는 시간을 이어 그려 없던 길을 만들지 않는다). */
    const val GAP_MS = 30L * 60 * 1000

    /** 한 화면에 그리는 점의 상한(모든 선 합계). 넘으면 고르게 솎는다 — 지형 위 선은 점 수에 비례해 무거워진다. */
    const val MAX_POINTS = 6000

    /** 시각 순으로 온 경로 점을 선들로. 같은 자리가 이어지는 점은 한 번만, 점이 둘 미만인 조각은 버린다. */
    fun fromPath(points: List<PathPoint>): List<IntArray> {
        val out = ArrayList<IntArray>()
        var cur = ArrayList<Int>()
        var lastTime = 0L
        var first = true

        fun flush() {
            if (cur.size >= 4) out += cur.toIntArray()
            cur = ArrayList()
        }
        for (p in points) {
            if (!first && p.timeUtcMs - lastTime > GAP_MS) flush()
            first = false
            lastTime = p.timeUtcMs
            val n = cur.size
            if (n >= 2 && cur[n - 2] == p.lngE7 && cur[n - 1] == p.latE7) continue
            cur += p.lngE7
            cur += p.latE7
        }
        flush()
        return out
    }

    /** 경로 점이 없는 날: 이동마다 시작–끝 직선. */
    fun fromActs(acts: List<MapAct>): List<IntArray> =
        acts.map { intArrayOf(it.startLngE7, it.startLatE7, it.endLngE7, it.endLatE7) }

    /** 점 합계가 [maxPoints] 를 넘으면 같은 간격으로 솎는다(선마다 처음·끝 점은 남긴다). */
    fun thin(lines: List<IntArray>, maxPoints: Int = MAX_POINTS): List<IntArray> {
        val total = lines.sumOf { it.size / 2 }
        if (total <= maxPoints) return lines
        val step = (total + maxPoints - 1) / maxPoints
        return lines.map { line ->
            val n = line.size / 2
            if (n <= 2) return@map line
            val kept = ArrayList<Int>()
            var i = 0
            while (i < n) {
                kept += line[2 * i]
                kept += line[2 * i + 1]
                i += step
            }
            if ((n - 1) % step != 0) {
                kept += line[2 * (n - 1)]
                kept += line[2 * (n - 1) + 1]
            }
            kept.toIntArray()
        }
    }
}
