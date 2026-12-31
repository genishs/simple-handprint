package com.sgshs.simple.handprint.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.DataWiper
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.ImportRunner
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.random.Random

/**
 * 무작위 순서(가져오기·백업 만들기의 여러 끝·되살리기·전부 지우기·폰 시계 되돌리기)로 돌리며 「마지막 백업」 표시를 **백업 파일의 내용**과 대조한다.
 * 「최신」이면 폰의 모든 기록이 그 파일에 같은 값으로 있어야 하고, 미리 보기의 「모두 있음」과 「더할 수」도 맞아야 한다. 위반 0.
 * 씨앗이 고정이고 시계는 가짜라 같은 순서가 그대로 다시 나온다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class LastBackupFuzzTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Stats {
        var latestChecks = 0; var verdictChecks = 0; var restores = 0; var backups = 0; var unknownFile = 0
        val violations = ArrayList<String>()
    }

    private val synthCache = HashMap<Pair<Long, Int>, ByteArray>()
    private fun synth(seed: Long, days: Int) = synthCache.getOrPut(seed to days) { synthBytes(SyntheticConfig(seed = seed, days = days)).first }
    private fun modified(seed: Long, days: Int): ByteArray {
        var n = 0
        return String(synth(seed, days)).replace(Regex("\"probability\": ?0\\.(\\d)")) { m -> if (n++ % 7 == 0) "\"probability\": 0.0${m.groupValues[1]}" else m.value }.toByteArray()
    }

    private fun fileKeys(bytes: ByteArray, dir: File): HashSet<String> {
        val f = File(dir, "k-${UUID.randomUUID()}.zip").apply { writeBytes(bytes) }
        val set = HashSet<String>()
        ZipFile(f).use { z ->
            val o = JSONObject(z.getInputStream(z.getEntry("records.json")).readBytes().toString(Charsets.UTF_8))
            o.getJSONArray("visits").let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { set.add("v/${it.getLong("startUtcMs")}/${it.getLong("endUtcMs")}/${it.getInt("hierarchyLevel")}") } }
            o.getJSONArray("activities").let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { set.add("a/${it.getLong("startUtcMs")}/${it.getLong("endUtcMs")}") } }
            o.getJSONArray("pathPoints").let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { set.add("p/${it.getLong(0)}/${it.getLong(1)}/${it.getLong(2)}") } }
        }
        f.delete()
        return set
    }

    private fun phoneKeys(env: ImportEnv): HashSet<String> {
        val set = HashSet<String>()
        fun q(sql: String, p: String) = env.db.openHelper.readableDatabase.query(sql).use { c ->
            while (c.moveToNext()) set.add(p + (0 until c.columnCount).joinToString("/") { c.getLong(it).toString() })
        }
        q("SELECT startUtcMs,endUtcMs,hierarchyLevel FROM visit", "v/")
        q("SELECT startUtcMs,endUtcMs FROM activity", "a/")
        q("SELECT timeUtcMs,latE7,lngE7 FROM path_point", "p/")
        return set
    }

    private fun run(seedFrom: Int, seedTo: Int, opsPer: Int, clockBack: Boolean): Stats {
        val st = Stats()
        for (s in seedFrom until seedTo) {
            val rnd = Random(s)
            val phone = ImportEnv(context)
            val other = ImportEnv(context)
            val root = File(context.cacheDir, "fz-" + UUID.randomUUID()).also { it.mkdirs() }
            val (docs, resolver) = FakeDocumentsProvider.create(context, File(root, "docs"))
            // 가짜 폰 시계: 부를 때마다 1ms, 일 하나마다 1초 간다. 되돌리면 뒤의 시각이 앞서 만든 파일보다 옛것이 된다.
            var now = 1_700_000_000_000L
            val clock: () -> Long = { ++now }
            val imports = ImportRunner(phone.db, phone.copies, phone.scope, clock = clock)
            val backups = BackupRunner(phone.db, resolver, File(root, "bw"), "x.documents", { "t" }, phone.scope, clock = clock, confirmDelaysMs = listOf(1L))
            val restores = RestoreRunner(phone.db, File(root, "rw"), phone.scope, {}, clock, UuidV7.shared, { Long.MAX_VALUE }, 2L shl 30, 500, RestoreHooks())
            val history = ArrayList<ByteArray>()
            val byMade = HashMap<Long, ByteArray>()
            val userDocs = ArrayList<Uri>()
            val trace = ArrayList<String>()

            // 남의 것
            runBlocking { ImportRunner(other.db, other.copies, other.scope).start(BytesSource(synth(99L, 2))).await() }

            fun made(bytes: ByteArray): Long {
                val f = File(root, "m.zip").apply { writeBytes(bytes) }
                return ZipFile(f).use { z -> JSONObject(z.getInputStream(z.getEntry("manifest.json")).readBytes().toString(Charsets.UTF_8)).getLong("createdAtUtcMs") }
            }

            fun backup(kind: String) {
                val overwrite = kind.startsWith("over") && userDocs.isNotEmpty()
                val uri = if (overwrite) userDocs[rnd.nextInt(userDocs.size)] else docs.createFile()
                docs.refuseReopen = kind.endsWith("unverified"); docs.writeFails = kind.endsWith("fail")
                val r = runBlocking { backups.start(uri).await() }
                docs.refuseReopen = false; docs.writeFails = false
                trace.add("backup-$kind(overwrite=$overwrite)->${r.javaClass.simpleName}")
                val b = docs.bytes(uri)
                if (b != null && b.isNotEmpty()) {
                    if (uri !in userDocs) userDocs.add(uri)
                    if (r is BackupResult.Completed || r == BackupResult.Unverified) {
                        history.add(b); if (r is BackupResult.Completed) { byMade[made(b)] = b; st.backups++ }
                    }
                }
            }

            fun restore(bytes: ByteArray, label: String) {
                val f = File(root, "r-${UUID.randomUUID()}.handprint").apply { writeBytes(bytes) }
                runBlocking {
                    val c = restores.check(FileImportSource(f)).await()
                    val preview = (c as CheckOutcome.Ready).preview
                    val before = phoneKeys(phone)
                    val cmp = preview.comparison
                    if (cmp != null && cmp.allPhoneRecordsInFile) {
                        st.verdictChecks++
                        val missing = before - fileKeys(bytes, root)
                        if (missing.isNotEmpty()) st.violations.add("seed=$s 미리보기 「모두 있음」인데 파일에 없는 키 ${missing.size}: $trace")
                    }
                    if (preview.toAdd.total == 0L) { restores.discard(preview); trace.add("check-$label(add0)") }
                    else if (rnd.nextInt(5) == 0) { restores.discard(preview); trace.add("check-$label(closed)") }
                    else {
                        val expected = preview.toAdd.total
                        val atBefore = MetaStore(phone.db).lastBackupAt()
                        val o = restores.restore(preview).await()
                        check(o is RestoreOutcome.Done) { "$o $trace" }
                        st.restores++
                        if (o.result.added.total != expected) st.violations.add("seed=$s 미리보기 더할 수 $expected != 더한 수 ${o.result.added.total}: $trace")
                        // 이 되살리기가 마지막 백업을 바꿨으면 그 때는 이 파일이다(앞날에 만든 파일은 지금 시각으로 적힌다).
                        byMade[made(bytes)] = bytes
                        MetaStore(phone.db).lastBackupAt()?.let { if (it != atBefore) byMade[it] = bytes }
                        trace.add("restore-$label(add=$expected)")
                    }
                }
                f.delete()
            }

            for (i in 0 until opsPer) {
                now += 1_000
                val r = rnd.nextInt(100)
                val seed = if (rnd.nextBoolean()) 1L else 7L
                val days = 1 + rnd.nextInt(3)
                val op = when {
                    r < 22 -> "import"
                    r < 28 -> "import-mod"
                    r < 40 -> "backup-new"
                    r < 45 -> "over-ok"
                    r < 49 -> "new-unverified"
                    r < 52 -> "new-fail"
                    r < 55 -> "over-fail"
                    r < 58 -> "over-unverified"
                    r < 76 -> "restore-own"
                    r < 82 -> "restore-other"
                    r < 90 -> "wipe"
                    else -> if (clockBack) "clock-back" else "import"
                }
                when (op) {
                    "import", "import-mod" -> {
                        val bytes = if (op == "import") synth(seed, days) else modified(seed, days)
                        val o = runBlocking { imports.start(BytesSource(bytes)).await() }
                        check(o is ImportOutcome.Done) { "$o" }
                        trace.add("$op($seed,$days)")
                    }
                    "backup-new" -> backup("new-ok")
                    "over-ok" -> backup("over-ok")
                    "new-unverified" -> backup("new-unverified")
                    "new-fail" -> backup("new-fail")
                    "over-fail" -> backup("over-fail")
                    "over-unverified" -> backup("over-unverified")
                    "restore-own" -> if (history.isNotEmpty()) restore(history[rnd.nextInt(history.size)], "own") else trace.add("restore-none")
                    "restore-other" -> {
                        val f = File(root, "o.handprint")
                        // 남의 백업: 만든 때는 최근 1시간 안의 아무 때
                        writeBackup(other.db, f, ownerId = "someone-else", createdAt = clock() - 1 - rnd.nextInt(50))
                        restore(f.readBytes(), "other")
                    }
                    "wipe" -> { DataWiper(phone.db, phone.copies).wipe(); trace.add("wipe") }
                    "clock-back" -> { now -= 3_600_000L; trace.add("clock-back-1h") }
                }
                when (val state = phone.db.readLastBackup()) {
                    is LastBackup.UpToDate -> {
                        st.latestChecks++
                        val file = byMade[state.atUtcMs]
                        if (file == null) { st.unknownFile++ } else {
                            val missing = phoneKeys(phone) - fileKeys(file, root)
                            var changed = 0L
                            val f = File(root, "c-${UUID.randomUUID()}.handprint").apply { writeBytes(file) }
                            runBlocking {
                                val p = (restores.check(FileImportSource(f)).await() as CheckOutcome.Ready).preview
                                changed = p.comparison?.changedOnPhone ?: 0L
                                restores.discard(p)
                            }
                            f.delete()
                            if (missing.isNotEmpty() || changed > 0) st.violations.add("seed=$s 「최신」인데 백업 파일에 없는 기록 ${missing.size}건·값 다른 ${changed}건: ${trace.joinToString(" > ")}")
                        }
                    }
                    is LastBackup.NewRecordsSince, LastBackup.Never -> {}
                }
            }
            phone.close(); other.close(); root.deleteRecursively()
        }
        return st
    }

    private fun assertHolds(st: Stats) {
        println("latest=${st.latestChecks} verdict=${st.verdictChecks} backups=${st.backups} restores=${st.restores} unknownFile=${st.unknownFile} violations=${st.violations.size}")
        // 대조가 헛돌지 않았는지 먼저 본다.
        assertTrue("「최신」 대조 ${st.latestChecks}, 백업 ${st.backups}, 되살리기 ${st.restores}", st.latestChecks > 20 && st.backups > 10 && st.restores > 10)
        assertTrue("「모두 있음」 대조 ${st.verdictChecks}", st.verdictChecks > 0)
        assertEquals("내용을 모르는 파일을 「최신」이라 했다", 0, st.unknownFile)
        assertEquals(st.violations.sortedBy { it.length }.take(3).joinToString("\n"), 0, st.violations.size)
    }

    @Test
    fun aPhoneWhoseClockOnlyMovesForward() = assertHolds(run(0, SEEDS_FORWARD, OPS, clockBack = false))

    @Test
    fun aPhoneWhoseClockIsSetBack() = assertHolds(run(1000, 1000 + SEEDS_BACK, OPS, clockBack = true))

    private companion object {
        const val SEEDS_FORWARD = 100
        const val SEEDS_BACK = 100
        const val OPS = 22
    }
}
