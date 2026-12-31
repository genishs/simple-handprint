package com.sgshs.simple.handprint.core.place

/**
 * 사용자가 장소에 붙이는 이름의 규칙(docs/tech/0.3-plan.md 「장소에 이름 붙이기」).
 *
 * - 한 줄이다: 줄바꿈과 보이지 않는 제어 문자(방향 바꿈 문자, 폭 없는 빈칸 등)는 뺀다. 이모지를 잇는 것(ZWJ)과 깃발의 꼬리표는 남긴다.
 * - [MAX_CHARS] 「글자」까지다. 글자는 눈에 보이는 한 덩어리(이모지 조합, 결합 부호, 풀어 쓴 한글)라 반으로 잘리지 않는다.
 *   기기와 시험 JVM 의 유니코드 판이 달라도 같게 자르도록 직접 나눈다.
 * - 받는 글이 아무리 길어도 [MAX_CHARS] 글자를 채우면 더 읽지 않는다.
 */
object PlaceName {
    const val MAX_CHARS = 40

    /** 글자 하나에 붙일 수 있는 UTF-16 길이. 가장 긴 이모지 조합(15)보다 넉넉하고, 부호를 끝없이 쌓은 글은 여기서 멈춘다. */
    private const val MAX_CLUSTER_UNITS = 32

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D
    private const val BLACK_FLAG = 0x1F3F4

    /** 치는 중인 글: 뺄 문자를 빼고 길이를 자른다. 앞뒤 공백은 둔다(「엄마 」 다음에 「집」을 친다). */
    fun clean(raw: String): String = scan(raw, trim = false).first

    /** 저장할 이름. 앞뒤 공백을 뗀다. 보이는 것이 남지 않으면 `null`(이름 없음). */
    fun normalize(raw: String?): String? {
        if (raw == null) return null
        val name = scan(raw, trim = true).first
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (isVisible(cp)) return name
            i += Character.charCount(cp)
        }
        return null
    }

    /** 화면에 보이는 「몇 글자」. [clean] 한 글의 길이다. */
    fun length(text: String): Int = scan(text, trim = false).second

    private fun scan(raw: String, trim: Boolean): Pair<String, Int> {
        val out = StringBuilder()
        var count = 0
        var clusterStart = 0
        var base = -1
        var previous = -1
        var regionals = 0
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (isDropped(cp)) continue
            // 꼬리표 문자는 검은 깃발(지역 깃발 이모지) 뒤에서만 뜻이 있다. 그 밖에서는 보이지 않는 글자다.
            if (isTag(cp) && base != BLACK_FLAG) continue
            if (trim && out.isEmpty() && isTrimmable(cp)) continue
            if (out.isNotEmpty() && joins(previous, cp, regionals)) {
                if (out.length - clusterStart + Character.charCount(cp) > MAX_CLUSTER_UNITS) continue
            } else {
                if (count == MAX_CHARS) break
                count++
                clusterStart = out.length
                base = cp
                regionals = 0
            }
            if (isRegional(cp)) regionals++
            out.appendCodePoint(cp)
            previous = cp
        }
        if (trim) {
            while (out.isNotEmpty()) {
                val last = out.codePointBefore(out.length)
                if (!isTrimmable(last)) break
                out.setLength(out.length - Character.charCount(last))
            }
        }
        return out.toString() to count
    }

    private fun isDropped(cp: Int): Boolean {
        if (cp == ZWJ || cp == ZWNJ || isTag(cp)) return false
        // 한글 채움 문자: 제어 문자는 아니지만 빈칸처럼 보여 「빈 이름」을 만든다.
        if (cp == 0x3164 || cp == 0xFFA0) return true
        return when (Character.getType(cp).toByte()) {
            Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
            else -> false
        }
    }

    private fun isTag(cp: Int) = cp in 0xE0020..0xE007F

    private fun isRegional(cp: Int) = cp in 0x1F1E6..0x1F1FF

    private fun isTrimmable(cp: Int) = Character.isSpaceChar(cp) || Character.isWhitespace(cp) || cp == ZWJ || cp == ZWNJ

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
        else -> false
    }

    private fun isVisible(cp: Int) = !isTrimmable(cp) && !isMark(cp) && !isTag(cp) && cp != 0x115F && cp != 0x1160

    /** [next] 가 [previous] 로 끝나는 글자에 붙는가. */
    private fun joins(previous: Int, next: Int, regionals: Int): Boolean =
        previous == ZWJ || next == ZWJ || next == ZWNJ || isTag(next) || isMark(next) ||
            next in 0x1F3FB..0x1F3FF || // 피부색
            next == 0xFF9E || next == 0xFF9F || // 반각 가나의 탁점
            (isRegional(previous) && isRegional(next) && regionals == 1) ||
            joinsHangul(previous, next)

    /** 풀어 쓴 한글(첫소리·가운뎃소리·끝소리)은 한 글자다. */
    private fun joinsHangul(previous: Int, next: Int): Boolean {
        val syllable = previous in 0xAC00..0xD7A3
        val leading = previous in 0x1100..0x115F || previous in 0xA960..0xA97C
        val vowel = previous in 0x1160..0x11A7 || previous in 0xD7B0..0xD7C6 || (syllable && (previous - 0xAC00) % 28 == 0)
        val trailing = previous in 0x11A8..0x11FF || previous in 0xD7CB..0xD7FB || (syllable && (previous - 0xAC00) % 28 != 0)
        val nextLeading = next in 0x1100..0x115F || next in 0xA960..0xA97C
        val nextVowel = next in 0x1160..0x11A7 || next in 0xD7B0..0xD7C6
        val nextTrailing = next in 0x11A8..0x11FF || next in 0xD7CB..0xD7FB
        return (leading && (nextLeading || nextVowel || next in 0xAC00..0xD7A3)) ||
            (vowel && (nextVowel || nextTrailing)) ||
            (trailing && nextTrailing)
    }
}
