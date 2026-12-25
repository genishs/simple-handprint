package com.sgshs.simple.handprint.core.backup

import com.sgshs.simple.handprint.core.synthetic.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * **한 번 나가면 바꿀 수 없는 것들을 못 박는다.** 여기가 깨지면 시험이 아니라 코드를 고친다.
 *
 * `backup-fixtures/format1-*.fixture.json` 은 형식 1 의 고정 표본이다. **고치지 않는다.** 형식에 무엇이 더해지면 새 표본을 더하고,
 * 이 표본은 계속 읽혀야 한다(새 앱은 옛 파일을 늘 읽는다).
 */
class BackupFormatTest {
    private val manifestBytes = resource("format1-manifest.fixture.json")
    private val recordsBytes = resource("format1-records.fixture.json")

    private fun fixtureZip() = zipOf(BackupFormat.RECORDS_ENTRY to recordsBytes, BackupFormat.MANIFEST_ENTRY to manifestBytes)

    @Test
    fun theConstantsNeverChange() {
        assertEquals("com.sgshs.simple.handprint.backup", BackupFormat.FORMAT_ID)
        assertEquals(1, BackupFormat.SCHEMA_VERSION)
        assertEquals(".handprint", BackupFormat.FILE_EXTENSION)
        assertEquals("application/octet-stream", BackupFormat.MIME_TYPE)
        assertEquals("records.json", BackupFormat.RECORDS_ENTRY)
        assertEquals("manifest.json", BackupFormat.MANIFEST_ENTRY)
        assertEquals(65536, BackupFormat.MAX_MANIFEST_BYTES)
        assertEquals(2147483648L, BackupFormat.MAX_BYTES)
        assertEquals("private", BackupFormat.DEFAULT_VISIBILITY)
        assertEquals("exact", BackupFormat.DEFAULT_LOCATION_PRECISION)
        assertEquals(listOf("NOT_OURS", "TOO_NEW", "BROKEN", "TOO_LARGE", "IO"), BackupErrorKind.entries.map { it.name })
    }

    @Test
    fun theFormatOneFixtureReadsToTheExpectedValues() {
        val (records, manifest) = read(fixtureZip())
        assertEquals(sample(), records)
        assertEquals(1, manifest.schemaVersion)
        assertEquals(1798156800000, manifest.createdAtUtcMs)
        assertEquals("0.2.1", manifest.appVersion)
        assertEquals("01900000-0000-7000-8000-000000000001", manifest.ownerId)
        assertEquals(SAMPLE_COUNTS, manifest.counts)
        assertEquals(BackupRange(1741392000000, 1741402800000), manifest.range)
        assertEquals(recordsBytes.size.toLong(), manifest.recordsBytes)
        assertEquals(sha(recordsBytes), manifest.recordsSha256)
    }

    /** 지금의 쓰는 쪽이 표본과 같은 구조를 낸다(키 이름·생략·배열 모양·키 순서). 공백만 다르다. */
    @Test
    fun theWriterProducesTheSameJsonAsTheFixture() {
        val entries = unzip(backupBytes(sample()).first)
        assertEquals(listOf("records.json", "manifest.json"), entries.keys.toList())

        fun parse(b: ByteArray) = MiniJson.parse(b.toString(Charsets.UTF_8))
        assertSameJson("records", parse(recordsBytes), parse(entries.getValue("records.json")))

        @Suppress("UNCHECKED_CAST")
        val written = parse(entries.getValue("manifest.json")) as Map<String, Any?>

        @Suppress("UNCHECKED_CAST")
        val fixed = parse(manifestBytes) as Map<String, Any?>
        // 해시·크기는 공백이 달라 다르다. 나머지는 같다.
        assertSameJson("manifest", fixed - "records", written - "records")
        assertEquals(listOf("sha256", "bytes"), (written["records"] as Map<*, *>).keys.toList())
    }

    /** `Map.equals` 는 키 순서를 보지 않아 순서까지 견준다. */
    private fun assertSameJson(path: String, a: Any?, b: Any?) {
        when (a) {
            is Map<*, *> -> {
                b as Map<*, *>
                assertEquals("$path 의 키", a.keys.toList(), b.keys.toList())
                for (k in a.keys) assertSameJson("$path.$k", a[k], b[k])
            }
            is List<*> -> {
                b as List<*>
                assertEquals("$path 의 길이", a.size, b.size)
                for (i in a.indices) assertSameJson("$path[$i]", a[i], b[i])
            }
            else -> assertEquals(path, a, b)
        }
    }

    /** DB 스키마(`app/schemas/…/1.json`)의 모든 열이 「파일에 있음」이거나 「일부러 뺌」이다. */
    @Test
    fun everyDatabaseColumnIsEitherInTheFileOrDeliberatelyLeftOut() {
        val schema = schemaColumns()
        assertEquals("표", schema.keys - "meta", BackupColumns.FILE.keys)
        assertEquals(BackupColumns.FILE.keys, BackupColumns.EXCLUDED.keys)
        for ((table, columns) in schema - "meta") {
            val file = BackupColumns.FILE.getValue(table)
            val excluded = BackupColumns.EXCLUDED.getValue(table)
            assertEquals("$table: 겹치거나 두 번 적은 열", file.size + excluded.size, (file.toSet() + excluded).size)
            assertEquals(table, columns.keys, file.toSet() + excluded)
        }
    }

    /** 위의 목록이 실제로 쓰는 키와 같다(모든 값이 있는 행으로 본다). */
    @Test
    fun theColumnListsMatchWhatTheWriterActuallyWrites() {
        val root = parseObject(sampleRecordsText())
        val tables = mapOf("imports" to "import_record", "places" to "place", "visits" to "visit", "activities" to "activity")
        for ((array, table) in tables) {
            val first = (root.getValue(array) as List<*>).first() as Map<*, *>
            assertEquals(table, BackupColumns.FILE.getValue(table), first.keys.toList())
        }
        assertEquals(BackupColumns.FILE.getValue("path_point").size, ((root.getValue("pathPoints") as List<*>).first() as List<*>).size)
    }
}

/** 표 → 열 → NOT NULL 인가. 시험은 `:core` 폴더에서 돈다. */
internal fun schemaColumns(): Map<String, Map<String, Boolean>> {
    val dir = File("../app/schemas/com.sgshs.simple.handprint.data.AppDatabase")
    val file = File(dir, "1.json")
    assertTrue("스키마 파일이 있다", file.isFile)

    @Suppress("UNCHECKED_CAST")
    val root = MiniJson.parse(file.readText()) as Map<String, Any?>
    val entities = (root["database"] as Map<*, *>)["entities"] as List<*>
    return entities.associate { e ->
        e as Map<*, *>
        e["tableName"] as String to (e["fields"] as List<*>).associate { f ->
            f as Map<*, *>
            f["columnName"] as String to (f["notNull"] == true)
        }
    }
}
