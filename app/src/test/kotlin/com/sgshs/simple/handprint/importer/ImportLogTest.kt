package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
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
 */
@RunWith(AndroidJUnit4::class)
class ImportLogTest {
    /** 허용 목록: 소스 경로(레포 기준) → 이유. 비어 있어야 한다. */
    private val allowed = emptyMap<String, String>()

    private val forbidden = listOf(
        Regex("""\bLog\.[a-z]+\s*\("""), Regex("""android\.util\.Log"""), Regex("""\bprintln\s*\("""), Regex("""\bprint\s*\("""),
        Regex("""printStackTrace"""), Regex("""System\.(out|err)"""), Regex("""\bTimber\."""), Regex("""java\.util\.logging"""),
    )

    private fun stripComments(src: String): String =
        src.replace(Regex("""/\*[\s\S]*?\*/"""), "").lines().joinToString("\n") { it.replace(Regex("""//.*$"""), "") }

    @Test
    fun noLogCallsInTheSources() {
        val roots = listOf(File("src/main/kotlin"), File("../core/src/main/kotlin"))
        assertTrue("소스 폴더를 찾았다: ${roots.map { it.absolutePath }}", roots.all { it.isDirectory })
        val offenders = ArrayList<String>()
        var scanned = 0
        for (root in roots) {
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                scanned++
                val code = stripComments(f.readText())
                for (rx in forbidden) {
                    if (rx.containsMatchIn(code) && f.name !in allowed.keys) offenders += "${f.name}: ${rx.pattern}"
                }
            }
        }
        assertTrue("소스를 읽었다($scanned 개)", scanned > 10)
        assertTrue("배포 소스에 로그 호출이 있다(허용 목록에 이유를 적거나 지운다): $offenders", offenders.isEmpty())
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
