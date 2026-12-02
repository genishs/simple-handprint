package com.sgshs.simple.handprint.core.parse

import com.sgshs.simple.handprint.core.geo.LatLngE7
import com.sgshs.simple.handprint.core.geo.LatLngParser
import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.core.time.ParsedTime
import com.sgshs.simple.handprint.core.time.TimeParser
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.JsonReader
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * 타임라인 내보내기 파일을 **한 구간씩** 읽는다(decisions.md 3절, 0.1-plan.md T4).
 * 메모리는 파일 크기가 아니라 묶음 크기([batchSize])에 비례한다.
 *
 * - 형식을 판별한다. 기기 내보내기(`semanticSegments`)만 읽고, 나머지 형식은 알아본 즉시 멈추고 [ExportSummary.format] 으로 알린다.
 * - 너그럽게 읽는다: 모르는 키는 건너뛰고 센다. 아는 종류가 없는 구간·필수 필드가 빠진 구간은 건너뛰고 센다.
 *   키 순서·구간 정렬은 가정하지 않는다. `rawSignals`·`userLocationProfile` 은 **읽지 않고** 건너뛴다.
 * - JSON 문법이 깨졌거나 중간에 잘렸으면 [ExportParseException] (값 없는 오류). 구간 하나의 결함은 오류가 아니다.
 * - 경로 점의 오프셋은 바로 앞에 나온 오프셋 필드 있는 구간의 값을 물려받는다(decisions.md 7절).
 * - 한 번에 한 파일만 읽는다. 인스턴스는 재사용해도 되지만 같은 시각에 두 번 부르면 안 된다.
 *
 * 값(좌표·장소 ID·시각)을 로그·예외 메시지에 남기지 않는다.
 *
 * 극단 입력에 메모리가 파일 크기에 끌려가지 않게 상한을 둔다: 문자열 값 하나는 [MAX_STRING_RAW_BYTES] 바이트까지만 메모리에 담고(넘으면 나머지는
 * 담지 않고 흘려보내 「없음」), 경로 구간 하나의 점은 [maxPointsPerSegment] 개까지만 모은다(넘으면 그 구간을 건너뜀). 숫자가 무한대(`1e999`)면 「없음」이다.
 *
 * @param batchSize 종류별로 이 수만큼 모이면 [ExportSink] 로 넘긴다.
 * @param maxPointsPerSegment 경로 구간 하나가 이 수를 넘는 점을 가지면 구간 전체를 건너뛰고 [ExportSummary.skippedSegments] 로 센다.
 */
class ExportReader(
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val maxPointsPerSegment: Int = DEFAULT_MAX_POINTS_PER_SEGMENT,
) {
    init {
        require(batchSize >= 1) { "batchSize >= 1" }
        require(maxPointsPerSegment >= 1) { "maxPointsPerSegment >= 1" }
    }

    /**
     * @param input 읽을 파일. 이 함수는 닫지 않는다(호출한 쪽이 닫는다).
     * @param progress 읽은 바이트가 [PROGRESS_STEP_BYTES] 늘 때마다, 그리고 끝날 때 불린다.
     * @param isCancelled 참이면 [ExportCancelledException] 으로 멈춘다. 구간마다, 그리고 큰 덩어리를 건너뛰는 중에도 본다.
     */
    fun read(
        input: InputStream,
        sink: ExportSink = ExportSink.NONE,
        progress: ProgressListener? = null,
        isCancelled: () -> Boolean = { false },
    ): ExportSummary = Run(input, sink, progress, isCancelled).execute()

    private inner class Run(
        input: InputStream,
        private val sink: ExportSink,
        private val progress: ProgressListener?,
        private val isCancelled: () -> Boolean,
    ) {
        private val counting = CountingInput(input)
        private lateinit var r: JsonReader

        // ---- 집계 ----
        private var segments = 0L
        private var visits = 0L
        private var activities = 0L
        private var paths = 0L
        private var pathPoints = 0L
        private var memories = 0L
        private var visitsNoLevel = 0L
        private var skippedSegments = 0L
        private var unknownKinds = 0L
        private var skippedPathPoints = 0L
        private var unknownFields = 0L
        private var droppedValues = 0L
        private var rangeStartUtcMs = Long.MAX_VALUE
        private var rangeEndUtcMs = Long.MIN_VALUE
        private var firstLocalDate = Int.MAX_VALUE
        private var lastLocalDate = Int.MIN_VALUE
        private var anyRange = false

        // ---- 묶음 ----
        private var visitBatch = ArrayList<Visit>(minOf(batchSize, 1024))
        private var activityBatch = ArrayList<Activity>(minOf(batchSize, 1024))
        private var pointBatch = ArrayList<PathPoint>(minOf(batchSize, 1024))

        /** 바로 앞에 나온 「오프셋 필드 있는 구간」의 현지 오프셋(분). 없으면 `null`. */
        private var inheritedOffset: Int? = null

        private val seg = SegmentState()

        // 문자열 하나를 읽는 데 쓰는 버퍼(되풀이해 쓴다). raw: 따옴표까지 포함한 원문, 상한 + 1 바이트까지만 모은다.
        // rest: 상한을 넘은 나머지를 흘려보내는 자리(작은 조각씩 읽고 바로 비운다).
        private val raw = Buffer()
        private val rest = Buffer()

        fun execute(): ExportSummary {
            try {
                checkCancelled() // 처음부터 취소된 경우: 구간이 하나도 없는 파일도 취소로 끝난다
                val source: BufferedSource = counting.source().buffer()
                if (source.rangeEquals(0, UTF8_BOM)) source.skip(UTF8_BOM.size.toLong())
                r = JsonReader.of(source)
                val format = readDocument()
                flushAll()
                progress?.onProgress(counting.bytes, segments)
                return summary(format)
            } catch (e: ExportCancelledException) {
                throw e
            } catch (e: ExportParseException) {
                throw e
            } catch (e: EOFException) {
                throw fail(if (counting.bytes == 0L) ExportErrorKind.EMPTY else ExportErrorKind.TRUNCATED)
            } catch (e: JsonEncodingException) {
                throw fail(if (counting.bytes == 0L) ExportErrorKind.EMPTY else ExportErrorKind.SYNTAX)
            } catch (e: JsonDataException) {
                throw fail(ExportErrorKind.STRUCTURE)
            } catch (e: IOException) {
                throw fail(ExportErrorKind.IO)
            }
        }

        /** 라이브러리 예외는 메시지에 값이 섞일 수 있어 원인으로 잇지 않고 버린다. */
        private fun fail(kind: ExportErrorKind): ExportParseException {
            val path = if (::r.isInitialized) sanitizePath(r.path) else "$"
            return ExportParseException(kind, path, counting.bytes)
        }

        private fun summary(format: ExportFormat) = ExportSummary(
            format = format,
            segments = segments,
            visits = visits,
            activities = activities,
            paths = paths,
            pathPoints = pathPoints,
            memories = memories,
            visitsNoLevel = visitsNoLevel,
            skippedSegments = skippedSegments,
            unknownKinds = unknownKinds,
            skippedPathPoints = skippedPathPoints,
            unknownFields = unknownFields,
            droppedValues = droppedValues,
            rangeStartUtcMs = if (anyRange) rangeStartUtcMs else null,
            rangeEndUtcMs = if (anyRange) rangeEndUtcMs else null,
            firstLocalDate = if (anyRange) firstLocalDate else null,
            lastLocalDate = if (anyRange) lastLocalDate else null,
            bytesRead = counting.bytes,
        )

        // ---- 최상위 ----

        private fun readDocument(): ExportFormat {
            // 공백·BOM 뿐인 입력은 첫 값을 읽으려는 순간 끝난다 → 빈 파일이다(잘린 파일이 아니다).
            val first = try {
                r.peek()
            } catch (e: EOFException) {
                throw fail(ExportErrorKind.EMPTY)
            }
            when (first) {
                JsonReader.Token.BEGIN_ARRAY -> return ExportFormat.IPHONE
                JsonReader.Token.BEGIN_OBJECT -> Unit
                else -> {
                    r.skipValue()
                    return ExportFormat.UNKNOWN
                }
            }
            var format = ExportFormat.UNKNOWN
            r.beginObject()
            while (r.hasNext()) {
                when (r.selectName(TOP)) {
                    TOP_SEGMENTS -> {
                        if (format == ExportFormat.UNKNOWN && r.peek() == JsonReader.Token.BEGIN_ARRAY) {
                            format = ExportFormat.DEVICE_EXPORT
                            readSegments()
                        } else {
                            r.skipValue()
                            unknownFields++
                        }
                    }
                    TOP_LOCATIONS -> {
                        if (format == ExportFormat.UNKNOWN) return ExportFormat.TAKEOUT_RECORDS
                        r.skipValue()
                        unknownFields++
                    }
                    TOP_OBJECTS -> {
                        if (format == ExportFormat.UNKNOWN) return ExportFormat.TAKEOUT_SEMANTIC
                        r.skipValue()
                        unknownFields++
                    }
                    TOP_RAW, TOP_PROFILE -> r.skipValue() // 읽지 않는다(decisions.md 3절)
                    else -> {
                        r.skipName()
                        r.skipValue()
                        unknownFields++
                    }
                }
            }
            r.endObject()
            // 닫는 괄호 뒤에 글자가 더 있으면 깨진 파일이다.
            if (r.peek() != JsonReader.Token.END_DOCUMENT) throw fail(ExportErrorKind.SYNTAX)
            return format
        }

        private fun readSegments() {
            r.beginArray()
            while (r.hasNext()) {
                checkCancelled()
                readSegment()
            }
            r.endArray()
        }

        // ---- 구간 ----

        private fun readSegment() {
            segments++
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                skippedSegments++
                return
            }
            seg.reset()
            fields(SEG) { index ->
                when (index) {
                    SEG_START -> seg.startTime = stringOrNull()
                    SEG_END -> seg.endTime = stringOrNull()
                    SEG_START_OFFSET -> seg.startOffsetField = offsetOrNull()
                    SEG_END_OFFSET -> seg.endOffsetField = offsetOrNull()
                    SEG_VISIT -> readVisit()
                    SEG_ACTIVITY -> readActivity()
                    SEG_PATH -> readPath()
                    SEG_MEMORY -> {
                        r.skipValue()
                        seg.memory = true
                        seg.kinds++
                    }
                }
            }
            finishSegment()
        }

        private fun readVisit() {
            seg.visit = true
            seg.kinds++
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                return
            }
            fields(VISIT) { index ->
                when (index) {
                    VISIT_LEVEL -> {
                        val v = intOrNull()
                        seg.hasLevel = v != null
                        seg.level = v ?: Visit.NO_LEVEL
                    }
                    VISIT_PROBABILITY -> seg.visitProbability = numberOrNull()
                    VISIT_CANDIDATE -> readVisitCandidate()
                }
            }
        }

        private fun readVisitCandidate() {
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                return
            }
            fields(VISIT_CAND) { index ->
                when (index) {
                    CAND_PLACE_ID -> seg.placeId = stringOrNull()
                    CAND_SEMANTIC_TYPE -> seg.semanticType = stringOrNull()
                    CAND_PROBABILITY -> seg.candidateProbability = numberOrNull()
                    CAND_PLACE_LOCATION -> seg.visitLocation = readLatLngObject()
                }
            }
        }

        private fun readActivity() {
            seg.activity = true
            seg.kinds++
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                return
            }
            fields(ACTIVITY) { index ->
                when (index) {
                    ACT_START -> seg.from = readLatLngObject()
                    ACT_END -> seg.to = readLatLngObject()
                    ACT_DISTANCE -> seg.distance = numberOrNull()
                    ACT_CANDIDATE -> readActivityCandidate()
                    ACT_PROBABILITY -> seg.activityProbability = numberOrNull()
                    ACT_PARKING -> readParking()
                }
            }
        }

        private fun readActivityCandidate() {
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                return
            }
            fields(ACT_CAND) { index ->
                when (index) {
                    ACT_CAND_TYPE -> seg.mode = stringOrNull()
                    ACT_CAND_PROBABILITY -> seg.modeProbability = numberOrNull()
                }
            }
        }

        private fun readParking() {
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                return
            }
            fields(PARKING) { index ->
                when (index) {
                    PARKING_LOCATION -> seg.parking = readLatLngObject()
                    PARKING_TIME -> seg.parkingTime = stringOrNull()
                }
            }
        }

        private fun readPath() {
            seg.path = true
            seg.kinds++
            if (r.peek() != JsonReader.Token.BEGIN_ARRAY) {
                r.skipValue()
                return
            }
            r.beginArray()
            while (r.hasNext()) {
                if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                    r.skipValue()
                    seg.badPoints++
                    continue
                }
                if (seg.points.size >= maxPointsPerSegment) { // 상한: 더 모으지 않고 읽지도 않고 넘긴다. 구간은 끝에서 통째로 건너뛴다.
                    seg.tooManyPoints = true
                    r.skipValue()
                    continue
                }
                var point: LatLngE7? = null
                var time: ParsedTime? = null
                fields(POINT) { index ->
                    when (index) {
                        POINT_POINT -> point = stringOrNull()?.let { LatLngParser.parse(it) }
                        POINT_TIME -> time = stringOrNull()?.let { TimeParser.parse(it) }
                    }
                }
                val p = point
                val t = time
                if (p == null || t == null) {
                    seg.badPoints++
                } else {
                    val offset = inheritedOffset ?: t.offsetMinutes
                    seg.points.add(PathPoint(t.utcMs, p.latE7, p.lngE7, offset, LocalDates.fromInstant(t.utcMs, offset)))
                }
            }
            r.endArray()
        }

        /** `{ "latLng": "…" }` 꼴의 객체에서 좌표를 읽는다. 객체가 아니거나 못 읽으면 `null`. */
        private fun readLatLngObject(): LatLngE7? {
            if (r.peek() != JsonReader.Token.BEGIN_OBJECT) {
                r.skipValue()
                return null
            }
            var result: LatLngE7? = null
            fields(LATLNG) { result = stringOrNull()?.let { LatLngParser.parse(it) } }
            return result
        }

        private fun finishSegment() {
            // 오프셋 필드를 가진 구간이면 다음 경로 구간이 물려받는다(끝 쪽 값이 가장 최근 상태다).
            val startField = seg.startOffsetField
            val endField = seg.endOffsetField
            val carried = endField ?: startField

            when {
                seg.kinds == 0 -> unknownKinds++
                seg.kinds > 1 -> skippedSegments++
                seg.memory -> memories++ // 0.1 은 세기만 한다. 시각이 틀려도 센다.
                else -> emitKnownSegment(startField, endField)
            }
            if (carried != null) inheritedOffset = carried
        }

        private fun emitKnownSegment(startField: Int?, endField: Int?) {
            val start = seg.startTime?.let { TimeParser.parse(it) }
            val end = seg.endTime?.let { TimeParser.parse(it) }
            if (start == null || end == null) {
                skippedSegments++
                return
            }
            when {
                seg.visit -> {
                    val loc = seg.visitLocation
                    if (loc == null) {
                        skippedSegments++
                        return
                    }
                    val so = startField ?: start.offsetMinutes
                    val eo = endField ?: end.offsetMinutes
                    val sd = LocalDates.fromInstant(start.utcMs, so)
                    val ed = LocalDates.fromInstant(end.utcMs, eo)
                    if (!seg.hasLevel) visitsNoLevel++
                    visits++
                    widenRange(start.utcMs, end.utcMs, sd, ed)
                    visitBatch.add(
                        Visit(
                            start.utcMs, end.utcMs, so, eo, sd, ed, seg.level, seg.placeId,
                            loc.latE7, loc.lngE7, seg.semanticType, seg.visitProbability, seg.candidateProbability,
                        ),
                    )
                    if (visitBatch.size >= batchSize) flushVisits()
                }
                seg.activity -> {
                    val from = seg.from
                    val to = seg.to
                    if (from == null || to == null) {
                        skippedSegments++
                        return
                    }
                    val so = startField ?: start.offsetMinutes
                    val eo = endField ?: end.offsetMinutes
                    val sd = LocalDates.fromInstant(start.utcMs, so)
                    val ed = LocalDates.fromInstant(end.utcMs, eo)
                    val parking = seg.parking
                    val parkingTime = if (parking != null) seg.parkingTime?.let { TimeParser.parse(it) } else null
                    activities++
                    widenRange(start.utcMs, end.utcMs, sd, ed)
                    activityBatch.add(
                        Activity(
                            start.utcMs, end.utcMs, so, eo, sd, ed,
                            from.latE7, from.lngE7, to.latE7, to.lngE7,
                            seg.distance, seg.mode, seg.modeProbability, seg.activityProbability,
                            parking?.latE7, parking?.lngE7, parkingTime?.utcMs,
                        ),
                    )
                    if (activityBatch.size >= batchSize) flushActivities()
                }
                else -> { // path
                    if (seg.tooManyPoints) {
                        skippedSegments++
                        return
                    }
                    // 경로 구간엔 오프셋 필드가 없다. 물려받은 값으로 날짜를 정한다.
                    val so = inheritedOffset ?: start.offsetMinutes
                    val eo = inheritedOffset ?: end.offsetMinutes
                    paths++
                    skippedPathPoints += seg.badPoints
                    widenRange(start.utcMs, end.utcMs, LocalDates.fromInstant(start.utcMs, so), LocalDates.fromInstant(end.utcMs, eo))
                    for (p in seg.points) {
                        pointBatch.add(p)
                        pathPoints++
                        if (pointBatch.size >= batchSize) flushPoints()
                    }
                }
            }
        }

        private fun widenRange(startMs: Long, endMs: Long, startDate: Int, endDate: Int) {
            anyRange = true
            if (startMs < rangeStartUtcMs) rangeStartUtcMs = startMs
            if (endMs < rangeStartUtcMs) rangeStartUtcMs = endMs
            if (endMs > rangeEndUtcMs) rangeEndUtcMs = endMs
            if (startMs > rangeEndUtcMs) rangeEndUtcMs = startMs
            val lo = minOf(startDate, endDate)
            val hi = maxOf(startDate, endDate)
            if (lo < firstLocalDate) firstLocalDate = lo
            if (hi > lastLocalDate) lastLocalDate = hi
        }

        // ---- 묶음 내보내기 ----

        private fun flushVisits() {
            if (visitBatch.isEmpty()) return
            val b = visitBatch
            visitBatch = ArrayList(minOf(batchSize, 1024))
            sink.onVisits(b)
        }

        private fun flushActivities() {
            if (activityBatch.isEmpty()) return
            val b = activityBatch
            activityBatch = ArrayList(minOf(batchSize, 1024))
            sink.onActivities(b)
        }

        private fun flushPoints() {
            if (pointBatch.isEmpty()) return
            val b = pointBatch
            pointBatch = ArrayList(minOf(batchSize, 1024))
            sink.onPathPoints(b)
        }

        private fun flushAll() {
            flushVisits()
            flushActivities()
            flushPoints()
        }

        // ---- JSON 도우미: 자료형이 틀리면 오류가 아니라 「없음」으로 본다 ----

        /** 객체의 키를 돌며 아는 키는 [onField] 에, 모르는 키는 건너뛰며 센다. [onField] 는 값을 반드시 소비해야 한다. */
        private inline fun fields(options: JsonReader.Options, onField: (Int) -> Unit) {
            r.beginObject()
            while (r.hasNext()) {
                val index = r.selectName(options)
                if (index == -1) {
                    r.skipName()
                    r.skipValue()
                    unknownFields++
                } else {
                    onField(index)
                }
            }
            r.endObject()
        }

        /**
         * 문자열이면 읽고, 아니면 건너뛰어 `null`. 값이 [MAX_STRING_RAW_BYTES] 바이트를 넘으면 **담지 않고 흘려보내** `null` 이다
         * (32MB 짜리 장소 ID 하나가 메모리를 먹지 않게). 이 형식의 문자열은 시각·좌표·식별자라 그보다 훨씬 짧다.
         */
        private fun stringOrNull(): String? {
            if (r.peek() != JsonReader.Token.STRING) {
                r.skipValue()
                return null
            }
            raw.clear()
            r.nextSource().use { src ->
                while (true) {
                    val room = MAX_STRING_RAW_BYTES + 1 - raw.size
                    val n = if (room > 0) src.read(raw, minOf(room, STRING_CHUNK_BYTES)) else src.read(rest, STRING_CHUNK_BYTES).also { rest.clear() }
                    if (n == -1L) break
                }
            }
            if (raw.size > MAX_STRING_RAW_BYTES) {
                droppedValues++
                return null
            }
            // 백슬래시(이스케이프)가 없으면 앞뒤 따옴표만 떼면 된다. 있으면 작은 입력이라 한 번 더 해석한다.
            if (raw.indexOf(BACKSLASH) == -1L) {
                raw.skip(1)
                return raw.readUtf8(raw.size - 1)
            }
            return JsonReader.of(raw).nextString()
        }

        /** 숫자면 읽고, 아니면 건너뛰어 `null`. `1e999` 처럼 무한대가 되는 값도 「없음」이다(라이브러리 예외로 파일 전체를 죽이지 않는다). */
        private fun numberOrNull(): Double? {
            if (r.peek() != JsonReader.Token.NUMBER) {
                r.skipValue()
                return null
            }
            val d = r.nextString().toDoubleOrNull()
            if (d == null || d.isNaN() || d.isInfinite()) {
                droppedValues++
                return null
            }
            return d
        }

        private fun intOrNull(): Int? {
            val d = numberOrNull() ?: return null
            val i = d.toInt()
            return if (i.toDouble() == d) i else null
        }

        /** 오프셋 필드: 정수이고 ±18시간 안이어야 쓴다. 아니면 없는 것으로 본다. */
        private fun offsetOrNull(): Int? = intOrNull()?.takeIf { TimeParser.isValidOffsetMinutes(it) }

        private fun checkCancelled() {
            if (isCancelled()) throw ExportCancelledException()
        }

        /** 입력 스트림을 감싸 읽은 바이트를 세고, 일정량마다 진행률을 알리고 취소를 본다. 큰 덩어리를 건너뛰는 중에도 부른다. */
        private inner class CountingInput(input: InputStream) : FilterInputStream(input) {
            var bytes = 0L
                private set
            private var lastTick = 0L

            override fun read(): Int {
                val b = super.read()
                if (b >= 0) advance(1)
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) advance(n)
                return n
            }

            override fun skip(n: Long): Long {
                val s = super.skip(n)
                if (s > 0) advance(s)
                return s
            }

            private fun advance(n: Long) {
                bytes += n
                if (bytes - lastTick >= PROGRESS_STEP_BYTES) {
                    lastTick = bytes
                    checkCancelled()
                    progress?.onProgress(bytes, segments)
                }
            }

            private fun advance(n: Int) = advance(n.toLong())

            override fun markSupported(): Boolean = false
            override fun mark(readlimit: Int) = Unit
            override fun reset() = throw IOException("mark/reset not supported")
        }
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 500

        /** 경로 구간 하나가 모을 수 있는 점의 기본 상한. 실제 구간은 이보다 훨씬 작다(200만 점 구간이면 메모리가 모자란다). */
        const val DEFAULT_MAX_POINTS_PER_SEGMENT = 100_000

        /** 문자열 값 하나를 읽는 원문 상한(바이트, 따옴표·이스케이프 포함). 넘으면 메모리에 담지 않고 흘려보내 「없음」으로 본다. */
        const val MAX_STRING_RAW_BYTES = 4096L

        private const val BACKSLASH: Byte = 0x5C

        /** 긴 문자열을 흘려보낼 때 한 번에 읽는 바이트. */
        private const val STRING_CHUNK_BYTES = 8192L

        /** 진행률을 알리는 간격(읽은 바이트). */
        const val PROGRESS_STEP_BYTES = 256L * 1024

        private val UTF8_BOM = okio.ByteString.of(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        // 최상위 키
        private val TOP = JsonReader.Options.of("semanticSegments", "locations", "timelineObjects", "rawSignals", "userLocationProfile")
        private const val TOP_SEGMENTS = 0
        private const val TOP_LOCATIONS = 1
        private const val TOP_OBJECTS = 2
        private const val TOP_RAW = 3
        private const val TOP_PROFILE = 4

        // 구간
        private val SEG = JsonReader.Options.of(
            "startTime", "endTime", "startTimeTimezoneUtcOffsetMinutes", "endTimeTimezoneUtcOffsetMinutes",
            "visit", "activity", "timelinePath", "timelineMemory",
        )
        private const val SEG_START = 0
        private const val SEG_END = 1
        private const val SEG_START_OFFSET = 2
        private const val SEG_END_OFFSET = 3
        private const val SEG_VISIT = 4
        private const val SEG_ACTIVITY = 5
        private const val SEG_PATH = 6
        private const val SEG_MEMORY = 7

        // visit
        private val VISIT = JsonReader.Options.of("hierarchyLevel", "probability", "topCandidate")
        private const val VISIT_LEVEL = 0
        private const val VISIT_PROBABILITY = 1
        private const val VISIT_CANDIDATE = 2
        private val VISIT_CAND = JsonReader.Options.of("placeId", "semanticType", "probability", "placeLocation")
        private const val CAND_PLACE_ID = 0
        private const val CAND_SEMANTIC_TYPE = 1
        private const val CAND_PROBABILITY = 2
        private const val CAND_PLACE_LOCATION = 3

        // activity
        private val ACTIVITY = JsonReader.Options.of("start", "end", "distanceMeters", "topCandidate", "probability", "parking")
        private const val ACT_START = 0
        private const val ACT_END = 1
        private const val ACT_DISTANCE = 2
        private const val ACT_CANDIDATE = 3
        private const val ACT_PROBABILITY = 4
        private const val ACT_PARKING = 5
        private val ACT_CAND = JsonReader.Options.of("type", "probability")
        private const val ACT_CAND_TYPE = 0
        private const val ACT_CAND_PROBABILITY = 1
        private val PARKING = JsonReader.Options.of("location", "startTime")
        private const val PARKING_LOCATION = 0
        private const val PARKING_TIME = 1

        // 좌표를 품은 객체, 경로 점
        private val LATLNG = JsonReader.Options.of("latLng")
        private val POINT = JsonReader.Options.of("point", "time")
        private const val POINT_POINT = 0
        private const val POINT_TIME = 1

        private val NAME_PIECE = Regex("""(\$|[A-Za-z_]{1,40})(\[[0-9]{1,12}])*""")

        /**
         * JSON 경로에서 값처럼 생긴 키 이름을 가린다. 이 형식의 키는 영문자뿐인 이름이라, 영문자·밑줄만으로 된 이름과 `[번호]` 만 남기고
         * 나머지 토막(숫자·기호가 섞인 것, 너무 긴 것)은 `?` 로 바꾼다. 키 이름에 좌표 같은 값이 실려도 새지 않게 하려는 것이다.
         */
        internal fun sanitizePath(path: String): String {
            val sb = StringBuilder()
            for ((i, piece) in path.split('.').withIndex()) {
                if (sb.length >= 200) break
                if (i > 0) sb.append('.')
                sb.append(if (NAME_PIECE.matches(piece)) piece else "?")
            }
            return sb.toString().take(200)
        }
    }
}

/** 구간 하나를 읽는 동안 모으는 값. 구간마다 [reset] 해서 다시 쓴다. */
private class SegmentState {
    var startTime: String? = null
    var endTime: String? = null
    var startOffsetField: Int? = null
    var endOffsetField: Int? = null
    var kinds = 0
    var visit = false
    var activity = false
    var path = false
    var memory = false

    // visit
    var level = Visit.NO_LEVEL
    var hasLevel = false
    var visitProbability: Double? = null
    var placeId: String? = null
    var semanticType: String? = null
    var candidateProbability: Double? = null
    var visitLocation: LatLngE7? = null

    // activity
    var from: LatLngE7? = null
    var to: LatLngE7? = null
    var distance: Double? = null
    var mode: String? = null
    var modeProbability: Double? = null
    var activityProbability: Double? = null
    var parking: LatLngE7? = null
    var parkingTime: String? = null

    // path
    val points = ArrayList<PathPoint>()
    var badPoints = 0L
    var tooManyPoints = false

    fun reset() {
        startTime = null; endTime = null; startOffsetField = null; endOffsetField = null
        kinds = 0; visit = false; activity = false; path = false; memory = false
        level = Visit.NO_LEVEL; hasLevel = false; visitProbability = null; placeId = null
        semanticType = null; candidateProbability = null; visitLocation = null
        from = null; to = null; distance = null; mode = null; modeProbability = null
        activityProbability = null; parking = null; parkingTime = null
        points.clear(); badPoints = 0; tooManyPoints = false
    }
}
