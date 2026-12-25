package com.sgshs.simple.handprint.core.backup

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

/**
 * 무작위 시험. **씨앗이 고정**이라 늘 같은 입력이다. 실패 메시지의 `seed` 로 그 한 건을 다시 만든다. 값은 전부 지어낸 것이다.
 * 읽기의 결과는 [BackupException] 이거나 원래와 같은 내용이어야 한다. 다른 예외가 새면 실패다.
 */
class BackupFuzzTest {
    private companion object {
        const val ROUND_TRIPS = 200
        const val MUTATIONS = 800
    }

    // ---- 무작위 자료 왕복 ----

    private class Gen(seed: Long) {
        val r = Random(seed)

        private val atoms = listOf(
            "", "a", " ", "한글", "\uD83D\uDEB6", "\uD800", "\uDBFF", "\uDC00", "\uDC00\uD800", "\u0000", "\u001F", "\t", "\n", "\r",
            "\"", "\\", "/", "\\u0041", "\u2028", "\uFEFF", "\uFFFF", "{\"a\":1}", "}]", "/*", "null", "-1",
        )

        fun string(): String = buildString {
            repeat(r.nextInt(8)) { if (r.nextInt(10) < 7) append(atoms[r.nextInt(atoms.size)]) else append(r.nextInt(0x10000).toChar()) }
        }

        fun long(): Long = when (r.nextInt(6)) {
            0 -> Long.MIN_VALUE
            1 -> Long.MAX_VALUE
            2 -> r.nextInt(3) - 1L
            3 -> r.nextLong()
            else -> 1_741_000_000_000L + r.nextInt(100_000_000)
        }

        fun int(): Int = when (r.nextInt(5)) {
            0 -> Int.MIN_VALUE
            1 -> Int.MAX_VALUE
            2 -> r.nextInt(3) - 1
            else -> r.nextInt()
        }

        fun double(): Double {
            val v = java.lang.Double.longBitsToDouble(r.nextLong())
            return if (v.isNaN() || v.isInfinite()) 0.1 + 0.2 else v
        }

        fun <T> orNull(make: () -> T): T? = if (r.nextInt(3) == 0) null else make()

        private fun visibility(default: String) = if (r.nextInt(2) == 0) default else string()

        fun records(): Records {
            fun size() = if (r.nextInt(20) == 0) 500 + r.nextInt(200) else r.nextInt(6)
            val importIds = List(1 + r.nextInt(4)) { "i$it" + string() }
            val places = List(size()) {
                BackupPlace(
                    "p$it" + string(), string(), int(), int(), orNull(::string), r.nextBoolean(), orNull(::string), orNull(::string),
                    orNull(::string), long(), long(), orNull(::long),
                )
            }
            fun importId() = importIds[r.nextInt(importIds.size)]
            val imports = importIds.map {
                BackupImport(
                    it, long(), orNull(::long), string(), orNull(::string), orNull(::long), orNull(::string), orNull(::string),
                    orNull(::long), orNull(::long), long(), long(), long(), long(), long(), long(), long(), long(), long(), long(),
                    long(), long(), long(), long(), long(), long(), long(), long(),
                )
            }
            val visits = List(size()) { n ->
                BackupVisit(
                    "v$n" + string(), long(), long(), int(), int(), int(),
                    if (places.isEmpty()) null else orNull { places[r.nextInt(places.size)].id },
                    int(), int(), orNull(::string), orNull(::double), orNull(::double), visibility("private"), visibility("exact"),
                    orNull(::string), orNull(::string), orNull(::string), importId(), importId(), long(), long(), orNull(::long),
                )
            }
            val activities = List(size()) {
                BackupActivity(
                    "a$it" + string(), long(), long(), int(), int(), int(), int(), int(), int(), orNull(::double), orNull(::string),
                    orNull(::double), orNull(::double), orNull(::int), orNull(::int), orNull(::long), visibility("private"),
                    visibility("exact"), importId(), importId(), long(), long(), orNull(::long),
                )
            }
            val points = List(size()) { BackupPathPoint(long(), int(), int(), int(), orNull(::importId)) }
            return Records(imports, places, visits, activities, points)
        }
    }

    @Test
    fun randomRecordsComeBackUnchanged() {
        for (seed in 0 until ROUND_TRIPS) {
            val g = Gen(seed.toLong())
            val records = g.records()
            val (bytes, written) = backupBytes(records, batch = 1 + g.r.nextInt(700))
            val (back, manifest) = read(bytes, BackupReader(batchSize = 1 + g.r.nextInt(600)))
            assertEquals("seed $seed", records, back)
            assertEquals("seed $seed", written, manifest)
        }
    }

    // ---- 헤집은 파일 ----

    private val alphabet = "{}[]\":,.-+eE0123456789 \\/*#'=;ntrufalsNaNIinfy\n\t_abc\u0000".toByteArray()

    /** [src] 의 몇 곳을 뒤집고·자르고·끼우고·겹친다. [junk] 가 없으면 아무 바이트나 넣는다. */
    private fun mutate(r: Random, src: ByteArray, junk: ByteArray? = null): ByteArray {
        var b = src
        repeat(if (r.nextInt(10) < 7) 1 else 2 + r.nextInt(4)) {
            if (b.isEmpty()) return b
            val at = r.nextInt(b.size)
            val len = 1 + if (r.nextInt(10) < 8) r.nextInt(4) else r.nextInt(200)
            val end = minOf(b.size, at + len)
            fun junkBytes() = ByteArray(len) { junk?.let { it[r.nextInt(it.size)] } ?: r.nextInt(256).toByte() }
            b = when (r.nextInt(6)) {
                0 -> b.clone().also { it[at] = (it[at].toInt() xor (1 shl r.nextInt(8))).toByte() }
                1 -> b.clone().also { it[at] = junkBytes()[0] }
                2 -> b.copyOf(at)
                3 -> b.copyOf(at) + b.copyOfRange(end, b.size)
                4 -> b.copyOf(at) + junkBytes() + b.copyOfRange(at, b.size)
                else -> b.copyOf(end) + b.copyOfRange(at, b.size)
            }
        }
        return b
    }

    /** 읽어지면 [check] 를 거친다. [BackupException] 이 아닌 것이 새면 씨앗을 붙여 실패시킨다. */
    private fun attempt(seed: Int, bytes: ByteArray, check: (Records, BackupManifest) -> Unit) {
        try {
            withTempFile(bytes) { f ->
                try {
                    BackupReader().readManifest(f)
                } catch (e: BackupException) {
                    // 기대한 것
                }
                val sink = Collecting()
                val manifest = BackupReader(batchSize = 3).read(f, sink)
                check(sink.records(), manifest)
            }
        } catch (e: BackupException) {
            // 기대한 것
        } catch (e: Exception) {
            throw AssertionError("seed $seed", e)
        }
    }

    private val sampleData by lazy { sampleRecordsText().toByteArray() }

    @Test
    fun aDamagedFileIsRejectedOrReadsAsBefore() {
        val bases = listOf(sample(), sample().copy(pathPoints = randomPoints(400)), Records()).map { records ->
            val bytes = backupBytes(records).first
            bytes to read(bytes)
        }
        for (seed in 0 until MUTATIONS) {
            val (bytes, want) = bases[seed % bases.size]
            // manifest 까지 원래와 같아야 한다(CRC).
            attempt(seed, mutate(Random(seed.toLong()), bytes)) { records, manifest -> assertEquals("seed $seed", want, records to manifest) }
        }
    }

    /** 해시·크기를 맞춰 붙여 JSON 해석 쪽만 두드린다. 내용이 달라지는 것은 정상이다. */
    @Test
    fun damagedRecordsTextNeverLeaksAnotherException() {
        for (seed in 0 until MUTATIONS) {
            val r = Random(1_000_000L + seed)
            val data = mutate(r, sampleData, if (r.nextInt(5) == 0) null else alphabet)
            attempt(seed, zipOf("records.json" to data, "manifest.json" to manifestText(data).toByteArray())) { _, _ -> }
        }
    }

    @Test
    fun aDamagedManifestTextNeverChangesTheRecords() {
        val base = manifestText(sampleData, extra = ""","range":{"startUtcMs":1,"endUtcMs":2},"ownerId":"o","appVersion":"v"""").toByteArray()
        for (seed in 0 until MUTATIONS) {
            val r = Random(2_000_000L + seed)
            val manifest = mutate(r, base, if (r.nextInt(5) == 0) null else alphabet)
            attempt(seed, zipOf("records.json" to sampleData, "manifest.json" to manifest)) { records, _ ->
                assertEquals("seed $seed", sample(), records)
            }
        }
    }

    // ---- 아무 곳의 모르는 키 ----

    private fun value(r: Random, depth: Int): String {
        val scalars = listOf(
            "null", "true", "false", "0", "-0.0", "1.5e3", "1E+400", "99999999999999999999999999", "\"\"", "\"}]\"", "\"{[\"", "\"\\\"\"",
            "\"\\\\\"", "\"\\/\\b\\f\\n\\r\\t\"", "\"\\uD800\"", "\"/* x */ // #\"", "\"'\"", "\"imports\"", "\"" + "x".repeat(9000) + "\"",
            "\"" + "\\\"".repeat(5000) + "\"", "1".repeat(300),
        )
        val space = if (r.nextInt(5) == 0) "\r\n\t " else ""
        return space + when (if (depth > 4) 0 else r.nextInt(5)) {
            3 -> List(r.nextInt(4)) { value(r, depth + 1) }.joinToString(",", "[", "]")
            4 -> List(r.nextInt(4)) { "\"k$it\":" + value(r, depth + 1) }.joinToString(",", "{", "}")
            else -> scalars[r.nextInt(scalars.size)]
        } + space
    }

    /** JSON 으로 적되 객체의 키 사이와 배열(경로 점) 뒤에 모르는 것을 끼운다. */
    private fun sprinkle(r: Random, node: Any?): String = when (node) {
        is Map<*, *> -> {
            val entries = ArrayList<String>()
            fun unknown() {
                if (r.nextInt(12) == 0) entries += "\"unknown ${entries.size}\":" + value(r, 0)
            }
            unknown()
            for ((k, v) in node) {
                entries += toJson(k) + ":" + sprinkle(r, v)
                unknown()
            }
            entries.joinToString(",", "{", "}")
        }
        is List<*> -> {
            val extra = if (node.firstOrNull() is Long && r.nextInt(3) == 0) List(1 + r.nextInt(3)) { value(r, 0) } else emptyList()
            (node.map { sprinkle(r, it) } + extra).joinToString(",", "[", "]")
        }
        else -> toJson(node)
    }

    @Test
    fun unknownKeysAnywhereDoNotChangeWhatIsRead() {
        val records = parseObject(sampleRecordsText())
        for (seed in 0 until ROUND_TRIPS) {
            val r = Random(3_000_000L + seed)
            assertEquals("seed $seed", sample(), read(craft(sprinkle(r, records))).first)
        }
    }
}
