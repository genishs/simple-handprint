package com.sgshs.simple.handprint.core.parse

import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** 진행률·취소(T4). 시험 데이터는 합성이다. */
class ExportReaderProgressTest {
    private fun synthetic(bytes: Long, seed: Long = 7): Pair<ByteArray, com.sgshs.simple.handprint.core.synthetic.SyntheticStats> {
        val out = ByteArrayOutputStream()
        val st = SyntheticExport(SyntheticConfig(seed = seed, targetBytes = bytes)).write(out)
        return out.toByteArray() to st
    }

    @Test
    fun progressNeverGoesBackAndEndsAtTheFileSize() {
        val (bytes, _) = synthetic(3L shl 20)
        val seen = ArrayList<Long>()
        val segs = ArrayList<Long>()
        val s = ExportReader().read(ByteArrayInputStream(bytes), progress = { b, n ->
            seen += b
            segs += n
        })
        assertTrue("여러 번 알린다: ${seen.size}", seen.size >= 5)
        assertEquals(seen.sorted(), seen)
        assertEquals(segs.sorted(), segs)
        assertEquals(bytes.size.toLong(), seen.last())
        assertEquals(bytes.size.toLong(), s.bytesRead)
        assertEquals(s.segments, segs.last())
        assertTrue("읽은 바이트는 파일 크기를 넘지 않는다", seen.all { it <= bytes.size })
    }

    @Test
    fun progressIsReportedOnceForTinyInput() {
        var calls = 0
        ExportReader().read(ByteArrayInputStream("""{"semanticSegments":[]}""".toByteArray()), progress = { _, _ -> calls++ })
        assertEquals(1, calls)
    }

    @Test
    fun cancelStopsBetweenSegments() {
        val (bytes, _) = synthetic(3L shl 20)
        var segments = 0L
        var checks = 0
        try {
            ExportReader().read(ByteArrayInputStream(bytes), progress = { _, n -> segments = n }, isCancelled = {
                checks++
                checks > 50
            })
            fail("취소돼야 한다")
        } catch (e: ExportCancelledException) {
            assertTrue(checks > 50)
        }
    }

    @Test
    fun cancelWorksWhileSkippingAHugeRawSignalsBlock() {
        // rawSignals 만 있는 가짜 입력(50MB 를 만들어 흘려보낸다)에서, 건너뛰는 도중에 취소가 먹는다.
        var produced = 0L
        val limit = 50L shl 20
        val input = object : InputStream() {
            private val head = """{"rawSignals":[""".toByteArray()
            private val item = """{"position":{"accuracyMeters":1}},""".toByteArray()
            private var pos = 0L
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (produced >= limit) return -1
                var n = 0
                while (n < len) {
                    val i = pos
                    b[off + n] = if (i < head.size) head[i.toInt()] else item[((i - head.size) % item.size).toInt()]
                    pos++
                    n++
                }
                produced += n
                return n
            }
        }
        var cancelNow = false
        try {
            ExportReader().read(input, progress = { bytes, _ -> if (bytes >= 1L shl 20) cancelNow = true }, isCancelled = { cancelNow })
            fail("취소돼야 한다")
        } catch (e: ExportCancelledException) {
            assertTrue("취소 뒤에도 계속 읽지 않는다: $produced", produced < 4L shl 20)
        }
    }

    @Test
    fun cancelIsNotWrappedAsAParseError() {
        try {
            ExportReader().read(ByteArrayInputStream("""{"semanticSegments":[{},{}]}""".toByteArray()), isCancelled = { true })
            fail()
        } catch (e: ExportCancelledException) {
            // 기대한 대로
        }
    }
}
