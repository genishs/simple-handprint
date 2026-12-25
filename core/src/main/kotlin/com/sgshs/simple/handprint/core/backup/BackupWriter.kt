package com.sgshs.simple.handprint.core.backup

import com.squareup.moshi.JsonWriter
import okio.Buffer
import okio.buffer
import okio.sink
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [BackupWriter.write] 의 블록 안에서 기록을 흘려 넣는 곳.
 * **순서는 imports → places → visits → activities → pathPoints** 다. 한 종류를 여러 묶음으로 나눠 여러 번 불러도 되고, 없는 종류는 부르지 않아도 된다
 * (빈 배열이 적힌다). 지나간 종류를 다시 부르거나 블록이 끝난 뒤에 부르면 [IllegalStateException].
 */
interface BackupRecordWriter {
    fun imports(batch: List<BackupImport>)

    fun places(batch: List<BackupPlace>)

    fun visits(batch: List<BackupVisit>)

    fun activities(batch: List<BackupActivity>)

    fun pathPoints(batch: List<BackupPathPoint>)
}

/**
 * 백업 파일 하나를 **흘려 쓴다**. 메모리는 기록 수가 아니라 호출한 쪽이 넘기는 묶음 크기에 비례한다
 * (장소 id 와 가져오기 id 만 모아 둔다 — `placeRef` 확인과 경로 점의 자리 번호에 쓴다).
 *
 * ```
 * val manifest = BackupWriter().write(out, header) {
 *     imports(...)
 *     places(...)          // 묶음마다 여러 번
 *     visits(...)
 *     activities(...)
 *     pathPoints(...)      // rowid 순서
 * }
 * ```
 * 블록은 부른 스레드에서 바로 돈다. DB 를 한 트랜잭션 안에서 읽으려면 [write] 를 트랜잭션 안에서 부른다.
 * 블록이 던진 예외는 그대로 나온다. 예외로 끝나면 `out` 에 남은 것은 버려야 한다(manifest 가 없어 읽기도 거절한다).
 *
 * @param maxBytes 압축을 푼 `records.json` 의 상한. 넘으면 읽지 못할 파일이 되므로 [BackupErrorKind.TOO_LARGE].
 */
class BackupWriter(private val maxBytes: Long = BackupFormat.MAX_BYTES) {
    /**
     * @param out 파일. 이 함수는 닫지 않는다(flush 까지 한다). 디스크에 밀어 넣기(`fsync`)는 호출한 쪽이 한다.
     * @param progress 기록 [TICK] 개마다, 그리고 끝에서 불린다. `recordsTotal` 은 `null`.
     * @param isCancelled 참이면 [BackupCancelledException] 으로 멈춘다. 묶음마다와 기록 [TICK] 개마다 본다.
     * @return 파일에 적은 manifest.
     * @throws BackupException [BackupErrorKind.IO](`out` 에 쓰기 실패)·[BackupErrorKind.BROKEN](`NaN`·무한대)·[BackupErrorKind.TOO_LARGE]
     */
    fun write(
        out: OutputStream,
        header: BackupHeader,
        progress: BackupProgressListener? = null,
        isCancelled: () -> Boolean = { false },
        records: BackupRecordWriter.() -> Unit,
    ): BackupManifest {
        if (isCancelled()) throw BackupCancelledException()
        val zip = Zip(OutputGuard(out))
        try {
            zip.putNextEntry(entry(BackupFormat.RECORDS_ENTRY, header.createdAtUtcMs))
            val digest = DigestingOutput(zip, maxBytes)
            val json = JsonWriter.of(digest.sink().buffer())
            val session = Session(json, progress, isCancelled)
            session.start()
            session.records()
            session.finish()
            json.flush()
            zip.closeEntry()

            val manifest = BackupManifest(
                schemaVersion = BackupFormat.SCHEMA_VERSION,
                createdAtUtcMs = header.createdAtUtcMs,
                appVersion = header.appVersion,
                ownerId = header.ownerId,
                recordsSha256 = digest.sha256(),
                recordsBytes = digest.count,
                counts = session.counts(),
                range = session.range(),
            )
            val bytes = encodeManifest(manifest)
            require(bytes.size <= BackupFormat.MAX_MANIFEST_BYTES) { "manifest too large" }
            if (isCancelled()) throw BackupCancelledException()
            zip.putNextEntry(entry(BackupFormat.MANIFEST_ENTRY, header.createdAtUtcMs))
            zip.write(bytes)
            zip.closeEntry()
            zip.finish()
            zip.flush()
            return manifest
        } finally {
            // close() 를 부르지 않는다: 실패한 길에서 close() 는 반쯤 쓴 ZIP 에 끝 목록을 붙여 멀쩡해 보이게 만든다.
            zip.release()
        }
    }

    private fun entry(name: String, timeMs: Long) = ZipEntry(name).apply { time = timeMs }

    private fun encodeManifest(m: BackupManifest): ByteArray {
        val buffer = Buffer()
        val json = JsonWriter.of(buffer)
        json.beginObject()
        json.name("format").string(BackupFormat.FORMAT_ID)
        json.name("schemaVersion").value(m.schemaVersion.toLong())
        json.name("createdAtUtcMs").value(m.createdAtUtcMs)
        json.text("appVersion", m.appVersion)
        json.text("ownerId", m.ownerId)
        json.name("records").beginObject()
        json.name("sha256").value(m.recordsSha256)
        json.name("bytes").value(m.recordsBytes)
        json.endObject()
        json.name("counts").beginObject()
        json.name("imports").value(m.counts.imports)
        json.name("places").value(m.counts.places)
        json.name("visits").value(m.counts.visits)
        json.name("activities").value(m.counts.activities)
        json.name("pathPoints").value(m.counts.pathPoints)
        json.endObject()
        m.range?.let {
            json.name("range").beginObject()
            json.name("startUtcMs").value(it.startUtcMs)
            json.name("endUtcMs").value(it.endUtcMs)
            json.endObject()
        }
        json.endObject()
        json.close()
        return buffer.readByteArray()
    }

    /** 다섯 배열을 정해진 순서로 적는다. */
    private inner class Session(
        private val json: JsonWriter,
        private val progress: BackupProgressListener?,
        private val isCancelled: () -> Boolean,
    ) : BackupRecordWriter {
        private var section = -1
        private var closed = false
        private var written = 0L
        private val sectionCounts = LongArray(SECTIONS.size)

        private val importIndex = HashMap<String, Int>()
        private var importCount = 0
        private val placeIds = HashSet<String>()

        private var rangeStart = Long.MAX_VALUE
        private var rangeEnd = Long.MIN_VALUE
        private var anyRange = false

        fun start() {
            json.beginObject()
        }

        fun finish() {
            advanceTo(SECTIONS.size - 1)
            json.endArray()
            json.endObject()
            closed = true
            progress?.onProgress(written, null)
        }

        fun counts() = BackupCounts(
            sectionCounts[IMPORTS], sectionCounts[PLACES], sectionCounts[VISITS], sectionCounts[ACTIVITIES], sectionCounts[PATH_POINTS],
        )

        fun range(): BackupRange? = if (anyRange) BackupRange(rangeStart, rangeEnd) else null

        private fun advanceTo(target: Int) {
            check(!closed) { "블록이 끝난 뒤에는 쓸 수 없다" }
            check(target >= section) { "순서는 imports → places → visits → activities → pathPoints 다" }
            while (section < target) {
                if (section >= 0) json.endArray()
                section++
                json.name(SECTIONS[section]).beginArray()
            }
        }

        private fun <T> append(target: Int, batch: List<T>, one: (T) -> Unit) {
            if (isCancelled()) throw BackupCancelledException()
            advanceTo(target)
            for (item in batch) {
                one(item)
                sectionCounts[target]++
                if (++written % TICK == 0L) {
                    if (isCancelled()) throw BackupCancelledException()
                    progress?.onProgress(written, null)
                }
            }
        }

        override fun imports(batch: List<BackupImport>) = append(IMPORTS, batch) { r ->
            importIndex.putIfAbsent(r.id, importCount)
            importCount++
            json.beginObject()
            json.text("id", r.id)
            json.number("startedAt", r.startedAt)
            json.number("finishedAt", r.finishedAt)
            json.text("status", r.status)
            json.text("sourceName", r.sourceName)
            json.number("sizeBytes", r.sizeBytes)
            json.text("sha256", r.sha256)
            json.text("formatKind", r.formatKind)
            json.number("rangeStartUtcMs", r.rangeStartUtcMs)
            json.number("rangeEndUtcMs", r.rangeEndUtcMs)
            json.number("visitsNew", r.visitsNew)
            json.number("visitsUpdated", r.visitsUpdated)
            json.number("visitsUnchanged", r.visitsUnchanged)
            json.number("visitsInFileDup", r.visitsInFileDup)
            json.number("visitsKeyConflict", r.visitsKeyConflict)
            json.number("activitiesNew", r.activitiesNew)
            json.number("activitiesUpdated", r.activitiesUpdated)
            json.number("activitiesUnchanged", r.activitiesUnchanged)
            json.number("activitiesInFileDup", r.activitiesInFileDup)
            json.number("activitiesKeyConflict", r.activitiesKeyConflict)
            json.number("pathPointsNew", r.pathPointsNew)
            json.number("pathPointsUpdated", r.pathPointsUpdated)
            json.number("pathPointsUnchanged", r.pathPointsUnchanged)
            json.number("pathPointsInFileDup", r.pathPointsInFileDup)
            json.number("visitsNoLevel", r.visitsNoLevel)
            json.number("skippedSegments", r.skippedSegments)
            json.number("unknownKinds", r.unknownKinds)
            json.number("memoriesSeen", r.memoriesSeen)
            json.endObject()
        }

        override fun places(batch: List<BackupPlace>) = append(PLACES, batch) { p ->
            placeIds.add(p.id)
            json.beginObject()
            json.text("id", p.id)
            json.text("googlePlaceId", p.googlePlaceId)
            json.number("latE7", p.latE7.toLong())
            json.number("lngE7", p.lngE7.toLong())
            json.text("userLabel", p.userLabel)
            if (p.isSensitive) json.name("isSensitive").value(true)
            json.text("sigunguCode", p.sigunguCode)
            json.text("dongCode", p.dongCode)
            json.text("boundaryVersion", p.boundaryVersion)
            json.number("createdAt", p.createdAt)
            json.number("updatedAt", p.updatedAt)
            json.number("deletedAt", p.deletedAt)
            json.endObject()
        }

        override fun visits(batch: List<BackupVisit>) = append(VISITS, batch) { v ->
            widen(v.startUtcMs, v.endUtcMs)
            json.beginObject()
            json.text("id", v.id)
            json.number("startUtcMs", v.startUtcMs)
            json.number("endUtcMs", v.endUtcMs)
            json.number("hierarchyLevel", v.hierarchyLevel.toLong())
            json.number("startOffsetMin", v.startOffsetMin.toLong())
            json.number("endOffsetMin", v.endOffsetMin.toLong())
            // 가리키는 장소가 DB 에 없으면 빼고 적는다. 그대로 적으면 자기 백업의 검사에서 떨어진다.
            json.text("placeRef", v.placeRef?.takeIf { it in placeIds })
            json.number("latE7", v.latE7.toLong())
            json.number("lngE7", v.lngE7.toLong())
            json.text("semanticType", v.semanticType)
            json.real("probability", v.probability)
            json.real("candidateProbability", v.candidateProbability)
            if (v.visibility != BackupFormat.DEFAULT_VISIBILITY) json.text("visibility", v.visibility)
            if (v.locationPrecision != BackupFormat.DEFAULT_LOCATION_PRECISION) json.text("locationPrecision", v.locationPrecision)
            json.text("sigunguCode", v.sigunguCode)
            json.text("dongCode", v.dongCode)
            json.text("boundaryVersion", v.boundaryVersion)
            json.text("firstImportId", v.firstImportId)
            json.text("lastImportId", v.lastImportId)
            json.number("createdAt", v.createdAt)
            json.number("updatedAt", v.updatedAt)
            json.number("deletedAt", v.deletedAt)
            json.endObject()
        }

        override fun activities(batch: List<BackupActivity>) = append(ACTIVITIES, batch) { a ->
            widen(a.startUtcMs, a.endUtcMs)
            json.beginObject()
            json.text("id", a.id)
            json.number("startUtcMs", a.startUtcMs)
            json.number("endUtcMs", a.endUtcMs)
            json.number("startOffsetMin", a.startOffsetMin.toLong())
            json.number("endOffsetMin", a.endOffsetMin.toLong())
            json.number("startLatE7", a.startLatE7.toLong())
            json.number("startLngE7", a.startLngE7.toLong())
            json.number("endLatE7", a.endLatE7.toLong())
            json.number("endLngE7", a.endLngE7.toLong())
            json.real("distanceMeters", a.distanceMeters)
            json.text("mode", a.mode)
            json.real("modeProbability", a.modeProbability)
            json.real("probability", a.probability)
            json.number("parkingLatE7", a.parkingLatE7?.toLong())
            json.number("parkingLngE7", a.parkingLngE7?.toLong())
            json.number("parkingUtcMs", a.parkingUtcMs)
            if (a.visibility != BackupFormat.DEFAULT_VISIBILITY) json.text("visibility", a.visibility)
            if (a.locationPrecision != BackupFormat.DEFAULT_LOCATION_PRECISION) json.text("locationPrecision", a.locationPrecision)
            json.text("firstImportId", a.firstImportId)
            json.text("lastImportId", a.lastImportId)
            json.number("createdAt", a.createdAt)
            json.number("updatedAt", a.updatedAt)
            json.number("deletedAt", a.deletedAt)
            json.endObject()
        }

        override fun pathPoints(batch: List<BackupPathPoint>) = append(PATH_POINTS, batch) { p ->
            json.beginArray()
            json.value(p.timeUtcMs)
            json.value(p.latE7.toLong())
            json.value(p.lngE7.toLong())
            json.value(p.offsetMin.toLong())
            json.value((p.lastImportId?.let { importIndex[it] } ?: -1).toLong())
            json.endArray()
        }

        private fun widen(a: Long, b: Long) {
            anyRange = true
            rangeStart = minOf(rangeStart, a, b)
            rangeEnd = maxOf(rangeEnd, a, b)
        }
    }

    /** 아래 스트림의 쓰기 실패를 값·경로 없는 [BackupException] 으로 바꾼다. 블록이 스스로 던진 `IOException` 과 섞이지 않는다. */
    private class OutputGuard(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = guard { out.write(b) }

        override fun write(b: ByteArray, off: Int, len: Int) = guard { out.write(b, off, len) }

        override fun flush() = guard { out.flush() }

        private inline fun guard(block: () -> Unit) {
            try {
                block()
            } catch (e: IOException) {
                throw BackupException(BackupErrorKind.IO)
            }
        }
    }

    /** `records.json` 의 (압축 전) 바이트를 세고 SHA-256 을 구한다. */
    private class DigestingOutput(private val out: OutputStream, private val maxBytes: Long) : OutputStream() {
        private val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
            private set

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            count += len
            if (count > maxBytes) throw BackupException(BackupErrorKind.TOO_LARGE)
            digest.update(b, off, len)
            out.write(b, off, len)
        }

        fun sha256(): String = digest.digest().toHex()
    }

    private class Zip(out: OutputStream) : ZipOutputStream(out) {
        fun release() = def.end()
    }

    private companion object {
        /** 이 수만큼 쓸 때마다 취소를 보고 진행률을 알린다. */
        const val TICK = 500L
    }
}

/** 다섯 배열의 이름. 파일 안의 순서가 이것이다(뒤의 것이 앞의 것을 가리킨다). */
internal val SECTIONS = arrayOf("imports", "places", "visits", "activities", "pathPoints")
internal const val IMPORTS = 0
internal const val PLACES = 1
internal const val VISITS = 2
internal const val ACTIVITIES = 3
internal const val PATH_POINTS = 4

internal fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    val sb = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xff
        sb.append(digits[v ushr 4]).append(digits[v and 0xf])
    }
    return sb.toString()
}

private fun JsonWriter.number(name: String, value: Long?) {
    if (value != null) name(name).value(value)
}

private fun JsonWriter.real(name: String, value: Double?) {
    if (value == null) return
    if (value.isNaN() || value.isInfinite()) throw BackupException(BackupErrorKind.BROKEN)
    name(name).value(value)
}

private fun JsonWriter.text(name: String, value: String?) {
    if (value != null) name(name).string(value)
}

/**
 * 짝 없는 서로게이트는 UTF-8 로 그대로 적을 수 없어(`?` 로 바뀐다) `\\uXXXX` 로 적는다. DB 가 받아 준 문자열은 그대로 되살아나야 한다.
 */
private fun JsonWriter.string(value: String) {
    if (!value.hasUnpairedSurrogate()) {
        value(value)
        return
    }
    valueSink().use { sink ->
        sink.writeByte('"'.code)
        for (c in value) {
            if (c == '"' || c == '\\' || c < ' ' || c.isSurrogate()) {
                sink.writeUtf8("\\u")
                sink.writeUtf8(c.code.toString(16).padStart(4, '0'))
            } else {
                sink.writeUtf8(c.toString())
            }
        }
        sink.writeByte('"'.code)
    }
}

private fun String.hasUnpairedSurrogate(): Boolean {
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            i += 2
            continue
        }
        if (c.isSurrogate()) return true
        i++
    }
    return false
}
