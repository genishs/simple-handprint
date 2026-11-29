package com.sgshs.simple.handprint.core.geo

/** 좌표 한 쌍. 도 × 10⁷ 정수로 들고 있다(decisions.md 5절). */
data class LatLngE7(val latE7: Int, val lngE7: Int)

/**
 * 타임라인 내보내기의 좌표 문자열(`"37.5665°, 126.978°"`)을 [LatLngE7] 로 바꾼다.
 *
 * - 문자열을 직접 자릿수로 읽는다. `Double` 을 거치지 않는다(같은 점이 다르게 저장되는 일을 막는다, decisions.md 5절).
 * - 소수는 1~7자리가 흔하다. 8자리 이상이면 7자리로 반올림한다(0 에서 먼 쪽으로 절반 올림).
 * - 너그럽게 읽는다: `°` 는 없어도 되고, 숫자·쉼표·`°` 둘레의 공백은 몇 개든 된다. 정수만(`37°`)이나 `+` 부호, 앞자리 0 도 받는다.
 * - 못 읽으면 `null`. 오류 메시지·예외에 입력 값을 싣지 않는다(좌표가 로그에 새지 않게, decisions.md 3절).
 *   범위 밖(위도 ±90, 경도 ±180 초과)과 숫자 아닌 글자, 쉼표 없음, 뒤에 남은 글자도 `null`.
 */
object LatLngParser {
    private const val FAIL = -1L
    private const val MAX_LAT_E7 = 90L * 10_000_000L
    private const val MAX_LNG_E7 = 180L * 10_000_000L

    fun parse(text: CharSequence): LatLngE7? {
        val lat = readDegrees(text, 0, MAX_LAT_E7)
        if (lat == FAIL) return null
        var i = positionOf(lat)
        if (i >= text.length || text[i] != ',') return null
        i++
        val lng = readDegrees(text, i, MAX_LNG_E7)
        if (lng == FAIL) return null
        i = skipSpaces(text, positionOf(lng))
        if (i != text.length) return null
        return LatLngE7(valueOf(lat), valueOf(lng))
    }

    // 결과는 (읽고 난 위치 << 32) | (값 E7 의 하위 32비트). 실패는 -1. 객체를 만들지 않으려는 꾸밈이다.
    private fun positionOf(packed: Long): Int = (packed ushr 32).toInt()
    private fun valueOf(packed: Long): Int = packed.toInt()

    private fun readDegrees(text: CharSequence, start: Int, maxE7: Long): Long {
        val n = text.length
        var i = skipSpaces(text, start)
        var negative = false
        if (i < n) {
            val c = text[i]
            if (c == '-' || c == '−') {
                negative = true
                i++
            } else if (c == '+') {
                i++
            }
        }
        // 정수부: 한 자리 이상.
        val intStart = i
        var intPart = 0L
        while (i < n && text[i] in '0'..'9') {
            intPart = intPart * 10 + (text[i] - '0')
            // 범위를 넘으면 더 읽을 것 없이 실패한다(자릿수 폭주로 Long 이 넘치는 일도 여기서 끊긴다).
            if (intPart > maxE7 / 10_000_000L) return FAIL
            i++
        }
        if (i == intStart) return FAIL
        // 소수부: `.` 가 있으면 한 자리 이상. 7자리까지 값, 8번째 자리로 반올림, 나머지는 숫자인지만 본다.
        var frac = 0L
        var roundUp = 0L
        if (i < n && text[i] == '.') {
            i++
            val fracStart = i
            var digits = 0
            while (i < n && text[i] in '0'..'9') {
                val d = text[i] - '0'
                if (digits < 7) {
                    frac = frac * 10 + d
                } else if (digits == 7) {
                    roundUp = if (d >= 5) 1L else 0L
                }
                digits++
                i++
            }
            if (i == fracStart) return FAIL
            for (pad in digits until 7) frac *= 10
        }
        val magnitude = intPart * 10_000_000L + frac + roundUp
        if (magnitude > maxE7) return FAIL
        i = skipSpaces(text, i)
        if (i < n && text[i] == '°') i++
        i = skipSpaces(text, i)
        val value = if (negative) -magnitude else magnitude
        return (i.toLong() shl 32) or (value and 0xFFFF_FFFFL)
    }

    private fun skipSpaces(text: CharSequence, from: Int): Int {
        var i = from
        while (i < text.length && (text[i].isWhitespace() || text[i] == ' ')) i++
        return i
    }
}
