package com.sgshs.simple.handprint.importer

import android.content.Context
import android.system.ErrnoException
import android.system.OsConstants
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * 가져오기 중 원본 사본을 쓰다 빈 공간이 없으면(`ENOSPC`) 「공간이 모자람」이다. 고른 파일을 **읽다** 난 오류는 그렇게 부르지 않는다.
 * 실제 저장공간을 채우지 않고 사본의 쓰기 통로에서 안드로이드가 내는 모양의 예외를 던진다.
 */
@RunWith(AndroidJUnit4::class)
class ImportNoSpaceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val dir = File(context.cacheDir, "no-space-" + UUID.randomUUID()).also { it.mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bytes = synthBytes(SyntheticConfig(days = 30)).first

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        dir.deleteRecursively()
    }

    private fun writeError(errno: Int) = IOException("write failed", ErrnoException("write", errno))

    /** 압축한 바이트를 [room] 만큼 받은 뒤 [errno] 로 실패하는 쓰기 통로. */
    private fun failingAfter(room: Int, errno: Int): (FileOutputStream) -> OutputStream = { file ->
        object : FilterOutputStream(file) {
            private var written = 0
            private fun take(n: Int) {
                if (written + n > room) throw writeError(errno)
                written += n
            }

            override fun write(b: Int) {
                take(1)
                out.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                take(len)
                out.write(b, off, len)
            }
        }
    }

    private fun run(
        sink: (FileOutputStream) -> OutputStream = { it },
        source: ImportSource = BytesSource(bytes),
        freeSpace: Long = Long.MAX_VALUE,
        originals: File = File(dir, "originals"),
    ): ImportOutcome {
        val runner = ImportRunner(db, OriginalCopies(originals, sink = sink), scope, freeSpace = { freeSpace })
        return runBlocking { runner.start(source).await() }
    }

    private fun assertEndedWith(kind: FailureKind, outcome: ImportOutcome) {
        assertEquals(outcome.toString(), kind, (outcome as ImportOutcome.Failed).kind)
        assertEquals("기록은 그대로다", 0L, db.visitDao().count() + db.activityDao().count() + db.pathPointDao().count())
        assertEquals("사본 임시 파일 0", 0, File(dir, "originals").listFiles().orEmpty().size)
    }

    @Test
    fun aCopyThatCannotEvenBeStartedSaysNoSpace() {
        assertEndedWith(FailureKind.NO_SPACE, run(sink = failingAfter(0, OsConstants.ENOSPC)))
    }

    @Test
    fun aCopyThatFillsTheDiskWhileReadingSaysNoSpace() {
        assertEndedWith(FailureKind.NO_SPACE, run(sink = failingAfter(2_000, OsConstants.ENOSPC)))
    }

    @Test
    fun aCopyThatFillsTheDiskWhileBeingFinishedSaysNoSpace() {
        // 압축기가 담아 둔 것은 마무리할 때 나간다: 머리말(10바이트)까지만 받는다. 작은 파일이라 읽는 동안에는 나가는 것이 없다.
        val small = synthBytes(SyntheticConfig(days = 1)).first
        assertEndedWith(FailureKind.NO_SPACE, run(sink = failingAfter(10, OsConstants.ENOSPC), source = BytesSource(small)))
    }

    @Test
    fun aCopyThatFailsForAnotherReasonIsNotCalledNoSpace() {
        assertEndedWith(FailureKind.IO, run(sink = failingAfter(2_000, OsConstants.EIO)))
    }

    @Test
    fun anErrorWhileReadingTheChosenFileIsNotCalledNoSpace() {
        val source = object : ImportSource {
            override val displayName = "synthetic.json"
            override val sizeBytes: Long? = null
            override fun open(): InputStream = object : FilterInputStream(ByteArrayInputStream(bytes)) {
                var given = 0
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (given > 4_000) throw writeError(OsConstants.ENOSPC)
                    return super.read(b, off, minOf(len, 1_000)).also { given += it }
                }
            }
        }
        // 폰의 빈 공간이 거의 없어도 마찬가지다.
        assertEndedWith(FailureKind.IO, run(source = source, freeSpace = 0L))
    }

    @Test
    fun aCopyFolderThatCannotBeMadeOnAFullDiskSaysNoSpace() {
        // 빈 공간이 0 이면 폴더부터 못 만들어 파일 만들기는 ENOSPC 가 아니라 「그런 경로 없음」으로 실패한다.
        val blocked = File(dir, "a-file").apply { writeText("x") }
        val outcome = run(originals = File(blocked, "originals"), freeSpace = 0L)
        assertTrue("$outcome", outcome is ImportOutcome.Failed && outcome.kind == FailureKind.NO_SPACE)
    }
}
