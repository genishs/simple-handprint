package com.sgshs.simple.handprint.core.synthetic

import java.time.LocalDateTime
import java.time.ZoneOffset

/** 좌표 한 쌍(도 × 10⁷). */
internal data class Pt(val latE7: Int, val lngE7: Int)

internal class PathPt(val timeMs: Long, val pt: Pt)

internal class VisitSpec(
    val startMs: Long,
    val endMs: Long,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    /** null 이면 `hierarchyLevel` 키를 쓰지 않는다(0.1-plan.md T3 키 겹침 표본 ④). */
    val level: Int?,
    val probability: Double,
    val placeId: String,
    val semanticType: String,
    val placeProbability: Double,
    val loc: Pt,
)

internal class ParkingSpec(val loc: Pt, val startMs: Long)

internal class ActivitySpec(
    val startMs: Long,
    val endMs: Long,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    val from: Pt,
    val to: Pt,
    val distanceMeters: Double,
    val type: String,
    val typeProbability: Double,
    /** null 이면 `probability` 키를 쓰지 않는다(일부 구간만 가진다). */
    val probability: Double?,
    val parking: ParkingSpec?,
)

internal object Fmt {
    private val POW10 = longArrayOf(1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000)

    /**
     * 도 × 10⁷ 정수 → 실제 파일처럼 끝의 0 을 뗀 글자(`37.5665`, `-0.0000005`, `37.0`). 소수는 최소 1자리.
     * 소수 자릿수를 [digitsOut] 에 센다(null 이면 안 센다).
     */
    fun e7(v: Int, digitsOut: IntArray? = null): String {
        val a = Math.abs(v.toLong())
        val ip = a / POW10[7]
        var fr = a % POW10[7]
        var digits = 7
        while (digits > 1 && fr % 10 == 0L) {
            fr /= 10
            digits--
        }
        digitsOut?.let { it[digits]++ }
        val sb = StringBuilder(16)
        if (v < 0) sb.append('-')
        sb.append(ip).append('.')
        val f = fr.toString()
        for (i in f.length until digits) sb.append('0')
        sb.append(f)
        return sb.toString()
    }

    fun latLng(p: Pt, digitsOut: IntArray? = null): String = e7(p.latE7, digitsOut) + "°, " + e7(p.lngE7, digitsOut) + "°"

    /** 소수 [decimals] 자리까지, 끝의 0 은 떼되 1자리는 남긴다. 음수 가능. */
    fun fixed(d: Double, decimals: Int): String {
        val scaled = Math.round(Math.abs(d) * POW10[decimals])
        val ip = scaled / POW10[decimals]
        var fr = scaled % POW10[decimals]
        var digits = decimals
        while (digits > 1 && fr % 10 == 0L) {
            fr /= 10
            digits--
        }
        val f = fr.toString()
        val sb = StringBuilder(16)
        if (d < 0 && scaled != 0L) sb.append('-')
        sb.append(ip).append('.')
        for (i in f.length until digits) sb.append('0')
        sb.append(f)
        return sb.toString()
    }

    /** UTC 밀리초 → `yyyy-MM-ddTHH:mm:ss.SSS±hh:mm`(실제 파일의 29자 꼴). 파서 코드와 별개로 java.time 으로 만든다. */
    fun time(utcMs: Long, offsetMin: Int): String {
        val local = utcMs + offsetMin * 60_000L
        val dt = LocalDateTime.ofEpochSecond(Math.floorDiv(local, 1000L), 0, ZoneOffset.UTC)
        val milli = Math.floorMod(local, 1000L).toInt()
        val sb = StringBuilder(29)
        pad(sb, dt.year, 4).append('-')
        pad(sb, dt.monthValue, 2).append('-')
        pad(sb, dt.dayOfMonth, 2).append('T')
        pad(sb, dt.hour, 2).append(':')
        pad(sb, dt.minute, 2).append(':')
        pad(sb, dt.second, 2).append('.')
        pad(sb, milli, 3)
        sb.append(if (offsetMin < 0) '-' else '+')
        val ao = Math.abs(offsetMin)
        pad(sb, ao / 60, 2).append(':')
        pad(sb, ao % 60, 2)
        return sb.toString()
    }

    private fun pad(sb: StringBuilder, n: Int, width: Int): StringBuilder {
        val s = n.toString()
        for (i in s.length until width) sb.append('0')
        return sb.append(s)
    }
}

/**
 * 구간을 [JsonOut] 에 쓰고, 그와 함께 [SyntheticStats] 를 센다.
 *
 * 파일 내 중복·키 충돌은 **쓰는 순서가 시작 순간 순**이라는 점을 이용해, 시작이 같은 것끼리만 모아 비교한다
 * (그래서 큰 파일을 써도 키를 모두 기억하지 않는다). 시작이 같은 구간이 떨어져 나오는 표본은 만들지 않는다.
 */
internal class SegmentEmitter(private val j: JsonOut, private val st: SyntheticStats, private val fileOffsetMin: Int) {
    // 시작이 같은 방문 묶음: 키(끝|단계) → 그 구간 글자
    private var visitClusterStart = Long.MIN_VALUE
    private val visitCluster = HashMap<String, String>()
    private var activityClusterStart = Long.MIN_VALUE
    private val activityCluster = HashMap<String, String>()

    // 같은 분(시각)의 경로 점 묶음: "위도,경도" 키
    private var pointClusterTime = Long.MIN_VALUE
    private val pointCluster = HashSet<Long>()

    fun visit(v: VisitSpec) {
        val mark = j.mark()
        j.beginObject()
        timeFields(v.startMs, v.endMs, v.startOffsetMin, v.endOffsetMin)
        j.name("visit")
        j.beginObject()
        if (v.level != null) {
            j.name("hierarchyLevel"); j.value(v.level)
        }
        j.name("probability"); j.number(Fmt.fixed(v.probability, 6))
        j.name("topCandidate")
        j.beginObject()
        j.name("placeId"); j.value(v.placeId)
        j.name("semanticType"); j.value(v.semanticType)
        j.name("probability"); j.number(Fmt.fixed(v.placeProbability, 6))
        j.name("placeLocation")
        j.beginObject()
        j.name("latLng"); j.value(Fmt.latLng(v.loc, st.coordDigits))
        j.endObject()
        j.endObject()
        j.endObject()
        j.endObject()
        // 원소 앞의 쉼표·줄바꿈은 구간 글자가 아니다(첫 원소와 같은 글자가 되도록 뗀다).
        val text = j.textFrom(mark).trimStart(',', '\n', ' ')

        st.segments++
        st.visits++
        if (v.level == null) st.visitsNoLevel++
        countOffsets(v.startOffsetMin, v.endOffsetMin)
        countSpans(v.startMs, v.endMs, v.startOffsetMin, v.endOffsetMin)
        if (v.endMs - v.startMs > 86_400_000L) st.longVisits++

        if (v.startMs != visitClusterStart) {
            visitClusterStart = v.startMs
            visitCluster.clear()
        }
        val key = "${v.endMs}|${v.level ?: -1}"
        val first = visitCluster[key]
        if (first == null) {
            // 같은 시작·끝에 단계가 다른 방문이 이미 있으면 쌍이다.
            val lv = v.level
            if (lv != null && visitCluster.keys.any { it.startsWith("${v.endMs}|") && !it.endsWith("|$lv") && !it.endsWith("|-1") }) {
                st.hierarchyPairs++
            }
            visitCluster[key] = text
        } else if (first == text) {
            st.visitDuplicates++
        } else {
            st.visitKeyConflicts++
        }
    }

    fun activity(a: ActivitySpec) {
        val mark = j.mark()
        j.beginObject()
        timeFields(a.startMs, a.endMs, a.startOffsetMin, a.endOffsetMin)
        j.name("activity")
        j.beginObject()
        j.name("start"); latLngObject(a.from)
        j.name("end"); latLngObject(a.to)
        j.name("distanceMeters"); j.number(Fmt.fixed(a.distanceMeters, 6))
        j.name("topCandidate")
        j.beginObject()
        j.name("type"); j.value(a.type)
        j.name("probability"); j.number(Fmt.fixed(a.typeProbability, 6))
        j.endObject()
        if (a.probability != null) {
            j.name("probability"); j.number(Fmt.fixed(a.probability, 6))
        }
        if (a.parking != null) {
            j.name("parking")
            j.beginObject()
            j.name("location"); latLngObject(a.parking.loc)
            j.name("startTime"); j.value(Fmt.time(a.parking.startMs, fileOffsetMin))
            j.endObject()
        }
        j.endObject()
        j.endObject()
        // 원소 앞의 쉼표·줄바꿈은 구간 글자가 아니다(첫 원소와 같은 글자가 되도록 뗀다).
        val text = j.textFrom(mark).trimStart(',', '\n', ' ')

        st.segments++
        st.activities++
        countOffsets(a.startOffsetMin, a.endOffsetMin)
        countSpans(a.startMs, a.endMs, a.startOffsetMin, a.endOffsetMin)

        if (a.startMs != activityClusterStart) {
            activityClusterStart = a.startMs
            activityCluster.clear()
        }
        val key = "${a.endMs}"
        val first = activityCluster[key]
        if (first == null) {
            activityCluster[key] = text
        } else if (first == text) {
            st.activityDuplicates++
        } else {
            st.activityKeyConflicts++
        }
    }

    /** 경로 구간. 점은 시각 순이어야 한다(구간 사이에서도). 오프셋 필드는 쓰지 않는다. */
    fun path(startMs: Long, endMs: Long, points: List<PathPt>) {
        j.beginObject()
        j.name("startTime"); j.value(Fmt.time(startMs, fileOffsetMin))
        j.name("endTime"); j.value(Fmt.time(endMs, fileOffsetMin))
        j.name("timelinePath")
        j.beginArray()
        for (p in points) {
            j.beginObject()
            j.name("point"); j.value(Fmt.latLng(p.pt, st.coordDigits))
            j.name("time"); j.value(Fmt.time(p.timeMs, fileOffsetMin))
            j.endObject()
            if (p.timeMs != pointClusterTime) {
                pointClusterTime = p.timeMs
                pointCluster.clear()
            }
            val key = (p.pt.latE7.toLong() shl 32) or (p.pt.lngE7.toLong() and 0xFFFF_FFFFL)
            if (!pointCluster.add(key)) st.pathPointDuplicates++
            st.pathPoints++
        }
        j.endArray()
        j.endObject()
        st.segments++
        st.paths++
    }

    /** 여행 요약. [startOffsetMin] 이 null 이면 오프셋 필드를 쓰지 않는다. */
    fun memory(startMs: Long, endMs: Long, startOffsetMin: Int?, endOffsetMin: Int?, placeIds: List<String>, distanceKm: Int) {
        j.beginObject()
        j.name("startTime"); j.value(Fmt.time(startMs, fileOffsetMin))
        j.name("endTime"); j.value(Fmt.time(endMs, fileOffsetMin))
        if (startOffsetMin != null && endOffsetMin != null) {
            j.name("startTimeTimezoneUtcOffsetMinutes"); j.value(startOffsetMin)
            j.name("endTimeTimezoneUtcOffsetMinutes"); j.value(endOffsetMin)
            countOffsets(startOffsetMin, endOffsetMin)
        } else {
            st.memoriesWithoutOffsetFields++
        }
        j.name("timelineMemory")
        j.beginObject()
        j.name("trip")
        j.beginObject()
        j.name("distanceFromOriginKms"); j.value(distanceKm)
        j.name("destinations")
        j.beginArray()
        for (id in placeIds) {
            j.beginObject()
            j.name("identifier")
            j.beginObject()
            j.name("placeId"); j.value(id)
            j.endObject()
            j.endObject()
        }
        j.endArray()
        j.endObject()
        j.endObject()
        j.endObject()
        st.segments++
        st.memories++
    }

    private fun timeFields(startMs: Long, endMs: Long, startOff: Int, endOff: Int) {
        j.name("startTime"); j.value(Fmt.time(startMs, fileOffsetMin))
        j.name("endTime"); j.value(Fmt.time(endMs, fileOffsetMin))
        j.name("startTimeTimezoneUtcOffsetMinutes"); j.value(startOff)
        j.name("endTimeTimezoneUtcOffsetMinutes"); j.value(endOff)
    }

    private fun latLngObject(p: Pt) {
        j.beginObject()
        j.name("latLng"); j.value(Fmt.latLng(p, st.coordDigits))
        j.endObject()
    }

    private fun countOffsets(startOff: Int, endOff: Int) {
        st.offsetFieldValues.add(startOff)
        st.offsetFieldValues.add(endOff)
        if (startOff != endOff) st.segmentsStartEndOffsetDiffer++
    }

    private fun countSpans(startMs: Long, endMs: Long, startOff: Int, endOff: Int) {
        val d0 = Math.floorDiv(startMs + startOff * 60_000L, 86_400_000L)
        val d1 = Math.floorDiv(endMs + endOff * 60_000L, 86_400_000L)
        if (d0 != d1) st.midnightSpans++
    }
}
