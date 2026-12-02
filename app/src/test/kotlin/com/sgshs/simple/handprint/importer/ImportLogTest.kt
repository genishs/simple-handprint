package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * 로그(logcat)에 좌표·장소 ID·시각이 남지 않는다(decisions.md 11절, 인수 기준 11). **JVM(Robolectric) 전용**이다(ShadowLog 로 로그를 잡는다).
 * 에뮬레이터에서의 실제 `adb logcat` 검색은 T10 인수 시험이 한다.
 *
 * 두 겹으로 지킨다.
 * 1. [noLogCallsInTheSources]: 앱·core 의 **배포 소스에 로그 호출이 아예 없다**. 값이 새는 길 자체를 막는다. 로그가 정말 필요해지면 이 시험의 허용 목록에
 *    이유를 적어 넣고, 그 호출이 값을 싣지 않는지 눈으로 확인한다.
 * 2. [importingWritesNoValuesToTheLog]: 가져오기를 돌려 보고 잡힌 로그 줄 어디에도 합성 데이터의 좌표(E7 정수·소수 표기)·장소 ID·시각이 없다.
 *
 * (디버그 빌드의 StrictMode 는 시스템이 `StrictMode` 태그로 스택을 남긴다 — 우리 소스의 로그 호출이 아니고 값이 없다. `HandprintApp` 참고.)
 */
@RunWith(AndroidJUnit4::class)
class ImportLogTest {
    /** 허용 목록: 소스 경로(레포 기준) → 이유. 비어 있어야 한다. */
    private val allowed = emptyMap<String, String>()

    private val forbidden = listOf(
        Regex("""\bLog\.[a-z]+\s*\("""), Regex("""android\.util\.Log"""), Regex("""\bprintln\s*\("""), Regex("""\bprint\s*\("""),
        Regex("""printStackTrace"""), Regex("""System\.(out|err)"""), Regex("""\bTimber\."""), Regex("""java\.util\.logging"""),
    )

    /**
     * 주석을 지운 코드. **문자열·문자 리터럴 안의 주석 표시(슬래시 두 개, 슬래시와 별표)는 주석이 아니다**(예: `"http://..."` 뒤의 호출을 주석으로 오인해 가리면 우회가 된다, T6 검증 nit 8).
     * 문자열(일반·`"""` 원시)과 문자 리터럴은 내용을 그대로 둔다 — 문자열 안의 `${…}` 템플릿이 호출일 수 있어, 있는 그대로 두는 쪽이 안전하다(거짓 양성은 허용 목록으로 푼다).
     * 블록 주석은 Kotlin 처럼 겹칠 수 있다. 줄 번호가 밀리지 않게 줄바꿈은 남긴다. 템플릿 안에서 따옴표를 또 여는 드문 모양은 정확히 읽지 못할 수 있다.
     */
    internal fun stripComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        val n = src.length
        var depth = 0
        while (i < n) {
            val c = src[i]
            when {
                depth > 0 -> when {
                    src.startsWith("/*", i) -> { depth++; i += 2 }
                    src.startsWith("*/", i) -> { depth--; i += 2 }
                    else -> { if (c == '\n') out.append('\n'); i++ }
                }
                src.startsWith("//", i) -> while (i < n && src[i] != '\n') i++
                src.startsWith("/*", i) -> { depth = 1; i += 2 }
                src.startsWith("\"\"\"", i) -> {
                    val end = src.indexOf("\"\"\"", i + 3)
                    if (end < 0) { out.append(src, i, n); i = n } else {
                        var stop = end + 3
                        while (stop < n && src[stop] == '"') stop++ // 닫는 따옴표가 셋보다 많은 모양(`""""`)
                        out.append(src, i, stop); i = stop
                    }
                }
                c == '"' || c == '\'' -> {
                    var j = i + 1
                    while (j < n && src[j] != c && src[j] != '\n') j += if (src[j] == '\\') 2 else 1
                    val stop = minOf(j + 1, n)
                    out.append(src, i, stop); i = stop
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    private fun offendersIn(code: String): List<String> = forbidden.filter { it.containsMatchIn(code) }.map { it.pattern }

    @Test
    fun noLogCallsInTheSources() {
        val roots = listOf(File("src/main/kotlin"), File("../core/src/main/kotlin"))
        assertTrue("소스 폴더를 찾았다: ${roots.map { it.absolutePath }}", roots.all { it.isDirectory })
        val offenders = ArrayList<String>()
        var scanned = 0
        for (root in roots) {
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                scanned++
                if (f.name !in allowed.keys) offendersIn(stripComments(f.readText())).forEach { offenders += "${f.name}: $it" }
            }
        }
        assertTrue("소스를 읽었다($scanned 개)", scanned > 10)
        assertTrue("배포 소스에 로그 호출이 있다(허용 목록에 이유를 적거나 지운다): $offenders", offenders.isEmpty())
    }

    @Test
    fun theCommentStripperDoesNotMistakeSlashesInStringsForComments() {
        // 문자열 안의 `//` 뒤를 주석으로 오인하면 그 뒤의 호출이 가려져 검사를 우회한다(T6 검증 nit 8).
        val sneaky = "val u = \"http://example.com\"; Log.d(\"t\", \"x\")\n"
        assertTrue("문자열 뒤의 호출이 보인다", offendersIn(stripComments(sneaky)).isNotEmpty())
        val rawString = "val r = \"\"\"http://x \"\"\"; println(r)\n"
        assertTrue(offendersIn(stripComments(rawString)).isNotEmpty())
        val charLiteral = "val q = '\"'; val w = \"//\"; println(q)\n"
        assertTrue("문자 리터럴 안의 따옴표가 문자열을 열지 않는다", offendersIn(stripComments(charLiteral)).isNotEmpty())
        val escaped = "val e = \"a\\\"//b\"; Log.i(\"t\", e)\n"
        assertTrue("이스케이프한 따옴표 뒤도 문자열이다", offendersIn(stripComments(escaped)).isNotEmpty())
    }

    @Test
    fun theCommentStripperStillRemovesRealComments() {
        val lineComment = "val a = 1 // Log.d(\"t\", \"x\") 와 println(a)\n"
        assertTrue(offendersIn(stripComments(lineComment)).isEmpty())
        val block = "/* Log.d(\"a\",\"b\")\n /* 겹친 주석 println(x) */ printStackTrace\n*/ val b = 2\n"
        assertTrue(offendersIn(stripComments(block)).isEmpty())
        val kdoc = "/** `Log.` 를 쓰지 않는다 */\nclass X\n"
        assertTrue(offendersIn(stripComments(kdoc)).isEmpty())
        assertEquals("줄 번호가 밀리지 않는다", 3, stripComments(block).count { it == '\n' })
        // 주석 뒤의 코드는 남는다
        assertTrue(offendersIn(stripComments("/* a */ println(1)\n")).isNotEmpty())
    }

    @Test
    fun importingWritesNoValuesToTheLog() {
        ShadowLog.clear()
        val env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
        try {
            val (bytes, _) = synthBytes(SyntheticConfig(days = 6))
            assertTrue(env.importAndWait(BytesSource(bytes)) is ImportOutcome.Done)
            // 실패·취소·미지원 길도 지나간다
            env.importAndWait(BytesSource(bytes.copyOf(bytes.size / 2)))
            env.importAndWait(BytesSource("""{"locations":[]}""".toByteArray()))
            // 가져오기 입구의 길(JSON 아님·열 수 없음·같은 파일 다시)도 지나간다
            val entry = ImportEntry(env.runner, env.scope)
            for (src in listOf(BytesSource("not json at all".toByteArray()), BytesSource(ByteArray(0)), BytesSource(bytes))) {
                assertTrue(entry.submit(src))
                val deadline = System.currentTimeMillis() + 30_000
                while (entry.state.value !is ImportUiState.Ended && System.currentTimeMillis() < deadline) Thread.sleep(2)
                entry.dismiss()
            }

            // 로그에 있으면 안 되는 값: DB 에 들어간 합성 좌표(E7 정수와 소수 표기)·장소 ID·시각
            val secrets = HashSet<String>()
            env.db.visitDao().all().take(30).forEach {
                secrets += it.latE7.toString(); secrets += it.lngE7.toString(); secrets += it.startUtcMs.toString()
                secrets += (it.latE7 / 1e7).toString().take(7); secrets += (it.lngE7 / 1e7).toString().take(7)
            }
            env.db.placeDao().all().forEach { secrets += it.googlePlaceId }
            env.db.pathPointDao().all().take(30).forEach { secrets += it.latE7.toString(); secrets += it.timeUtcMs.toString() }
            secrets += listOf("SYNTH", "°", "2025-03-0")
            assertTrue(secrets.size > 20)

            val lines = ShadowLog.getLogs().map { "${it.tag}: ${it.msg} ${it.throwable?.stackTraceToString().orEmpty()}" }
            for (s in secrets) for (line in lines) assertFalse("로그 줄에 값이 있다: <$s>", line.contains(s))
        } finally {
            env.close()
        }
    }
}
