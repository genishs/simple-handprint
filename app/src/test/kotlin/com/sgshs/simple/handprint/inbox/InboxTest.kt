package com.sgshs.simple.handprint.inbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException

/** 받은 파일함의 일생·경로 거절·크기 상한·방치된 파일 정리(JVM 단위 시험, 값은 전부 합성이다). */
class InboxTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun inbox(maxBytes: Long = 100, maxItems: Int = 4, clock: () -> Long = System::currentTimeMillis) =
        Inbox(File(tmp.root, "inbox"), maxBytes = maxBytes, maxItems = maxItems, staleMs = 1000, clock = clock)

    private fun write(box: Inbox, id: String, bytes: Int) {
        box.writeOpened(id)
        box.stagedFile(id)!!.writeBytes(ByteArray(bytes) { 'x'.code.toByte() })
    }

    @Test
    fun createWriteCloseMakesTheFileReadyAndReleaseRemovesEverything() {
        val box = inbox()
        val id = box.createStaged("Timeline.json")
        assertTrue(box.isValidId(id))
        assertNotNull(box.stagedFile(id))
        assertNull("쓰는 중에는 가져오기에 올라가지 않는다", box.nextReady())
        write(box, id, 10)
        assertNull("닫기 전에는 아직 아니다", box.nextReady())
        assertTrue(box.writeClosed(id, ok = true))
        val ready = box.nextReady()!!
        assertEquals(id, ready.id)
        assertEquals("Timeline.json", ready.displayName)
        assertEquals(10L, ready.file.length())
        assertNull("다 쓴 파일은 다시 쓰기용으로 열 수 없다", box.stagedFile(id))
        assertNotNull("조회는 된다", box.fileOf(id))
        box.release(id)
        assertNull(box.nextReady())
        assertEquals("이름 파일까지 모두 지워진다", emptyList<String>(), File(tmp.root, "inbox").list()!!.toList())
        box.release(id) // 여러 번 불러도 된다
    }

    @Test
    fun aFailedWriteLeavesNothingBehind() {
        val box = inbox()
        val id = box.createStaged("a.json")
        write(box, id, 10)
        assertFalse(box.writeClosed(id, ok = false))
        assertEquals(emptyList<String>(), File(tmp.root, "inbox").list()!!.toList())
    }

    @Test
    fun anEmptyWriteStaysStagedAndIsNeverOffered() {
        val box = inbox()
        val id = box.createStaged(null)
        box.writeOpened(id)
        assertFalse(box.writeClosed(id, ok = true))
        assertNull(box.nextReady())
        assertNotNull("곧 다시 열릴 수 있어 남겨 둔다", box.stagedFile(id))
        assertNull(box.nameOf(id))
    }

    @Test
    fun theSizeCapDiscardsTheFileOnClose() {
        val box = inbox(maxBytes = 100)
        val ok = box.createStaged("ok.json")
        write(box, ok, 100) // 상한 딱 그만큼은 받는다
        assertTrue(box.writeClosed(ok, ok = true))
        val big = box.createStaged("big.json")
        write(box, big, 101)
        assertFalse(box.writeClosed(big, ok = true))
        assertNull(box.fileOf(big))
        assertEquals(ok, box.nextReady()!!.id)
    }

    @Test
    fun enforceCapEmptiesAnOverGrownFileAndItIsDiscardedEvenIfItLooksSmallerLater() {
        val box = inbox(maxBytes = 100)
        val id = box.createStaged("big.json")
        write(box, id, 150)
        assertTrue(box.enforceCap(id))
        assertEquals("디스크를 돌려받는다", 0L, box.stagedFile(id)!!.length())
        box.stagedFile(id)!!.writeBytes(ByteArray(5)) // 쓰는 쪽이 이어 써서 작아 보여도
        assertFalse(box.writeClosed(id, ok = true))
        assertNull("넘은 적이 있으면 버린다", box.fileOf(id))
    }

    @Test
    fun enforceCapLeavesAFileUnderTheCapAlone() {
        val box = inbox(maxBytes = 100)
        val id = box.createStaged("a.json")
        write(box, id, 100)
        assertFalse(box.enforceCap(id))
        assertEquals(100L, box.stagedFile(id)!!.length())
    }

    @Test
    fun onlyTheLastOpenHandleFinishesTheFile() {
        val box = inbox()
        val id = box.createStaged("a.json")
        write(box, id, 5)
        box.writeOpened(id) // 두 번째 통로
        assertFalse(box.writeClosed(id, ok = true))
        assertNotNull("아직 하나가 열려 있다", box.stagedFile(id))
        assertTrue(box.writeClosed(id, ok = true))
        assertNotNull(box.nextReady())
    }

    @Test
    fun idsThatAreNotOursAreRejectedEverywhere() {
        val box = inbox()
        val good = box.createStaged("a.json")
        // 밖에 비밀 파일이 있어도 닿지 않는다
        File(tmp.root, "secret").writeText("s")
        File(tmp.root, "inbox/secret.part").writeText("s")
        val bad = listOf(
            null, "", "..", "../secret", "../../etc/passwd", "inbox", "secret", "/secret", good.uppercase(), good + "0", good.dropLast(1),
            "$good.part", "$good/../$good", good.replaceRange(0, 1, "/"), good.replaceRange(0, 2, ".."), "$good\u0000", "%2e%2e%2f$good",
        )
        for (id in bad) {
            assertFalse("거절돼야 함: $id", box.isValidId(id))
            assertNull(box.stagedFile(id))
            assertNull(box.fileOf(id))
            assertNull(box.nameOf(id))
            assertFalse(box.exists(id))
            if (id != null) box.release(id) // 아무것도 지우지 않는다
        }
        assertTrue("밖의 파일은 그대로", File(tmp.root, "secret").isFile)
        assertTrue("폴더 안 낯선 이름도 그대로(release 는 ID 로만 지운다)", File(tmp.root, "inbox/secret.part").isFile)
        assertTrue(box.isValidId(good))
    }

    @Test
    fun theBoxHoldsAtMostMaxItems() {
        val box = inbox(maxItems = 2)
        box.createStaged("1.json")
        box.createStaged("2.json")
        try {
            box.createStaged("3.json")
            fail("가득 찼는데 만들어졌다")
        } catch (_: FileNotFoundException) {
        }
    }

    @Test
    fun displayNamesAreSanitizedAndNeverBecomePaths() {
        val box = inbox()
        val id = box.createStaged("../../evil‮json\n")
        assertEquals(listOf("$id.name", "$id.part").sorted(), File(tmp.root, "inbox").list()!!.toList().sorted())
        val name = box.nameOf(id)!!
        assertFalse(name.contains('\n'))
        assertFalse(name.contains('‮'))
    }

    @Test
    fun purgeStaleRemovesAbandonedPartsAndForeignFilesButNotFreshOrReadyOnes() {
        var now = 1_000_000L
        val box = inbox(clock = { now })
        val dir = File(tmp.root, "inbox")
        val old = box.createStaged("old.json")
        box.stagedFile(old)!!.setLastModified(now) // 시계를 가짜로 쓰므로 파일 시각도 맞춘다
        val ready = box.createStaged("ready.json")
        write(box, ready, 5)
        box.writeClosed(ready, ok = true)
        File(dir, "foreign.txt").writeText("x")
        File(dir, "${"0".repeat(32)}.name").writeText("orphan")
        now += 2_000 // 방치 기준(1초)을 넘긴다
        val fresh = box.createStaged("fresh.json") // 만들 때 오래된 것을 치운다
        assertNull("방치된 .part", box.fileOf(old))
        assertNotNull("다 쓴 파일은 시간이 지나도 안 지운다", box.fileOf(ready))
        assertNotNull(box.fileOf(fresh))
        assertFalse(File(dir, "foreign.txt").exists())
        assertFalse(File(dir, "${"0".repeat(32)}.name").exists())
    }

    @Test
    fun aStagedFileWithAnOpenHandleIsNotPurgedAsStale() {
        var now = 1_000_000L
        val box = inbox(clock = { now })
        val id = box.createStaged("a.json")
        box.writeOpened(id)
        now += 10_000
        box.purgeStale()
        assertNotNull(box.stagedFile(id))
    }

    private fun readyFile(box: Inbox, name: String): String {
        val id = box.createStaged(name)
        write(box, id, 5)
        assertTrue(box.writeClosed(id, ok = true))
        return id
    }

    @Test
    fun claimNextHandsOutOneFileAtATimeOldestFirstAndNeverTheSameTwice() {
        var now = 1_000L
        val box = inbox(clock = { now++ })
        val a = readyFile(box, "a.json")
        val b = readyFile(box, "b.json")
        val first = box.claimNext()!!
        assertEquals("먼저 받은 것부터", a, first.id)
        assertNull("하나를 맡은 동안은 다른 것도 안 나온다", box.claimNext())
        box.unclaim(a)
        assertEquals("놓아 주면 파일이 남아 다시 나온다", a, box.claimNext()!!.id)
        box.release(a) // 지우면 맡김도 풀리고 다음 것이 나온다
        assertNull(box.fileOf(a))
        assertEquals(b, box.claimNext()!!.id)
    }

    @Test
    fun aClaimForAFileThatVanishedDoesNotBlockTheBox() {
        val box = inbox()
        val a = readyFile(box, "a.json")
        box.claimNext()!!
        File(tmp.root, "inbox").listFiles()!!.forEach { it.delete() } // 전부 지우기가 폴더를 비웠다
        val b = readyFile(box, "b.json")
        assertEquals(b, box.claimNext()!!.id)
        assertFalse(a == b)
    }
}
