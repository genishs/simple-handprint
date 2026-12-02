package com.sgshs.simple.handprint.core.synthetic

import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale

/**
 * 합성 파일을 만드는 진입점. 시험 코드 안에 있고 Gradle 작업 `:core:generateSynthetic` 이 부른다.
 *
 * ```
 * ./gradlew :core:generateSynthetic -Psize=150MB -Pout=core/build/synthetic/large.fixture.json [-Pseed=42]
 * ./gradlew :core:generateSynthetic -Pfixtures=core/src/test/resources/fixtures      # 고정 표본 다시 쓰기
 * ```
 * 큰 파일은 커밋하지 않는다. 파일 이름에 `timeline`·`.json.gz` 를 넣지 않는다(.gitignore·pre-commit 훅이 막는다).
 * 파일 옆에 기대 건수 사이드카(`<이름>.expected.json`)도 쓴다. 건수는 합성 데이터의 것이라 출력해도 된다.
 * 크기의 MB 는 1024×1024 바이트다(JVM 의 `-Xmx64m` 과 같은 쓰임).
 */
object SyntheticMain {
    val FIXTURE_NAMES = listOf("segments-minimal", "segments-basic", "segments-timezones", "key-overlap")

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = parse(args)
        val fixtures = opts["fixtures"]
        if (fixtures != null) {
            writeFixtures(File(fixtures))
            return
        }
        val size = opts["size"] ?: usage("--size 가 없다")
        val out = File(opts["out"] ?: usage("--out 이 없다"))
        val seed = opts["seed"]?.toLong() ?: SyntheticConfig().seed
        val cfg = SyntheticConfig(seed = seed, targetBytes = parseSize(size))
        out.absoluteFile.parentFile?.mkdirs()
        val stats = BufferedOutputStream(out.outputStream(), 1 shl 16).use { SyntheticExport(cfg).write(it) }
        sidecarOf(out).writeText(stats.toJson())
        println(
            "wrote ${out.path}: ${stats.bytes} bytes, segments=${stats.segments} " +
                "(visit=${stats.visits}, activity=${stats.activities}, path=${stats.paths}, memory=${stats.memories}), " +
                "pathPoints=${stats.pathPoints}",
        )
    }

    /** 고정 표본을 쓴다. 파일 이름은 시험(SyntheticFixturesTest)이 같은 이름을 쓴다. */
    fun writeFixtures(dir: File) {
        dir.mkdirs()
        for (name in FIXTURE_NAMES) {
            val f = File(dir, "$name.fixture.json")
            val stats = BufferedOutputStream(f.outputStream()).use { generateFixture(name, it) }
            sidecarOf(f).writeText(stats.toJson())
            println("wrote ${f.path}: ${stats.bytes} bytes")
        }
    }

    fun generateFixture(name: String, out: OutputStream): SyntheticStats = when (name) {
        "segments-minimal" -> SyntheticSamples.minimal(out)
        "segments-basic" -> SyntheticExport(SyntheticConfig.basicFixture()).write(out)
        "segments-timezones" -> SyntheticExport(SyntheticConfig.timezonesFixture()).write(out)
        "key-overlap" -> SyntheticSamples.keyOverlap(out)
        else -> error("모르는 표본 이름")
    }

    fun sidecarOf(f: File): File = File(f.parentFile, f.name.removeSuffix(".json") + ".expected.json")

    fun parseSize(text: String): Long {
        val m = Regex("""(\d+)\s*(KB|MB|GB)?""", RegexOption.IGNORE_CASE).matchEntire(text.trim()) ?: usage("크기 형식: 150MB")
        val n = m.groupValues[1].toLong()
        return when (m.groupValues[2].uppercase(Locale.ROOT)) {
            "KB" -> n shl 10
            "MB" -> n shl 20
            "GB" -> n shl 30
            else -> n
        }
    }

    private fun parse(args: Array<String>): Map<String, String> {
        val m = HashMap<String, String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (!a.startsWith("--") || i + 1 >= args.size) usage("인자 형식: --이름 값")
            m[a.removePrefix("--")] = args[i + 1]
            i += 2
        }
        return m
    }

    private fun usage(why: String): Nothing {
        System.err.println("합성 파일 생성: $why\n  --size 150MB --out <파일> [--seed N]\n  --fixtures <폴더>")
        kotlin.system.exitProcess(2)
    }
}
