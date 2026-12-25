package com.sgshs.simple.handprint.backup

import android.content.Context
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.fixtureBytes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 안드로이드의 `ZipFile` 은 JVM 과 다르게 거절하는 것이 있다. 나쁜 파일이 기기에서도 정해진 결과로 끝나는지 본다. */
@RunWith(AndroidJUnit4::class)
class RestoreZipDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val env = ImportEnv(context)
    private val dir = File(context.cacheDir, "restore-zip-test").also { it.deleteRecursively(); it.mkdirs() }
    private val runner = RestoreRunner(env.db, File(dir, "work"), env.scope)

    @After
    fun tearDown() {
        env.close()
        dir.deleteRecursively()
    }

    private fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** 같은 길이의 다른 이름으로 만든 뒤 이름만 바꿔, 같은 이름의 항목이 둘인 ZIP 을 만든다. */
    private fun rename(zip: ByteArray, from: String, to: String): ByteArray {
        val text = String(zip, Charsets.ISO_8859_1)
        check(from.length == to.length && from in text)
        return text.replace(from, to).toByteArray(Charsets.ISO_8859_1)
    }

    private fun result(label: String, bytes: ByteArray): String {
        val outcome = runBlocking { runner.check(BytesSource(bytes)).await() }
        val text = when (outcome) {
            is CheckOutcome.Ready -> "READY".also { runBlocking { runner.discard(outcome.preview).join() } }
            is CheckOutcome.Failed -> outcome.error.name
            CheckOutcome.Cancelled -> "CANCELLED"
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "zip.$label=$text\n") })
        assertEquals(0, File(dir, "work").list()?.size ?: 0)
        return text
    }

    @Test
    fun badContainersEndInADefinedResult() {
        val source = ImportEnv(context)
        val file = File(dir, "good.handprint")
        try {
            assertTrue(source.importAndWait(BytesSource(fixtureBytes("segments-basic"))) is ImportOutcome.Done)
            writeBackup(source.db, file)
        } finally {
            source.close()
        }
        val good = file.readBytes()
        val zip = java.util.zip.ZipFile(file)
        val records = zip.getInputStream(zip.getEntry("records.json")).readBytes()
        val manifest = zip.getInputStream(zip.getEntry("manifest.json")).readBytes()
        zip.close()

        assertEquals("READY", result("good", good))
        assertEquals("BROKEN", result("text", "hello, this is not a zip".toByteArray()))
        assertEquals("BROKEN", result("emptyFile", ByteArray(0)))
        assertEquals("BROKEN", result("truncatedByOne", good.copyOf(good.size - 1)))
        // 끝 목록만 있는 빈 ZIP: 안드로이드가 열기를 거절하거나(BROKEN) 항목이 없다(NOT_OURS).
        assertTrue(result("emptyZip", zipOf(emptyList())) in setOf("BROKEN", "NOT_OURS"))
        assertTrue(result("junkBeforeZip", "#!/bin/sh\n".toByteArray() + good) in setOf("BROKEN", "READY"))
        val twoManifests = rename(
            zipOf(listOf("records.json" to records, "manifest.json" to manifest, "manifest.jsoN" to manifest)), "manifest.jsoN", "manifest.json",
        )
        assertTrue(result("duplicateManifest", twoManifests) in setOf("BROKEN", "READY"))
        val twoRecords = rename(
            zipOf(listOf("records.json" to records, "records.jsoN" to "{}".toByteArray(), "manifest.json" to manifest)), "records.jsoN", "records.json",
        )
        assertTrue(result("duplicateRecords", twoRecords) in setOf("BROKEN", "READY"))
        assertTrue(result("traversalName", zipOf(listOf("../x" to records, "manifest.json" to manifest))) == "BROKEN")
        assertEquals("NOT_OURS", result("otherZip", zipOf(listOf("a.txt" to records))))
        assertEquals("확인만으로는 DB 가 안 바뀐다", 0L, env.db.visitDao().count())
    }
}
