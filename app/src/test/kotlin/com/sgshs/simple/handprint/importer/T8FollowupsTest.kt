package com.sgshs.simple.handprint.importer

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

/** T8 검증이 남긴 시험의 빈틈(#13-2 상한 경계, #13-5 한 바이트 읽기의 상한, #13-6 이름 글자 수 경계)을 메운다. 값은 합성이다. */
@RunWith(AndroidJUnit4::class)
class T8FollowupsTest {
    private lateinit var env: ImportEnv
    private val bytes by lazy { synthBytes(SyntheticConfig(days = 6)).first }

    @Before
    fun setUp() {
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
    }

    @After
    fun tearDown() = env.close()

    private fun await(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(2)
        }
        throw AssertionError("기다렸지만 안 됐다($what)")
    }

    /** 크기만 [declared] 로 알리고 내용은 작은 합성 파일인 소스(상한 경계 시험용). */
    private fun declaring(declared: Long) = object : ImportSource {
        override val displayName: String = "synthetic.json"
        override val sizeBytes: Long = declared
        override fun open() = ByteArrayInputStream(bytes)
    }

    @Test
    fun theConfirmScreenAcceptsASizeEqualToTheLimitAndRefusesOneByteMore() {
        val limit = 5_000_000L
        val entry = ImportEntry(env.runner, env.scope, maxBytes = limit)
        assertTrue(entry.propose(declaring(limit)))
        await("확인") { entry.state.value is ImportUiState.Confirm }
        assertFalse("상한과 같은 크기는 받는다", (entry.state.value as ImportUiState.Confirm).overLimit)
        entry.cancel()
        assertTrue(entry.propose(declaring(limit + 1)))
        await("확인") { entry.state.value is ImportUiState.Confirm }
        assertTrue("1바이트 넘으면 막는다", (entry.state.value as ImportUiState.Confirm).overLimit)
    }

    @Test
    fun aDirectlyPickedFileWithADeclaredSizeEqualToTheLimitIsImportedAndOneByteMoreIsTooLarge() {
        val limit = 5_000_000L
        val entry = ImportEntry(env.runner, env.scope, maxBytes = limit)
        // 상한과 같게 알린 파일은 열린다(실제 내용은 작아 상한 안이다)
        assertTrue(entry.submit(declaring(limit)))
        await("끝") { entry.state.value is ImportUiState.Ended }
        assertTrue((entry.state.value as ImportUiState.Ended).end is ImportEnd.Done)
        entry.dismiss()
        assertTrue(entry.submit(declaring(limit + 1)))
        await("끝") { entry.state.value is ImportUiState.Ended }
        assertEquals(ImportEnd.TooLarge, (entry.state.value as ImportUiState.Ended).end)
    }

    @Test
    fun theSingleByteReadPathAlsoStopsAtTheLimitAndHashesWhatItRead() {
        val data = ByteArray(10) { it.toByte() }
        val digest = MessageDigest.getInstance("SHA-256")
        val copy = ByteArrayOutputStream()
        val tee = TeeInputStream(ByteArrayInputStream(data), digest, copy, maxBytes = 3)
        assertEquals(0, tee.read())
        assertEquals(1, tee.read())
        assertEquals(2, tee.read())
        assertEquals(3L, tee.bytes)
        assertFalse(tee.exceeded)
        assertThrows(IOException::class.java) { tee.read() }
        assertTrue(tee.exceeded)
        assertEquals("넘긴 바이트는 해시·사본에 들어가지 않는다", 3L, tee.bytes)
        assertEquals(3, copy.size())
        val expected = MessageDigest.getInstance("SHA-256").also { it.update(data, 0, 3) }.digest()
        assertTrue(expected.contentEquals(digest.digest()))
    }

    @Test
    fun theNameKeepsExactlyTwoHundredEmojiAndDropsTheRestWithoutBreakingAny() {
        val emoji = String(Character.toChars(0x1F600))
        val many = sanitizeDisplayName(emoji.repeat(300))!!
        assertEquals(MAX_NAME_CHARS, many.codePointCount(0, many.length))
        assertEquals(MAX_NAME_CHARS * 2, many.length) // 서로게이트 쌍이라 UTF-16 으로는 두 배
        assertEquals(emoji.repeat(MAX_NAME_CHARS), many)
        val boundary = sanitizeDisplayName("a".repeat(199) + emoji.repeat(5))!!
        assertEquals(MAX_NAME_CHARS, boundary.codePointCount(0, boundary.length))
        assertTrue(boundary.endsWith(emoji))
        val under = sanitizeDisplayName(emoji.repeat(199))!!
        assertEquals(199, under.codePointCount(0, under.length))
    }
}
