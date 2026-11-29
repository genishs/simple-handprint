package com.sgshs.simple.handprint.core.synthetic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest

/** 생성기 자체의 시험(0.1-plan.md T3 완료 기준): 같은 시드면 바이트까지 같고, 센 건수가 맞는다. */
class SyntheticExportTest {
    private fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun sameSeedGivesByteIdenticalFiles() {
        val a = SyntheticExport(SyntheticConfig(days = 3)).toBytes()
        val b = SyntheticExport(SyntheticConfig(days = 3)).toBytes()
        assertArrayEquals(a.first, b.first)
        assertEquals(a.second.toJson(), b.second.toJson())
    }

    @Test
    fun differentSeedGivesDifferentFiles() {
        val a = SyntheticExport(SyntheticConfig(seed = 1, days = 3)).toBytes().first
        val b = SyntheticExport(SyntheticConfig(seed = 2, days = 3)).toBytes().first
        assertFalse(sha256(a) == sha256(b))
    }

    @Test
    fun sizeModeIsDeterministicToo() {
        val cfg = SyntheticConfig(seed = 77, targetBytes = 2L shl 20)
        val a = SyntheticExport(cfg).toBytes().first
        val b = SyntheticExport(cfg).toBytes().first
        assertEquals(sha256(a), sha256(b))
    }

    @Test
    fun writingInTinyChunksGivesTheSameBytes() {
        // 출력 스트림이 어떻게 쪼개 받든 결과가 같다(스트리밍 쓰기의 안전성).
        val cfg = SyntheticConfig(days = 2)
        val whole = SyntheticExport(cfg).toBytes().first
        val bos = ByteArrayOutputStream()
        val tiny = object : OutputStream() {
            override fun write(b: Int) = bos.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) {
                var i = 0
                while (i < len) {
                    val n = minOf(7, len - i)
                    bos.write(b, off + i, n)
                    i += n
                }
            }
        }
        SyntheticExport(cfg).write(tiny)
        assertArrayEquals(whole, bos.toByteArray())
    }

    @Test
    fun sizeModeHitsTheTargetAndCountsMatchAnIndependentRecount() {
        // 3MB 파일을 만들어 통째로 다시 읽어 센다(생성기의 센 값 == 다시 센 값). 큰 파일은 파서 시험(T4)이 건수로 맞춘다.
        val target = 3L shl 20
        val (bytes, st) = SyntheticExport(SyntheticConfig(seed = 4242, targetBytes = target)).toBytes()
        assertTrue("크기가 목표 근처: ${bytes.size}", Math.abs(bytes.size - target) < 16 * 1024)
        assertEquals(bytes.size.toLong(), st.bytes)
        val recount = ExportAnalyzer.analyze(bytes)
        assertEquals(st.toJson(), recount.toJson())
        assertTrue("구간이 충분히 많다", st.segments > 2_000)
        assertTrue("rawSignals 가 큰 덩어리", st.rawPositions + st.rawActivityRecords + st.rawWifiScans > 1_000)
        // 일반 생성에는 키 겹침이 없다
        assertEquals(0, st.visitDuplicates + st.visitKeyConflicts + st.activityDuplicates + st.activityKeyConflicts + st.visitsNoLevel)
    }

    @Test
    fun countsMatchAnIndependentRecountAcrossSeedsAndShapes() {
        val configs = listOf(
            SyntheticConfig(seed = 1, days = 4, tripEveryDays = 2, twinChancePercent = 40, overlapChancePercent = 30, noPathChancePercent = 0),
            SyntheticConfig(seed = 2, days = 5, tripEveryDays = 0, memoryEveryEpisodes = 3, longStayEveryEpisodes = 2),
            SyntheticConfig(seed = 3, days = 3, noPathChancePercent = 100, twinChancePercent = 0, overlapChancePercent = 0),
            SyntheticConfig(seed = 4, days = 6, tripEveryDays = 3, firstDestination = 5, rawSignalsPerSegment = 2.0),
        )
        for (cfg in configs) {
            val (bytes, st) = SyntheticExport(cfg).toBytes()
            assertEquals("seed=${cfg.seed}", st.toJson(), ExportAnalyzer.analyze(bytes).toJson())
        }
    }

    @Test
    fun generatedValuesAreSyntheticOnly() {
        val text = String(SyntheticExport(SyntheticConfig(days = 4)).toBytes().first, Charsets.UTF_8)
        // 모든 placeId·장소 식별자가 SYNTH 로 시작한다
        val ids = Regex("\"placeId\": \"([^\"]*)\"").findAll(text).map { it.groupValues[1] }.toList()
        assertTrue(ids.isNotEmpty())
        assertTrue("실제 장소 ID 처럼 보이는 값이 없다", ids.all { it.startsWith("SYNTH") && it.length == 27 })
        // 서울 둘레 좌표만 있다(집·직장·동네 + 해외 공공 장소 목록). 위·경도가 범위 안이다.
        val coords = Regex("\"(?:latLng|point|LatLng|placeLocation)\": \"(-?\\d+\\.\\d+)°, (-?\\d+\\.\\d+)°\"").findAll(text).toList()
        assertTrue(coords.size > 100)
        for (c in coords) {
            assertTrue(c.groupValues[1].toDouble() in -90.0..90.0)
            assertTrue(c.groupValues[2].toDouble() in -180.0..180.0)
        }
    }

    @Test
    fun streamsWithoutHoldingTheWholeFile() {
        // 출력 스트림에 한 번에 오는 조각이 크지 않다(통째로 모았다가 쓰지 않는다).
        var maxChunk = 0
        var total = 0L
        val sink = object : OutputStream() {
            override fun write(b: Int) {
                total++
                maxChunk = maxOf(maxChunk, 1)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                total += len
                maxChunk = maxOf(maxChunk, len)
            }
        }
        val st = SyntheticExport(SyntheticConfig(seed = 9, targetBytes = 4L shl 20)).write(sink)
        assertEquals(st.bytes, total)
        assertTrue("가장 큰 쓰기 조각: $maxChunk", maxChunk < 1 shl 19)
    }

    @Test
    fun sizeParsing() {
        assertEquals(150L shl 20, SyntheticMain.parseSize("150MB"))
        assertEquals(150L shl 20, SyntheticMain.parseSize("150mb"))
        assertEquals(512L shl 10, SyntheticMain.parseSize("512KB"))
        assertEquals(1L shl 30, SyntheticMain.parseSize("1GB"))
        assertEquals(1234L, SyntheticMain.parseSize("1234"))
    }
}
