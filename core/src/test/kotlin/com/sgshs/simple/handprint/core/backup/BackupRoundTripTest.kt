package com.sgshs.simple.handprint.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Random

/** 쓴 것을 읽으면 같다(0.2-plan.md T2). 값은 합성이다. */
class BackupRoundTripTest {
    @Test
    fun everyValueSurvivesAtAnyBatchSize() {
        for (batch in listOf(1, 2, 500)) {
            val (bytes, written) = backupBytes(sample(), batch = batch)
            val (records, manifest) = read(bytes, BackupReader(batchSize = batch))
            assertEquals(sample(), records)
            assertEquals("쓴 쪽과 읽은 쪽의 manifest 가 같다", written, manifest)
        }
    }

    /** data class 의 `==` 는 실수를 비트로 견준다(`-0.0` 과 `0.0` 이 다르다). */
    @Test
    fun hardDoublesComeBackBitForBit() {
        val rnd = Random(7)
        val values = listOf(0.0, -0.0, 1.0, -1.5, 0.1 + 0.2, Double.MIN_VALUE, -Double.MIN_VALUE, Double.MAX_VALUE, 1e300, 123456789012345678.0) +
            List(2000) { java.lang.Double.longBitsToDouble(rnd.nextLong()) }.filter { !it.isNaN() && !it.isInfinite() }
        val activities = values.mapIndexed { i, d ->
            bareActivity().copy(id = "a$i", distanceMeters = d, modeProbability = -d, probability = d / 3)
        }
        val (back, _) = read(backupBytes(Records(activities = activities)).first)
        assertEquals(activities, back.activities)
    }

    @Test
    fun hardStringsAndExtremeNumbersComeBackUnchanged() {
        val strings = listOf(
            "", " ", "한글 장소", "\uD83D\uDEB6\u200D\u2640\uFE0F", "따옴표 \" 역슬래시 \\ 빗금 /", "줄\n바꿈\r\t", "\u0000\u0001\u001f\u007f",
            "\u2028\u2029", "\uFEFF", "짝 없는 \uD800 서로게이트", "뒤집힌 \uDC00\uD800 쌍", "끝이 높은 것 \uDBFF", "\uD800\"\\\n한",
        )
        val places = strings.mapIndexed { i, s ->
            BackupPlace("p$i$s", "g$i$s", Int.MIN_VALUE, Int.MAX_VALUE, s, false, s, s, s, Long.MIN_VALUE, Long.MAX_VALUE, 0)
        }
        val visits = places.mapIndexed { i, p -> bareVisit().copy(id = "v$i", placeRef = p.id, semanticType = strings[i]) }
        val records = Records(places = places, visits = visits)
        val (back, _) = read(backupBytes(records).first)
        assertEquals(records, back)
    }

    @Test
    fun nullsAndDefaultsAreLeftOutOfTheFile() {
        val records = Records(
            imports = listOf(failedImport()),
            places = listOf(barePlace()),
            visits = listOf(bareVisit()),
            activities = listOf(bareActivity()),
        )
        val (bytes, _) = backupBytes(records)
        val text = unzip(bytes).getValue("records.json").toString(Charsets.UTF_8)
        for (absent in listOf("null", "visibility", "locationPrecision", "isSensitive", "deletedAt", "placeRef", "userLabel", "LocalDate", "originalCopyName")) {
            assertFalse(absent, text.contains(absent))
        }
        assertEquals(records, read(bytes).first)
    }

    @Test
    fun aPlaceReferenceThatPointsNowhereIsDroppedOnWrite() {
        val records = Records(places = listOf(barePlace()), visits = listOf(bareVisit().copy(placeRef = "01900000-0000-7000-8000-00000000dead")))
        val (bytes, _) = backupBytes(records)
        assertNull(read(bytes).first.visits.single().placeRef)
    }

    @Test
    fun pathPointsKeepTheirOrderAndUnknownImportsBecomeNull() {
        val points = listOf(
            BackupPathPoint(2000, 2, 2, 0, A2),
            BackupPathPoint(2000, 1, 1, 0, A1),
            BackupPathPoint(1000, 9, 9, 0, "없는 가져오기"),
            BackupPathPoint(1000, 8, 8, 0, null),
        )
        val (bytes, _) = backupBytes(Records(imports = listOf(doneImport(), failedImport()), pathPoints = points))
        val root = parseObject(unzip(bytes).getValue("records.json").toString(Charsets.UTF_8))
        assertEquals(listOf(1L, 0L, -1L, -1L), (root.getValue("pathPoints") as List<*>).map { (it as List<*>)[4] })
        assertEquals(points.map { if (it.lastImportId == "없는 가져오기") it.copy(lastImportId = null) else it }, read(bytes).first.pathPoints)
    }

    @Test
    fun anEmptyBackupHasAllFiveArraysAndNoRange() {
        val (bytes, manifest) = backupBytes(Records())
        val entries = unzip(bytes)
        assertEquals(
            """{"imports":[],"places":[],"visits":[],"activities":[],"pathPoints":[]}""",
            entries.getValue("records.json").toString(Charsets.UTF_8),
        )
        assertNull(manifest.range)
        assertFalse(entries.getValue("manifest.json").toString(Charsets.UTF_8).contains("range"))
        assertEquals(BackupCounts(0, 0, 0, 0, 0), manifest.counts)
        assertEquals(Records(), read(bytes).first)
    }

    @Test
    fun theRangeCoversDeletedAndReversedSpans() {
        val records = Records(
            visits = listOf(bareVisit().copy(startUtcMs = 500, endUtcMs = 100, deletedAt = 1)),
            activities = listOf(bareActivity().copy(startUtcMs = 300, endUtcMs = 900)),
        )
        assertEquals(BackupRange(100, 900), backupBytes(records).second.range)
    }

    @Test
    fun theSinkReceivesOneKindAfterAnotherInBatches() {
        val points = List(1203) { BackupPathPoint(it.toLong(), it, -it, 0, A1) }
        val records = sample().copy(pathPoints = points)
        val sink = Collecting()
        withTempFile(backupBytes(records).first) { BackupReader(batchSize = 500).read(it, sink) }
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2, 3 to 2, 4 to 500, 4 to 500, 4 to 203), sink.calls)
        assertEquals(records, sink.records())
    }

    @Test
    fun readingTheManifestAloneDoesNotTouchTheRecords() {
        val (bytes, written) = backupBytes(sample())
        withTempFile(bytes) { assertEquals(written, BackupReader().readManifest(it)) }
        val badRecords = zipOf("records.json" to "이건 JSON 이 아니다".toByteArray(), "manifest.json" to unzip(bytes).getValue("manifest.json"))
        withTempFile(badRecords) { assertEquals(written, BackupReader().readManifest(it)) }
        assertFails(BackupErrorKind.BROKEN, badRecords)
    }

    // ---- 같은 번호의 모르는 것은 건너뛴다 ----

    @Test
    fun unknownKeysAndEntriesAreSkipped() {
        var text = sampleRecordsText()
        text = text.replaceFirst("{\"imports\"", """{"stories":[{"a":[1,2,{"b":null}]},"x"],"imports"""")
        text = text.replace("\"pathPoints\":[[", "\"photos\":{\"n\":1.5},\"pathPoints\":[[")
        text = text.replace("{\"id\":", "{\"newColumn\":{\"deep\":[true,false]},\"id\":")
        text = text.replace(",1269779000,540,0]", ",1269779000,540,0,\"더 붙은 값\",[1]]")
        text = text.dropLast(1) + ",\"later\":\"뒤에 붙은 것\"}"
        assertTrue("고친 곳이 다 들어갔다", listOf("stories", "photos", "newColumn", "더 붙은 값", "later").all { it in text })
        val data = text.toByteArray()
        val manifest = manifestText(data, extra = ""","future":{"a":[1]},"note":"x"""")
        val bytes = zipOf(
            "photos/1.bin" to ByteArray(100),
            "records.json" to data,
            "manifest.json" to manifest.toByteArray(),
            "stories.json" to "[]".toByteArray(),
        )
        assertEquals(sample(), read(bytes).first)
    }

    /** 흘려보내는 값은 기록 상한보다 커도 된다(메모리에 담지 않는다). */
    @Test
    fun aHugeUnknownValueIsStreamedPast() {
        val huge = "x".repeat((BackupReader.MAX_RECORD_BYTES * 2).toInt())
        val text = sampleRecordsText().replaceFirst("{\"imports\"", "{\"thumbnails\":[\"$huge\"],\"imports\"")
        assertEquals(sample(), read(craft(text)).first)
    }

    @Test
    fun explicitNullsAreReadAsAbsent() {
        val root = parseObject(sampleRecordsText())

        @Suppress("UNCHECKED_CAST")
        val visit = (root.getValue("visits") as List<LinkedHashMap<String, Any?>>)[1]
        for (k in listOf("placeRef", "semanticType", "probability", "visibility", "locationPrecision", "deletedAt")) visit[k] = null
        assertEquals(sample(), read(craft(toJson(root))).first)
    }

    // ---- 쓰는 쪽의 약속 ----

    @Test
    fun theWriterDoesNotCloseTheStream() {
        var closed = false
        val out = object : ByteArrayOutputStream() {
            override fun close() {
                closed = true
            }
        }
        BackupWriter().write(out, HEADER) { all(sample()) }
        assertFalse(closed)
        assertEquals(sample(), read(out.toByteArray()).first)
    }

    @Test
    fun kindsMustBeWrittenInOrder() {
        val wrong: List<BackupRecordWriter.() -> Unit> = listOf(
            { places(listOf(barePlace())); imports(listOf(doneImport())) },
            { pathPoints(emptyList()); visits(listOf(bareVisit())) },
            { activities(listOf(bareActivity())); visits(listOf(bareVisit())) },
        )
        for (block in wrong) {
            try {
                BackupWriter().write(ByteArrayOutputStream(), HEADER, records = block)
                fail("순서가 틀렸다")
            } catch (e: IllegalStateException) {
                // 기대한 것
            }
        }
    }

    @Test
    fun theRecordWriterCannotBeUsedAfterTheBlock() {
        var leaked: BackupRecordWriter? = null
        BackupWriter().write(ByteArrayOutputStream(), HEADER) { leaked = this }
        try {
            leaked!!.pathPoints(emptyList())
            fail("끝난 뒤에는 쓸 수 없다")
        } catch (e: IllegalStateException) {
            // 기대한 것
        }
    }

    @Test
    fun aNumberThatCannotBeWrittenFailsTheWholeBackup() {
        for (d in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val bad = listOf(
                Records(visits = listOf(bareVisit().copy(probability = d))),
                Records(visits = listOf(bareVisit().copy(candidateProbability = d))),
                Records(activities = listOf(bareActivity().copy(distanceMeters = d))),
                Records(activities = listOf(bareActivity().copy(modeProbability = d))),
                Records(activities = listOf(bareActivity().copy(probability = d))),
            )
            for (records in bad) {
                val out = ByteArrayOutputStream()
                assertThrowsKind(BackupErrorKind.BROKEN) { BackupWriter().write(out, HEADER) { all(records) } }
                // 반쯤 쓴 것에 끝 목록을 붙이지 않는다: 열리지 않는 파일이어야 한다.
                assertFails(BackupErrorKind.BROKEN, out.toByteArray(), "반쯤 쓴 파일")
            }
        }
    }

    /** [limit] 바이트까지만 받고 그다음부터 실패하는 저장 공간. */
    private class FullDisk(private var limit: Int) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            limit -= len
            if (limit < 0) throw IOException("/secret/path: No space left on device")
        }
    }

    @Test
    fun aWriteFailureAnywhereBecomesAnIoErrorWithoutTheLibraryMessage() {
        val records = sample().copy(pathPoints = randomPoints(20_000))
        val size = backupBytes(records).first.size
        for (limit in listOf(0, 1, 100, size / 2, size - 100, size - 1)) {
            assertThrowsKind(BackupErrorKind.IO, "limit=$limit") { BackupWriter().write(FullDisk(limit), HEADER) { all(records) } }
        }
    }

    @Test
    fun exceptionsFromTheBlockPassThroughUnchanged() {
        for (mine in listOf<Exception>(IOException("호출한 쪽"), IllegalArgumentException("호출한 쪽"))) {
            try {
                BackupWriter().write(ByteArrayOutputStream(), HEADER) { throw mine }
                fail("던져야 한다")
            } catch (e: Exception) {
                assertTrue(e === mine)
            }
        }
    }

    @Test
    fun writingCanBeCancelled() {
        for (stopAfter in listOf(0, 1, 3, 8)) {
            var checks = 0
            val out = ByteArrayOutputStream()
            try {
                BackupWriter().write(out, HEADER, isCancelled = { checks++ >= stopAfter }) {
                    all(sample().copy(pathPoints = randomPoints(3000)), batch = 1000)
                }
                fail("취소돼야 한다: $stopAfter")
            } catch (e: BackupCancelledException) {
                if (out.size() > 0) assertFails(BackupErrorKind.BROKEN, out.toByteArray(), "취소한 파일")
            }
        }
        // 한 묶음이 아무리 커도 그 안에서 본다.
        var checks = 0
        var seen = 0L
        try {
            BackupWriter().write(ByteArrayOutputStream(), HEADER, progress = { n, _ -> seen = n }, isCancelled = { checks++ >= 4 }) {
                pathPoints(randomPoints(100_000))
            }
            fail("취소돼야 한다")
        } catch (e: BackupCancelledException) {
            assertTrue("$seen", seen in 500..2000)
        }
    }

    @Test
    fun progressOnlyGoesUpAndEndsAtTheTotal() {
        val records = sample().copy(pathPoints = randomPoints(2345))
        val total = 2 + 2 + 2 + 2 + 2345L
        val wrote = ArrayList<Long>()
        val out = ByteArrayOutputStream()
        BackupWriter().write(out, HEADER, progress = { done, all ->
            assertNull(all)
            wrote += done
        }) { all(records, batch = 700) }
        assertEquals(wrote.sorted(), wrote)
        assertEquals(total, wrote.last())
        assertTrue("$wrote", wrote.size >= 4)

        val readDone = ArrayList<Long>()
        withTempFile(out.toByteArray()) { f ->
            BackupReader().read(f, progress = { done, all ->
                assertEquals(total, all)
                readDone += done
            })
        }
        assertEquals(readDone.sorted(), readDone)
        assertEquals(total, readDone.last())
        assertTrue("$readDone", readDone.size >= 5)
    }

    @Test
    fun theWriterRefusesToMakeAFileItCouldNotReadBack() {
        assertThrowsKind(BackupErrorKind.TOO_LARGE) {
            BackupWriter(maxBytes = 1000).write(ByteArrayOutputStream(), HEADER) { all(sample()) }
        }
    }

    @Test
    fun toStringNeverCarriesValues() {
        val (_, manifest) = backupBytes(sample())
        val r = sample()
        val all = listOf<Any>(HEADER, manifest, manifest.range!!) + r.imports + r.places + r.visits + r.activities + r.pathPoints
        for (o in all) {
            val s = o.toString()
            for (secret in listOf("SYNTH", "3756", "12697", "174139", "174140", "1798156", "합성", "0000000000", manifest.recordsSha256)) {
                assertFalse("$s 에 $secret", s.contains(secret))
            }
        }
    }
}

internal fun randomPoints(n: Int): List<BackupPathPoint> {
    val rnd = Random(11)
    return List(n) { BackupPathPoint(it * 60_000L, rnd.nextInt(), rnd.nextInt(), 540, A1) }
}
