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

    private fun inbox(maxBytes: Long = 100, maxItems: Int = 4, idleGraceMs: Long = 60_000, staleMs: Long = 1000, clock: () -> Long = System::currentTimeMillis) =
        Inbox(File(tmp.root, "inbox"), maxBytes = maxBytes, maxItems = maxItems, staleMs = staleMs, idleGraceMs = idleGraceMs, clock = clock)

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
        // 빈 채로 닫혀도 `.ready` 는 없다 — 두 번 열고 닫아도 마찬가지다.
        box.writeOpened(id)
        assertFalse(box.writeClosed(id, ok = true))
        assertEquals(listOf("$id.name", "$id.part").sorted(), File(tmp.root, "inbox").list()!!.toList().sorted())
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

    // ---- 열기: 확인과 열기가 한 덩어리 ----

    @Test
    fun openStagedChecksCountsAndOpensInOneStepAndTheLastCloseFinishesTheFile() {
        val box = inbox()
        val id = box.createStaged("a.json")
        val f = box.openStaged(id) { it }
        f.writeBytes(ByteArray(5))
        assertTrue("통로가 세어졌다 — 닫으면 완성된다", box.writeClosed(id, ok = true))
        assertNotNull(box.nextReady())
        try {
            box.openStaged(id) { it }
            fail("다 쓴 문서가 다시 열렸다")
        } catch (_: FileNotFoundException) {
        }
        assertEquals("다시 열기가 실패해도 빈 .part 가 생기지 않는다", listOf("$id.name", "$id.ready").sorted(), File(tmp.root, "inbox").list()!!.toList().sorted())
    }

    @Test
    fun openStagedRefusesBadIdsAndGivesTheChannelCountBackWhenTheOpenFails() {
        val box = inbox()
        for (bad in listOf(null, "", "..", "0".repeat(32))) {
            try {
                box.openStaged(bad) { it }
                fail("열렸다: $bad")
            } catch (_: FileNotFoundException) {
            }
        }
        val id = box.createStaged("a.json")
        try {
            box.openStaged<Unit>(id) { throw FileNotFoundException("x") }
            fail()
        } catch (_: FileNotFoundException) {
        }
        assertNotNull("실패한 열기가 파일을 지우지 않는다(쓴 것이 없다)", box.stagedFile(id))
        // 실패한 통로가 세어져 남았다면 아래 닫기가 「아직 열린 통로가 있다」로 끝나 이 파일은 영영 완성되지 못한다.
        box.openStaged(id) { it }.writeBytes(ByteArray(3))
        assertTrue(box.writeClosed(id, ok = true))
    }

    // ---- 열린 통로가 없는 .part 는 자리를 쥐고 있지 못한다 ----

    private fun age(box: Inbox, id: String, mtime: Long) {
        assertTrue(box.stagedFile(id)!!.setLastModified(mtime))
    }

    @Test
    fun abandonedPartsWithNoOpenHandleMakeRoomForANewSaveOldestFirst() {
        var now = 1_000_000L
        val box = inbox(maxItems = 3, idleGraceMs = 5_000, staleMs = 3_600_000, clock = { now })
        val a = box.createStaged("a.json")
        val b = box.createStaged("b.json")
        val c = box.createStaged("c.json") // 가득 참
        age(box, a, now - 10_000)
        age(box, b, now - 9_000)
        age(box, c, now - 8_000)
        val d = box.createStaged("d.json") // 만들기만 하고 안 연 것들 중 가장 오래된 하나만 밀려난다
        assertNull(box.fileOf(a))
        assertNull("이름 파일까지 지워진다", box.nameOf(a))
        assertNotNull(box.fileOf(b))
        assertNotNull(box.fileOf(c))
        assertNotNull(box.fileOf(d))
        // 0 바이트로 닫힌 것(열린 통로 없음)도 같다
        box.writeOpened(b)
        assertFalse(box.writeClosed(b, ok = true))
        age(box, b, now - 9_000)
        age(box, c, now - 1_000) // 유예 안
        age(box, d, now - 1_000)
        val e = box.createStaged("e.json")
        assertNull("빈 채로 닫힌 .part 도 밀려난다", box.fileOf(b))
        assertNotNull(box.fileOf(e))
        assertNull("그래도 .ready 는 한 번도 안 만들어졌다", box.nextReady())
    }

    @Test
    fun partsWithAnOpenHandleReadyFilesAndFreshPartsAreNeverEvicted() {
        var now = 1_000_000L
        val box = inbox(maxItems = 3, idleGraceMs = 5_000, staleMs = 3_600_000, clock = { now })
        val writing = box.createStaged("w.json")
        box.writeOpened(writing) // 열린 통로 — 아무 것도 안 써도(멈춘 앱) 지금처럼 보호한다
        val ready = box.createStaged("r.json")
        write(box, ready, 5)
        assertTrue(box.writeClosed(ready, ok = true))
        val fresh = box.createStaged("f.json")
        age(box, writing, now - 100_000)
        age(box, fresh, now - 100)
        try {
            box.createStaged("x.json")
            fail("보호할 것만 있는데 자리가 났다")
        } catch (_: FileNotFoundException) {
        }
        assertNotNull(box.fileOf(writing))
        assertNotNull(box.fileOf(ready))
        assertNotNull(box.fileOf(fresh))
        now += 10_000 // 유예가 지나면 빈 .part 는 밀려난다
        age(box, fresh, now - 10_000)
        box.createStaged("y.json")
        assertNull(box.fileOf(fresh))
        assertNotNull("열린 통로가 있는 것은 여전히 안 밀려난다", box.fileOf(writing))
        assertNotNull(box.fileOf(ready))
    }

    // ---- 우리 프로세스가 죽은 뒤 ----

    @Test
    fun discardInterruptedRemovesPartsWhoseChannelsDiedWithTheOldProcess() {
        val dir = File(tmp.root, "inbox").also { it.mkdirs() }
        // 이전 프로세스가 남긴 것: 쓰다 끊긴 .part(내용 있음), 아직 안 연 .part(비어 있음), 다 쓴 .ready
        val old = Inbox(dir, staleMs = 1000, idleGraceMs = 60_000)
        val torn = old.createStaged("torn.json")
        old.stagedFile(torn)!!.writeBytes(ByteArray(7))
        val untouched = old.createStaged("untouched.json")
        val done = old.createStaged("done.json")
        old.stagedFile(done)!!.writeBytes(ByteArray(5))
        old.writeOpened(done)
        assertTrue(old.writeClosed(done, ok = true))

        val box = Inbox(dir, staleMs = 1000, idleGraceMs = 60_000) // 새 프로세스: 열린 통로가 없다
        assertEquals(1, box.discardInterrupted())
        assertNull("쓰다 끊긴 파일", box.fileOf(torn))
        assertNull("이름 파일까지", box.nameOf(torn))
        assertNotNull("아직 안 연 것은 곧 열릴 수 있어 남긴다", box.fileOf(untouched))
        assertNotNull("다 쓴 파일은 그대로", box.fileOf(done))
        assertEquals(0, box.discardInterrupted()) // 여러 번 불러도 된다
    }

    @Test
    fun discardInterruptedSparesChannelsAlreadyOpenedInThisProcessAndEmptyPartsEvenPastTheGrace() {
        var now = 1_000_000L
        val box = inbox(idleGraceMs = 5_000, clock = { now })
        val live = box.createStaged("live.json")
        box.openStaged(live) { it }.writeBytes(ByteArray(4)) // 정리가 돌기 전에 새 프로세스에서 벌써 열렸다
        val empty = box.createStaged("empty.json")
        age(box, empty, now - 10_000) // 유예를 넘겼어도 빈 .part 는 시작 정리가 건드리지 않는다
        assertEquals("내용이 쓰였는데 끊긴 것만 센다", 0, box.discardInterrupted())
        assertNotNull(box.fileOf(live))
        assertNotNull(box.fileOf(empty))
        box.openStaged(empty) { it }.writeBytes(ByteArray(3)) // 늦게 여는 쓰는 앱
        assertTrue(box.writeClosed(empty, ok = true))
        assertTrue(box.writeClosed(live, ok = true))
    }
}
