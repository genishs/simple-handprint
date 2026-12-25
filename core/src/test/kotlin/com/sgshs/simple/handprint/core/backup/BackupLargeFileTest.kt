package com.sgshs.simple.handprint.core.backup

import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 합성 150MB 내보내기와 같은 규모의 기록을 **힙 64MB** 로 백업 파일에 쓰고 다시 읽는다(0.2-plan.md T2·「규모 목표」).
 * 기록을 통째로 모으거나 파일을 통째로 담으면 여기서 죽는다. 기본 `test` 에서는 빠지고 `:core:largeFileTest` 가 돌린다.
 *
 * 시험 자료는 합성 파일을 종류마다 한 번씩 다시 파싱해 흘려 넣는다. 재는 쓰기 시간은 [BackupWriter] 안에서 보낸 시간만이다.
 * 살아 있는 힙은 `LargeFileTest` 와 같은 방법(수집을 강제한 뒤)으로 잰다. 시간을 재는 실행에서는 재지 않는다.
 * 작게 압축되는 나쁜 파일이 같은 힙을 터뜨리지 않는 것도 여기서 본다.
 */
class BackupLargeFileTest {
    companion object {
        private const val LIVE_HEAP_LIMIT_MB = 24L
        private const val SAMPLE_EVERY_RECORDS = 25_000L
        private const val MAX_FILE_BYTES = 20L * 1_000_000 // 「파일 크기 20MB 이하」

        private lateinit var dir: File
        private lateinit var source: File

        @BeforeClass
        @JvmStatic
        fun makeSource() {
            dir = File("build/large-file-test-backup").absoluteFile
            dir.mkdirs()
            source = File(dir, "large.fixture.json")
            val cfg = SyntheticConfig(seed = 20260101L, targetBytes = 150L shl 20)
            BufferedOutputStream(source.outputStream(), 1 shl 16).use { SyntheticExport(cfg).write(it) }
        }

        @AfterClass
        @JvmStatic
        fun remove() {
            dir.deleteRecursively()
        }
    }

    /** 순서까지 견주는 한 줄 요약. 기록을 모으지 않는다. */
    private class Digest {
        val counts = LongArray(5)
        val hashes = LongArray(5)

        fun add(kind: Int, items: List<Any>) {
            for (i in items) {
                counts[kind]++
                hashes[kind] = hashes[kind] * 31 + i.hashCode()
            }
        }
    }

    private class Heap {
        var peak = 0L
        private var next = 0L

        fun sample(records: Long) {
            if (records < next) return
            next = records + SAMPLE_EVERY_RECORDS
            now()
        }

        fun now() {
            System.gc()
            val rt = Runtime.getRuntime()
            peak = maxOf(peak, rt.totalMemory() - rt.freeMemory())
        }
    }

    private fun parse(sink: ExportSink) {
        source.inputStream().use { ExportReader().read(it, sink) }
    }

    private class Written(val manifest: BackupManifest, val digest: Digest, val writerNanos: Long, val totalNanos: Long)

    private fun write(target: File, heap: Heap?): Written {
        var clock = 0L // UUID v7 의 시각을 실행마다 같게
        val ids = UuidV7(clock = { 1741400000000 + clock++ / 50 }, random = java.util.Random(5))
        val importId = ids.next().toString()
        val placeIds = HashMap<String, String>()
        val digest = Digest()
        var inWriter = 0L
        var blockEnd = 0L
        val start = System.nanoTime()

        fun <T : Any> emit(kind: Int, batch: List<T>, call: (List<T>) -> Unit) {
            digest.add(kind, batch)
            val t = System.nanoTime()
            call(batch)
            inWriter += System.nanoTime() - t
        }

        val manifest = target.outputStream().buffered(1 shl 16).use { out ->
            val m = BackupWriter().write(out, HEADER, progress = heap?.let { h -> BackupProgressListener { n, _ -> h.sample(n) } }) {
                emit(0, listOf(doneImport().copy(id = importId)), ::imports)
                parse(object : ExportSink {
                    override fun onVisits(batch: List<Visit>) {
                        val places = batch.mapNotNull { v ->
                            val google = v.placeId ?: return@mapNotNull null
                            if (google in placeIds) return@mapNotNull null
                            val id = ids.next().toString()
                            placeIds[google] = id
                            BackupPlace(id, google, v.latE7, v.lngE7, null, false, null, null, null, 1741400001000, 1741400001000, null)
                        }
                        emit(1, places, ::places)
                    }
                })
                parse(object : ExportSink {
                    override fun onVisits(batch: List<Visit>) = emit(2, batch.map { v ->
                        BackupVisit(
                            ids.next().toString(), v.startUtcMs, v.endUtcMs, v.hierarchyLevel, v.startOffsetMinutes, v.endOffsetMinutes,
                            v.placeId?.let { placeIds.getValue(it) }, v.latE7, v.lngE7, v.semanticType, v.probability, v.candidateProbability,
                            "private", "exact", null, null, null, importId, importId, 1741400001000, 1741400001000, null,
                        )
                    }, ::visits)
                })
                parse(object : ExportSink {
                    override fun onActivities(batch: List<Activity>) = emit(3, batch.map { a ->
                        BackupActivity(
                            ids.next().toString(), a.startUtcMs, a.endUtcMs, a.startOffsetMinutes, a.endOffsetMinutes,
                            a.startLatE7, a.startLngE7, a.endLatE7, a.endLngE7, a.distanceMeters, a.mode, a.modeProbability, a.probability,
                            a.parkingLatE7, a.parkingLngE7, a.parkingUtcMs, "private", "exact", importId, importId,
                            1741400001000, 1741400001000, null,
                        )
                    }, ::activities)
                })
                parse(object : ExportSink {
                    override fun onPathPoints(batch: List<PathPoint>) = emit(4, batch.map { p ->
                        BackupPathPoint(p.timeUtcMs, p.latE7, p.lngE7, p.offsetMinutes, importId)
                    }, ::pathPoints)
                })
                heap?.now()
                blockEnd = System.nanoTime()
            }
            inWriter += System.nanoTime() - blockEnd
            m
        }
        return Written(manifest, digest, inWriter, System.nanoTime() - start)
    }

    private fun readInto(file: File, heap: Heap?): Pair<BackupManifest, Digest> {
        val digest = Digest()
        var done = 0L
        fun got(kind: Int, batch: List<Any>) {
            digest.add(kind, batch)
            done += batch.size
            heap?.sample(done)
        }
        val manifest = BackupReader().read(file, object : BackupSink {
            override fun onImports(batch: List<BackupImport>) = got(0, batch)
            override fun onPlaces(batch: List<BackupPlace>) = got(1, batch)
            override fun onVisits(batch: List<BackupVisit>) = got(2, batch)
            override fun onActivities(batch: List<BackupActivity>) = got(3, batch)
            override fun onPathPoints(batch: List<BackupPathPoint>) = got(4, batch)
        })
        heap?.now()
        return manifest to digest
    }

    @Test
    fun aLargeBackupIsWrittenAndReadWithinASmallHeap() {
        assertTrue("힙 상한이 64MB 다: ${Runtime.getRuntime().maxMemory()}", Runtime.getRuntime().maxMemory() <= 80L shl 20)
        val target = File(dir, "large" + BackupFormat.FILE_EXTENSION)

        val timed = write(target, null)
        val readStart = System.nanoTime()
        val (manifest, digest) = readInto(target, null)
        val readNanos = System.nanoTime() - readStart
        val plainStart = System.nanoTime()
        BackupReader().read(target)
        val plainNanos = System.nanoTime() - plainStart

        assertEquals(timed.manifest, manifest)
        assertEquals(timed.digest.counts.toList(), digest.counts.toList())
        assertEquals("값과 순서", timed.digest.hashes.toList(), digest.hashes.toList())
        assertTrue("방문 ${manifest.counts.visits}", manifest.counts.visits > 50_000)
        assertTrue("이동 ${manifest.counts.activities}", manifest.counts.activities > 45_000)
        assertTrue("경로 점 ${manifest.counts.pathPoints}", manifest.counts.pathPoints > 250_000)

        val writeHeap = Heap()
        write(target, writeHeap)
        val readHeap = Heap()
        readInto(target, readHeap)

        println(
            "counts=${manifest.counts} fileBytes=${target.length()} recordsBytes=${manifest.recordsBytes} " +
                "writerMs=${timed.writerNanos / 1_000_000} writeWithParsingMs=${timed.totalNanos / 1_000_000} " +
                "readMs=${readNanos / 1_000_000} readNoSinkMs=${plainNanos / 1_000_000} " +
                "writeLiveHeapPeakMB=${writeHeap.peak shr 20} readLiveHeapPeakMB=${readHeap.peak shr 20}",
        )
        assertTrue("파일 ${target.length()} 바이트", target.length() <= MAX_FILE_BYTES)
        for (p in listOf(writeHeap.peak, readHeap.peak)) {
            assertTrue("살아 있는 힙 최고치 ${p shr 20}MB 는 ${LIVE_HEAP_LIMIT_MB}MB 아래여야 한다", p < LIVE_HEAP_LIMIT_MB shl 20)
        }
    }

    /** `records.json` 을 흘려 적는다. 해시와 크기가 맞는 manifest 를 붙인다. */
    private class Huge(private val zip: ZipOutputStream) {
        val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
            private set

        fun text(s: String) = put(s.toByteArray())

        /** [c] 를 [n] 번. */
        fun fill(c: Char, n: Int) {
            val block = ByteArray(1 shl 16) { c.code.toByte() }
            var left = n
            while (left > 0) {
                val k = minOf(left, block.size)
                put(block, k)
                left -= k
            }
        }

        private fun put(chunk: ByteArray, length: Int = chunk.size) {
            zip.write(chunk, 0, length)
            digest.update(chunk, 0, length)
            bytes += length
        }
    }

    private fun huge(counts: BackupCounts = BackupCounts(0, 0, 0, 0, 0), records: Huge.() -> Unit): File {
        assertTrue("힙 상한이 64MB 다", Runtime.getRuntime().maxMemory() <= 80L shl 20)
        val target = File(dir, "huge" + BackupFormat.FILE_EXTENSION)
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(BackupFormat.RECORDS_ENTRY))
            val out = Huge(zip).apply(records)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(BackupFormat.MANIFEST_ENTRY))
            zip.write(manifestText(ByteArray(0), counts, sha256 = out.digest.digest().toHex(), bytes = out.bytes).toByteArray())
            zip.closeEntry()
        }
        return target
    }

    private val emptyArrays = """"imports":[],"places":[],"visits":[],"activities":[],"pathPoints":[]}"""

    /**
     * 모르는 값은 건너뛸 때 메모리에 담지 않는다(「같은 번호의 모르는 키는 건너뛴다」). 200MB 문자열을 힙 64MB 로 지나간다.
     * 라이브러리의 `skipValue` 는 문자열 하나를 통째로 담아서 이 시험이 죽는다.
     */
    @Test
    fun aTwoHundredMegabyteUnknownStringIsStreamedPast() {
        val target = huge {
            text("""{"later":"""")
            fill('x', 200 shl 20)
            text("""",$emptyArrays""")
        }
        assertTrue(BackupReader().read(target).recordsBytes > 200L shl 20)
    }

    /** 숫자와 값 앞의 공백은 라이브러리가 통째로 담는다. 모르는 키의 것이어도 힙이 차기 전에 멈춘다. */
    @Test
    fun aTwoHundredMegabyteUnknownNumberOrGapIsBrokenWithoutFillingTheHeap() {
        for (c in listOf('1', ' ')) {
            val top = huge {
                text("""{"later":""")
                fill(c, 200 shl 20)
                text("""1,$emptyArrays""")
            }
            assertThrowsKind(BackupErrorKind.BROKEN, "최상위 '$c'") { BackupReader().read(top) }
            val point = huge(BackupCounts(0, 0, 0, 0, 1)) {
                text("""{"imports":[],"places":[],"visits":[],"activities":[],"pathPoints":[[1,2,3,4,-1,""")
                fill(c, 200 shl 20)
                text("1]]}")
            }
            assertThrowsKind(BackupErrorKind.BROKEN, "경로 점 뒤 '$c'") { BackupReader().read(point) }
        }
    }

    private fun bigPlaces(n: Int, column: String) = huge(BackupCounts(0, n.toLong(), 0, 0, 0)) {
        text("""{"imports":[],"places":[""")
        for (i in 0 until n) {
            if (i > 0) text(",")
            text("""{"latE7":1,"lngE7":1,"createdAt":1,"updatedAt":1,"googlePlaceId":"g",""")
            if (column != "id") text(""""id":"$i",""")
            text("\"$column\":\"$i-")
            fill('a', 3_900_000)
            text("\"}")
        }
        text("""],"visits":[],"activities":[],"pathPoints":[]}""")
    }

    /** 기록마다는 상한 안이다. 묶음을 건수로만 끊거나 장소 id 를 모두 담으면 힙이 넘친다. */
    @Test
    fun manyPlacesJustUnderTheRecordLimitAreReadWithinASmallHeap() {
        for (column in listOf("userLabel", "id")) {
            var read = 0
            val manifest = BackupReader().read(bigPlaces(150, column), object : BackupSink {
                override fun onPlaces(batch: List<BackupPlace>) {
                    read += batch.size
                }
            })
            assertEquals(column, 150, read)
            assertTrue(manifest.recordsBytes > 500L shl 20)
        }
    }

    /** 한 기록의 큰 값 사이사이에 모르는 키를 끼워도 상한이 늘지 않는다. */
    @Test
    fun oneRecordCannotHoldManyBigValues() {
        val target = huge(BackupCounts(0, 1, 0, 0, 0)) {
            text("""{"imports":[],"places":[{""")
            for (column in listOf("id", "googlePlaceId", "userLabel", "sigunguCode", "dongCode", "boundaryVersion")) {
                text("\"$column\":\"")
                fill('a', 3_900_000)
                text("""","later":1,""")
            }
            text(""""latE7":1,"lngE7":1,"createdAt":1,"updatedAt":1}],"visits":[],"activities":[],"pathPoints":[]}""")
        }
        assertThrowsKind(BackupErrorKind.BROKEN) { BackupReader().read(target) }
    }

    /** 긴 숫자를 정수로 바꾸는 시간은 자릿수의 제곱으로 는다(390만 자리가 몇 분). 길이를 먼저 본다. */
    @Test(timeout = 20_000)
    fun aNumberOfMillionsOfDigitsIsBrokenQuickly() {
        val target = huge(BackupCounts(0, 0, 0, 0, 1)) {
            text("""{"imports":[],"places":[],"visits":[],"activities":[],"pathPoints":[[""")
            fill('1', 3_900_000)
            text(",2,3,4,-1]]}")
        }
        assertThrowsKind(BackupErrorKind.BROKEN) { BackupReader().read(target) }
    }
}
