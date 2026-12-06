package com.sgshs.simple.handprint

/**
 * 소스 글자 훑기 시험(`ImportLogTest`·`HardcodedUiStringsTest`)이 함께 쓰는 도구. 안드로이드와 상관없는 글자 처리뿐이다.
 */
internal object SourceScan {
    /**
     * 주석을 지운 코드. **문자열·문자 리터럴 안의 주석 표시(슬래시 두 개, 슬래시와 별표)는 주석이 아니다**(예: `"http://..."` 뒤의 호출을 주석으로 오인해 가리면 우회가 된다, T6 검증 nit 8).
     * 문자열(일반·`"""` 원시)과 문자 리터럴은 내용을 그대로 둔다 — 거짓 양성은 허용 목록으로 푼다.
     *
     * **문자열 템플릿 `${…}` 안은 코드로 읽는다**(T7 검증 nit 1): 그 안에서 따옴표를 또 열어도 바깥 문자열이 거기서 끝난다고 착각해
     * 뒤를 주석으로 지우지 않는다. 템플릿 안에서 `{` `}` 짝을 세고, 안쪽의 문자열·주석·중첩 템플릿도 같은 규칙으로 읽는다.
     * 블록 주석은 Kotlin 처럼 겹칠 수 있다. 줄 번호가 밀리지 않게 줄바꿈은 남긴다.
     *
     * **이 검사는 소스를 글자로 훑는 방어선이지 파서가 아니다. 한계:** 리플렉션이나 `Class.forName("android.util.Log")` 같은 간접 호출,
     * 문자열을 이어 붙여 만든 이름, 새 로깅 라이브러리는 못 막는다(`import ... as L` 로 이름을 바꿔도 import 줄의 `android.util.Log` 는 잡힌다).
     * 그런 것은 코드 검토가 막고, 실제로 값이 새는지는 [importingWritesNoValuesToTheLog](Robolectric `ShadowLog`)와 T10 의 `adb logcat` 검색이 마지막으로 본다.
     */
    internal fun stripComments(src: String): String {
        val out = StringBuilder(src.length)
        val n = src.length
        var i = 0
        var blockDepth = 0
        val dollarBrace = "$" + "{"
        // 문맥 스택: 'C' = 코드(템플릿 안이면 중괄호 깊이를 센다), 'S' = 일반 문자열, 'R' = 원시 문자열.
        val kinds = ArrayList<Char>().apply { add('C') }
        val braces = ArrayList<Int>().apply { add(0) }
        fun pop() {
            kinds.removeAt(kinds.lastIndex)
            braces.removeAt(braces.lastIndex)
        }
        fun push(kind: Char) {
            kinds.add(kind)
            braces.add(0)
        }
        while (i < n) {
            val c = src[i]
            if (blockDepth > 0) {
                when {
                    src.startsWith("/*", i) -> { blockDepth++; i += 2 }
                    src.startsWith("*/", i) -> { blockDepth--; i += 2 }
                    else -> { if (c == '\n') out.append('\n'); i++ }
                }
                continue
            }
            when (kinds.last()) {
                'C' -> when {
                    src.startsWith("//", i) -> while (i < n && src[i] != '\n') i++
                    src.startsWith("/*", i) -> { blockDepth = 1; i += 2 }
                    src.startsWith("\"\"\"", i) -> { push('R'); out.append("\"\"\""); i += 3 }
                    c == '"' -> { push('S'); out.append(c); i++ }
                    c == '\'' -> {
                        var j = i + 1
                        while (j < n && src[j] != '\'' && src[j] != '\n') j += if (src[j] == '\\') 2 else 1
                        val stop = minOf(j + 1, n)
                        out.append(src, i, stop); i = stop
                    }
                    c == '{' -> { braces[braces.lastIndex]++; out.append(c); i++ }
                    c == '}' -> {
                        // 템플릿의 닫는 중괄호면 바깥 문자열로 돌아간다. 아니면 코드 안의 중괄호 하나가 닫힌 것이다.
                        if (braces.last() == 0 && kinds.size > 1) pop() else if (braces.last() > 0) braces[braces.lastIndex]--
                        out.append(c); i++
                    }
                    else -> { out.append(c); i++ }
                }
                'S' -> when {
                    c == '\\' -> { out.append(src, i, minOf(i + 2, n)); i += 2 }
                    src.startsWith(dollarBrace, i) -> { push('C'); out.append(dollarBrace); i += 2 }
                    c == '"' -> { pop(); out.append(c); i++ }
                    c == '\n' -> { pop(); out.append(c); i++ } // 닫히지 않은 줄: 문자열을 끝낸다
                    else -> { out.append(c); i++ }
                }
                else -> when { // 'R'
                    src.startsWith(dollarBrace, i) -> { push('C'); out.append(dollarBrace); i += 2 }
                    src.startsWith("\"\"\"", i) -> {
                        var stop = i + 3
                        while (stop < n && src[stop] == '"') stop++ // 닫는 따옴표가 셋보다 많은 모양(`""""`)
                        out.append(src, i, stop); i = stop
                        pop()
                    }
                    else -> { out.append(c); i++ }
                }
            }
        }
        return out.toString()
    }
}
