package com.sgshs.simple.handprint.backup

import android.content.Context
import android.os.Bundle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.core.backup.BackupFormat
import com.sgshs.simple.handprint.core.backup.BackupHeader
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.backup.BackupWriter
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.importer.FileImportSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 조작한 파일: 장소 100개의 라벨이 각각 3.9MB(한글 한 자가 섞여 자바 문자열은 두 배)다. 압축하면 작다.
 * 안드로이드의 힙·커서 창은 JVM 시험이 흉내 내지 않아 기기에서 본다.
 */
@RunWith(AndroidJUnit4::class)
class RestoreHostileTextDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dir = File(context.cacheDir, "restore-hostile-test")
    private val workDir = File(dir, "work")
    private val file = File(dir, "hostile.handprint")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        dir.deleteRecursively()
        dir.mkdirs()
        context.deleteDatabase(DB)
        db = Room.databaseBuilder(context, AppDatabase::class.java, DB).build()
        val label = "가" + "a".repeat(3_900_000)
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(1_234L, "0", "o")) {
                repeat(100) { i ->
                    places(listOf(BackupPlace("p$i", "SYNTH_$i", 1, 2, label, false, null, null, null, 1L, 2L, null)))
                }
            }
        }
        report("fileKb", file.length() shr 10)
        report("heapLimitMb", Runtime.getRuntime().maxMemory() shr 20)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(DB)
        dir.deleteRecursively()
    }

    private fun report(key: String, value: Any) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "hostile.$key=$value\n") })
    }

    private var sinkCalls = 0

    private fun runner() = RestoreRunner(
        db, workDir, scope, {}, System::currentTimeMillis, UuidV7.shared, { dir.usableSpace },
        BackupFormat.MAX_BYTES, BackupReader.DEFAULT_BATCH_SIZE, RestoreHooks(inSink = { sinkCalls++ }),
    )

    private fun assertNothingLeft() {
        assertEquals(0L, db.placeDao().count())
        assertEquals(0, workDir.list()?.size ?: 0)
    }

    @Test
    fun aFileWithTextTooLargeToReadBackIsRejected() {
        val runner = runner()
        val outcome = runBlocking { runner.check(FileImportSource(file)).await() }
        report("check", outcome)
        report("sinkCalls", sinkCalls)
        if (outcome is CheckOutcome.Ready) {
            // 방어가 없을 때 무슨 일이 나는지 남긴다.
            val restored = runBlocking { runner.restore(outcome.preview).await() }
            report("restore", restored.javaClass.simpleName + if (restored is RestoreOutcome.Failed) restored.error.name else "")
            report("placesAfter", db.placeDao().count())
            val read = try {
                db.query("SELECT * FROM place LIMIT 1", null).use { it.moveToFirst(); it.getString(it.getColumnIndexOrThrow("userLabel"))?.length }
                "ok"
            } catch (t: Throwable) {
                t.javaClass.simpleName
            }
            report("readBack", read)
        }
        assertEquals(CheckOutcome.Failed(RestoreError.BROKEN), outcome)
        assertNothingLeft()
    }

    /** 힙을 미리 채워 **진짜** `OutOfMemoryError` 가 나게 한다. 정해진 실패로 끝나고 아무것도 남지 않는다. */
    @Test
    fun aRealOutOfMemoryWhileReadingEndsAsAnUnreadableFile() {
        val runtime = Runtime.getRuntime()
        val ballast = ArrayList<ByteArray>()
        val outcome = try {
            System.gc()
            while (runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory()) > HEADROOM) ballast.add(ByteArray(1 shl 20))
            report("ballastMb", ballast.size)
            runBlocking { runner().check(FileImportSource(file)).await() }
        } finally {
            ballast.clear()
        }
        report("lowHeapCheck", outcome)
        report("lowHeapSinkCalls", sinkCalls)
        assertEquals(CheckOutcome.Failed(RestoreError.BROKEN), outcome)
        assertNothingLeft()
    }

    private companion object {
        const val DB = "restore-hostile.db"
        const val HEADROOM = 16L shl 20
    }
}
