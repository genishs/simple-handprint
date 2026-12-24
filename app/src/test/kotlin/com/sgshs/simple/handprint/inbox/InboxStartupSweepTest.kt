package com.sgshs.simple.handprint.inbox

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 받는 도중 우리 앱 프로세스가 죽은 경우: 쓰는 앱은 파일 통로를 직접 쥐고 있어 성공으로 끝낼 수 있지만, 우리는 닫힘을 못 받아 `.part` 가 남는다.
 * 앱이 다시 시작될 때([HandprintApp.tidyInbox]) 그런 파일을 지운다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class InboxStartupSweepTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = app.inbox.deleteAll()

    @After
    fun tearDown() = app.inbox.deleteAll()

    @Test
    fun startingTheAppRemovesAHalfWrittenPartLeftByTheDeadProcessButKeepsFinishedAndUntouchedOnes() {
        val dir = app.inbox.dir.also { it.mkdirs() }
        val torn = "0000000000010000000000000000000a"
        val ready = "0000000000020000000000000000000b"
        val untouched = "0000000000030000000000000000000c"
        File(dir, "$torn.part").writeBytes(ByteArray(9))
        File(dir, "$torn.name").writeText("Timeline.json")
        File(dir, "$ready.ready").writeBytes(ByteArray(4))
        File(dir, "$untouched.part").writeBytes(ByteArray(0))
        // 유예(30초)를 넘겼어도(1시간 안) 빈 것은 시작 정리가 남긴다
        assertTrue(File(dir, "$untouched.part").setLastModified(System.currentTimeMillis() - 10 * 60_000))
        app.tidyInbox()
        assertFalse(File(dir, "$torn.part").exists())
        assertFalse("이름 파일도", File(dir, "$torn.name").exists())
        assertTrue(File(dir, "$ready.ready").isFile)
        assertTrue("아직 안 연 빈 .part 는 곧 열릴 수 있다", File(dir, "$untouched.part").isFile)
        assertEquals(listOf("$ready.ready", "$untouched.part").sorted(), dir.list()!!.toList().sorted())
        // 정리 뒤에 쓰는 앱이 여는 것이 성공하고 끝까지 받는다
        app.inbox.openStaged(untouched) { it }.writeBytes(ByteArray(3))
        assertTrue(app.inbox.writeClosed(untouched, ok = true))
        assertTrue(File(dir, "$untouched.ready").isFile)
    }
}
