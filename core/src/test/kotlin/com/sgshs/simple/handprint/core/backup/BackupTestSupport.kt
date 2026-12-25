package com.sgshs.simple.handprint.core.backup

import com.sgshs.simple.handprint.core.synthetic.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 백업 형식 시험의 자료와 도구. **값은 전부 지어낸 것**이다. [sample] 은 고정 표본(`backup-fixtures/`)과 같은 내용이다. */
internal data class Records(
    val imports: List<BackupImport> = emptyList(),
    val places: List<BackupPlace> = emptyList(),
    val visits: List<BackupVisit> = emptyList(),
    val activities: List<BackupActivity> = emptyList(),
    val pathPoints: List<BackupPathPoint> = emptyList(),
)

internal const val A1 = "01900000-0000-7000-8000-0000000000a1"
internal const val A2 = "01900000-0000-7000-8000-0000000000a2"
private const val B1 = "01900000-0000-7000-8000-0000000000b1"
private const val B2 = "01900000-0000-7000-8000-0000000000b2"

internal val HEADER = BackupHeader(createdAtUtcMs = 1798156800000, appVersion = "0.2.1", ownerId = "01900000-0000-7000-8000-000000000001")

internal fun doneImport() = BackupImport(
    id = A1, startedAt = 1741400000000, finishedAt = 1741400009000, status = "DONE",
    sourceName = "합성 표본 \uD83D\uDEB6.json", sizeBytes = 2048,
    sha256 = "00000000000000000000000000000000000000000000000000000000000000a1", formatKind = "DEVICE_EXPORT",
    rangeStartUtcMs = 1741392000000, rangeEndUtcMs = 1741399200000,
    visitsNew = 2, visitsUpdated = 1, visitsUnchanged = 3, visitsInFileDup = 4, visitsKeyConflict = 5,
    activitiesNew = 6, activitiesUpdated = 7, activitiesUnchanged = 8, activitiesInFileDup = 9, activitiesKeyConflict = 10,
    pathPointsNew = 11, pathPointsUpdated = 12, pathPointsUnchanged = 13, pathPointsInFileDup = 14,
    visitsNoLevel = 15, skippedSegments = 16, unknownKinds = 17, memoriesSeen = 18,
)

internal fun failedImport() = BackupImport(
    A2, 1741500000000, null, "FAILED", null, null, null, null, null, null,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
)

internal fun fullPlace() = BackupPlace(
    B1, "SYNTH_cityhall", 375663000, 1269779000, "시청 \"앞\" \u2615", true, "SYNTH_11140", "SYNTH_1114055000", "SYNTH_2025",
    1741400001000, 1741400001001, 1741400001002,
)

internal fun barePlace() = BackupPlace(
    B2, "SYNTH_south_west", -375663000, -1269779000, null, false, null, null, null, 1741400001000, 1741400001000, null,
)

internal fun fullVisit() = BackupVisit(
    "01900000-0000-7000-8000-0000000000c1", 1741392000000, 1741395600000, 0, 540, 540, B1, 375663000, 1269779000,
    "UNKNOWN", 0.9, 0.8, "SYNTH_other", "dong", "SYNTH_11140", "SYNTH_1114055000", "SYNTH_2025", A1, A1,
    1741400001000, 1741400001001, 1741400001002,
)

internal fun bareVisit() = BackupVisit(
    "01900000-0000-7000-8000-0000000000c2", 1741392000000, 1741395600000, -1, -210, 345, null, -1, -1800000000,
    null, null, null, "private", "exact", null, null, null, A1, A1, 1741400001000, 1741400001000, null,
)

internal fun fullActivity() = BackupActivity(
    "01900000-0000-7000-8000-0000000000d1", 1741395600000, 1741399200000, 540, 480, 375663000, 1269779000, -375663000, -1269779000,
    1234.5678, "WALKING", 0.30000000000000004, 1.0E-7, 375000000, -1270000000, 1741399100000, "SYNTH_other", "hidden", A1, A2,
    1741400001000, 1741400001001, 1741400001002,
)

internal fun bareActivity() = BackupActivity(
    "01900000-0000-7000-8000-0000000000d2", 1741399200000, 1741402800000, 0, 0, 0, 0, 1, 1,
    null, null, null, null, null, null, null, "private", "exact", A1, A1, 1741400001000, 1741400001000, null,
)

internal fun sample() = Records(
    imports = listOf(doneImport(), failedImport()),
    places = listOf(fullPlace(), barePlace()),
    visits = listOf(fullVisit(), bareVisit()),
    activities = listOf(fullActivity(), bareActivity()),
    pathPoints = listOf(
        BackupPathPoint(1741395660000, 375663000, 1269779000, 540, A1),
        BackupPathPoint(1741395660000, 375664000, 1269780000, 540, A2),
        BackupPathPoint(1741395600000, -375664000, -1269780000, -210, null),
    ),
)

internal fun BackupRecordWriter.all(r: Records, batch: Int = 500) {
    r.imports.chunked(batch).forEach { imports(it) }
    r.places.chunked(batch).forEach { places(it) }
    r.visits.chunked(batch).forEach { visits(it) }
    r.activities.chunked(batch).forEach { activities(it) }
    r.pathPoints.chunked(batch).forEach { pathPoints(it) }
}

internal fun backupBytes(r: Records, header: BackupHeader = HEADER, batch: Int = 500): Pair<ByteArray, BackupManifest> {
    val out = ByteArrayOutputStream()
    val manifest = BackupWriter().write(out, header) { all(r, batch) }
    return out.toByteArray() to manifest
}

internal class Collecting : BackupSink {
    val imports = ArrayList<BackupImport>()
    val places = ArrayList<BackupPlace>()
    val visits = ArrayList<BackupVisit>()
    val activities = ArrayList<BackupActivity>()
    val pathPoints = ArrayList<BackupPathPoint>()

    /** 불린 차례(종류 번호, 묶음 크기). */
    val calls = ArrayList<Pair<Int, Int>>()

    private fun <T> add(kind: Int, to: MutableList<T>, batch: List<T>) {
        calls += kind to batch.size
        to += batch
    }

    override fun onImports(batch: List<BackupImport>) = add(0, imports, batch)
    override fun onPlaces(batch: List<BackupPlace>) = add(1, places, batch)
    override fun onVisits(batch: List<BackupVisit>) = add(2, visits, batch)
    override fun onActivities(batch: List<BackupActivity>) = add(3, activities, batch)
    override fun onPathPoints(batch: List<BackupPathPoint>) = add(4, pathPoints, batch)

    fun records() = Records(imports, places, visits, activities, pathPoints)
}

internal fun <T> withTempFile(bytes: ByteArray, block: (File) -> T): T {
    val file = File.createTempFile("backup-test", BackupFormat.FILE_EXTENSION)
    try {
        file.writeBytes(bytes)
        return block(file)
    } finally {
        file.delete()
    }
}

internal fun read(bytes: ByteArray, reader: BackupReader = BackupReader()): Pair<Records, BackupManifest> = withTempFile(bytes) { f ->
    val sink = Collecting()
    val manifest = reader.read(f, sink)
    sink.records() to manifest
}

internal fun assertFails(kind: BackupErrorKind, bytes: ByteArray, what: String = "", reader: BackupReader = BackupReader()) =
    withTempFile(bytes) { assertThrowsKind(kind, what) { reader.read(it) } }

internal fun assertThrowsKind(kind: BackupErrorKind, what: String = "", block: () -> Unit) {
    try {
        block()
        fail("$what: $kind 가 나와야 한다")
    } catch (e: BackupException) {
        assertEquals(what, kind, e.kind)
        // 값·파일 이름이 새지 않는다: 메시지는 분류 이름뿐이고 원인을 잇지 않는다.
        assertEquals(kind.name, e.message)
        assertNull(e.cause)
    }
}

internal fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, data) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

internal fun unzip(bytes: ByteArray): Map<String, ByteArray> = withTempFile(bytes) { f ->
    ZipFile(f).use { zip ->
        zip.entries().toList().associate { e -> e.name to zip.getInputStream(e).use { it.readBytes() } }
    }
}

internal fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

internal val SAMPLE_COUNTS = BackupCounts(2, 2, 2, 2, 3)

internal fun manifestText(
    records: ByteArray,
    counts: BackupCounts = SAMPLE_COUNTS,
    format: String = BackupFormat.FORMAT_ID,
    version: String = "1",
    sha256: String = sha(records),
    bytes: Long = records.size.toLong(),
    extra: String = "",
) = """{"format":"$format","schemaVersion":$version,"createdAtUtcMs":1798156800000,"records":{"sha256":"$sha256","bytes":$bytes},""" +
    """"counts":{"imports":${counts.imports},"places":${counts.places},"visits":${counts.visits},""" +
    """"activities":${counts.activities},"pathPoints":${counts.pathPoints}}$extra}"""

/** [records] 글자를 그대로 담고, 해시와 크기가 맞는 manifest 를 붙인다. 고친 곳 하나만 결함이 되게 한다. */
internal fun craft(records: String, counts: BackupCounts = SAMPLE_COUNTS): ByteArray {
    val data = records.toByteArray(Charsets.UTF_8)
    return zipOf(BackupFormat.RECORDS_ENTRY to data, BackupFormat.MANIFEST_ENTRY to manifestText(data, counts).toByteArray())
}

/** 표본을 쓴 records.json 의 글자. */
internal fun sampleRecordsText(): String = unzip(backupBytes(sample()).first).getValue(BackupFormat.RECORDS_ENTRY).toString(Charsets.UTF_8)

internal fun parseObject(text: String): LinkedHashMap<String, Any?> {
    @Suppress("UNCHECKED_CAST")
    return MiniJson.parse(text) as LinkedHashMap<String, Any?>
}

internal fun toJson(v: Any?): String = when (v) {
    null -> "null"
    is String -> "\"" + v.map { c -> if (c == '"' || c == '\\' || c < ' ') "\\u%04x".format(c.code) else c.toString() }.joinToString("") + "\""
    is Map<*, *> -> v.entries.joinToString(",", "{", "}") { toJson(it.key) + ":" + toJson(it.value) }
    is List<*> -> v.joinToString(",", "[", "]") { toJson(it) }
    else -> v.toString()
}

internal fun resource(name: String): ByteArray = Records::class.java.getResource("/backup-fixtures/$name")!!.readBytes()
