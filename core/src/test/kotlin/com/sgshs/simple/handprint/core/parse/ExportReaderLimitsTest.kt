package com.sgshs.simple.handprint.core.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * 극단 입력(무한대 숫자, 아주 긴 문자열, 점이 아주 많은 구간)과 빈 입력·처음부터 취소, 값 가리기.
 * T4 검증 후속 N2·N5. 파일 하나의 결함이 파일 전체를 죽이거나 메모리를 파일 크기만큼 먹으면 안 된다.
 */
class ExportReaderLimitsTest {
    private class Collector : ExportSink {
        val visits = ArrayList<Visit>()
        val activities = ArrayList<Activity>()
        val points = ArrayList<PathPoint>()
        override fun onVisits(batch: List<Visit>) {
            visits += batch
        }

        override fun onActivities(batch: List<Activity>) {
            activities += batch
        }

        override fun onPathPoints(batch: List<PathPoint>) {
            points += batch
        }
    }

    private fun read(json: String, sink: ExportSink = ExportSink.NONE, reader: ExportReader = ExportReader()): ExportSummary =
        reader.read(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)), sink)

    private val t0 = "2025-03-10T08:00:00.000+09:00"
    private val t1 = "2025-03-10T09:00:00.000+09:00"
    private fun doc(vararg segments: String) = """{"semanticSegments":[${segments.joinToString(",")}]}"""
    private fun seg(extra: String) = """{"startTime":"$t0","endTime":"$t1",$extra}"""
    private fun visit(placeId: String = "SYNTHx", probability: String = "0.5", level: String = "0") =
        seg(""""visit":{"hierarchyLevel":$level,"probability":$probability,"topCandidate":{"placeId":"$placeId","placeLocation":{"latLng":"37.5°, 127.0°"}}}""")

    private fun activity(distance: String = "100") =
        seg(""""activity":{"start":{"latLng":"37.5°, 127.0°"},"end":{"latLng":"37.6°, 127.1°"},"distanceMeters":$distance}""")

    private fun path(points: Int, time: String = t0): String =
        seg(""""timelinePath":[${(0 until points).joinToString(",") { """{"point":"37.5°, 127.${it % 10}°","time":"$time"}""" }}]""")

    // ---- N2: 무한대가 되는 숫자는 「없음」 — 그 값 하나만 잃는다 ----

    @Test
    fun infiniteNumbersAreDroppedAndTheSegmentSurvives() {
        for (bad in listOf("1e999", "-1e400", "1E999", "-1e999")) {
            val c = Collector()
            val s = read(doc(visit(probability = bad), activity(distance = bad)), c)
            assertEquals(bad, 1L, s.visits)
            assertEquals(bad, 1L, s.activities)
            assertEquals(bad, 0L, s.skippedSegments)
            assertEquals(bad, 2L, s.droppedValues)
            assertNull(bad, c.visits.single().probability)
            assertNull(bad, c.activities.single().distanceMeters)
        }
    }

    @Test
    fun anInfiniteNumberDoesNotKillTheRestOfTheFile() {
        val c = Collector()
        val s = read(doc(visit(probability = "1e999"), visit(probability = "0.25", level = "1")), c)
        assertEquals(2L, s.visits)
        assertEquals(listOf(null, 0.25), c.visits.map { it.probability })
        assertEquals(1L, s.droppedValues)
    }

    @Test
    fun ordinaryNumbersAreKeptWithoutCountingAsDropped() {
        val c = Collector()
        val s = read(doc(visit(probability = "0.125"), activity(distance = "1.5e3")), c)
        assertEquals(0L, s.droppedValues)
        assertEquals(0.125, c.visits.single().probability!!, 0.0)
        assertEquals(1500.0, c.activities.single().distanceMeters!!, 0.0)
    }

    // ---- N2: 긴 문자열은 읽지 않고 건너뛴다 ----

    private val limit = ExportReader.MAX_STRING_RAW_BYTES.toInt()

    @Test
    fun aStringAtTheLimitIsKeptAndOneByteOverIsDropped() {
        // 따옴표 둘을 포함한 원문이 limit 바이트까지는 읽는다.
        val atLimit = "a".repeat(limit - 2)
        val c = Collector()
        val s = read(doc(visit(placeId = atLimit), visit(placeId = atLimit + "a", level = "1")), c)
        assertEquals(2L, s.visits)
        assertEquals(atLimit, c.visits[0].placeId)
        assertNull(c.visits[1].placeId)
        assertEquals(1L, s.droppedValues)
        assertEquals(0L, s.skippedSegments)
    }

    @Test
    fun aHugeStringIsDroppedWithoutBreakingTheSegmentOrTheFile() {
        val huge = "x".repeat(3 shl 20)
        val c = Collector()
        val s = read(doc(visit(placeId = huge), visit(placeId = "SYNTHy", level = "1")), c)
        assertEquals(2L, s.visits)
        assertNull(c.visits[0].placeId)
        assertEquals("SYNTHy", c.visits[1].placeId)
        assertEquals(1L, s.droppedValues)
        assertEquals(0L, s.skippedSegments)
        assertEquals(0L, s.unknownFields)
    }

    @Test
    fun aHugeRequiredStringSkipsOnlyThatSegment() {
        // 시각이 너무 길면 시각이 없는 것과 같다 → 그 구간만 건너뛴다.
        val hugeTime = "2025-03-10T08:00:00.000+09:00" + "0".repeat(limit)
        val bad = """{"startTime":"$hugeTime","endTime":"$t1","visit":{"hierarchyLevel":0,"topCandidate":{"placeLocation":{"latLng":"37.5°, 127.0°"}}}}"""
        val s = read(doc(bad, visit()))
        assertEquals(1L, s.visits)
        assertEquals(1L, s.skippedSegments)
        assertEquals(1L, s.droppedValues)
    }

    @Test
    fun escapesInShortStringsAreDecodedAsBefore() {
        val c = Collector()
        // \" \\ \n A 😀(이모지) — 이스케이프가 있는 문자열은 한 번 더 해석한다
        read(doc(visit(placeId = """a\"b\\c\nA😀""")), c)
        assertEquals("a\"b\\c\nA😀", c.visits.single().placeId)
        // 이스케이프 때문에 원문이 상한을 넘으면 값이 짧아도 건너뛴다(상한은 원문 기준이다)
        val c2 = Collector()
        val s2 = read(doc(visit(placeId = """A""".repeat(limit))), c2)
        assertNull(c2.visits.single().placeId)
        assertEquals(1L, s2.droppedValues)
    }

    @Test
    fun aMultiByteStringIsMeasuredInBytesAndDecodedBack() {
        val c = Collector()
        read(doc(visit(placeId = "서울시청")), c)
        assertEquals("서울시청", c.visits.single().placeId)
        val c2 = Collector()
        val s2 = read(doc(visit(placeId = "가".repeat(limit / 3))), c2) // 글자당 3바이트 → 원문이 상한을 넘는다
        assertNull(c2.visits.single().placeId)
        assertEquals(1L, s2.droppedValues)
    }

    @Test
    fun nonStringValuesStillBecomeNone() {
        val c = Collector()
        val s = read(doc(seg(""""visit":{"hierarchyLevel":0,"topCandidate":{"placeId":12,"semanticType":[1],"placeLocation":{"latLng":"37.5°, 127.0°"}}}""")), c)
        assertEquals(1L, s.visits)
        assertNull(c.visits.single().placeId)
        assertNull(c.visits.single().semanticType)
        assertEquals("자료형이 틀린 것은 「너무 긴 값」이 아니다", 0L, s.droppedValues)
    }

    // ---- N2: 구간당 점 상한 ----

    @Test
    fun aPathSegmentOverThePointLimitIsSkippedWholeAndCounted() {
        val reader = ExportReader(maxPointsPerSegment = 5)
        val c = Collector()
        val s = read(doc(path(6), path(5), activity()), c, reader)
        assertEquals(3L, s.segments)
        assertEquals("상한(5) 이하인 구간만 나온다", 1L, s.paths)
        assertEquals(5L, s.pathPoints)
        assertEquals(5, c.points.size)
        assertEquals("넘친 구간 하나", 1L, s.skippedSegments)
        assertEquals("건너뛴 구간의 점은 건너뛴 점으로 세지 않는다", 0L, s.skippedPathPoints)
        assertEquals("넘친 구간 뒤도 계속 읽는다", 1L, s.activities)
    }

    @Test
    fun theSkippedSegmentsPointsNeverReachTheSinkOrTheRange() {
        val reader = ExportReader(maxPointsPerSegment = 2)
        val c = Collector()
        val s = read(doc(path(3, time = "2024-01-01T00:00:00.000+09:00"), visit()), c, reader)
        assertTrue(c.points.isEmpty())
        assertEquals("기간도 내보낸 구간만으로 정한다", 20250310, s.firstLocalDate)
    }

    @Test
    fun theDefaultPointLimitIsLargeEnoughForOrdinarySegments() {
        // 한 구간 수천 점은 평범하다. 기본 상한이 그걸 막으면 안 된다.
        val c = Collector()
        val s = read(doc(path(5000)), c)
        assertEquals(0L, s.skippedSegments)
        assertEquals(5000L, s.pathPoints)
        assertTrue(ExportReader.DEFAULT_MAX_POINTS_PER_SEGMENT >= 50_000)
    }

    @Test
    fun theLimitsMustBePositive() {
        try {
            ExportReader(maxPointsPerSegment = 0)
            fail("0 은 안 된다")
        } catch (_: IllegalArgumentException) {
        }
    }

    // ---- N5: 빈 입력은 EMPTY, 잘린 파일(TRUNCATED)과 구별한다 ----

    private fun errorOf(bytes: ByteArray, cancelled: () -> Boolean = { false }): Throwable {
        try {
            ExportReader().read(ByteArrayInputStream(bytes), isCancelled = cancelled)
        } catch (e: ExportParseException) {
            return e
        } catch (e: ExportCancelledException) {
            return e
        }
        fail("오류가 나야 한다")
        throw AssertionError()
    }

    @Test
    fun whitespaceOnlyAndBomOnlyInputsAreEmptyNotTruncated() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val inputs = listOf(
            "whitespace" to " \n\t ".toByteArray(),
            "bom" to bom,
            "bom+whitespace" to bom + "  \r\n".toByteArray(),
            "empty" to ByteArray(0),
        )
        for ((name, bytes) in inputs) {
            val e = errorOf(bytes) as ExportParseException
            assertEquals(name, ExportErrorKind.EMPTY, e.kind)
        }
    }

    @Test
    fun aHalfWrittenDocumentIsStillTruncatedNotEmpty() {
        for (text in listOf("{", """{"semanticSegments":[""", """{"semanticSegments":[{"startTime":"20""")) {
            val e = errorOf(text.toByteArray()) as ExportParseException
            assertEquals(text, ExportErrorKind.TRUNCATED, e.kind)
        }
    }

    // ---- N5: 처음부터 취소됐으면 구간이 없어도 취소로 끝난다 ----

    @Test
    fun cancelledFromTheStartEndsAsCancelledEvenWithoutAnySegment() {
        for (text in listOf("""{"semanticSegments":[]}""", "{}", "[]", "5")) {
            assertTrue(text, errorOf(text.toByteArray(), cancelled = { true }) is ExportCancelledException)
        }
        // 입력을 읽기도 전에 멈춘다 — 빈 입력이어도 EMPTY 오류가 아니라 취소다
        assertTrue(errorOf(ByteArray(0), cancelled = { true }) is ExportCancelledException)
    }

    @Test
    fun notCancelledStillReadsAnEmptyList() {
        assertEquals(0L, read("""{"semanticSegments":[]}""").segments)
    }

    // ---- N5: 값을 가리는 toString (로그·예외 메시지로 좌표·장소 ID 가 새지 않게) ----

    @Test
    fun eventStringFormsCarryNoValues() {
        val c = Collector()
        read(doc(visit(placeId = "SYNTHsecret"), activity(), path(1)), c)
        val shown = listOf(c.visits.single(), c.activities.single(), c.points.single()).map { it.toString() }
        assertEquals(listOf("Visit(<redacted>)", "Activity(<redacted>)", "PathPoint(<redacted>)"), shown)
        val all = shown.joinToString(" ") + " " + c.visits + c.activities + c.points + listOf(c.visits.single()) + mapOf("k" to c.points.single())
        for (leak in listOf("SYNTH", "37", "127", "375", "2025")) assertFalse("$leak in $all", all.contains(leak))
    }

    @Test
    fun redactedStringFormsStillCompareByValue() {
        val a = Collector()
        val b = Collector()
        read(doc(visit()), a)
        read(doc(visit()), b)
        assertEquals(a.visits, b.visits)
        val other = Collector()
        read(doc(visit(level = "1")), other)
        assertFalse(a.visits == other.visits)
    }

    // ---- #8-6: 요약의 toString 은 건수만 싣고 기간을 싣지 않는다(T6 에서 요약을 로그에 찍을 때 새지 않게) ----

    @Test
    fun theSummaryStringFormCarriesCountsButNeverThePeriod() {
        val s = read(doc(visit(), activity(), path(2)))
        assertTrue(s.rangeStartUtcMs != null && s.firstLocalDate != null) // 기간은 값으로는 있다
        val shown = s.toString()
        assertTrue(shown, shown.contains("visits=1") && shown.contains("activities=1") && shown.contains("pathPoints=2") && shown.contains("spanDays=1"))
        // 첫·끝 순간(UTC ms), 현지 날짜(yyyyMMdd), 그 연도 어느 것도 문자열에 없다.
        val leaks = listOf(s.rangeStartUtcMs, s.rangeEndUtcMs, s.firstLocalDate, s.lastLocalDate).map { it.toString() } + listOf("2025", "202503")
        for (leak in leaks) assertFalse("$leak in $shown", shown.contains(leak))
        for (name in listOf("rangeStart", "rangeEnd", "firstLocalDate", "lastLocalDate")) assertFalse(name, shown.contains(name))
        // 목록·맵 안에 들어가도 같다
        assertFalse(listOf(s).toString().contains(s.rangeStartUtcMs.toString()))
        // 기간이 없는 요약
        assertTrue(read("""{"semanticSegments":[]}""").toString().contains("spanDays=none"))
    }
}
