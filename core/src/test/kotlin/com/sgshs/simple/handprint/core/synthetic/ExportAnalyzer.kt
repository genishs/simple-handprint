package com.sgshs.simple.handprint.core.synthetic

import com.sgshs.simple.handprint.core.geo.LatLngParser
import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.core.time.TimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * 만들어진 파일을 **통째로 읽어** 건수를 다시 센다(시험 전용, 작은 파일에만). 생성기가 센 [SyntheticStats] 와 맞는지 보는 심판이다.
 * 생성기·해석기(T2)와 다른 길로 센다: JSON 은 [MiniJson], 시각은 java.time, 좌표는 BigDecimal.
 * 센 김에 파일 구조(decisions.md 4절)도 점검하고, T2 해석기가 파일의 모든 시각·좌표 문자열을 읽는지도 확인한다.
 */
@Suppress("UNCHECKED_CAST")
internal object ExportAnalyzer {
    private class Key(val a: Long, val b: Long, val c: Long) {
        override fun equals(other: Any?) = other is Key && a == other.a && b == other.b && c == other.c
        override fun hashCode() = java.util.Objects.hash(a, b, c)
    }

    fun analyze(bytes: ByteArray): SyntheticStats {
        val text = String(bytes, Charsets.UTF_8)
        assertTrue("BOM 없음", !text.startsWith("﻿"))
        assertTrue("줄바꿈은 LF", !text.contains('\r'))
        val root = MiniJson.parse(text) as Map<String, Any?>
        assertEquals("최상위 키 순서", listOf("semanticSegments", "rawSignals", "userLocationProfile"), root.keys.toList())

        val st = SyntheticStats()
        st.bytes = bytes.size.toLong()
        val segments = root["semanticSegments"] as List<Map<String, Any?>>

        val seenVisit = HashMap<Key, Map<String, Any?>>()
        val seenActivity = HashMap<Key, Map<String, Any?>>()
        val seenPoint = HashSet<Key>()
        val visitLevelsBySpan = HashMap<Key, MutableSet<Long>>()
        var prevStart = Long.MIN_VALUE

        for (seg in segments) {
            st.segments++
            val start = instant(seg["startTime"] as String)
            val end = instant(seg["endTime"] as String)
            assertTrue("구간은 시작 순간 순으로 정렬돼 있다(실제 파일처럼)", start >= prevStart)
            prevStart = start
            val hasFields = seg.containsKey("startTimeTimezoneUtcOffsetMinutes")
            assertEquals("두 오프셋 필드는 함께 있거나 함께 없다", hasFields, seg.containsKey("endTimeTimezoneUtcOffsetMinutes"))
            val kinds = listOf("visit", "activity", "timelinePath", "timelineMemory").filter { seg.containsKey(it) }
            assertEquals("구간은 정확히 한 종류", 1, kinds.size)
            val startOff = (seg["startTimeTimezoneUtcOffsetMinutes"] as Long?)?.toInt()
            val endOff = (seg["endTimeTimezoneUtcOffsetMinutes"] as Long?)?.toInt()
            if (startOff != null && endOff != null) {
                st.offsetFieldValues.add(startOff)
                st.offsetFieldValues.add(endOff)
                if (startOff != endOff) st.segmentsStartEndOffsetDiffer++
            }

            when (kinds[0]) {
                "visit" -> {
                    st.visits++
                    assertNotNull("visit 에는 오프셋 필드가 있다", startOff)
                    val v = seg["visit"] as Map<String, Any?>
                    val level = (v["hierarchyLevel"] as Long?) ?: -1L
                    if (!v.containsKey("hierarchyLevel")) st.visitsNoLevel++
                    val top = v["topCandidate"] as Map<String, Any?>
                    val placeId = top["placeId"] as String
                    assertTrue("장소 ID 는 SYNTH 로 시작하는 27자", placeId.startsWith("SYNTH") && placeId.length == 27)
                    coord((top["placeLocation"] as Map<String, Any?>)["latLng"] as String, st)
                    val key = Key(start, end, level)
                    val first = seenVisit[key]
                    if (first == null) seenVisit[key] = seg else if (first == seg) st.visitDuplicates++ else st.visitKeyConflicts++
                    visitLevelsBySpan.getOrPut(Key(start, end, 0)) { HashSet() }.add(level)
                    if (spansMidnight(start, end, startOff!!, endOff!!)) st.midnightSpans++
                    if (end - start > 86_400_000L) st.longVisits++
                    // T2: 현지 날짜 계산이 java.time 과 같다
                    assertEquals(javaDate(start, startOff), LocalDates.fromInstant(start, startOff))
                }
                "activity" -> {
                    st.activities++
                    assertNotNull("activity 에는 오프셋 필드가 있다", startOff)
                    val a = seg["activity"] as Map<String, Any?>
                    coord((a["start"] as Map<String, Any?>)["latLng"] as String, st)
                    coord((a["end"] as Map<String, Any?>)["latLng"] as String, st)
                    (a["parking"] as Map<String, Any?>?)?.let {
                        coord((it["location"] as Map<String, Any?>)["latLng"] as String, st)
                        instant(it["startTime"] as String)
                    }
                    val key = Key(start, end, 0)
                    val first = seenActivity[key]
                    if (first == null) seenActivity[key] = seg else if (first == seg) st.activityDuplicates++ else st.activityKeyConflicts++
                    if (spansMidnight(start, end, startOff!!, endOff!!)) st.midnightSpans++
                }
                "timelinePath" -> {
                    st.paths++
                    assertTrue("경로 구간에는 오프셋 필드가 없다", !hasFields)
                    assertTrue("경로 구간은 2시간 이하", end - start <= 2 * 3_600_000L)
                    val pts = seg["timelinePath"] as List<Map<String, Any?>>
                    assertTrue("경로 구간에는 점이 1개 이상", pts.isNotEmpty())
                    var prev = Long.MIN_VALUE
                    for (pt in pts) {
                        val t = instant(pt["time"] as String)
                        assertEquals("경로 점의 시각은 분 단위", 0L, Math.floorMod(t, 60_000L))
                        assertTrue("경로 점은 구간 시간 안에 있다", t in start..end)
                        assertTrue("경로 점은 구간 안에서 시각 순", t >= prev)
                        prev = t
                        val p = coord(pt["point"] as String, st)
                        if (!seenPoint.add(Key(t, p.first.toLong(), p.second.toLong()))) st.pathPointDuplicates++
                        st.pathPoints++
                    }
                }
                else -> {
                    st.memories++
                    if (!hasFields) st.memoriesWithoutOffsetFields++
                    val trip = (seg["timelineMemory"] as Map<String, Any?>)["trip"] as Map<String, Any?>
                    for (d in trip["destinations"] as List<Map<String, Any?>>) {
                        val id = (d["identifier"] as Map<String, Any?>)["placeId"] as String
                        assertTrue(id.startsWith("SYNTH") && id.length == 27)
                    }
                }
            }
        }
        for (levels in visitLevelsBySpan.values) {
            val known = levels.count { it >= 0 }
            if (known >= 2) st.hierarchyPairs += known - 1
        }

        // 시각 문자열의 오프셋은 파일 전체에서 한 가지다(내보낸 기기의 시간대).
        val offsets = Regex("""\d{2}:\d{2}:\d{2}\.\d{3}([+-]\d{2}:\d{2})""").findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals("시각 문자열의 오프셋은 한 가지", 1, offsets.size)

        for (raw in root["rawSignals"] as List<Map<String, Any?>>) {
            assertEquals("rawSignals 항목은 한 종류", 1, raw.size)
            when (raw.keys.first()) {
                "position" -> st.rawPositions++
                "activityRecord" -> st.rawActivityRecords++
                "wifiScan" -> st.rawWifiScans++
                else -> error("모르는 rawSignals 종류")
            }
        }
        val profile = root["userLocationProfile"] as Map<String, Any?>
        assertTrue("userLocationProfile 의 placeLocation 은 객체가 아니라 문자열", (profile["frequentPlaces"] as List<Map<String, Any?>>).all { it["placeLocation"] is String })
        return st
    }

    private fun spansMidnight(start: Long, end: Long, startOff: Int, endOff: Int): Boolean =
        Math.floorDiv(start + startOff * 60_000L, 86_400_000L) != Math.floorDiv(end + endOff * 60_000L, 86_400_000L)

    private fun javaDate(ms: Long, offMin: Int): Int {
        val d: LocalDate = java.time.Instant.ofEpochMilli(ms).atOffset(ZoneOffset.ofTotalSeconds(offMin * 60)).toLocalDate()
        return d.year * 10_000 + d.monthValue * 100 + d.dayOfMonth
    }

    /** java.time 으로 순간을 구하고, T2 해석기가 같은 값을 내는지 확인한다. */
    private fun instant(text: String): Long {
        assertEquals("시각 문자열은 29자 고정 꼴", 29, text.length)
        val odt = OffsetDateTime.parse(text)
        val ms = odt.toInstant().toEpochMilli()
        val parsed = TimeParser.parse(text)
        assertNotNull("T2 시각 해석기가 못 읽음", parsed)
        assertEquals(ms, parsed!!.utcMs)
        assertEquals(odt.offset.totalSeconds / 60, parsed.offsetMinutes)
        return ms
    }

    /** 좌표 문자열을 BigDecimal 로 따로 해석해 (위도E7, 경도E7) 를 내고, T2 해석기와 같은지 확인하며, 소수 자릿수를 센다. */
    private fun coord(text: String, st: SyntheticStats): Pair<Int, Int> {
        val m = Regex("""^(-?\d+\.(\d+))°, (-?\d+\.(\d+))°$""").matchEntire(text) ?: error("좌표 꼴이 아님(길이 ${text.length})")
        val lat = BigDecimal(m.groupValues[1]).movePointRight(7).setScale(0, RoundingMode.HALF_UP).intValueExact()
        val lng = BigDecimal(m.groupValues[3]).movePointRight(7).setScale(0, RoundingMode.HALF_UP).intValueExact()
        for (digits in listOf(m.groupValues[2].length, m.groupValues[4].length)) {
            assertTrue("소수 1~7자리", digits in 1..7)
            st.coordDigits[digits]++
        }
        assertTrue("끝의 0 은 뗀다(1자리는 남김)", trimmed(m.groupValues[2]) && trimmed(m.groupValues[4]))
        val parsed = LatLngParser.parse(text)
        assertNotNull("T2 좌표 해석기가 못 읽음", parsed)
        assertEquals(lat, parsed!!.latE7)
        assertEquals(lng, parsed.lngE7)
        return lat to lng
    }

    private fun trimmed(frac: String): Boolean = frac.length == 1 || !frac.endsWith("0")
}
