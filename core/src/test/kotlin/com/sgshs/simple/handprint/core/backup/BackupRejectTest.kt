package com.sgshs.simple.handprint.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 나쁜 파일은 각각 맞는 오류로 끝난다(0.2-plan.md 「온전한지 보는 순서」). */
class BackupRejectTest {
    private val good = backupBytes(sample().copy(pathPoints = randomPoints(3000))).first
    private val goodSample = backupBytes(sample()).first

    private fun records(bytes: ByteArray) = unzip(bytes).getValue("records.json")
    private fun manifest(bytes: ByteArray) = unzip(bytes).getValue("manifest.json")
    private fun zipWithManifest(text: String) = zipOf("records.json" to records(goodSample), "manifest.json" to text.toByteArray())

    @Test
    fun theHandMadeFilesOfTheseTestsAreAcceptedWhenNothingIsWrong() {
        assertEquals(sample(), read(craft(sampleRecordsText())).first)
        assertEquals(sample(), read(zipWithManifest(manifestText(records(goodSample)))).first)
        assertEquals(sample(), read(craft(toJson(parseObject(sampleRecordsText())))).first)
    }

    @Test
    fun aTruncatedFileIsBroken() {
        for (cut in listOf(good.size - 1, good.size - 22, good.size - 100, good.size / 2, 100, 31, 4, 0)) {
            assertFails(BackupErrorKind.BROKEN, good.copyOf(cut), "앞 $cut 바이트만")
        }
    }

    @Test
    fun aFileWithAPieceMissingInTheMiddleIsBroken() {
        val from = good.size / 3
        for (length in listOf(1, 4096)) {
            assertFails(BackupErrorKind.BROKEN, good.copyOf(from) + good.copyOfRange(from + length, good.size), "가운데 $length 바이트 빠짐")
        }
    }

    /** ZIP 은 멀쩡하고 내용만 한 글자 다르다: 해시만이 잡는다. */
    @Test
    fun oneChangedByteInTheRecordsIsBrokenByTheHash() {
        val data = records(goodSample)
        val text = data.toString(Charsets.UTF_8)
        val changed = text.replaceFirst("375663000", "375663001").toByteArray()
        assertEquals(data.size, changed.size)
        assertFails(BackupErrorKind.BROKEN, zipOf("records.json" to changed, "manifest.json" to manifest(goodSample)))
    }

    /** 파일의 압축 데이터 한 바이트를 뒤집는다. 내용이 그대로인 자리(안 쓰는 비트)가 아니면 모두 걸린다. */
    @Test
    fun aFlippedByteInTheCompressedRecordsIsBroken() {
        val header = ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN)
        val start = 30 + header.getShort(26) + header.getShort(28)
        val length = withTempFile(good) { f -> ZipFile(f).use { it.getEntry("records.json").compressedSize.toInt() } }
        val original = read(good).first
        var rejected = 0
        val positions = (0 until length step maxOf(1, length / 200)).map { start + it }
        for (at in positions) {
            val bad = good.clone()
            bad[at] = (bad[at].toInt() xor 0x55).toByte()
            try {
                assertEquals("걸리지 않았으면 내용이 같아야 한다 (자리 $at)", original, read(bad).first)
            } catch (e: BackupException) {
                assertEquals("자리 $at", BackupErrorKind.BROKEN, e.kind)
                rejected++
            }
        }
        assertTrue("$rejected / ${positions.size}", rejected > positions.size * 9 / 10)
    }

    @Test
    fun countsThatDoNotMatchAreBroken() {
        val data = records(goodSample)
        val c = SAMPLE_COUNTS
        val wrong = listOf(
            c.copy(imports = 1), c.copy(places = 3), c.copy(visits = 1), c.copy(activities = 3), c.copy(pathPoints = 4), c.copy(pathPoints = 0),
        )
        for (counts in wrong) assertFails(BackupErrorKind.BROKEN, zipWithManifest(manifestText(data, counts)), "$counts")
    }

    @Test
    fun aDeclaredSizeOrHashThatDoesNotMatchIsBroken() {
        val data = records(goodSample)
        for (bytes in listOf(data.size - 1L, data.size + 1L, 0L)) {
            assertFails(BackupErrorKind.BROKEN, zipWithManifest(manifestText(data, bytes = bytes)), "bytes=$bytes")
        }
        assertFails(BackupErrorKind.BROKEN, zipWithManifest(manifestText(data, sha256 = "0".repeat(64))))
        assertEquals(sample(), read(zipWithManifest(manifestText(data, sha256 = sha(data).uppercase()))).first)
    }

    // ---- 우리 파일이 아닌 것 ----

    @Test
    fun anEmptyZipAndOtherZipsAreNotOurs() {
        val empty = ByteArrayOutputStream().also { ZipOutputStream(it).close() }.toByteArray()
        assertFails(BackupErrorKind.NOT_OURS, empty, "빈 ZIP")
        assertFails(BackupErrorKind.NOT_OURS, zipOf("hello.txt" to "hi".toByteArray()), "다른 ZIP")
        assertFails(BackupErrorKind.NOT_OURS, zipOf("records.json" to records(goodSample)), "manifest 없음")
        assertFails(BackupErrorKind.NOT_OURS, zipOf("dir/manifest.json" to manifest(goodSample)), "다른 자리의 manifest")
    }

    @Test
    fun aForeignOrUnreadableManifestIsNotOurs() {
        val data = records(goodSample)
        val foreign = listOf(
            manifestText(data, format = "com.example.other"),
            manifestText(data, format = BackupFormat.FORMAT_ID.uppercase()),
            """{"schemaVersion":1}""",
            """{"format":1,"schemaVersion":1}""",
            """{"name":"web extension","manifest_version":3}""",
            "[]",
            "",
            "Manifest-Version: 1.0",
            manifestText(data) + "{}",
            manifestText(data).dropLast(1),
        )
        for (text in foreign) assertFails(BackupErrorKind.NOT_OURS, zipWithManifest(text), text.take(40))
    }

    @Test
    fun theManifestLimitIsExactlySixtyFourKibibytes() {
        val data = records(goodSample)
        fun sized(n: Int): ByteArray {
            val base = manifestText(data, extra = ""","pad":""""")
            val text = manifestText(data, extra = ""","pad":"${"a".repeat(n - base.length)}"""")
            assertEquals(n, text.toByteArray().size)
            return zipWithManifest(text)
        }
        assertEquals(sample(), read(sized(64 * 1024)).first)
        assertFails(BackupErrorKind.NOT_OURS, sized(64 * 1024 + 1), "64KiB + 1")
        assertFails(BackupErrorKind.NOT_OURS, sized(65 * 1024), "65KiB")
    }

    // ---- 형식 번호 ----

    @Test
    fun aNewerFormatNumberIsReportedBeforeAnythingElseIsChecked() {
        val data = records(goodSample)
        assertFails(BackupErrorKind.TOO_NEW, zipWithManifest(manifestText(data, version = "2")))
        // 새 형식은 나머지 모양이 달라도, 기록이 엉망이어도 「업데이트」다.
        val strange = """{"format":"${BackupFormat.FORMAT_ID}","counts":"?","schemaVersion":2}"""
        assertFails(BackupErrorKind.TOO_NEW, zipOf("manifest.json" to strange.toByteArray()))
        assertFails(BackupErrorKind.TOO_NEW, zipOf("records.json" to "??".toByteArray(), "manifest.json" to strange.toByteArray()))
        for (v in listOf("99999999999999999999", "1e9")) assertFails(BackupErrorKind.TOO_NEW, zipWithManifest(manifestText(data, version = v)), v)
        withTempFile(zipWithManifest(manifestText(data, version = "2"))) { f ->
            assertThrowsKind(BackupErrorKind.TOO_NEW) { BackupReader().readManifest(f) }
        }
    }

    @Test
    fun anImpossibleFormatNumberIsBroken() {
        val data = records(goodSample)
        for (v in listOf("0", "-1", "\"1\"", "null", "true")) {
            assertFails(BackupErrorKind.BROKEN, zipWithManifest(manifestText(data, version = v)), v)
        }
        val missing = manifestText(data).replace("\"schemaVersion\":1,", "")
        assertFails(BackupErrorKind.BROKEN, zipWithManifest(missing), "번호 없음")
    }

    @Test
    fun aManifestMissingARequiredFieldIsBroken() {
        val full = manifestText(records(goodSample), extra = ""","range":{"startUtcMs":1,"endUtcMs":2}""")
        for (key in listOf("createdAtUtcMs", "records", "sha256", "bytes", "counts", "imports", "places", "visits", "activities", "pathPoints", "startUtcMs")) {
            val without = full.replace("\"$key\":", "\"x_$key\":")
            assertFails(BackupErrorKind.BROKEN, zipWithManifest(without), key)
        }
        assertFails(BackupErrorKind.BROKEN, zipWithManifest(full.replace("1798156800000", "\"1798156800000\"")), "글자로 적은 시각")
        assertFails(BackupErrorKind.BROKEN, zipWithManifest(full.replace("\"visits\":2", "\"visits\":-2")), "음수 건수")
    }

    @Test
    fun aFileWithoutRecordsIsBroken() {
        assertFails(BackupErrorKind.BROKEN, zipOf("manifest.json" to manifest(goodSample)))
    }

    /** ZIP 은 CRC 를 스스로 보지 않고 manifest 에는 해시가 없다. 여기서 견주지 않으면 바뀐 값이 그대로 나간다. */
    @Test
    fun aManifestThatDoesNotMatchItsCrcIsBroken() {
        val data = records(goodSample)
        val text = manifestText(data).toByteArray()
        val stored = ByteArrayOutputStream()
        ZipOutputStream(stored).use { zip ->
            zip.putNextEntry(ZipEntry("records.json"))
            zip.write(data)
            zip.closeEntry()
            // 압축 없이 담아 manifest 의 글자를 파일에서 바로 고친다.
            zip.putNextEntry(ZipEntry("manifest.json").apply {
                method = ZipEntry.STORED
                size = text.size.toLong()
                crc = CRC32().apply { update(text) }.value
            })
            zip.write(text)
            zip.closeEntry()
        }
        val bytes = stored.toByteArray()
        assertEquals(sample(), read(bytes).first)
        for ((from, to) in listOf("1798156800000" to "1798156800001", "\"format\"" to "\"formaT\"", "\"schemaVersion\":1" to "\"schemaVersion\":2")) {
            val at = String(bytes, Charsets.ISO_8859_1).indexOf(from)
            assertTrue(from, at > 0)
            val bad = bytes.clone()
            to.toByteArray().copyInto(bad, at)
            assertFails(BackupErrorKind.BROKEN, bad, to)
            withTempFile(bad) { f -> assertThrowsKind(BackupErrorKind.BROKEN, to) { BackupReader().readManifest(f) } }
        }
    }

    // ---- records.json 의 모양 ----

    private fun craftRoot(change: (LinkedHashMap<String, Any?>) -> Any?): ByteArray {
        val root = parseObject(sampleRecordsText())
        return craft(toJson(change(root)))
    }

    @Test
    fun theArraysMustAllBeThereInOrder() {
        val keys = listOf("imports", "places", "visits", "activities", "pathPoints")
        for (i in 0 until keys.size - 1) {
            val order = keys.toMutableList().also { java.util.Collections.swap(it, i, i + 1) }
            assertFails(BackupErrorKind.BROKEN, craftRoot { root -> order.associateWith { root[it] } }, "$order")
        }
        for (k in keys) {
            assertFails(BackupErrorKind.BROKEN, craftRoot { it - k }, "$k 없음")
            assertFails(BackupErrorKind.BROKEN, craftRoot { it.apply { put(k, null) } }, "$k 가 null")
            assertFails(BackupErrorKind.BROKEN, craftRoot { it.apply { put(k, LinkedHashMap<String, Any?>()) } }, "$k 가 객체")
        }
        val text = sampleRecordsText()
        assertFails(BackupErrorKind.BROKEN, craft(text.dropLast(1) + ",\"imports\":[]}"), "두 번")
        assertFails(BackupErrorKind.BROKEN, craft(text.dropLast(1)), "닫히지 않음")
        assertFails(BackupErrorKind.BROKEN, craft("$text{}"), "뒤에 더 있음")
        assertFails(BackupErrorKind.BROKEN, craft("$text x"), "뒤에 글자")
        assertFails(BackupErrorKind.BROKEN, craft("[]"), "객체가 아님")
        assertFails(BackupErrorKind.BROKEN, craft(""), "비어 있음")
    }

    @Test
    fun aPlaceReferenceThatIsNotInPlacesIsBroken() {
        val text = sampleRecordsText()
        val bad = text.replace("\"placeRef\":\"01900000-0000-7000-8000-0000000000b1\"", "\"placeRef\":\"01900000-0000-7000-8000-0000000000b9\"")
        assertTrue(bad != text)
        assertFails(BackupErrorKind.BROKEN, craft(bad))
    }

    private val arrays = mapOf("imports" to "import_record", "places" to "place", "visits" to "visit", "activities" to "activity")

    /** 첫 행에서 [column] 을 [change] 한 파일. */
    private fun craftRow(array: String, column: String, change: (LinkedHashMap<String, Any?>) -> Unit) = craftRoot { root ->
        @Suppress("UNCHECKED_CAST")
        val row = (root.getValue(array) as List<LinkedHashMap<String, Any?>>).first()
        assertTrue("$array.$column 이 표본에 있다", column in row)
        change(row)
        root
    }

    /**
     * **검사는 DB 보다 엄하지 않고, 필수 값은 빠뜨리지 않는다.** 1.json 의 NOT NULL 열이 없으면 거절하고, NULL 이 되는 열과
     * 기본값을 생략하는 열은 없어도 읽는다.
     */
    @Test
    fun exactlyTheNotNullColumnsAreRequired() {
        val defaulted = setOf("visibility", "locationPrecision", "isSensitive")
        val schema = schemaColumns()
        var required = 0
        var optional = 0
        for ((array, table) in arrays) {
            for (column in BackupColumns.FILE.getValue(table)) {
                val without = craftRow(array, column) { it.remove(column) }
                val nulled = craftRow(array, column) { it[column] = null }
                if (schema.getValue(table).getValue(column) && column !in defaulted) {
                    required++
                    assertFails(BackupErrorKind.BROKEN, without, "$table.$column 없음")
                    assertFails(BackupErrorKind.BROKEN, nulled, "$table.$column null")
                } else {
                    optional++
                    // 장소 id 처럼 다른 행이 가리키는 것은 여기에 없다(모두 NOT NULL).
                    read(without)
                    read(nulled)
                }
            }
        }
        assertEquals(85, required + optional)
        assertTrue("$required $optional", required > 40 && optional > 25)
    }

    @Test
    fun aValueOfTheWrongTypeIsBroken() {
        for ((array, table) in arrays) {
            for (column in BackupColumns.FILE.getValue(table)) {
                val value = (parseObject(sampleRecordsText()).getValue(array) as List<*>).first().let { (it as Map<*, *>)[column] }
                val wrong: List<Any> = when (value) {
                    is String -> listOf(1L, true, emptyList<Any>())
                    is Long -> listOf("1", true, emptyList<Any>())
                    is Double -> listOf("0.5", true)
                    is Boolean -> listOf("true", 1L)
                    else -> error("표본에 값이 있어야 한다: $table.$column")
                }
                for (w in wrong) assertFails(BackupErrorKind.BROKEN, craftRow(array, column) { it[column] = w }, "$table.$column=$w")
            }
        }
    }

    @Test
    fun numbersOutOfTheColumnTypeAreBroken() {
        assertFails(BackupErrorKind.BROKEN, craftRow("visits", "latE7") { it["latE7"] = 2147483648L })
        assertFails(BackupErrorKind.BROKEN, craftRow("visits", "latE7") { it["latE7"] = 1.5 })
        assertFails(BackupErrorKind.BROKEN, craftRow("visits", "startUtcMs") { it["startUtcMs"] = 1.5 })
        val text = sampleRecordsText()
        assertFails(BackupErrorKind.BROKEN, craft(text.replaceFirst("\"probability\":0.9", "\"probability\":1e999")))
        assertFails(BackupErrorKind.BROKEN, craft(text.replaceFirst("\"probability\":0.9", "\"probability\":NaN")))
    }

    @Test
    fun aMalformedPathPointIsBroken() {
        fun point(p: Any?) = craftRoot { root ->
            root["pathPoints"] = (root.getValue("pathPoints") as List<*>).drop(1) + listOf(p)
            root
        }
        assertEquals(3, read(point(listOf(1L, 2L, 3L, 4L, 1L))).first.pathPoints.size)
        val bad = listOf(
            emptyList<Any>(), listOf(1L, 2L, 3L, 4L), listOf("1", 2L, 3L, 4L, 0L), listOf(1L, null, 3L, 4L, 0L), listOf(1L, 2L, 3L, 4.5, 0L),
            listOf(1L, 2L, 3000000000L, 4L, 0L), listOf(1L, 2L, 3L, 4L, 2L), listOf(1L, 2L, 3L, 4L, -2L), listOf(1L, 2L, 3L, 4L, 4294967296L),
            LinkedHashMap<String, Any?>(), null, 1L,
        )
        for (p in bad) assertFails(BackupErrorKind.BROKEN, point(p), "$p")
    }

    // ---- 상한 ----

    /** 압축하면 작지만 풀면 크다. */
    private fun inflating(): ByteArray = backupBytes(Records(places = List(2000) { barePlace().copy(id = "p$it", userLabel = "a".repeat(500)) })).first

    @Test
    fun aFileThatUnpacksOverTheLimitIsTooLarge() {
        val bytes = inflating()
        val unpacked = records(bytes).size
        assertTrue("압축된 파일은 상한 안이다: ${bytes.size}", bytes.size < 100_000 && unpacked > 1_000_000)
        assertFails(BackupErrorKind.TOO_LARGE, bytes, "푼 크기", BackupReader(maxBytes = 100_000))
        assertFails(BackupErrorKind.TOO_LARGE, bytes, "1 바이트 넘음", BackupReader(maxBytes = unpacked - 1L))
        read(bytes, BackupReader(maxBytes = unpacked.toLong()))
    }

    /** 작다고 적고 크게 풀리는 파일: 적힌 크기를 넘는 곳에서 멈춘다. 끝까지 풀지 않는다. */
    @Test
    fun aManifestThatUnderstatesTheSizeStopsTheReadEarly() {
        val bytes = inflating()
        val data = records(bytes)
        val lying = zipOf(
            "records.json" to data,
            "manifest.json" to manifestText(data, BackupCounts(0, 2000, 0, 0, 0), bytes = 20_000).toByteArray(),
        )
        var delivered = 0
        withTempFile(lying) { f ->
            assertThrowsKind(BackupErrorKind.BROKEN) {
                BackupReader(batchSize = 1).read(f, object : BackupSink {
                    override fun onPlaces(batch: List<BackupPlace>) {
                        delivered += batch.size
                    }
                })
            }
        }
        assertTrue("$delivered", delivered < 100)
    }

    @Test
    fun aFileOverTheLimitIsTooLargeWithoutOpeningIt() {
        assertFails(BackupErrorKind.TOO_LARGE, good, "파일 크기", BackupReader(maxBytes = good.size - 1L))
        assertFails(BackupErrorKind.TOO_LARGE, ByteArray(2000), "ZIP 도 아닌 큰 파일", BackupReader(maxBytes = 1000))
    }

    /** 라이브러리가 값 하나를 통째로 담으므로 기록 하나의 크기를 막는다. */
    @Test
    fun aSingleRecordTooBigToHoldIsBroken() {
        val ok = Records(places = listOf(barePlace().copy(userLabel = "a".repeat(1 shl 20))))
        assertEquals(ok, read(backupBytes(ok).first).first)
        val huge = Records(places = listOf(barePlace().copy(userLabel = "a".repeat(BackupReader.MAX_RECORD_BYTES.toInt() + 100_000))))
        assertFails(BackupErrorKind.BROKEN, backupBytes(huge).first)
        val key = "k".repeat(BackupReader.MAX_RECORD_BYTES.toInt() + 100_000)
        assertFails(BackupErrorKind.BROKEN, craft(sampleRecordsText().replaceFirst("{\"imports\"", "{\"$key\":1,\"imports\"")), "긴 키")
    }

    /** 모르는 값을 흘려보낸 것으로 기록의 상한이 새로 시작되지 않는다. 그러면 한 기록이 큰 값을 여러 개 붙든다. */
    @Test
    fun unknownKeysBetweenValuesDoNotRaiseTheRecordLimit() {
        val part = "a".repeat(BackupReader.MAX_RECORD_BYTES.toInt() * 5 / 8)
        val place = barePlace().copy(userLabel = part, sigunguCode = part)
        val text = unzip(backupBytes(Records(places = listOf(place))).first).getValue("records.json").toString(Charsets.UTF_8)
        val changed = text.replaceFirst("\"sigunguCode\":", "\"zz\":1,\"sigunguCode\":")
        assertTrue(changed != text)
        assertFails(BackupErrorKind.BROKEN, craft(changed, BackupCounts(0, 1, 0, 0, 0)))
    }

    /** 숫자와 `:` 뒤의 공백은 흘려보내기 전에 통째로 메모리에 담긴다. 모르는 키의 것이어도 상한을 본다. */
    @Test
    fun anEndlessUnknownNumberOrGapIsBroken() {
        val long = BackupReader.MAX_RECORD_BYTES.toInt() + 100_000
        val text = sampleRecordsText()
        for (value in listOf("1".repeat(long), " ".repeat(long) + "1")) {
            assertFails(BackupErrorKind.BROKEN, craft(text.replaceFirst("{\"imports\"", "{\"zz\":$value,\"imports\"")), "최상위")
            assertFails(BackupErrorKind.BROKEN, craft(text.replaceFirst("\"latE7\":", "\"zz\":$value,\"latE7\":")), "기록 안")
            assertFails(BackupErrorKind.BROKEN, craft(text.replaceFirst(",540,0]", ",540,0,$value]")), "경로 점 뒤")
        }
    }

    // ---- 숫자 ----

    /** 값이 1 이지만 [length] 글자인 표기. */
    private fun one(length: Int) = "1." + "0".repeat(length - 2)

    @Test
    fun aWholeNumberLongerThanTheLimitIsBroken() {
        val text = sampleRecordsText()
        val longColumns = listOf(
            "\"startedAt\":1741400000000" to "\"startedAt\":${one(65)}",
            "\"sizeBytes\":2048" to "\"sizeBytes\":${one(65)}",
            "\"startUtcMs\":1741392000000" to "\"startUtcMs\":${one(65)}",
            "[1741395660000,375663000" to "[${one(65)},375663000",
            ",540,0]" to ",540,0.${"0".repeat(63)}]",
        )
        for ((from, to) in longColumns) {
            val changed = text.replaceFirst(from, to)
            assertTrue(from, changed != text)
            assertFails(BackupErrorKind.BROKEN, craft(changed), to)
        }
    }

    /** 상한 안에서는 값이 정수인 다른 표기도 전처럼 받는다. */
    @Test
    fun otherNotationsOfAWholeNumberAreStillRead() {
        val text = sampleRecordsText()
        for ((written, value) in listOf(
            "1.0" to 1L, "1e3" to 1000L, "1.5E+3" to 1500L, "-0" to 0L, "2000e-3" to 2L, one(64) to 1L,
            "9223372036854775807" to Long.MAX_VALUE, "-9223372036854775808" to Long.MIN_VALUE,
        )) {
            val changed = text.replaceFirst("\"sizeBytes\":2048", "\"sizeBytes\":$written")
            assertTrue(changed != text)
            assertEquals(written, value, read(craft(changed)).first.imports.first().sizeBytes)
        }
        for (written in listOf("1e999999999", "1e-999999999", "9223372036854775808", "0.5")) {
            assertFails(BackupErrorKind.BROKEN, craft(text.replaceFirst("\"sizeBytes\":2048", "\"sizeBytes\":$written")), written)
        }
    }

    // ---- 긴 id ----

    /** 가져오기 id 는 경로 점이 가리키므로 끝까지 담는다. 긴 것의 합이 끝없이 늘지 않게 막는다. */
    @Test
    fun tooManyLongImportIdsAreBroken() {
        val long = "a".repeat(3_000_000)
        fun imports(n: Int) = Records(imports = List(n) { doneImport().copy(id = "i$it-$long") })
        assertEquals(imports(2), read(backupBytes(imports(2)).first).first)
        assertFails(BackupErrorKind.BROKEN, backupBytes(imports(3)).first)
    }

    // ---- 파일이 아닌 것 ----

    @Test
    fun aMissingFileOrADirectoryIsAnIoError() {
        val dir = File(System.getProperty("java.io.tmpdir"))
        for (f in listOf(File(dir, "없는-파일-${System.nanoTime()}.handprint"), dir)) {
            assertThrowsKind(BackupErrorKind.IO) { BackupReader().read(f) }
            assertThrowsKind(BackupErrorKind.IO) { BackupReader().readManifest(f) }
        }
    }

    @Test
    fun somethingThatIsNotAZipIsBroken() {
        assertFails(BackupErrorKind.BROKEN, """{"semanticSegments":[]}""".toByteArray())
        assertFails(BackupErrorKind.BROKEN, byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(200))
    }

    // ---- 호출한 쪽 ----

    /** 받는 쪽·진행률·취소 확인에서 던진 것은 「파일이 깨졌다」로 바뀌지 않고 그대로 나온다. */
    @Test
    fun exceptionsFromTheCallerPassThroughUnchanged() {
        val mine = listOf<Throwable>(
            IOException("x"), IllegalStateException("x"), java.io.EOFException(), java.util.zip.ZipException("x"),
            BackupException(BackupErrorKind.BROKEN), AssertionError("x"),
        )
        withTempFile(good) { f ->
            for (t in mine) {
                val sink = object : BackupSink {
                    override fun onPathPoints(batch: List<BackupPathPoint>) = throw t
                }
                for (call in listOf<() -> Unit>(
                    { BackupReader().read(f, sink) },
                    { BackupReader().read(f, progress = { _, _ -> throw t }) },
                )) {
                    try {
                        call()
                        fail("던져야 한다")
                    } catch (e: Throwable) {
                        assertTrue("$t → $e", e === t)
                    }
                }
                var checks = 0
                try {
                    BackupReader().read(f, isCancelled = { if (++checks > 2) throw t else false })
                    fail("던져야 한다")
                } catch (e: Throwable) {
                    assertTrue("$t → $e", e === t)
                }
            }
        }
    }

    @Test
    fun readingCanBeCancelledAtAnyPointIncludingTheLast() {
        withTempFile(good) { f ->
            var total = 0
            BackupReader().read(f, isCancelled = { total++; false })
            assertTrue("$total", total > 3)
            // 처음, 가운데, 마지막 확인(모든 묶음을 넘긴 뒤)에서.
            for (stopAt in listOf(1, 2, total / 2, total)) {
                var checks = 0
                try {
                    BackupReader().read(f, isCancelled = { ++checks >= stopAt })
                    fail("취소돼야 한다: $stopAt / $total")
                } catch (e: BackupCancelledException) {
                    // 기대한 것
                }
            }
        }
    }

    /** 검사가 다 끝난 뒤의 마지막 진행률에서 눌러도 「정상으로 읽음」이 되지 않는다. */
    @Test
    fun aCancelDuringTheLastProgressReportIsStillHonoured() {
        withTempFile(good) { f ->
            var reports = 0
            BackupReader().read(f, progress = { _, _ -> reports++ })
            var seen = 0
            try {
                BackupReader().read(f, progress = { _, _ -> seen++ }, isCancelled = { seen == reports })
                fail("취소돼야 한다")
            } catch (e: BackupCancelledException) {
                assertEquals(reports, seen)
            }
        }
    }
}
