package com.sgshs.simple.handprint.importer

import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream

/**
 * 파일 첫머리만 보고 JSON 인지 압축 파일인지 가린다(0.1-plan.md T7, 0.2-plan.md 「여는 길과 구분」). 이름·확장자는 보지 않는다. 파서·DB 를 건드리기 전의 문턱이다.
 * 엉뚱한 파일(사진·압축 파일·웹 페이지·텍스트)이 들어오면 **가져오기를 시작하지 않으므로 `import_record` 도 남지 않는다 — DB 변화 0.**
 *
 * 스트림을 **한 번만 연다**(공유·「다른 앱으로 열기」로 받은 URI 는 그 자리에서 한 번만 읽는다, decisions.md 8절): 살펴본 앞부분은 되돌려 놓은 스트림([Result.stream])을 파이프라인이 이어서 읽는다.
 * 첫머리의 UTF-8 BOM·공백을 건너뛰고 첫 글자가 `{` 또는 `[` 이면 통과다. 거기까지만 본다 — 형식이 우리 것인지(구글 내보내기인지)는 파서가 가린다.
 */
object JsonSniffer {
    /** 첫머리에서 살펴볼 최대 바이트(BOM·공백이 이보다 길면 JSON 으로 보지 않는다). */
    const val MAX_HEAD_BYTES = 64 * 1024

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    enum class Verdict {
        /** `{` 또는 `[` 로 시작한다. */
        JSON_LIKE,

        /** 비어 있거나 공백뿐이다. */
        EMPTY,

        /** 압축 파일(`50 4B 03 04`)이다. 이 앱의 백업 파일인지는 확인하기([com.sgshs.simple.handprint.backup.RestoreRunner.check])가 가린다. */
        ZIP,

        /** 그 밖의 것. */
        NOT_JSON,
    }

    /** [stream] 은 살펴본 바이트를 되돌려 놓은 스트림이다. 판정이 [Verdict.JSON_LIKE]·[Verdict.ZIP] 이 아니면 닫는다(호출자가 이미 닫혀 있다고 보고 다룬다). */
    class Result(val verdict: Verdict, val stream: InputStream?)

    /** @throws IOException 읽기 실패. 이때 [input] 은 닫힌다. */
    fun sniff(input: InputStream): Result {
        val pb = PushbackInputStream(input, MAX_HEAD_BYTES)
        try {
            val head = ByteArray(MAX_HEAD_BYTES)
            var have = 0
            var verdict: Verdict? = null
            var i = 0
            // 첫 글자를 찾을 만큼만 읽는다. 읽으면서 모자라면 더 읽는다(스트림은 한 번에 조금씩 줄 수 있다).
            while (verdict == null) {
                if (i >= have) {
                    if (have == head.size) { verdict = Verdict.NOT_JSON; break }
                    val n = pb.read(head, have, head.size - have)
                    if (n < 0) { verdict = Verdict.EMPTY; break }
                    have += n
                    continue
                }
                val b = head[i].toInt() and 0xff
                when {
                    // UTF-8 BOM(EF BB BF)
                    i == 0 && b == 0xEF && have >= 3 && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte() -> i = 3
                    // 압축 파일의 첫머리는 파일 맨 앞 네 바이트다(BOM·공백 뒤는 보지 않는다).
                    i == 0 && b == 'P'.code && have < ZIP_MAGIC.size -> {
                        val n = pb.read(head, have, ZIP_MAGIC.size - have)
                        if (n < 0) { verdict = Verdict.NOT_JSON; break }
                        have += n
                    }
                    i == 0 && b == 'P'.code -> verdict = if (ZIP_MAGIC.indices.all { head[it] == ZIP_MAGIC[it] }) Verdict.ZIP else Verdict.NOT_JSON
                    i == 0 && b == 0xEF && have < 3 -> {
                        val n = pb.read(head, have, 3 - have)
                        if (n < 0) { verdict = Verdict.NOT_JSON; break }
                        have += n
                    }
                    b == ' '.code || b == '\t'.code || b == '\n'.code || b == '\r'.code -> i++
                    b == '{'.code || b == '['.code -> verdict = Verdict.JSON_LIKE
                    else -> verdict = Verdict.NOT_JSON
                }
            }
            if (have > 0) pb.unread(head, 0, have)
            val decided: Verdict = verdict ?: Verdict.NOT_JSON
            return if (decided == Verdict.JSON_LIKE || decided == Verdict.ZIP) Result(decided, pb) else Result(decided, null).also { pb.close() }
        } catch (e: IOException) {
            try { pb.close() } catch (_: IOException) {}
            throw e
        } catch (e: RuntimeException) {
            try { pb.close() } catch (_: IOException) {}
            throw e
        }
    }
}
