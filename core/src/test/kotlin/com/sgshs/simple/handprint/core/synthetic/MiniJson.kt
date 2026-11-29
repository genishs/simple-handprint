package com.sgshs.simple.handprint.core.synthetic

/**
 * 시험 전용의 아주 작은 JSON 해석기(통째로 읽는다 — 작은 표본에만 쓴다).
 * 생성기의 출력이 정말 JSON 인지, 기대 건수가 맞는지 **생성기와 다른 코드로** 확인하려고 둔다.
 * 파서(T4)와도 따로다(시험 대상이 시험 데이터를 심판하지 않게).
 *
 * 값: 객체 → LinkedHashMap(키 순서 유지), 배열 → ArrayList, 문자열 → String, 정수 → Long, 소수·지수 → Double, true/false, null.
 */
internal object MiniJson {
    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.skipWs()
        require(p.pos == text.length) { "JSON 끝에 남은 글자가 있다: 위치 ${p.pos}" }
        return v
    }

    private class Parser(val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) pos++
        }

        fun value(): Any? {
            skipWs()
            require(pos < s.length) { "값이 없다" }
            return when (val c = s[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else error("예상 밖의 글자, 위치 $pos")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            require(s.startsWith(word, pos)) { "리터럴이 아니다, 위치 $pos" }
            pos += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWs()
            if (s[pos] == '}') {
                pos++
                return m
            }
            while (true) {
                skipWs()
                val k = str()
                skipWs()
                require(s[pos] == ':') { "':' 가 아니다, 위치 $pos" }
                pos++
                require(!m.containsKey(k)) { "같은 키가 한 객체에 두 번: 위치 $pos" }
                m[k] = value()
                skipWs()
                when (s[pos++]) {
                    ',' -> continue
                    '}' -> return m
                    else -> error("객체 안에 ',' 나 '}' 가 아니다, 위치 ${pos - 1}")
                }
            }
        }

        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            pos++ // [
            skipWs()
            if (s[pos] == ']') {
                pos++
                return l
            }
            while (true) {
                l.add(value())
                skipWs()
                when (s[pos++]) {
                    ',' -> continue
                    ']' -> return l
                    else -> error("배열 안에 ',' 나 ']' 가 아니다, 위치 ${pos - 1}")
                }
            }
        }

        private fun str(): String {
            require(s[pos] == '"') { "문자열이 아니다, 위치 $pos" }
            pos++
            val sb = StringBuilder()
            while (true) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'u' -> {
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("모르는 이스케이프, 위치 ${pos - 1}")
                        }
                    }
                    else -> {
                        require(c >= ' ') { "문자열 안의 제어문자, 위치 ${pos - 1}" }
                        sb.append(c)
                    }
                }
            }
        }

        private fun num(): Any {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos] in '0'..'9') pos++
            var isDouble = false
            if (pos < s.length && s[pos] == '.') {
                isDouble = true
                pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isDouble = true
                pos++
                if (s[pos] == '+' || s[pos] == '-') pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val t = s.substring(start, pos)
            return if (isDouble) t.toDouble() else t.toLong()
        }
    }
}
