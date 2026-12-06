package com.sgshs.simple.handprint.ui

import com.sgshs.simple.handprint.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * **화면 문구는 전부 문자열 자원(`res/values/strings.xml`)에서 온다**(0.1-plan.md T9b, decisions.md 13절). 코드에 한국어·영어 문구가 박혀 있으면
 * 나중에 번역 파일을 더해도 그 문구만 번역되지 않는다. 이 시험은 소스를 글자로 훑어 그런 문구가 생기면 실패한다.
 *
 * 두 가지를 본다.
 * 1. **문구를 받는 자리의 문자열 리터럴**: `Text("…")`·`Text(text = "…")`, `contentDescription = "…"`(그리고 `stateDescription`·`label`·`placeholder`·`title`·`supportingText`),
 *    `Toast.makeText(…, "…", …)`, `showSnackbar("…")`·`showSnackbar(message = "…")`(그리고 `actionLabel = "…"`)의 리터럴에 **글자(한글·영문)** 가 있으면 실패한다. `"← "`·`"$a · $b"`·`"• $line"` 처럼 템플릿·기호뿐인 리터럴은 글자가 없어 통과한다.
 * 2. **`ui/`·`map/`·`MainActivity.kt` 의 모든 문자열 리터럴에 한글이 있으면 실패한다.** 호출 자리를 가리지 않으므로 상수·목록에 숨긴 화면 문구
 *    (예: 지도 출처 문구를 `MapConfig` 상수에 둔 경우, 정보 화면의 라이선스 목록 이름)도 잡는다. `importer/`·`data/`·`core/` 는 예외 메시지(한국어)가 많아 대상이 아니다.
 *
 * **한계(거짓 음성 — 못 잡는 것).** 글자 훑기라 파서가 아니다.
 * - `Text(` 의 **첫 인자**가 리터럴일 때만 본다: `Text(a, "…")`·`Text(modifier = m, text = "…")`·`val s = "…"; Text(s)`·`Text(x + "…")`(뒤의 리터럴)은 1번이 못 잡는다
 *   (한글이면 2번이 잡지만 `ui/`·`map/` 밖이거나 영어 문구면 못 잡는다).
 * - 영어 문구가 **`ui/` 의 상수·목록**에 숨으면 못 잡는다(2번은 한글만 본다). 영어 문구를 상수로 두지 않는 것은 코드 검토 몫이다.
 * - `importer/`·`data/` 가 만든 문구가 화면에 나가면 못 잡는다(지금은 화면 문구를 거기서 만들지 않는다).
 * - XML(`res/`)의 하드코딩은 안드로이드 린트의 몫이고, 자원 사이의 누락 번역은 번역 파일이 생기는 0.4 이후에 본다.
 * - 의도한 예외(고유명사·법적 문구)는 [allowed] 에 이유와 함께 적는다. 지금은 비어 있다 — 영어 원문으로 두어야 하는 지형 출처 전문은 `MapConfig.TERRAIN_ATTRIBUTIONS` 의
 *   `"• $line"` 템플릿으로만 나가 글자 리터럴이 없고, 「Mapzen」 같은 이름은 `translatable="false"` 자원에 있다.
 */
class HardcodedUiStringsTest {
    /** 허용 목록: `파일이름:리터럴` → 이유. 비어 있어야 한다. */
    private val allowed = emptyMap<String, String>()

    private val letter = Regex("""[A-Za-zㄱ-ㆎ가-힣]""")
    private val hangul = Regex("""[ㄱ-ㆎ가-힣]""")

    /** 문구를 받는 자리: 따옴표 앞까지의 모양. 끝의 `"` 가 리터럴의 시작이다. */
    private val uiSlots = listOf(
        Regex("""\bText\s*\(\s*(?:text\s*=\s*)?""""),
        Regex("""\b(?:contentDescription|stateDescription|label|placeholder|title|supportingText|actionLabel)\s*=\s*""""),
        Regex("""\bToast\s*\.\s*makeText\s*\([^,()]*(?:\([^()]*\))?[^,()]*,\s*""""),
        Regex("""\bshowSnackbar\s*\(\s*(?:message\s*=\s*)?""""),
    )

    /** `code[start]` 가 `"` 인 리터럴을 읽어 (글자 부분, 다음 위치)를 돌려준다. `$이름`·`${…}` 템플릿과 이스케이프는 글자 부분에서 뺀다. 원시 문자열(`"""`)도 읽는다. */
    internal fun readLiteral(code: String, start: Int, nested: MutableList<String>? = null): Pair<String, Int> {
        val raw = code.startsWith("\"\"\"", start)
        var i = start + if (raw) 3 else 1
        val text = StringBuilder()
        while (i < code.length) {
            val c = code[i]
            when {
                raw && code.startsWith("\"\"\"", i) -> {
                    var end = i + 3
                    while (end < code.length && code[end] == '"') end++
                    return text.toString() to end
                }
                !raw && c == '"' -> return text.toString() to i + 1
                !raw && c == '\n' -> return text.toString() to i // 닫히지 않은 줄
                !raw && c == '\\' -> i += if (code.startsWith("\\u", i)) 6 else 2 // `\uXXXX` 의 16진수 글자를 문구로 읽지 않는다
                c == '$' && i + 1 < code.length && code[i + 1] == '{' -> i = skipTemplate(code, i + 2, nested)
                c == '$' && i + 1 < code.length && (code[i + 1].isLetter() || code[i + 1] == '_') -> {
                    i++
                    while (i < code.length && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                }
                else -> { text.append(c); i++ }
            }
        }
        return text.toString() to i
    }

    /** `${` 바로 뒤([from])에서 짝이 맞는 `}` 의 다음 위치. 템플릿 안의 문자열·문자 리터럴 속 중괄호는 세지 않는다. */
    private fun skipTemplate(code: String, from: Int, nested: MutableList<String>?): Int {
        var depth = 1
        var i = from
        while (i < code.length && depth > 0) {
            when {
                code[i] == '"' -> { val (text, next) = readLiteral(code, i, nested); nested?.add(text); i = next }
                code[i] == '\'' -> i = skipCharLiteral(code, i)
                code[i] == '{' -> { depth++; i++ }
                code[i] == '}' -> { depth--; i++ }
                else -> i++
            }
        }
        return i
    }

    private fun skipCharLiteral(code: String, start: Int): Int {
        var j = start + 1
        while (j < code.length && code[j] != '\'' && code[j] != '\n') j += if (code[j] == '\\') 2 else 1
        return minOf(j + 1, code.length)
    }

    /** 코드의 모든 문자열 리터럴의 글자 부분(템플릿 `${…}` 안에 든 리터럴도 따로 센다). */
    internal fun allLiterals(code: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < code.length) {
            when (code[i]) {
                '"' -> { val (text, next) = readLiteral(code, i, out); out += text; i = next }
                '\'' -> i = skipCharLiteral(code, i)
                else -> i++
            }
        }
        return out
    }

    /** 문구를 받는 자리의 리터럴 가운데 글자가 든 것(규칙 1). */
    internal fun slotLiteralsWithLetters(code: String): List<String> {
        val out = ArrayList<String>()
        for (slot in uiSlots) {
            for (m in slot.findAll(code)) {
                val (text, _) = readLiteral(code, m.range.last)
                if (letter.containsMatchIn(text)) out += text
            }
        }
        return out
    }

    /** 규칙 2: 한글이 든 모든 리터럴. */
    internal fun hangulLiterals(code: String): List<String> = allLiterals(code).filter { hangul.containsMatchIn(it) }

    private fun mainKotlin() = File("src/main/kotlin")

    private fun scanned(): List<Pair<File, String>> {
        val root = mainKotlin()
        assertTrue("소스 폴더를 찾았다: ${root.absolutePath}", root.isDirectory)
        return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.map { it to SourceScan.stripComments(it.readText()) }.toList()
    }

    @Test
    fun noUiTextInTheSourcesIsALiteral() {
        val files = scanned()
        assertTrue("소스를 읽었다(${files.size} 개)", files.size > 20)
        assertTrue("화면 소스를 읽었다", files.count { it.first.path.replace('\\', '/').contains("/ui/") } > 8)
        val offenders = ArrayList<String>()
        for ((file, code) in files) {
            val path = file.path.replace('\\', '/')
            for (text in slotLiteralsWithLetters(code)) if ("${file.name}:$text" !in allowed) offenders += "${file.name} 문구 자리: \"$text\""
            val strict = path.contains("/ui/") || path.contains("/map/") || file.name == "MainActivity.kt"
            if (strict) for (text in hangulLiterals(code)) if ("${file.name}:$text" !in allowed) offenders += "${file.name} 한글 리터럴: \"$text\""
        }
        assertTrue("화면 문구가 코드에 박혀 있다 — 문자열 자원(strings.xml)으로 옮긴다: $offenders", offenders.isEmpty())
    }

    // ---- 스캐너 자체 시험: 잡아야 할 것과 잡지 말아야 할 것 ----

    private fun slot(src: String) = slotLiteralsWithLetters(SourceScan.stripComments(src))

    @Test
    fun theScannerCatchesKoreanAndEnglishLiteralsInUiSlots() {
        assertEquals(listOf("가져오기"), slot("""Text("가져오기")"""))
        assertEquals(listOf("hello"), slot("""Text("hello", style = x)"""))
        assertEquals(listOf("Open"), slot("Text(\n    text = \"Open\",\n)"))
        assertEquals(listOf("설명"), slot("""Modifier.semantics { contentDescription = "설명" }"""))
        assertEquals(listOf("on"), slot("""stateDescription = "on""""))
        assertEquals(listOf("Back"), slot("""ScreenScaffold(title = "Back", onBack = null)"""))
        assertEquals(listOf("busy"), slot("""Toast.makeText(this, "busy", Toast.LENGTH_SHORT)"""))
        assertEquals(listOf("busy"), slot("""Toast.makeText(context.applicationContext, "busy", 0)"""))
        // 스낵바(`SnackbarHostState.showSnackbar`)의 메시지·동작 글자
        assertEquals(listOf("Saved"), slot("""scope.launch { host.showSnackbar("Saved") }"""))
        assertEquals(listOf("저장됨"), slot("""host.showSnackbar(message = "저장됨", duration = SnackbarDuration.Short)"""))
        assertEquals(listOf("Saved"), slot("host.showSnackbar(\n    \"Saved\",\n)"))
        assertEquals(listOf("Undo"), slot("""host.showSnackbar(message = msg, actionLabel = "Undo")"""))
        // 글자가 템플릿 밖에 있으면 템플릿이 섞여 있어도 잡는다
        assertEquals(listOf("Hello   "), slot("""Text("Hello ${'$'}name ${'$'}{x.y} ")"""))
        assertEquals(listOf("건"), slot("""Text("${'$'}{count}건")"""))
        // 원시 문자열
        assertEquals(listOf("글"), slot("Text(\"\"\"글\"\"\")"))
    }

    @Test
    fun theScannerLetsSymbolsAndTemplatesOnlyLiteralsThrough() {
        assertTrue(slot("""Text("← " + stringResource(R.string.back))""").isEmpty())
        assertTrue(slot("""Text("${'$'}range · ${'$'}duration")""").isEmpty())
        assertTrue(slot("""Text("• ${'$'}line", style = s)""").isEmpty())
        assertTrue(slot("""Text("${'$'}{a.b} / ${'$'}{c}")""").isEmpty())
        assertTrue("이스케이프·유니코드 이스케이프는 글자가 아니다", slot("""Text("\n·¬\t")""").isEmpty())
        assertTrue("자원 호출은 리터럴이 아니다", slot("""Text(stringResource(R.string.x), style = y)""").isEmpty())
        assertTrue("변수는 리터럴이 아니다", slot("""Text(label)""").isEmpty())
        assertTrue("다른 함수의 리터럴은 문구 자리가 아니다", slot("""Modifier.testTag("home-settings")""").isEmpty())
        assertTrue("`val title = ` 같은 선언은 `title =` 자리가 아니다", slot("""val subtitle = "x"""").isEmpty())
        assertTrue("자원에서 읽은 스낵바 문구는 리터럴이 아니다", slot("""host.showSnackbar(context.getString(R.string.saved))""").isEmpty())
        assertTrue("스낵바 문구가 기호뿐이면 글자가 없다", slot("""host.showSnackbar("• ${'$'}n")""").isEmpty())
    }

    @Test
    fun theScannerIgnoresCommentsButReadsStringsThatLookLikeComments() {
        assertTrue(slot("// Text(\"한글\")\n/* contentDescription = \"x\" */").isEmpty())
        assertEquals(listOf("http://a b"), slot("Text(\"http://a b\")"))
    }

    @Test
    fun theScannerFindsHangulLiteralsAnywhereButNotInCommentsOrCharLiterals() {
        fun hangulIn(src: String) = hangulLiterals(SourceScan.stripComments(src))
        assertEquals(listOf("지형: Mapzen"), hangulIn("""const val X = "지형: Mapzen""""))
        assertEquals(listOf("가", "나"), hangulIn("""val a = listOf("가" to "나", "z")"""))
        assertTrue(hangulIn("// \"한글\"\nval a = '가'").isEmpty())
        assertEquals(listOf("글"), hangulIn("""val t = "${'$'}{ "글" }" + "z""""))
        assertTrue("템플릿만 있는 리터럴은 글자가 없다", hangulIn("""val t = "${'$'}{ x }"""").isEmpty())
        assertFalse(hangulIn("val a = \"\"\"여러 줄\n글\"\"\"").isEmpty())
    }
}
