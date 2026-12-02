package com.sgshs.simple.handprint.core.parse

import com.sgshs.simple.handprint.core.synthetic.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.time.OffsetDateTime

/** 파서(T4)의 기본 동작. 표본은 전부 합성이다. */
class ExportReaderTest {
    private val dir: File = File(ExportReaderTest::class.java.getResource("/fixtures")!!.toURI())

    private class Collector : ExportSink {
        val visits = ArrayList<Visit>()
        val activities = ArrayList<Activity>()
        val points = ArrayList<PathPoint>()
        val batchSizes = ArrayList<Int>()
        override fun onVisits(batch: List<Visit>) {
            visits += batch
            batchSizes += batch.size
        }

        override fun onActivities(batch: List<Activity>) {
            activities += batch
            batchSizes += batch.size
        }

        override fun onPathPoints(batch: List<PathPoint>) {
            points += batch
            batchSizes += batch.size
        }
    }

    private fun fixture(name: String): ByteArray = File(dir, "$name.fixture.json").readBytes()

    @Suppress("UNCHECKED_CAST")
    private fun sidecar(name: String): Map<String, Any?> =
        MiniJson.parse(File(dir, "$name.fixture.expected.json").readText()) as Map<String, Any?>

    private fun read(json: String, sink: ExportSink = ExportSink.NONE, batch: Int = 500): ExportSummary =
        ExportReader(batch).read(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)), sink)

    private fun ms(s: String): Long = OffsetDateTime.parse(s).toInstant().toEpochMilli()

    // ---- 고정 표본 ----

    @Test
    fun fixtureCountsEqualTheGeneratorsExpectedCounts() {
        for (name in listOf("segments-minimal", "segments-basic", "segments-timezones", "key-overlap")) {
            val expected = sidecar(name)
            val bytes = fixture(name)
            val sink = Collector()
            val s = ExportReader().read(ByteArrayInputStream(bytes), sink)
            fun n(key: String) = (expected[key] as Long)
            assertEquals(name, ExportFormat.DEVICE_EXPORT, s.format)
            assertEquals("$name segments", n("segments"), s.segments)
            assertEquals("$name visits", n("visits"), s.visits)
            assertEquals("$name activities", n("activities"), s.activities)
            assertEquals("$name paths", n("paths"), s.paths)
            assertEquals("$name memories", n("memories"), s.memories)
            assertEquals("$name pathPoints", n("pathPoints"), s.pathPoints)
            assertEquals("$name visitsNoLevel", n("visitsNoLevel"), s.visitsNoLevel)
            assertEquals("$name bytes", bytes.size.toLong(), s.bytesRead)
            // 내보낸 건수와 콜백으로 받은 건수가 같다
            assertEquals(s.visits, sink.visits.size.toLong())
            assertEquals(s.activities, sink.activities.size.toLong())
            assertEquals(s.pathPoints, sink.points.size.toLong())
            // 표본은 정상이라 건너뛴 것이 없고, 모르는 필드도 없다
            assertEquals("$name skipped", 0L, s.skippedSegments + s.unknownKinds + s.skippedPathPoints + s.unknownFields)
            assertEquals(sink.visits.count { it.hierarchyLevel == Visit.NO_LEVEL }.toLong(), s.visitsNoLevel)
        }
    }

    @Test
    fun minimalSampleEventsHaveTheExpectedValues() {
        val sink = Collector()
        val s = ExportReader().read(ByteArrayInputStream(fixture("segments-minimal")), sink)

        val v = sink.visits.single()
        assertEquals(ms("2025-03-10T08:00:00.000+09:00"), v.startUtcMs)
        assertEquals(ms("2025-03-10T09:00:00.000+09:00"), v.endUtcMs)
        assertEquals(540, v.startOffsetMinutes)
        assertEquals(540, v.endOffsetMinutes)
        assertEquals(20250310, v.startLocalDate)
        assertEquals(20250310, v.endLocalDate)
        assertEquals(0, v.hierarchyLevel)
        assertEquals(375_663_000, v.latE7)
        assertEquals(1_269_779_000, v.lngE7)
        assertEquals("HOME", v.semanticType)
        assertEquals(0.9, v.probability!!, 1e-9)
        assertEquals(0.8, v.candidateProbability!!, 1e-9)
        assertTrue(v.placeId!!.startsWith("SYNTH"))

        val a = sink.activities.single()
        assertEquals(ms("2025-03-10T09:00:00.500+09:00"), a.startUtcMs) // 밀리초를 지킨다
        assertEquals(375_663_000, a.startLatE7)
        assertEquals(375_700_000, a.endLatE7)
        assertEquals(1_269_900_000, a.endLngE7)
        assertEquals(4200.5, a.distanceMeters!!, 1e-9)
        assertEquals("IN_SUBWAY", a.mode)
        assertEquals(0.85, a.modeProbability!!, 1e-9)
        assertNull(a.probability)
        assertNull(a.parkingLatE7)

        assertEquals(listOf(ms("2025-03-10T09:01:00.000+09:00"), ms("2025-03-10T09:05:00.000+09:00"), ms("2025-03-10T09:10:00.000+09:00")), sink.points.map { it.timeUtcMs })
        assertTrue("경로 점의 오프셋은 앞 구간에서 물려받는다", sink.points.all { it.offsetMinutes == 540 && it.localDate == 20250310 })
        assertEquals(375_664_000, sink.points[0].latE7)

        assertEquals(1L, s.memories)
        assertEquals(1L, s.paths)
        // 기간: 방문·이동·경로 구간만(요약은 세기만 하고 기간에 넣지 않는다)
        assertEquals(20250310, s.firstLocalDate)
        assertEquals(20250310, s.lastLocalDate)
        assertEquals(1L, s.spanDays)
        assertEquals(ms("2025-03-10T08:00:00.000+09:00"), s.rangeStartUtcMs)
        assertEquals(ms("2025-03-10T09:15:00.250+09:00"), s.rangeEndUtcMs)
    }

    @Test
    fun timezoneSampleKeepsLocalDatesFromTheOffsetFields() {
        val sink = Collector()
        ExportReader().read(ByteArrayInputStream(fixture("segments-timezones")), sink)
        val offsets = (
            sink.visits.map { it.startOffsetMinutes } + sink.visits.map { it.endOffsetMinutes } +
                sink.activities.map { it.startOffsetMinutes } + sink.activities.map { it.endOffsetMinutes }
            ).toSet()
        assertTrue("다른 시간대 구간이 있다: $offsets", offsets.containsAll(listOf(780, 330, 345)))
        for (v in sink.visits) {
            assertEquals(com.sgshs.simple.handprint.core.time.LocalDates.fromInstant(v.startUtcMs, v.startOffsetMinutes), v.startLocalDate)
        }
    }

    @Test
    fun resultIsTheSameForEveryBatchSize() {
        val bytes = fixture("segments-basic")
        val base = Collector()
        val baseSummary = ExportReader(500).read(ByteArrayInputStream(bytes), base)
        for (size in listOf(1, 2, 7, 5000)) {
            val c = Collector()
            val s = ExportReader(size).read(ByteArrayInputStream(bytes), c)
            assertEquals("batch $size", baseSummary, s)
            assertEquals(base.visits, c.visits)
            assertEquals(base.activities, c.activities)
            assertEquals(base.points, c.points)
            assertTrue("묶음은 $size 건을 넘지 않는다", c.batchSizes.all { it in 1..size })
        }
    }

    @Test
    fun batchesAreNotReusedByTheReader() {
        // 받은 목록을 붙들고 있어도, 나중에 읽는 동안 내용이 바뀌지 않는다.
        val held = ArrayList<List<PathPoint>>()
        val sizesAtCallback = ArrayList<Int>()
        val sink = object : ExportSink {
            override fun onPathPoints(batch: List<PathPoint>) {
                held += batch
                sizesAtCallback += batch.size
            }
        }
        ExportReader(2).read(ByteArrayInputStream(fixture("segments-basic")), sink)
        assertTrue(held.size > 2)
        assertEquals(sizesAtCallback, held.map { it.size })
        assertEquals(held.flatten().size, sizesAtCallback.sum())
    }

    @Test
    fun byteOrderMarkIsSkipped() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = fixture("segments-minimal")
        val plain = ExportReader().read(ByteArrayInputStream(bytes))
        val withBom = ExportReader().read(ByteArrayInputStream(bom + bytes))
        assertEquals(plain.copy(bytesRead = 0), withBom.copy(bytesRead = 0))
    }

    // ---- 형식 판별 ----

    @Test
    fun detectsTheFiveFormats() {
        assertEquals(ExportFormat.DEVICE_EXPORT, read("""{"semanticSegments":[],"rawSignals":[]}""").format)
        assertEquals(ExportFormat.TAKEOUT_RECORDS, read("""{"locations":[{"latitudeE7":1}]}""").format)
        assertEquals(ExportFormat.TAKEOUT_SEMANTIC, read("""{"timelineObjects":[{"placeVisit":{}}]}""").format)
        assertEquals(ExportFormat.IPHONE, read("""[{"visit":{}}]""").format)
        assertEquals(ExportFormat.UNKNOWN, read("""{"hello":"world"}""").format)
        assertEquals(ExportFormat.UNKNOWN, read("{}").format)
        assertEquals(ExportFormat.UNKNOWN, read("123").format)
        assertEquals(ExportFormat.UNKNOWN, read("\"text\"").format)
        assertTrue(ExportFormat.DEVICE_EXPORT.isSupported)
        assertFalse(ExportFormat.IPHONE.isSupported)
    }

    @Test
    fun unsupportedFormatsAreRecognizedWithoutReadingTheRest() {
        // 키를 본 즉시 멈춘다. 뒤가 잘려 있어도 오류가 아니다.
        assertEquals(ExportFormat.TAKEOUT_RECORDS, read("""{"locations":[{"timestamp":"2020"""").format)
        assertEquals(ExportFormat.IPHONE, read("""[{"a":""").format)
        // 알아본 형식 앞에 낯선 키가 있어도 된다
        assertEquals(ExportFormat.TAKEOUT_SEMANTIC, read("""{"zzz":1,"timelineObjects":[""").format)
    }

    @Test
    fun segmentsMayComeAfterOtherTopLevelKeys() {
        val s = read("""{"rawSignals":[{"a":1}],"extra":{"x":[1,2]},"semanticSegments":[]}""")
        assertEquals(ExportFormat.DEVICE_EXPORT, s.format)
        assertEquals(1L, s.unknownFields)
    }

    // ---- 너그럽게 읽기 ----

    private fun seg(start: String = "2025-03-10T08:00:00.000+09:00", end: String = "2025-03-10T09:00:00.000+09:00", extra: String): String =
        """{"startTime":"$start","endTime":"$end",$extra}"""

    private fun doc(vararg segments: String): String = """{"semanticSegments":[${segments.joinToString(",")}]}"""

    private val okVisit = """"visit":{"hierarchyLevel":0,"topCandidate":{"placeId":"SYNTHx","placeLocation":{"latLng":"37.5°, 127.0°"}}}"""
    private val okActivity = """"activity":{"start":{"latLng":"37.5°, 127.0°"},"end":{"latLng":"37.6°, 127.1°"}}"""

    @Test
    fun unknownKeysAreSkippedAndCounted() {
        val json = doc(
            seg(extra = """"visit":{"hierarchyLevel":0,"mystery":{"a":[1,2,3]},"topCandidate":{"placeId":"SYNTHx","future":true,"placeLocation":{"latLng":"37.5°, 127.0°","more":1}}},"newKey":"v""""),
        )
        val c = Collector()
        val s = read(json, c)
        assertEquals(1L, s.visits)
        assertEquals(4L, s.unknownFields) // mystery, future, more, newKey
        assertEquals(1, c.visits.size)
    }

    @Test
    fun unknownSegmentKindsAreCountedAndSkipped() {
        val s = read(doc(seg(extra = """"somethingNew":{"a":1}"""), seg(extra = okVisit), """{"startTime":"x"}"""))
        assertEquals(3L, s.segments)
        assertEquals(2L, s.unknownKinds)
        assertEquals(1L, s.visits)
        assertEquals(1L, s.unknownFields) // somethingNew 한 번(처음 구간)
    }

    @Test
    fun segmentsMissingRequiredFieldsAreSkippedAndCounted() {
        val c = Collector()
        val s = read(
            doc(
                seg(extra = """"visit":{"hierarchyLevel":0,"topCandidate":{"placeId":"SYNTHx"}}"""), // 좌표 없음
                seg(extra = """"visit":{"hierarchyLevel":0,"topCandidate":{"placeLocation":{"latLng":"not a coordinate"}}}"""), // 좌표 못 읽음
                seg(extra = """"activity":{"start":{"latLng":"37.5°, 127.0°"}}"""), // 끝 좌표 없음
                """{"endTime":"2025-03-10T09:00:00.000+09:00",$okVisit}""", // 시작 시각 없음
                seg(start = "garbage", extra = okVisit), // 시각 못 읽음
                seg(extra = okVisit), // 정상
                """"just a string"""", // 구간이 객체가 아님
                seg(extra = okVisit + "," + okActivity), // 종류가 둘
            ),
            c,
        )
        assertEquals(8L, s.segments)
        assertEquals(1L, s.visits)
        assertEquals(0L, s.activities)
        assertEquals(7L, s.skippedSegments)
        assertEquals(0L, s.unknownKinds)
        assertEquals(1, c.visits.size)
    }

    @Test
    fun visitWithoutHierarchyLevelIsKeptAsMinusOneAndCounted() {
        val c = Collector()
        val s = read(doc(seg(extra = """"visit":{"topCandidate":{"placeLocation":{"latLng":"37.5°, 127.0°"}}}"""), seg(extra = okVisit)), c)
        assertEquals(2L, s.visits)
        assertEquals(1L, s.visitsNoLevel)
        assertEquals(listOf(Visit.NO_LEVEL, 0), c.visits.map { it.hierarchyLevel })
        assertNull(c.visits[0].placeId)
        assertNull(c.visits[0].semanticType)
        assertNull(c.visits[0].probability)
    }

    @Test
    fun wrongTypedFieldsAreTreatedAsMissingNotAsErrors() {
        val c = Collector()
        // hierarchyLevel 이 글자, probability 가 객체, placeId 가 숫자
        val s = read(
            doc(seg(extra = """"visit":{"hierarchyLevel":"zero","probability":{"x":1},"topCandidate":{"placeId":123,"semanticType":null,"placeLocation":{"latLng":"37.5°, 127.0°"}}}""")),
            c,
        )
        assertEquals(1L, s.visits)
        assertEquals(1L, s.visitsNoLevel)
        assertEquals(Visit.NO_LEVEL, c.visits[0].hierarchyLevel)
        assertNull(c.visits[0].placeId)
        assertNull(c.visits[0].probability)
        // 시각이 숫자면 그 구간만 건너뛴다
        val s2 = read("""{"semanticSegments":[{"startTime":5,"endTime":6,$okVisit}]}""")
        assertEquals(1L, s2.skippedSegments)
    }

    @Test
    fun invalidOffsetFieldsFallBackToTheTimeStringOffset() {
        val c = Collector()
        read(
            doc("""{"startTime":"2025-03-10T08:00:00.000+09:00","endTime":"2025-03-10T09:00:00.000+09:00","startTimeTimezoneUtcOffsetMinutes":99999,"endTimeTimezoneUtcOffsetMinutes":"x",$okVisit}"""),
            c,
        )
        assertEquals(540, c.visits[0].startOffsetMinutes)
        assertEquals(540, c.visits[0].endOffsetMinutes)
    }

    @Test
    fun activityStartAndEndOffsetsAreKeptSeparately() {
        val c = Collector()
        // 시각 문자열은 +09:00 이지만 현지 시간대 필드는 시작 +09:00, 끝 +13:00(시간대를 넘는 이동)
        read(
            doc(
                """{"startTime":"2025-03-10T20:00:00.000+09:00","endTime":"2025-03-10T22:00:00.000+09:00","startTimeTimezoneUtcOffsetMinutes":540,"endTimeTimezoneUtcOffsetMinutes":780,$okActivity}""",
            ),
            c,
        )
        val a = c.activities.single()
        assertEquals(20250310, a.startLocalDate)
        assertEquals(20250311, a.endLocalDate) // 22:00+09 = 02:00+13 다음 날
        assertEquals(780, a.endOffsetMinutes)
    }

    @Test
    fun parkingIsReadWhenPresent() {
        val c = Collector()
        read(
            doc(seg(extra = """"activity":{"start":{"latLng":"37.5°, 127.0°"},"end":{"latLng":"37.6°, 127.1°"},"parking":{"location":{"latLng":"37.55°, 127.05°"},"startTime":"2025-03-10T08:30:00.000+09:00"}}""")),
            c,
        )
        val a = c.activities.single()
        assertEquals(375_500_000, a.parkingLatE7)
        assertEquals(ms("2025-03-10T08:30:00.000+09:00"), a.parkingUtcMs)
    }

    @Test
    fun pathPointsInheritTheOffsetOfThePreviousSegmentWithOffsetFields() {
        val c = Collector()
        val points = """"timelinePath":[{"point":"37.5°, 127.0°","time":"2025-03-10T23:30:00.000+09:00"},{"point":"37.51°, 127.01°","time":"2025-03-11T00:30:00.000+09:00"}]"""
        read(
            doc(
                // 앞에 오프셋 필드가 없으면 점 문자열의 오프셋(+09:00)
                seg(extra = points),
                // 뒤이어 +13:00 구간이 나오면 그 뒤 경로는 +13:00
                """{"startTime":"2025-03-10T23:00:00.000+09:00","endTime":"2025-03-10T23:10:00.000+09:00","startTimeTimezoneUtcOffsetMinutes":780,"endTimeTimezoneUtcOffsetMinutes":780,$okActivity}""",
                seg(extra = points),
            ),
            c,
        )
        assertEquals(4, c.points.size)
        assertEquals(listOf(540, 540, 780, 780), c.points.map { it.offsetMinutes })
        // 23:30+09 = 03:30+13(다음 날), 00:30+09(다음 날) = 04:30+13(다음 날)
        assertEquals(listOf(20250310, 20250311, 20250311, 20250311), c.points.map { it.localDate })
    }

    // ---- 자료형이 틀린 hierarchyLevel: 어떤 경우에도 -1(「모름」)이어야 한다. 0 이 되면 진짜 0 단계 방문과 키가 섞인다 ----

    @Test
    fun hierarchyLevelOfTheWrongTypeBecomesMinusOneNotZero() {
        for (bad in listOf(""""x"""", "1.5", "null", "true", "[]", "{}", "1e999", "-1e400", "3000000000", "-0.5")) {
            val c = Collector()
            val s = read(doc(seg(extra = """"visit":{"hierarchyLevel":$bad,"topCandidate":{"placeLocation":{"latLng":"37.5°, 127.0°"}}}""")), c)
            assertEquals(bad, 1L, s.visits)
            assertEquals(bad, 1L, s.visitsNoLevel)
            assertEquals(bad, Visit.NO_LEVEL, c.visits.single().hierarchyLevel)
        }
        // 정수꼴이면 그대로 쓴다(1.0 은 정수로 본다)
        for ((text, level) in listOf("0" to 0, "1" to 1, "2.0" to 2)) {
            val c = Collector()
            read(doc(seg(extra = """"visit":{"hierarchyLevel":$text,"topCandidate":{"placeLocation":{"latLng":"37.5°, 127.0°"}}}""")), c)
            assertEquals(text, level, c.visits.single().hierarchyLevel)
        }
    }

    // ---- 경로 점이 물려받는 오프셋: 시작·끝 필드가 다르면 끝 쪽(가장 최근 상태), 끝 필드가 없으면 시작 쪽 ----

    private val onePoint = """"timelinePath":[{"point":"37.5°, 127.0°","time":"2025-03-10T08:00:00.000+09:00"}]"""

    private fun activityWithOffsets(startField: String, endField: String) =
        """{"startTime":"2025-03-10T20:00:00.000+09:00","endTime":"2025-03-10T22:00:00.000+09:00",$startField$endField$okActivity}"""

    @Test
    fun pathPointsInheritTheEndOffsetWhenStartAndEndOffsetsDiffer() {
        val c = Collector()
        read(
            doc(
                activityWithOffsets(""""startTimeTimezoneUtcOffsetMinutes":540,""", """"endTimeTimezoneUtcOffsetMinutes":780,"""),
                seg(extra = onePoint),
            ),
            c,
        )
        assertEquals("끝 쪽(780)을 물려받는다, 시작 쪽(540)이 아니다", 780, c.points.single().offsetMinutes)
    }

    @Test
    fun pathPointsInheritTheStartOffsetWhenThereIsNoEndField() {
        val c = Collector()
        read(
            doc(
                activityWithOffsets(""""startTimeTimezoneUtcOffsetMinutes":330,""", ""),
                seg(extra = onePoint),
            ),
            c,
        )
        assertEquals(330, c.points.single().offsetMinutes)
    }

    @Test
    fun pathPointsInheritTheEndOffsetEvenWhenOnlyTheEndFieldExists() {
        val c = Collector()
        read(doc(activityWithOffsets("", """"endTimeTimezoneUtcOffsetMinutes":345,"""), seg(extra = onePoint)), c)
        assertEquals(345, c.points.single().offsetMinutes)
    }

    @Test
    fun pathPointsMissingAFieldAreSkippedAndCounted() {
        val c = Collector()
        val s = read(
            doc(
                seg(
                    extra = """"timelinePath":[{"point":"37.5°, 127.0°"},{"time":"2025-03-10T08:10:00.000+09:00"},{"point":"bad","time":"2025-03-10T08:20:00.000+09:00"},7,{"point":"37.5°, 127.0°","time":"2025-03-10T08:30:00.000+09:00"}]""",
                ),
            ),
            c,
        )
        assertEquals(1L, s.paths)
        assertEquals(1L, s.pathPoints)
        assertEquals(4L, s.skippedPathPoints)
    }

    @Test
    fun pathSegmentWithBadTimesIsSkippedWholeWithoutCountingItsPoints() {
        val c = Collector()
        val s = read(doc("""{"startTime":"x","endTime":"y","timelinePath":[{"point":"37.5°, 127.0°","time":"2025-03-10T08:30:00.000+09:00"}]}"""), c)
        assertEquals(1L, s.skippedSegments)
        assertEquals(0L, s.pathPoints)
        assertEquals(0L, s.skippedPathPoints)
        assertTrue(c.points.isEmpty())
    }

    @Test
    fun keyOrderInsideASegmentDoesNotMatter() {
        val c = Collector()
        read(
            """{"semanticSegments":[{"visit":{"topCandidate":{"placeLocation":{"latLng":"37.5°, 127.0°"},"placeId":"SYNTHx"},"hierarchyLevel":1},"endTimeTimezoneUtcOffsetMinutes":540,"endTime":"2025-03-10T09:00:00.000+09:00","startTime":"2025-03-10T08:00:00.000+09:00","startTimeTimezoneUtcOffsetMinutes":540}]}""",
            c,
        )
        val v = c.visits.single()
        assertEquals(1, v.hierarchyLevel)
        assertEquals("SYNTHx", v.placeId)
        assertEquals(ms("2025-03-10T08:00:00.000+09:00"), v.startUtcMs)
    }

    @Test
    fun unorderedSegmentsAreFine() {
        val c = Collector()
        val later = seg(start = "2025-03-12T08:00:00.000+09:00", end = "2025-03-12T09:00:00.000+09:00", extra = okVisit)
        val earlier = seg(extra = okVisit)
        val s = read(doc(later, earlier), c)
        assertEquals(2L, s.visits)
        assertEquals(20250310, s.firstLocalDate)
        assertEquals(20250312, s.lastLocalDate)
        assertEquals(3L, s.spanDays)
    }

    @Test
    fun emptyDeviceExportIsRecognizedWithoutRange() {
        val s = read("""{"semanticSegments":[]}""")
        assertEquals(ExportFormat.DEVICE_EXPORT, s.format)
        assertEquals(0L, s.segments)
        assertNull(s.firstLocalDate)
        assertNull(s.spanDays)
        assertNull(s.rangeStartUtcMs)
    }

    @Test
    fun memoriesAreCountedEvenWithoutTimes() {
        val s = read(doc("""{"timelineMemory":{"trip":{"destinations":[]}}}"""))
        assertEquals(1L, s.memories)
        assertEquals(0L, s.unknownKinds)
    }

    @Test
    fun rawSignalsAndProfileAreNeverRead() {
        // 이 안의 키는 모르는 키로 세지 않고, 문법만 맞으면 어떤 모양이든 건너뛴다.
        val s = read("""{"semanticSegments":[],"rawSignals":[{"position":{"LatLng":"1°, 2°"}},{"weird":[1,{"a":null}]}],"userLocationProfile":{"frequentPlaces":[{"placeLocation":"1°, 2°"}]}}""")
        assertEquals(0L, s.unknownFields)
        assertEquals(ExportFormat.DEVICE_EXPORT, s.format)
    }

    // ---- 오류 ----

    private fun errorOf(bytes: ByteArray): ExportParseException {
        try {
            ExportReader().read(ByteArrayInputStream(bytes))
        } catch (e: ExportParseException) {
            return e
        }
        fail("오류가 나야 한다")
        throw AssertionError()
    }

    private fun errorOf(json: String) = errorOf(json.toByteArray(Charsets.UTF_8))

    @Test
    fun emptyInputIsAnError() {
        assertEquals(ExportErrorKind.EMPTY, errorOf("").kind)
    }

    @Test
    fun brokenSyntaxIsAnError() {
        for (text in listOf("hello world", "{semanticSegments: []}", """{"semanticSegments":[}""", """{"semanticSegments":[1,]}""", "{'a':1}")) {
            val e = errorOf(text)
            assertTrue("$text -> ${e.kind}", e.kind == ExportErrorKind.SYNTAX || e.kind == ExportErrorKind.TRUNCATED)
        }
    }

    @Test
    fun garbageAfterTheDocumentIsAnError() {
        assertEquals(ExportErrorKind.SYNTAX, errorOf("""{"semanticSegments":[]} trailing""").kind)
        assertEquals(ExportErrorKind.SYNTAX, errorOf("""{"semanticSegments":[]}{"a":1}""").kind)
    }

    @Test
    fun everyTruncationOfASampleIsAnErrorNotACrash() {
        val bytes = fixture("segments-basic")
        // 마지막 줄바꿈 하나를 뗀 것은 문서가 이미 끝난 것이라 제외한다.
        val limit = bytes.size - 1
        var step = 0
        var cut = 1
        while (cut < limit) {
            val e = errorOf(bytes.copyOf(cut))
            assertTrue(e.bytePosition in 0..cut.toLong())
            assertTrue(e.jsonPath.startsWith("$"))
            step++
            cut += 97
        }
        assertTrue(step > 100)
    }

    @Test
    fun truncationErrorReportsAPathAndNeverAValue() {
        val bytes = fixture("segments-minimal")
        val text = String(bytes, Charsets.UTF_8)
        // 두 번째 구간의 좌표 문자열 한가운데에서 자른다.
        val cut = text.indexOf("37.57°") + 3
        val e = errorOf(text.substring(0, cut).toByteArray(Charsets.UTF_8))
        val shown = e.message + " " + e.jsonPath
        assertTrue(e.jsonPath, e.jsonPath.startsWith("\$.semanticSegments[1]"))
        for (secret in listOf("37.", "126.", "SYNTH", "2025", "°")) assertFalse("$secret in $shown", shown.contains(secret))
        assertNull("원인 예외를 잇지 않는다", e.cause)
    }

    /**
     * 값처럼 생긴 키 이름이 오류의 경로에 실리지 않는다 — 끝에서 끝까지(파서 + 오류 만들기) 지키는 시험이다.
     *
     * **`sanitizePath` 를 빼도 이 시험은 통과한다.** 지금 코드는 모르는 키를 `selectName`/`skipName` 으로만 읽고, 그러면 Moshi 가 경로에 이름 대신
     * `null` 을 적기 때문이다(안전망이 하는 일이 없는 것이 정상이다). `sanitizePath` 자체는 [sanitizePathKeepsStructureOnly] 가 따로 지킨다.
     * 이 시험은 그 둘 중 하나라도 깨져 키 이름이 새는 일(예: 나중에 코드가 `nextName()` 으로 이름을 읽게 됨)을 잡는다.
     * 키 이름이 새는 자리를 여러 깊이에 두어 본다.
     */
    @Test
    fun keyNamesThatLookLikeValuesNeverReachTheErrorPath() {
        val secret = "37.5663°, 126.9779°"
        val inputs = listOf(
            """{"semanticSegments":[{"$secret":{"a":""",
            """{"semanticSegments":[{"startTime":"x","visit":{"$secret":1,"topCandidate":{"$secret":{"b":""",
            """{"semanticSegments":[{"activity":{"start":{"latLng":"37.5°, 127.0°","$secret":""",
            """{"semanticSegments":[{"timelinePath":[{"$secret":"v","point":""",
            """{"$secret":{"semanticSegments":[""",
            """{"rawSignals":[{"$secret":[1,""",
        )
        for (input in inputs) {
            val e = errorOf(input)
            val shown = e.jsonPath + " " + e.message
            assertTrue(shown, e.jsonPath.startsWith("\$"))
            for (leak in listOf("37", "126", "°", ",")) assertFalse("$leak in $shown", shown.contains(leak))
        }
    }

    @Test
    fun tooDeeplyNestedInputIsAStructureOrSyntaxError() {
        val deep = "{\"rawSignals\":" + "[".repeat(1000) + "]".repeat(1000) + "}"
        val e = errorOf(deep)
        assertTrue(e.kind == ExportErrorKind.STRUCTURE || e.kind == ExportErrorKind.SYNTAX)
    }

    @Test
    fun streamFailureIsAnIoError() {
        val bad = object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("secret detail 37.5663")
        }
        try {
            ExportReader().read(bad)
            fail()
        } catch (e: ExportParseException) {
            assertEquals(ExportErrorKind.IO, e.kind)
            assertFalse(e.message!!.contains("secret"))
        }
    }

    @Test
    fun sanitizePathKeepsStructureOnly() {
        assertEquals("\$.semanticSegments[12].visit.topCandidate", ExportReader.sanitizePath("\$.semanticSegments[12].visit.topCandidate"))
        assertEquals("\$[3]", ExportReader.sanitizePath("\$[3]"))
        assertEquals("\$.a.?.b", ExportReader.sanitizePath("\$.a.37.b"))
        assertEquals("\$.?", ExportReader.sanitizePath("\$." + "x".repeat(60)))
    }
}
