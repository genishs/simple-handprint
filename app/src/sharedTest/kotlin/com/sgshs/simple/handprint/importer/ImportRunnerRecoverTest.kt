package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.ImportStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 크기 상한(파이프라인 쪽)과 남은 임시 파일 정리의 순서(0.1-plan.md T8, T7 검증 nit 2·3·5). 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class ImportRunnerRecoverTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val smallBytes by lazy { synthBytes(SyntheticConfig(days = 6)).first }
    private val strayName = "ffffffff-ffff-7fff-bfff-ffffffffffff.json.gz" + OriginalCopies.PART_SUFFIX

    // ---- 크기 상한 ----

    @Test
    fun aFileExactlyAtTheLimitIsAcceptedAndOneByteOverIsStopped() {
        val bytes = smallBytes
        val atLimit = ImportEnv(context, maxBytes = bytes.size.toLong())
        try {
            assertTrue("상한과 같은 크기는 받는다", atLimit.importAndWait(BytesSource(bytes)) is ImportOutcome.Done)
        } finally {
            atLimit.close()
        }
        val overByOne = ImportEnv(context, maxBytes = bytes.size.toLong() - 1)
        try {
            val o = overByOne.importAndWait(BytesSource(bytes, reportSize = false))
            assertTrue("$o", o is ImportOutcome.Failed && o.kind == FailureKind.TOO_LARGE)
            assertTrue("기록 테이블 변화 0", overByOne.db.snapshot().isEmpty)
            assertEquals("임시 파일이 남지 않는다", emptyList<String>(), overByOne.partFiles())
            assertEquals(emptyList<String>(), overByOne.copies.list())
            assertEquals(ImportStatus.FAILED.name, overByOne.db.importRecordDao().all().single().status)
        } finally {
            overByOne.close()
        }
    }

    @Test
    fun theLimitIsCountedFromBytesReallyReadNotFromTheDeclaredSize() {
        val bytes = smallBytes
        val env = ImportEnv(context, maxBytes = 5_000)
        try {
            // 작다고 거짓말하는 제공자(크기 100바이트): 실제로 읽은 양으로 막는다.
            val liar = object : ImportSource {
                override val displayName: String? = "liar.json"
                override val sizeBytes: Long = 100
                override fun open(): InputStream = bytes.inputStream()
            }
            val o = env.importAndWait(liar)
            assertTrue("$o", o is ImportOutcome.Failed && o.kind == FailureKind.TOO_LARGE)
            assertTrue(env.db.snapshot().isEmpty)
        } finally {
            env.close()
        }
    }

    // ---- 남은 임시 파일 정리의 순서 ----

    @Test
    fun aRecoveryRequestedWhileAnImportRunsWaitsForItAndThenCleansWithoutTouchingTheRunningCopy() {
        val bytes = synthBytes(SyntheticConfig(targetBytes = 2L shl 20)).first
        val env = ImportEnv(context)
        try {
            val stray = File(env.dir, "originals").also { it.mkdirs() }.let { File(it, strayName) }
            stray.writeBytes(byteArrayOf(1, 2, 3)) // 이전 비정상 종료가 남긴 임시 파일(DONE 기록이 없다)

            var midRunParts: List<String>? = null
            var strayStillThereMidRun: Boolean? = null
            val done = AtomicBoolean(false)
            val source = BytesSource(bytes) { read ->
                if (!done.get() && read > bytes.size / 3) {
                    done.set(true)
                    // 가져오는 중에 정리를 부탁한다(앱 시작 직후 공유로 가져오기가 먼저 도는 경우).
                    env.runner.recoverLeftovers()
                    midRunParts = env.partFiles()
                    strayStillThereMidRun = stray.exists()
                }
            }
            val outcome = env.importAndWait(source) // 끝날 때 미룬 정리까지 마치고 완료된다
            assertTrue(outcome is ImportOutcome.Done)
            assertEquals("도는 가져오기의 임시 파일은 건드리지 않는다(둘이 같이 보인다)", 2, midRunParts?.size)
            assertEquals("도는 중에는 미룬다(바로 지우지 않는다)", true, strayStillThereMidRun)
            assertFalse("가져오기가 끝난 뒤에는 이전 비정상 종료의 임시 파일이 정리된다", stray.exists())
            assertEquals(emptyList<String>(), env.partFiles())
            assertEquals("가져오기 자신의 사본은 확정돼 남는다", 1, env.copies.list().size)
        } finally {
            env.close()
        }
    }

    @Test
    fun aRecoveryRequestedWhileIdleRunsRightAway() {
        val env = ImportEnv(context)
        try {
            val stray = File(env.dir, "originals").also { it.mkdirs() }.let { File(it, strayName) }
            stray.writeBytes(byteArrayOf(9))
            env.runner.recoverLeftovers()
            assertFalse(stray.exists())
        } finally {
            env.close()
        }
    }

    @Test
    fun anImportWaitsWhileARecoveryIsSweepingSoItsCopyIsNeverMistakenForALeftover() {
        val sweeping = CountDownLatch(1)
        val release = CountDownLatch(1)
        val env = ImportEnv(context, recoverHook = { sweeping.countDown(); release.await(10, TimeUnit.SECONDS) })
        try {
            val recovery = Thread { env.runner.recoverLeftovers() }
            recovery.start()
            assertTrue("정리가 잠금을 쥐고 훑기 시작했다", sweeping.await(10, TimeUnit.SECONDS))

            val sizeAsked = AtomicInteger()
            val opened = AtomicInteger()
            val bytes = smallBytes
            val source = object : ImportSource {
                override val displayName: String? = "a.json"
                override val sizeBytes: Long? get() { sizeAsked.incrementAndGet(); return bytes.size.toLong() }
                override fun open(): InputStream { opened.incrementAndGet(); return bytes.inputStream() }
            }
            val job = env.runner.start(source)
            Thread.sleep(400)
            assertEquals("정리가 끝나기 전에는 가져오기가 소스의 크기도 묻지 않는다", 0, sizeAsked.get())
            assertEquals("열지도 않는다(임시 파일을 만들기 전이다)", 0, opened.get())
            release.countDown()
            recovery.join(10_000)
            val outcome = kotlinx.coroutines.runBlocking { job.await() }
            assertTrue("$outcome", outcome is ImportOutcome.Done)
            assertEquals(1, opened.get())
        } finally {
            release.countDown()
            env.close()
        }
    }
}
