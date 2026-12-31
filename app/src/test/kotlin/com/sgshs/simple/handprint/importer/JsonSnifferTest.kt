package com.sgshs.simple.handprint.importer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** 첫머리 확인(0.1-plan.md T7). 안드로이드가 필요 없다 — 순수 JVM 시험이다. 값은 전부 합성이다. */
class JsonSnifferTest {
    private fun sniff(bytes: ByteArray) = JsonSniffer.sniff(ByteArrayInputStream(bytes))

    private fun sniff(text: String) = sniff(text.toByteArray())

    @Test
    fun objectOrArrayStartsAreJsonLikeAndTheStreamStillYieldsEveryByte() {
        for (text in listOf("""{"semanticSegments":[]}""", """[1,2,3]""", "  \n\t\r {\"a\":1}  ")) {
            val bytes = text.toByteArray()
            val r = sniff(bytes)
            assertEquals(text, JsonSniffer.Verdict.JSON_LIKE, r.verdict)
            assertArrayEquals("살펴본 앞부분까지 한 바이트도 잃지 않는다", bytes, r.stream!!.readBytes())
        }
    }

    @Test
    fun aUtf8BomBeforeTheFirstCharacterIsSkipped() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "  {\"a\":1}".toByteArray()
        val r = sniff(bytes)
        assertEquals(JsonSniffer.Verdict.JSON_LIKE, r.verdict)
        assertArrayEquals(bytes, r.stream!!.readBytes())
    }

    @Test
    fun nonJsonStartsAreRejectedAndTheStreamIsClosed() {
        val cases = mapOf(
            "gzip" to byteArrayOf(0x1F, 0x8B.toByte(), 8, 0, 0),
            "empty-zip" to byteArrayOf(0x50, 0x4B, 0x05, 0x06, 0, 0),
            "pk-text" to "PKG notes".toByteArray(),
            "lone-p" to "P".toByteArray(),
            "bom-then-zip" to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 0x50, 0x4B, 0x03, 0x04),
            "space-then-zip" to byteArrayOf(' '.code.toByte(), 0x50, 0x4B, 0x03, 0x04),
            "html" to "<!DOCTYPE html><html>".toByteArray(),
            "text" to "hello world".toByteArray(),
            "number" to "123".toByteArray(),
            "png" to byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
            "lone-ef" to byteArrayOf(0xEF.toByte(), 0x41),
            "bom-then-text" to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'x'.code.toByte()),
        )
        for ((name, bytes) in cases) {
            var closed = false
            val input = object : FilterInputStream(ByteArrayInputStream(bytes)) {
                override fun close() { closed = true; super.close() }
            }
            val r = JsonSniffer.sniff(input)
            assertEquals(name, JsonSniffer.Verdict.NOT_JSON, r.verdict)
            assertNull(name, r.stream)
            assertTrue("$name: 닫았다", closed)
        }
    }

    @Test
    fun theZipMagicAtTheVeryStartIsAZipAndTheStreamStillYieldsEveryByte() {
        val bytes = "PK\u0003\u0004rest of a synthetic archive".toByteArray()
        val slow = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 1))
        }
        for (input in listOf<InputStream>(ByteArrayInputStream(bytes), slow)) {
            val r = JsonSniffer.sniff(input)
            assertEquals(JsonSniffer.Verdict.ZIP, r.verdict)
            assertArrayEquals(bytes, r.stream!!.readBytes())
        }
    }

    @Test
    fun emptyAndWhitespaceOnlyAreEmpty() {
        assertEquals(JsonSniffer.Verdict.EMPTY, sniff(ByteArray(0)).verdict)
        assertEquals(JsonSniffer.Verdict.EMPTY, sniff("  \n\r\t ").verdict)
        assertEquals(JsonSniffer.Verdict.EMPTY, sniff(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())).verdict)
    }

    @Test
    fun aSlowStreamThatGivesOneByteAtATimeIsHandled() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + " \n {\"k\":[1,2]}".toByteArray()
        val slow = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 1))
        }
        val r = JsonSniffer.sniff(slow)
        assertEquals(JsonSniffer.Verdict.JSON_LIKE, r.verdict)
        assertArrayEquals(bytes, r.stream!!.readBytes())
    }

    @Test
    fun longLeadingWhitespaceIsFineUntilTheLimit() {
        val ok = ByteArray(10_000) { ' '.code.toByte() } + "{}".toByteArray()
        val r = sniff(ok)
        assertEquals(JsonSniffer.Verdict.JSON_LIKE, r.verdict)
        assertArrayEquals(ok, r.stream!!.readBytes())

        val tooLong = ByteArray(JsonSniffer.MAX_HEAD_BYTES + 10) { ' '.code.toByte() } + "{}".toByteArray()
        assertEquals("한도를 넘는 공백은 JSON 으로 보지 않는다", JsonSniffer.Verdict.NOT_JSON, sniff(tooLong).verdict)
    }

    @Test
    fun aBigJsonFileIsNotReadBeyondTheHead() {
        // 첫머리만 읽는다: 앞 64KB 이상을 미리 읽지 않는다.
        var consumed = 0L
        val big = object : InputStream() {
            override fun read(): Int = throw AssertionError("한 바이트씩 읽지 않는다")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (consumed == 0L) b[off] = '{'.code.toByte() else b[off] = 'x'.code.toByte()
                val n = minOf(len, 4096)
                for (i in 1 until n) b[off + i] = 'x'.code.toByte()
                consumed += n
                return n
            }
        }
        val r = JsonSniffer.sniff(big)
        assertEquals(JsonSniffer.Verdict.JSON_LIKE, r.verdict)
        assertTrue("첫머리만 읽었다: $consumed", consumed <= 8192)
        assertNotNull(r.stream)
    }

    @Test
    fun aReadFailureIsRethrownAndTheStreamClosed() {
        var closed = false
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("읽기 실패")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("읽기 실패")
            override fun close() { closed = true }
        }
        try {
            JsonSniffer.sniff(broken)
            fail("IOException 이어야 한다")
        } catch (_: IOException) {
        }
        assertTrue(closed)
    }
}
