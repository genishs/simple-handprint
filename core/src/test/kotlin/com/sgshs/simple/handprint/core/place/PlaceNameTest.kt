package com.sgshs.simple.handprint.core.place

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceNameTest {
    private val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // 가족(셋을 ZWJ 로 이음)
    private val thumb = "\uD83D\uDC4D\uD83C\uDFFD" // 피부색이 붙은 손
    private val korea = "\uD83C\uDDF0\uD83C\uDDF7" // 지역 문자 둘 = 깃발 하나
    private val scotland = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F" // 꼬리표 깃발
    private val heart = "\u2764\uFE0F"
    private val decomposedHan = "\u1112\u1161\u11AB" // 풀어 쓴 「한」

    @Test
    fun edgesAreTrimmedAndBlankMeansNoName() {
        assertEquals("엄마 집", PlaceName.normalize("  \u00A0\u3000엄마 집 \t "))
        for (blank in listOf(null, "", "   ", "\n\r\t", "\u200B\u200E\u202E", "\u200D\u200C", "\u3164\u3164", "\u0301", "\u115F\u1160")) {
            assertNull(blank?.map { it.code.toString(16) }.toString(), PlaceName.normalize(blank))
        }
    }

    @Test
    fun lineBreaksControlsAndDirectionMarksAreRemoved() {
        assertEquals("엄마집", PlaceName.normalize("엄마\n집"))
        assertEquals("abcdef", PlaceName.normalize("a\r\nb\u000Bc\u000Cd\u0085e\u2028\u2029f"))
        assertEquals("abc", PlaceName.normalize("a\u0000b\u0007\u001B\u007F\u009Fc"))
        val bidi = listOf(0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069)
        assertEquals("gpj.exe", PlaceName.normalize(bidi.joinToString("") { String(Character.toChars(it)) } + "gpj\u202E.exe"))
        assertEquals("ab", PlaceName.normalize("\uFEFFa\u200B\u2060\u00ADb"))
        assertEquals("ab", PlaceName.normalize("a\uD800b\uDC00"))
    }

    @Test
    fun markupAndQuotesAreOrdinaryText() {
        val hostile = "<script>alert(\"x\")</script> ' \\ %s"
        assertEquals(hostile.take(40), PlaceName.normalize(hostile))
        assertEquals("</script> & \"큰\" '작은'", PlaceName.normalize("</script> & \"큰\" '작은'"))
    }

    @Test
    fun fortyCharactersAreKeptAndWholeClustersAreNeverCut() {
        assertEquals("가".repeat(40), PlaceName.normalize("가".repeat(41)))
        for (cluster in listOf("a\u0301", family, thumb, korea, scotland, heart, decomposedHan, "\uD83D\uDCCD", "1\uFE0F\u20E3")) {
            val name = PlaceName.normalize(cluster.repeat(45))
            assertEquals(cluster.map { it.code.toString(16) }.toString(), cluster.repeat(40), name)
            assertEquals(40, PlaceName.length(name!!))
            // 40번째 자리에 온 것도 통째다.
            assertEquals("가".repeat(39) + cluster, PlaceName.normalize("가".repeat(39) + cluster + "나"))
        }
    }

    @Test
    fun flagsPairUpInTwos() {
        assertEquals(2, PlaceName.length(korea + korea))
        assertEquals(2, PlaceName.length("\uD83C\uDDF0\uD83C\uDDF7\uD83C\uDDF0"))
    }

    @Test
    fun tagCharactersOutsideAFlagAreRemoved() {
        assertEquals("ab", PlaceName.normalize("a\uDB40\uDC41\uDB40\uDC42b"))
        assertEquals(scotland, PlaceName.normalize(scotland))
    }

    @Test
    fun pilesOfMarksStayOneShortCharacter() {
        val pile = "a" + "\u0301".repeat(100_000) + "b"
        val name = PlaceName.normalize(pile)!!
        assertEquals(2, PlaceName.length(name))
        assertEquals("a" + "\u0301".repeat(31) + "b", name)
        assertEquals(40, PlaceName.normalize("x".repeat(3_000_000))!!.length)
    }

    @Test
    fun leadingSpacesDoNotUseUpTheForty() {
        assertEquals("가".repeat(40), PlaceName.normalize(" ".repeat(100) + "가".repeat(40)))
        // 40번째가 공백이면 그것도 뗀다.
        assertEquals("가".repeat(39), PlaceName.normalize("가".repeat(39) + " 나"))
    }

    @Test
    fun typingKeepsSpacesButNotLineBreaks() {
        assertEquals("엄마 ", PlaceName.clean("엄마 "))
        assertEquals(" 엄마집", PlaceName.clean(" 엄마\n집"))
        assertEquals("가".repeat(40), PlaceName.clean("가".repeat(50)))
    }

    @Test
    fun savingTheSameNameTwiceChangesNothing() {
        for (raw in listOf("  집 ", family.repeat(60), "a\u200Db", scotland + "\n")) {
            val once = PlaceName.normalize(raw)
            assertEquals(once, PlaceName.normalize(once))
        }
    }
}
