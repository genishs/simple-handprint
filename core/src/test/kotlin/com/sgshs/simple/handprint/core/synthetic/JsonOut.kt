package com.sgshs.simple.handprint.core.synthetic

import java.io.OutputStream

/**
 * 합성 파일을 쓰는 작은 JSON 출력기. 실제 내보내기 파일처럼 들여쓰기 2칸, `"키": 값`, 줄바꿈 LF, BOM 없음.
 *
 * 파서(T4)가 쓸 라이브러리와 일부러 따로 만들었다 — 시험 대상과 같은 코드로 시험 데이터를 만들지 않으려고.
 * 시험 데이터 전용이라 문자열은 따옴표·역슬래시·제어문자만 이스케이프한다. `°` 는 실제 파일처럼 그대로 쓴다(UTF-8 두 바이트).
 *
 * 메모리: 조각을 모았다가 [flushIfLarge] 때만 내보낸다. 구간 하나의 글자는 [mark]·[textFrom] 으로 되읽을 수 있다
 * (그동안 [flushIfLarge] 를 부르지 않는다).
 */
internal class JsonOut(private val out: OutputStream) {
    private val sb = StringBuilder(1 shl 17)

    /** 지금까지 쓴 UTF-8 바이트 수(아직 내보내지 않은 것 포함). */
    var bytes: Long = 0
        private set

    private var level = 0
    private var hasItems = BooleanArray(32)
    private var afterName = false

    fun beginObject() = open('{')
    fun endObject() = close('}')
    fun beginArray() = open('[')
    fun endArray() = close(']')

    fun name(name: String) {
        check(!afterName) { "이름 뒤에 이름" }
        separator()
        raw('"'); rawEscaped(name); raw("\": ")
        afterName = true
    }

    fun value(text: String) {
        beforeValue()
        raw('"'); rawEscaped(text); raw('"')
    }

    fun value(number: Long) {
        beforeValue()
        raw(number.toString())
    }

    fun value(number: Int) = value(number.toLong())

    /** 이미 만든 숫자 글자(예: `0.918`)를 그대로 쓴다. */
    fun number(text: String) {
        beforeValue()
        raw(text)
    }

    fun mark(): Int = sb.length

    fun textFrom(mark: Int): String = sb.substring(mark)

    fun flushIfLarge() {
        if (sb.length >= (1 shl 16)) flush()
    }

    fun flush() {
        if (sb.isNotEmpty()) {
            out.write(sb.toString().toByteArray(Charsets.UTF_8))
            sb.setLength(0)
        }
        out.flush()
    }

    private fun open(c: Char) {
        beforeValue()
        raw(c)
        level++
        if (level >= hasItems.size) hasItems = hasItems.copyOf(hasItems.size * 2)
        hasItems[level - 1] = false
    }

    private fun close(c: Char) {
        check(level > 0 && !afterName) { "닫을 것이 없음" }
        val had = hasItems[level - 1]
        level--
        if (had) newline()
        raw(c)
    }

    private fun beforeValue() {
        if (afterName) {
            afterName = false
            return
        }
        if (level > 0) separator() // 배열 원소
    }

    private fun separator() {
        check(level > 0) { "최상위에는 값이 하나뿐" }
        if (hasItems[level - 1]) raw(',')
        hasItems[level - 1] = true
        newline()
    }

    private fun newline() {
        raw('\n')
        repeat(level * 2) { raw(' ') }
    }

    private fun raw(c: Char) {
        sb.append(c)
        bytes += utf8Length(c)
    }

    private fun raw(s: String) {
        sb.append(s)
        for (c in s) bytes += utf8Length(c)
    }

    private fun rawEscaped(s: String) {
        for (c in s) {
            when {
                c == '"' -> raw("\\\"")
                c == '\\' -> raw("\\\\")
                c < ' ' -> raw("\\u%04x".format(c.code))
                else -> raw(c)
            }
        }
    }

    private fun utf8Length(c: Char): Int = when {
        c.code < 0x80 -> 1
        c.code < 0x800 -> 2
        // 합성 데이터는 BMP 글자만 쓴다(서로게이트 쌍을 쓰지 않는다)
        else -> 3
    }
}
