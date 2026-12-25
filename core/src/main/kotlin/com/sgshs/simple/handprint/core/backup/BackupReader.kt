package com.sgshs.simple.handprint.core.backup

import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.JsonReader
import okio.Buffer
import okio.buffer
import okio.source
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * [BackupReader.read] 가 기록을 흘려보내는 곳. 묶음(최대 `batchSize` 건. 큰 기록이 모이면 그보다 적다)이 차면 불리고, **한 종류를 다 넘긴 뒤에 다음 종류**가 온다
 * (imports → places → visits → activities → pathPoints). 종류 안에서는 파일 순서 그대로다. 받은 목록은 읽는 쪽이 다시 쓰지 않는다.
 *
 * **받은 것은 [BackupReader.read] 가 정상으로 끝나기 전까지 확정된 것이 아니다.** 해시와 건수는 마지막에야 알 수 있다.
 * DB 에 넣는다면 `read` 를 트랜잭션 **안에서** 부르고, 예외가 나면 되돌린다. 여기서 던진 예외는 `read` 밖으로 그대로 나온다.
 */
interface BackupSink {
    fun onImports(batch: List<BackupImport>) {}

    fun onPlaces(batch: List<BackupPlace>) {}

    fun onVisits(batch: List<BackupVisit>) {}

    fun onActivities(batch: List<BackupActivity>) {}

    fun onPathPoints(batch: List<BackupPathPoint>) {}

    companion object {
        /** 검사만 할 때. */
        val NONE: BackupSink = object : BackupSink {}
    }
}

/**
 * 백업 파일을 검사하며 **흘려 읽는다**(docs/tech/0.2-plan.md 「온전한지 보는 순서」). 확인·미리 보기·되살리기·만든 뒤 대조가 모두 이 코드를 쓴다.
 *
 * 순서: ① 파일 크기 ② ZIP 으로 열림 ③ manifest 가 있고 64KiB 이하이고 `format` 이 같음 ④ 형식 번호 ⑤ `records.json` 전체
 * (푼 크기·SHA-256·다섯 배열의 순서·건수·필수 값과 형·`placeRef`). 하나라도 어긋나면 [BackupException].
 *
 * **검사는 DB 가 받아 주는 것보다 엄하지 않다**: 좌표 범위·시작과 끝의 앞뒤·열거값·id 의 모양은 보지 않는다.
 * 모르는 키와 ZIP 항목은 건너뛴다. ZIP 항목 이름을 파일 경로로 쓰지 않는다.
 *
 * 작게 압축한 파일이 메모리를 터뜨리거나 오래 붙들지 못하게, 이 앱이 만들 수 없는 크기는 거절한다:
 * 기록 하나([MAX_RECORD_BYTES]), 기록 속 정수 하나의 글자 수, 긴 가져오기 id 의 합.
 *
 * ZIP 은 임의 접근이 필요해 **[File] 만** 받는다(밖에서 온 것은 앱 폴더로 복사한 뒤 연다).
 *
 * @param batchSize 종류별로 이 수만큼 모이면 [BackupSink] 로 넘긴다.
 * @param maxBytes 파일 크기와 푼 크기의 상한.
 */
class BackupReader(
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val maxBytes: Long = BackupFormat.MAX_BYTES,
) {
    init {
        require(batchSize >= 1) { "batchSize >= 1" }
    }

    /**
     * manifest 만 읽는다(위 순서의 ①~④). 빠르다. **`records.json` 은 보지 않으므로 온전하다는 뜻이 아니다.**
     * 빈 공간 확인([BackupManifest.recordsBytes])이나 진행률의 전체 건수에 쓴다.
     */
    fun readManifest(file: File): BackupManifest = open(file) { manifestOf(it) }

    /**
     * 파일 전체를 검사하며 기록을 [sink] 로 넘긴다. 정상으로 돌아오면 파일이 온전하다.
     *
     * @param progress 묶음을 넘길 때마다와 끝에서 불린다.
     * @param isCancelled 참이면 [BackupCancelledException] 으로 멈춘다. 읽는 덩어리마다, 그리고 마지막 검사 뒤에 한 번 더 본다.
     * @throws BackupException
     */
    fun read(
        file: File,
        sink: BackupSink = BackupSink.NONE,
        progress: BackupProgressListener? = null,
        isCancelled: () -> Boolean = { false },
    ): BackupManifest {
        if (isCancelled()) throw BackupCancelledException()
        return open(file) { zip ->
            val manifest = manifestOf(zip)
            val entry = zip.getEntry(BackupFormat.RECORDS_ENTRY) ?: broken()
            zip.getInputStream(entry).use { RecordsRun(it, manifest, sink, progress, isCancelled).execute() }
            manifest
        }
    }

    /** 파일을 열고, 라이브러리 예외를 값 없는 [BackupException] 으로 바꾼다. 호출한 쪽(sink·취소)이 던진 것은 그대로 내보낸다. */
    private inline fun <T> open(file: File, block: (ZipFile) -> T): T {
        try {
            if (!file.isFile) throw BackupException(BackupErrorKind.IO)
            if (file.length() > maxBytes) throw BackupException(BackupErrorKind.TOO_LARGE)
            return ZipFile(file).use(block)
        } catch (e: FromCaller) {
            throw e.original
        } catch (e: BackupException) {
            throw e
        } catch (e: BackupCancelledException) {
            throw e
        } catch (e: ZipException) {
            broken() // 끝의 목록이 없음(잘림), 압축 데이터가 깨짐
        } catch (e: EOFException) {
            broken()
        } catch (e: JsonEncodingException) {
            broken()
        } catch (e: IOException) {
            throw BackupException(BackupErrorKind.IO)
        } catch (e: SecurityException) {
            throw BackupException(BackupErrorKind.IO)
        } catch (e: RuntimeException) {
            broken() // JsonDataException 등. 남이 만든 파일이라 어떤 모양이든 올 수 있다.
        }
    }

    // ---- manifest ----

    private fun manifestOf(zip: ZipFile): BackupManifest {
        val entry = zip.getEntry(BackupFormat.MANIFEST_ENTRY) ?: notOurs()
        // 항목이 알리는 크기는 믿지 않고 상한 + 1 바이트까지만 읽는다.
        val bytes = zip.getInputStream(entry).use { readAtMost(it, BackupFormat.MAX_MANIFEST_BYTES + 1) }
        if (bytes.size > BackupFormat.MAX_MANIFEST_BYTES) notOurs()
        // ZipFile 은 읽으면서 CRC 를 보지 않는다. records.json 과 달리 해시가 없어 여기서 견주지 않으면 깨진 값이 그대로 나간다.
        if (CRC32().apply { update(bytes) }.value != entry.crc) broken()
        checkFormatAndVersion(bytes)
        return parseManifest(bytes)
    }

    private fun readAtMost(input: InputStream, limit: Int): ByteArray {
        val buffer = ByteArray(limit)
        var n = 0
        while (n < limit) {
            val r = input.read(buffer, n, limit - n)
            if (r < 0) break
            n += r
        }
        return buffer.copyOf(n)
    }

    /** `format` 과 `schemaVersion` 만 먼저 본다: 새 형식은 나머지 모양이 달라도 「업데이트해 주세요」여야 한다. */
    private fun checkFormatAndVersion(bytes: ByteArray) {
        var format: String? = null
        var version: String? = null
        try {
            val r = JsonReader.of(Buffer().write(bytes))
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "format" -> if (r.peek() == JsonReader.Token.STRING) format = r.nextString() else r.skipValue()
                    "schemaVersion" -> if (r.peek() == JsonReader.Token.NUMBER) version = r.nextString() else r.skipValue()
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (r.peek() != JsonReader.Token.END_DOCUMENT) notOurs()
        } catch (e: IOException) {
            notOurs()
        } catch (e: RuntimeException) {
            notOurs()
        }
        if (format != BackupFormat.FORMAT_ID) notOurs()
        val number = version?.toBigDecimalOrNull() ?: broken()
        val current = BackupFormat.SCHEMA_VERSION.toBigDecimal()
        if (number > current) throw BackupException(BackupErrorKind.TOO_NEW)
        // 옛 번호가 생기면 여기서 갈라 읽는다(새 앱은 옛 파일을 늘 읽는다). 지금 아는 번호는 1 뿐이다.
        if (number.compareTo(current) != 0) broken()
    }

    private fun parseManifest(bytes: ByteArray): BackupManifest {
        val r = JsonReader.of(Buffer().write(bytes))
        var createdAt: Long? = null
        var appVersion: String? = null
        var ownerId: String? = null
        var sha256: String? = null
        var recordsBytes: Long? = null
        var counts: BackupCounts? = null
        var range: BackupRange? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "createdAtUtcMs" -> createdAt = r.longOrNull()
                "appVersion" -> appVersion = r.stringOrNull()
                "ownerId" -> ownerId = r.stringOrNull()
                "records" -> {
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "sha256" -> sha256 = r.stringOrNull()
                            "bytes" -> recordsBytes = r.longOrNull()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                }
                "counts" -> {
                    val c = arrayOfNulls<Long>(SECTIONS.size)
                    r.beginObject()
                    while (r.hasNext()) {
                        val i = SECTIONS.indexOf(r.nextName())
                        if (i < 0) r.skipValue() else c[i] = r.longOrNull()
                    }
                    r.endObject()
                    val v = LongArray(c.size) { i -> c[i]?.takeIf { it >= 0 } ?: broken() }
                    counts = BackupCounts(v[IMPORTS], v[PLACES], v[VISITS], v[ACTIVITIES], v[PATH_POINTS])
                }
                "range" -> if (r.peek() == JsonReader.Token.NULL) {
                    r.nextNull<Any>()
                } else {
                    var start: Long? = null
                    var end: Long? = null
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "startUtcMs" -> start = r.longOrNull()
                            "endUtcMs" -> end = r.longOrNull()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    range = BackupRange(start ?: broken(), end ?: broken())
                }
                else -> r.skipValue() // format·schemaVersion(위에서 봄)과 모르는 키
            }
        }
        r.endObject()
        val length = recordsBytes ?: broken()
        if (length < 0) broken()
        if (length > maxBytes) throw BackupException(BackupErrorKind.TOO_LARGE)
        return BackupManifest(
            schemaVersion = BackupFormat.SCHEMA_VERSION,
            createdAtUtcMs = createdAt ?: broken(),
            appVersion = appVersion,
            ownerId = ownerId,
            recordsSha256 = sha256 ?: broken(),
            recordsBytes = length,
            counts = counts ?: broken(),
            range = range,
        )
    }

    // ---- records.json ----

    private inner class RecordsRun(
        raw: InputStream,
        private val manifest: BackupManifest,
        private val sink: BackupSink,
        private val progress: BackupProgressListener?,
        private val isCancelled: () -> Boolean,
    ) {
        private val input = RecordsInput(raw, manifest.recordsBytes, ::checkCancelled)
        private val source = input.source().buffer()
        private val r = JsonReader.of(source)

        private val importIds = ArrayList<String>()
        private var longImportIdChars = 0L
        private val placeIds = HashSet<String>() // [placeKey]
        private val counts = LongArray(SECTIONS.size)
        private var done = 0L
        private val total = manifest.counts.total

        fun execute() {
            r.beginObject()
            var next = 0
            while (r.hasNext()) {
                val index = r.selectName(TOP)
                if (index == -1) {
                    r.skipName()
                    skip()
                    continue
                }
                if (index != next) broken() // 순서가 바뀌었거나 두 번 나왔다
                next++
                when (index) {
                    IMPORTS -> array(index, ::readImport) { sink.onImports(it) }
                    PLACES -> array(index, ::readPlace) { sink.onPlaces(it) }
                    VISITS -> array(index, ::readVisit) { sink.onVisits(it) }
                    ACTIVITIES -> array(index, ::readActivity) { sink.onActivities(it) }
                    PATH_POINTS -> array(index, ::readPathPoint) { sink.onPathPoints(it) }
                }
            }
            r.endObject()
            if (next != SECTIONS.size) broken()
            if (r.peek() != JsonReader.Token.END_DOCUMENT) broken() // 뒤에 더 있으면 깨진 것이다(공백은 끝까지 읽는다)

            if (input.count != manifest.recordsBytes) broken()
            if (!input.sha256().equals(manifest.recordsSha256, ignoreCase = true)) broken()
            val actual = BackupCounts(counts[IMPORTS], counts[PLACES], counts[VISITS], counts[ACTIVITIES], counts[PATH_POINTS])
            if (actual != manifest.counts) broken()
            report()
            checkCancelled()
        }

        private fun <T> array(section: Int, one: () -> T, deliver: (List<T>) -> Unit) {
            r.beginArray()
            var batch = ArrayList<T>(minOf(batchSize, 1024))
            fun flush() {
                if (batch.isEmpty()) return
                val full = batch
                batch = ArrayList(minOf(batchSize, 1024))
                fromCaller { deliver(full) }
                report()
            }
            // 건수만으로 끊으면 큰 기록이 모인 묶음이 힙을 넘긴다. 바이트로도 끊는다.
            var batchStart = input.kept
            while (r.hasNext()) {
                batch.add(one())
                counts[section]++
                done++
                input.mark()
                if (batch.size >= batchSize || input.kept - batchStart >= MAX_BATCH_BYTES) {
                    flush()
                    batchStart = input.kept
                }
            }
            r.endArray()
            flush()
        }

        private fun report() {
            val listener = progress ?: return
            fromCaller { listener.onProgress(done, total) }
        }

        private fun checkCancelled() {
            var cancelled = false
            fromCaller { cancelled = isCancelled() }
            if (cancelled) throw BackupCancelledException()
        }

        /** 모르는 값을 메모리에 담지 않고 흘려보낸다. */
        private fun skip() {
            // 값의 첫 글자를 찾는 일은 앞의 공백 전체를, 값이 숫자면 숫자 전체를 메모리에 담는다. 그래서 상한을 보는 동안 먼저 한다.
            r.peek()
            input.skipping {
                r.nextSource().use { source ->
                    val bin = Buffer()
                    while (source.read(bin, 8192L) != -1L) bin.clear()
                }
            }
        }

        /**
         * 정수(`Long`) 열은 바꾸기 **전에** 길이를 본다. 라이브러리(Moshi)는 `peek` 에서 `Long` 에 바로 담지 못한 숫자를
         * [source] 의 맨 앞에 남겨 둔다. 바로 담은 것은 20자 이하이고, 그때 맨 앞에는 숫자가 아닌 구분 글자가 온다.
         * 글자를 꺼내 문자열을 만들지 않아 정상 파일이 느려지지 않는다.
         */
        private fun readLong(): Long? {
            if (r.peek() == JsonReader.Token.NUMBER) {
                val ahead = source.buffer
                var n = 0L
                while (n < ahead.size && isNumberByte(ahead[n])) {
                    if (++n > MAX_LONG_CHARS) broken()
                }
            }
            return r.longOrNull()
        }

        /** JSON 숫자에 쓰는 글자. */
        private fun isNumberByte(b: Byte): Boolean {
            val c = b.toInt()
            return c >= '0'.code && c <= '9'.code || c == '-'.code || c == '.'.code || c == 'e'.code || c == 'E'.code || c == '+'.code
        }

        private inline fun obj(options: JsonReader.Options, onField: (Int) -> Unit) {
            r.beginObject()
            while (r.hasNext()) {
                val index = r.selectName(options)
                if (index == -1) {
                    r.skipName()
                    skip()
                } else {
                    onField(index)
                }
            }
            r.endObject()
        }

        private fun readImport(): BackupImport {
            var id: String? = null
            var startedAt: Long? = null
            var finishedAt: Long? = null
            var status: String? = null
            var sourceName: String? = null
            var sizeBytes: Long? = null
            var sha256: String? = null
            var formatKind: String? = null
            var rangeStart: Long? = null
            var rangeEnd: Long? = null
            val n = arrayOfNulls<Long>(IMPORT_COUNTERS)
            obj(IMPORT_KEYS) { i ->
                when (i) {
                    0 -> id = r.stringOrNull()
                    1 -> startedAt = readLong()
                    2 -> finishedAt = readLong()
                    3 -> status = r.stringOrNull()
                    4 -> sourceName = r.stringOrNull()
                    5 -> sizeBytes = readLong()
                    6 -> sha256 = r.stringOrNull()
                    7 -> formatKind = r.stringOrNull()
                    8 -> rangeStart = readLong()
                    9 -> rangeEnd = readLong()
                    else -> n[i - 10] = readLong()
                }
            }
            fun count(i: Int): Long = n[i] ?: broken()
            val record = BackupImport(
                id = id ?: broken(),
                startedAt = startedAt ?: broken(),
                finishedAt = finishedAt,
                status = status ?: broken(),
                sourceName = sourceName,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                formatKind = formatKind,
                rangeStartUtcMs = rangeStart,
                rangeEndUtcMs = rangeEnd,
                visitsNew = count(0),
                visitsUpdated = count(1),
                visitsUnchanged = count(2),
                visitsInFileDup = count(3),
                visitsKeyConflict = count(4),
                activitiesNew = count(5),
                activitiesUpdated = count(6),
                activitiesUnchanged = count(7),
                activitiesInFileDup = count(8),
                activitiesKeyConflict = count(9),
                pathPointsNew = count(10),
                pathPointsUpdated = count(11),
                pathPointsUnchanged = count(12),
                pathPointsInFileDup = count(13),
                visitsNoLevel = count(14),
                skippedSegments = count(15),
                unknownKinds = count(16),
                memoriesSeen = count(17),
            )
            keepImportId(record.id)
            return record
        }

        /** 경로 점이 자리 번호로 가리키므로 가져오기 id 는 그대로 담는다. 긴 것은 합을 막는다(이 앱의 id 는 UUID 36자다). */
        private fun keepImportId(id: String) {
            if (id.length > SHORT_ID_CHARS) {
                longImportIdChars += id.length
                if (longImportIdChars > MAX_LONG_IMPORT_ID_CHARS) broken()
            }
            importIds.add(id)
        }

        private fun readPlace(): BackupPlace {
            var id: String? = null
            var googlePlaceId: String? = null
            var lat: Int? = null
            var lng: Int? = null
            var userLabel: String? = null
            var isSensitive = false
            var sigungu: String? = null
            var dong: String? = null
            var boundary: String? = null
            var createdAt: Long? = null
            var updatedAt: Long? = null
            var deletedAt: Long? = null
            obj(PLACE_KEYS) { i ->
                when (i) {
                    0 -> id = r.stringOrNull()
                    1 -> googlePlaceId = r.stringOrNull()
                    2 -> lat = r.intOrNull()
                    3 -> lng = r.intOrNull()
                    4 -> userLabel = r.stringOrNull()
                    5 -> isSensitive = r.booleanOrNull() ?: false
                    6 -> sigungu = r.stringOrNull()
                    7 -> dong = r.stringOrNull()
                    8 -> boundary = r.stringOrNull()
                    9 -> createdAt = readLong()
                    10 -> updatedAt = readLong()
                    11 -> deletedAt = readLong()
                }
            }
            val record = BackupPlace(
                id = id ?: broken(),
                googlePlaceId = googlePlaceId ?: broken(),
                latE7 = lat ?: broken(),
                lngE7 = lng ?: broken(),
                userLabel = userLabel,
                isSensitive = isSensitive,
                sigunguCode = sigungu,
                dongCode = dong,
                boundaryVersion = boundary,
                createdAt = createdAt ?: broken(),
                updatedAt = updatedAt ?: broken(),
                deletedAt = deletedAt,
            )
            placeIds.add(placeKey(record.id))
            return record
        }

        private fun readVisit(): BackupVisit {
            var id: String? = null
            var start: Long? = null
            var end: Long? = null
            var level: Int? = null
            var startOffset: Int? = null
            var endOffset: Int? = null
            var placeRef: String? = null
            var lat: Int? = null
            var lng: Int? = null
            var semanticType: String? = null
            var probability: Double? = null
            var candidateProbability: Double? = null
            var visibility: String? = null
            var precision: String? = null
            var sigungu: String? = null
            var dong: String? = null
            var boundary: String? = null
            var firstImportId: String? = null
            var lastImportId: String? = null
            var createdAt: Long? = null
            var updatedAt: Long? = null
            var deletedAt: Long? = null
            obj(VISIT_KEYS) { i ->
                when (i) {
                    0 -> id = r.stringOrNull()
                    1 -> start = readLong()
                    2 -> end = readLong()
                    3 -> level = r.intOrNull()
                    4 -> startOffset = r.intOrNull()
                    5 -> endOffset = r.intOrNull()
                    6 -> placeRef = r.stringOrNull()
                    7 -> lat = r.intOrNull()
                    8 -> lng = r.intOrNull()
                    9 -> semanticType = r.stringOrNull()
                    10 -> probability = r.doubleOrNull()
                    11 -> candidateProbability = r.doubleOrNull()
                    12 -> visibility = r.stringOrNull()
                    13 -> precision = r.stringOrNull()
                    14 -> sigungu = r.stringOrNull()
                    15 -> dong = r.stringOrNull()
                    16 -> boundary = r.stringOrNull()
                    17 -> firstImportId = r.stringOrNull()
                    18 -> lastImportId = r.stringOrNull()
                    19 -> createdAt = readLong()
                    20 -> updatedAt = readLong()
                    21 -> deletedAt = readLong()
                }
            }
            val ref = placeRef
            if (ref != null && placeKey(ref) !in placeIds) broken()
            return BackupVisit(
                id = id ?: broken(),
                startUtcMs = start ?: broken(),
                endUtcMs = end ?: broken(),
                hierarchyLevel = level ?: broken(),
                startOffsetMin = startOffset ?: broken(),
                endOffsetMin = endOffset ?: broken(),
                placeRef = placeRef,
                latE7 = lat ?: broken(),
                lngE7 = lng ?: broken(),
                semanticType = semanticType,
                probability = probability,
                candidateProbability = candidateProbability,
                visibility = visibility ?: BackupFormat.DEFAULT_VISIBILITY,
                locationPrecision = precision ?: BackupFormat.DEFAULT_LOCATION_PRECISION,
                sigunguCode = sigungu,
                dongCode = dong,
                boundaryVersion = boundary,
                firstImportId = firstImportId ?: broken(),
                lastImportId = lastImportId ?: broken(),
                createdAt = createdAt ?: broken(),
                updatedAt = updatedAt ?: broken(),
                deletedAt = deletedAt,
            )
        }

        private fun readActivity(): BackupActivity {
            var id: String? = null
            var start: Long? = null
            var end: Long? = null
            var startOffset: Int? = null
            var endOffset: Int? = null
            var startLat: Int? = null
            var startLng: Int? = null
            var endLat: Int? = null
            var endLng: Int? = null
            var distance: Double? = null
            var mode: String? = null
            var modeProbability: Double? = null
            var probability: Double? = null
            var parkingLat: Int? = null
            var parkingLng: Int? = null
            var parkingTime: Long? = null
            var visibility: String? = null
            var precision: String? = null
            var firstImportId: String? = null
            var lastImportId: String? = null
            var createdAt: Long? = null
            var updatedAt: Long? = null
            var deletedAt: Long? = null
            obj(ACTIVITY_KEYS) { i ->
                when (i) {
                    0 -> id = r.stringOrNull()
                    1 -> start = readLong()
                    2 -> end = readLong()
                    3 -> startOffset = r.intOrNull()
                    4 -> endOffset = r.intOrNull()
                    5 -> startLat = r.intOrNull()
                    6 -> startLng = r.intOrNull()
                    7 -> endLat = r.intOrNull()
                    8 -> endLng = r.intOrNull()
                    9 -> distance = r.doubleOrNull()
                    10 -> mode = r.stringOrNull()
                    11 -> modeProbability = r.doubleOrNull()
                    12 -> probability = r.doubleOrNull()
                    13 -> parkingLat = r.intOrNull()
                    14 -> parkingLng = r.intOrNull()
                    15 -> parkingTime = readLong()
                    16 -> visibility = r.stringOrNull()
                    17 -> precision = r.stringOrNull()
                    18 -> firstImportId = r.stringOrNull()
                    19 -> lastImportId = r.stringOrNull()
                    20 -> createdAt = readLong()
                    21 -> updatedAt = readLong()
                    22 -> deletedAt = readLong()
                }
            }
            return BackupActivity(
                id = id ?: broken(),
                startUtcMs = start ?: broken(),
                endUtcMs = end ?: broken(),
                startOffsetMin = startOffset ?: broken(),
                endOffsetMin = endOffset ?: broken(),
                startLatE7 = startLat ?: broken(),
                startLngE7 = startLng ?: broken(),
                endLatE7 = endLat ?: broken(),
                endLngE7 = endLng ?: broken(),
                distanceMeters = distance,
                mode = mode,
                modeProbability = modeProbability,
                probability = probability,
                parkingLatE7 = parkingLat,
                parkingLngE7 = parkingLng,
                parkingUtcMs = parkingTime,
                visibility = visibility ?: BackupFormat.DEFAULT_VISIBILITY,
                locationPrecision = precision ?: BackupFormat.DEFAULT_LOCATION_PRECISION,
                firstImportId = firstImportId ?: broken(),
                lastImportId = lastImportId ?: broken(),
                createdAt = createdAt ?: broken(),
                updatedAt = updatedAt ?: broken(),
                deletedAt = deletedAt,
            )
        }

        /** `[timeUtcMs, latE7, lngE7, offsetMin, 가져오기 번호]`. 뒤에 더 붙은 값은 모르는 것으로 건너뛴다. */
        private fun readPathPoint(): BackupPathPoint {
            r.beginArray()
            val time = readLong() ?: broken()
            val lat = r.intOrNull() ?: broken()
            val lng = r.intOrNull() ?: broken()
            val offset = r.intOrNull() ?: broken()
            val index = readLong() ?: broken()
            while (r.hasNext()) skip()
            r.endArray()
            val importId = when {
                index == -1L -> null
                index >= 0 && index < importIds.size -> importIds[index.toInt()]
                else -> broken()
            }
            return BackupPathPoint(time, lat, lng, offset, importId)
        }
    }

    /**
     * `records.json` 의 푼 바이트를 읽으며 세고 SHA-256 을 구한다.
     * - manifest 가 알린 크기([declared])를 넘는 순간 멈춘다. 끝없이 풀리는 파일을 끝까지 읽지 않는다([declared] 는 상한 이하임을 먼저 확인했다).
     * - 기록 하나(또는 키 하나)가 [MAX_RECORD_BYTES] 를 넘으면 멈춘다. 라이브러리가 값 하나를 통째로 메모리에 담기 때문이다.
     *   이 앱이 만드는 기록은 이보다 훨씬 작다. [skipping] 안에서 읽은 바이트는 담지 않으므로 세지 않는다.
     *   그 앞에서 이 기록이 담은 것은 계속 센다.
     */
    private class RecordsInput(
        private val input: InputStream,
        private val declared: Long,
        private val checkCancelled: () -> Unit,
    ) : InputStream() {
        private val digest = MessageDigest.getInstance("SHA-256")
        private var marked = 0L
        private var discarding = false
        private var discarded = 0L
        var count = 0L
            private set

        /** 읽은 바이트 가운데 흘려보내지 않은 것. */
        val kept: Long get() = count - discarded

        fun mark() {
            marked = kept
        }

        fun skipping(block: () -> Unit) {
            val start = count
            discarding = true
            try {
                block()
            } finally {
                discarding = false
                discarded += count - start
            }
        }

        fun sha256(): String = digest.digest().toHex()

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            checkCancelled()
            val n = input.read(b, off, len)
            if (n > 0) {
                count += n
                if (count > declared) broken()
                if (!discarding && kept - marked > MAX_RECORD_BYTES) broken()
                digest.update(b, off, n)
            }
            return n
        }
    }

    /** 호출한 쪽의 코드가 던진 것을 라이브러리 예외와 섞이지 않게 감싼다. */
    private class FromCaller(val original: Throwable) : RuntimeException()

    companion object {
        const val DEFAULT_BATCH_SIZE = 500

        /** 기록 하나가 차지할 수 있는 `records.json` 의 바이트. */
        const val MAX_RECORD_BYTES = 4L * 1024 * 1024

        /** 한 묶음이 붙드는 `records.json` 의 바이트. 넘으면 `batchSize` 가 안 차도 넘긴다. */
        private const val MAX_BATCH_BYTES = 8L * 1024 * 1024

        /** 이 글자 수까지의 id 는 그대로 담는다. 이 앱의 id(UUID)는 36자다. */
        private const val SHORT_ID_CHARS = 64

        /** 긴 가져오기 id 를 모두 더한 글자 수의 상한. */
        private const val MAX_LONG_IMPORT_ID_CHARS = 8L * 1024 * 1024

        /**
         * `records.json` 의 정수(`Long`) 열 숫자 하나의 글자 수 상한. 이 앱이 적는 것은 20자를 넘지 않는다.
         * 긴 숫자를 `Long` 으로 바꾸는 시간은 자릿수의 제곱으로 는다. `Int`·실수 열은 길이에 비례해 기록 상한으로 충분하고,
         * manifest 는 통째로 64KiB 이하라 따로 보지 않는다.
         */
        private const val MAX_LONG_CHARS = 64

        /**
         * `placeRef` 를 견줄 때의 모양. 긴 id 는 지문만 담아, 붙드는 양이 id 의 길이를 따라 늘지 않는다.
         * 지문 꼴은 [SHORT_ID_CHARS] 보다 길어서 짧은 id 와 겹치지 않는다.
         */
        private fun placeKey(id: String): String {
            if (id.length <= SHORT_ID_CHARS) return id
            val digest = MessageDigest.getInstance("SHA-256")
            val chunk = ByteArray(8192)
            var n = 0
            // 글자(UTF-16)째로 넣는다. UTF-8 로 바꾸면 짝 없는 서로게이트가 `?` 와 같아진다.
            for (c in id) {
                chunk[n++] = (c.code shr 8).toByte()
                chunk[n++] = c.code.toByte()
                if (n == chunk.size) {
                    digest.update(chunk)
                    n = 0
                }
            }
            digest.update(chunk, 0, n)
            return "#" + digest.digest().toHex()
        }

        private inline fun fromCaller(block: () -> Unit) {
            try {
                block()
            } catch (t: Throwable) {
                throw FromCaller(t)
            }
        }

        private fun broken(): Nothing = throw BackupException(BackupErrorKind.BROKEN)

        private fun notOurs(): Nothing = throw BackupException(BackupErrorKind.NOT_OURS)

        // ---- 자료형이 틀리면 「온전하지 않음」. 문자열을 숫자로 바꿔 읽지 않는다. ----

        private fun JsonReader.stringOrNull(): String? = typed(JsonReader.Token.STRING) { nextString() }

        private fun JsonReader.longOrNull(): Long? = typed(JsonReader.Token.NUMBER) { nextLong() }

        private fun JsonReader.intOrNull(): Int? = typed(JsonReader.Token.NUMBER) { nextInt() }

        private fun JsonReader.doubleOrNull(): Double? = typed(JsonReader.Token.NUMBER) { nextDouble() }

        private fun JsonReader.booleanOrNull(): Boolean? = typed(JsonReader.Token.BOOLEAN) { nextBoolean() }

        private inline fun <T : Any> JsonReader.typed(expected: JsonReader.Token, read: JsonReader.() -> T): T? {
            val token = peek()
            if (token == expected) return read()
            if (token != JsonReader.Token.NULL) broken()
            nextNull<Any>()
            return null
        }

        private val TOP = JsonReader.Options.of(*SECTIONS)

        private val IMPORT_KEYS = options("import_record")
        private val PLACE_KEYS = options("place")
        private val VISIT_KEYS = options("visit")
        private val ACTIVITY_KEYS = options("activity")

        /** `import_record` 의 열 가운데 뒤쪽의 건수 열 18개. */
        private const val IMPORT_COUNTERS = 18

        /** 키의 차례는 [BackupColumns.FILE] 의 차례다. 위의 `when` 번호가 이 차례를 따른다. */
        private fun options(table: String) = JsonReader.Options.of(*BackupColumns.FILE.getValue(table).toTypedArray())
    }
}
