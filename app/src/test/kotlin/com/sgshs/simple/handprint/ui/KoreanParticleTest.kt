package com.sgshs.simple.handprint.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 화면 문구의 조사. 낱말을 바꾸면 조사가 어긋나기 쉽다(「타일을」→「그림를」). 두 가지를 본다.
 * 1. 「을」은 받침 뒤에, 「를」·「가」는 받침 없는 글자 뒤에 온다(어절 끝에서만 본다). 낱말 자체가 이 글자로 끝나 걸리면 [allowed] 에 적는다.
 * 2. 채워 넣는 자리(`%1\$s`) 바로 뒤에는 받침을 타는 조사를 두지 않는다 — 들어올 값의 끝소리를 모른다. 「」로 감싼 앱 이름처럼 값이 정해진 것은 예외다.
 *
 * 「이」·「은」·「는」·「과」·「와」·「로」는 낱말의 끝과 가를 수 없어 보지 않는다.
 */
class KoreanParticleTest {
    private val allowed = setOf<String>()

    private val strings: List<Pair<String, String>> by lazy {
        val xml = File("src/main/res/values/strings.xml").readText()
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>|<plurals name="([^"]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { m -> if (m.groupValues[1].isNotEmpty()) m.groupValues[1] to m.groupValues[2] else m.groupValues[3] to m.groupValues[4] }
            .toList()
    }

    private fun hasFinalConsonant(c: Char) = (c - '가') % 28 != 0

    @Test
    fun theScanSeesTheStrings() = assertTrue(strings.size > 200)

    @Test
    fun objectAndSubjectParticlesMatchTheWordBeforeThem() {
        val word = Regex("""([가-힣])(을|를|가)(?=[\s.,)」<]|$)""")
        val wrong = strings.flatMap { (name, text) ->
            word.findAll(text)
                .filter { hasFinalConsonant(it.groupValues[1].single()) != (it.groupValues[2] == "을") }
                .map { "$name: ${it.value}" }
                .filter { it !in allowed }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun noParticleThatDependsOnTheLastSoundFollowsAFilledInValue() {
        val after = Regex("""%\d\$[sd](을|를|이|가|은|는|과|와|으로|로)(?=[\s.,<]|$)""")
        val wrong = strings.filter { (_, text) -> after.containsMatchIn(text) }.map { it.first }
        assertEquals(emptyList<String>(), wrong)
    }
}
