package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 파일을 여는 단계에서 제공자가 멈춰도 「취소하는 중」의 화면을 떠날 수 있다(0.2-plan.md T6). */
@RunWith(AndroidJUnit4::class)
class ImportEntryOpeningLeaveTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var env: ImportEnv
    private lateinit var entry: ImportEntry
    private val gate = CountDownLatch(1)
    private val bytes = synthBytes(SyntheticConfig(days = 2)).first

    @Before
    fun setUp() {
        env = ImportEnv(context)
        entry = ImportEntry(ImportRunner(env.db, env.copies, env.scope), env.scope)
    }

    @After
    fun tearDown() {
        gate.countDown()
        env.close()
    }

    private val stuckOpen = object : ImportSource {
        override val displayName: String? = "slow.json"
        override val sizeBytes: Long? = null
        override fun open(): InputStream {
            gate.await(20, TimeUnit.SECONDS)
            return bytes.inputStream()
        }
    }

    private fun await(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(2)
        }
        throw AssertionError("기다렸지만 안 됐다($what): ${entry.state.value}")
    }

    @Test
    fun cancelingAStuckOpenCanBeLeftAndReturnedToAndEndsQuietly() {
        assertTrue(entry.submit(stuckOpen))
        entry.leave()
        assertEquals("취소하기 전에는 떠날 수 없다", ImportUiState.Opening(), entry.state.value)

        entry.cancel()
        assertEquals(ImportUiState.Opening(cancelling = true), entry.state.value)
        entry.leave()
        assertEquals(ImportUiState.Opening(cancelling = true, away = true), entry.state.value)
        assertFalse("끝날 때까지 다른 일은 받지 않는다", entry.submit(BytesSource(bytes)))
        entry.comeBack()
        assertEquals(ImportUiState.Opening(cancelling = true), entry.state.value)
        entry.leave()

        gate.countDown()
        await("처음으로") { entry.state.value == ImportUiState.Idle }
        assertEquals(0L, env.db.visitDao().count())
    }

    @Test
    fun withoutLeavingItSaysItWasCancelled() {
        assertTrue(entry.submit(stuckOpen))
        entry.cancel()
        gate.countDown()
        await("끝") { entry.state.value is ImportUiState.Ended }
        assertEquals(ImportUiState.Ended(ImportEnd.Cancelled), entry.state.value)
    }

    @Test
    fun aStuckNameLookupCanBeLeftTooAndNoConfirmScreenComesLater() {
        val slowName = object : ImportSource {
            override val displayName: String? get() { gate.await(20, TimeUnit.SECONDS); return "slow.json" }
            override val sizeBytes: Long? = null
            override fun open(): InputStream = bytes.inputStream()
        }
        assertTrue(entry.propose(slowName))
        entry.cancel()
        entry.leave()
        assertEquals(ImportUiState.Opening(cancelling = true, away = true), entry.state.value)
        gate.countDown()
        await("처음으로") { entry.state.value == ImportUiState.Idle }
        Thread.sleep(100)
        assertEquals(ImportUiState.Idle, entry.state.value)
    }
}
