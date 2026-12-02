package com.sgshs.simple.handprint.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 제공자가 준 파일 이름을 다듬는 함수(0.1-plan.md T8, T7 검증 nit 4). */
class SanitizeDisplayNameTest {
    private fun hasLoneSurrogate(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1])) return true
                i += 2
            } else if (Character.isLowSurrogate(c)) {
                return true
            } else {
                i++
            }
        }
        return false
    }

    @Test
    fun plainNamesPassThroughTrimmed() {
        assertEquals("타임라인 2025.json", sanitizeDisplayName("  타임라인 2025.json  "))
        assertNull(sanitizeDisplayName(null))
        assertNull(sanitizeDisplayName(""))
        assertNull(sanitizeDisplayName("   "))
    }

    @Test
    fun controlCharactersAndLineSeparatorsAreRemoved() {
        assertEquals("ab", sanitizeDisplayName("a\u0000\nb\r  "))
        assertNull(sanitizeDisplayName("\n\t"))
    }

    @Test
    fun bidiControlsThatCanReverseTheVisibleNameAreRemoved() {
        // 방향을 뒤집는 문자로 확장자가 다르게 보이게 하는 속임수
        val spoof = "report‮gnp.json‬"
        assertEquals("reportgnp.json", sanitizeDisplayName(spoof))
        for (cp in listOf(0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069, 0x200E, 0x200F, 0x061C)) {
            val ch = String(Character.toChars(cp))
            assertFalse("U+" + Integer.toHexString(cp), sanitizeDisplayName("a" + ch + "b")!!.contains(ch))
        }
    }

    @Test
    fun truncationNeverCutsASurrogatePairInHalf() {
        // 이모지(서로게이트 쌍) 하나가 200글자 경계에 걸리는 모든 위치
        val emoji = String(Character.toChars(0x1F600))
        for (prefix in 195..201) {
            val raw = "a".repeat(prefix) + emoji.repeat(10)
            val cleaned = sanitizeDisplayName(raw)!!
            assertFalse("prefix=$prefix: 깨진 서로게이트", hasLoneSurrogate(cleaned))
            assertTrue("글자(코드 포인트) 수가 200 이하", cleaned.codePointCount(0, cleaned.length) <= MAX_NAME_CHARS)
        }
        val exactly = sanitizeDisplayName("a".repeat(199) + emoji + "b")!!
        assertEquals("정확히 200 글자까지", 200, exactly.codePointCount(0, exactly.length))
        assertTrue("마지막 글자가 이모지로 온전하다", exactly.endsWith(emoji))
        assertEquals(MAX_NAME_CHARS, sanitizeDisplayName("x".repeat(5000))!!.length)
    }

    @Test
    fun aHugeNameOfOnlyControlCharactersIsHandledWithoutTrouble() {
        assertNull(sanitizeDisplayName("\u0001".repeat(100_000)))
    }
}
