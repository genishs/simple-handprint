package com.sgshs.simple.handprint.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.fixtureBytes
import com.sgshs.simple.handprint.importer.snapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream

/**
 * 저장된 경로 점의 날짜 다시 계산(decisions.md 7절)을 진짜 SQLite(Room) 위에서 시험한다. 규칙 자체는 `:core` 의 `PathOffsetsTest` 가 지킨다.
 * 「0.1 이 저장한 DB」는 옛 값의 행을 직접 넣거나, 0.1 처럼 다시 계산 없이 합쳐서(`mergeImport` + 파서) 만든다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class PathDatesTest {
    private lateinit var env: ImportEnv
    private val db: AppDatabase get() = env.db

    private val hour = 3_600_000L

    /** 2025-03-10 00:00 UTC. */
    private val t0 = 1_741_564_800_000L

    @Before
    fun setUp() {
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
    }

    @After
    fun tearDown() {
        env.close()
    }

    private var seq = 0

    private fun visitRow(start: Long, end: Long, offset: Int, endOffset: Int = offset, deleted: Boolean = false) {
        db.visitDao().insertIgnore(
            VisitEntity(
                id = "v${seq++}", startUtcMs = start, endUtcMs = end, hierarchyLevel = 0, startOffsetMin = offset, endOffsetMin = endOffset,
                startLocalDate = LocalDates.fromInstant(start, offset), endLocalDate = LocalDates.fromInstant(end, endOffset), placeRef = null,
                latE7 = 375_663_000, lngE7 = 1_269_779_000, semanticType = "UNKNOWN", probability = null, candidateProbability = null,
                firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 2, deletedAt = if (deleted) 5L else null,
            ),
        )
    }

    private fun activityRow(start: Long, end: Long, from: Int, to: Int = from) {
        db.activityDao().insertIgnore(
            ActivityEntity(
                id = "a${seq++}", startUtcMs = start, endUtcMs = end, startOffsetMin = from, endOffsetMin = to,
                startLocalDate = LocalDates.fromInstant(start, from), endLocalDate = LocalDates.fromInstant(end, to),
                startLatE7 = 375_663_000, startLngE7 = 1_269_779_000, endLatE7 = 375_700_000, endLngE7 = 1_269_900_000,
                distanceMeters = 1.0, mode = "FLYING", modeProbability = null, probability = null,
                parkingLatE7 = null, parkingLngE7 = null, parkingUtcMs = null, firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 2,
            ),
        )
    }

    private fun pointRow(time: Long, offset: Int, lat: Int = 375_663_000) {
        db.pathPointDao().insertIgnore(PathPointEntity(time, lat, 1_269_779_000, offset, LocalDates.fromInstant(time, offset), "i"))
    }

    private fun offsets() = db.pathPointDao().all().map { it.offsetMin }

    private fun dates() = db.pathPointDao().all().map { it.localDate }

    private fun perDate(): Map<Int, Int> = dates().groupingBy { it }.eachCount().toSortedMap()

    private fun rule() = MetaStore(db).pathOffsetRule()

    /** 0.1 이 저장하던 그대로: 파서가 매긴 오프셋·날짜를 합치기만 한다. */
    private fun storeLikeVersion01(bytes: ByteArray, importId: String = "import-01") {
        db.mergeImport(importId) { merger -> ExportReader().read(ByteArrayInputStream(bytes), merger.asSink()) }
    }

    // ---- 옛 값의 행을 직접 넣어 고치기 ----

    @Test
    fun oldRowsAreRecalculatedFromTheSegmentsIncludingDeletedOnes() {
        // +9 → -5 로 가는 10시간 비행. 0.1 은 비행 중의 점까지 도착지(-300)로 저장했다(구간 뒤의 점).
        activityRow(t0, t0 + 10 * hour, 540, -300)
        visitRow(t0 + 20 * hour, t0 + 21 * hour, 345, deleted = true)
        pointRow(t0, -300, lat = 1)
        pointRow(t0 + 5 * hour, -300, lat = 2)
        pointRow(t0 + 12 * hour, 540, lat = 3) // 사이: 앞 구간의 끝
        pointRow(t0 + 20 * hour, 540, lat = 4) // 지운 방문 안
        pointRow(t0 - hour, 0, lat = 5) // 맨 앞: 첫 구간의 시작. 시각순이 아니게 넣었다
        val keys = db.pathPointDao().all().map { it.latE7 }
        val segmentsBefore = db.snapshot()

        assertEquals(5L, db.recalculatePathDatesOnce())

        assertEquals(listOf(540, 120, -300, 345, 540), offsets())
        assertEquals(db.pathPointDao().all().map { LocalDates.fromInstant(it.timeUtcMs, it.offsetMin) }, dates())
        assertEquals("넣은 순서 그대로", keys, db.pathPointDao().all().map { it.latE7 })
        assertEquals(segmentsBefore.visits, db.visitDao().all())
        assertEquals(segmentsBefore.activities, db.activityDao().all())
        assertTrue(db.pathPointDao().all().all { it.lastImportId == "i" })
        assertEquals("2", rule())
    }

    @Test
    fun withoutAnySegmentNothingChangesButTheRuleIsRecorded() {
        pointRow(t0, -300)
        assertEquals(0L, db.recalculatePathDatesOnce())
        assertEquals(listOf(-300), offsets())
        assertEquals("2", rule())
    }

    @Test
    fun manyPointsAtTheSameInstantAreAllVisitedAcrossPageBoundaries() {
        visitRow(t0, t0 + hour, 345)
        // 같은 시각의 점 7개를 3개씩 끊어 읽어도 하나도 빠지거나 두 번 읽히지 않는다.
        for (i in 1..7) pointRow(t0, 540, lat = 8 - i)
        for (i in 1..3) pointRow(t0 + i, 540, lat = 100 + i)
        assertEquals(10L, db.recalculatePathDates(batchSize = 3))
        assertEquals(List(10) { 345 }, offsets())
    }

    @Test
    fun segmentsBeyondOnePageAreAllRead() {
        for (i in 0 until 7) visitRow(t0 + i * 10 * hour, t0 + i * 10 * hour + hour, 60 * i)
        for (i in 0 until 7) activityRow(t0 + i * 10 * hour + 2 * hour, t0 + i * 10 * hour + 3 * hour, 60 * i + 30)
        for (i in 0 until 7) {
            pointRow(t0 + i * 10 * hour, 1000, lat = 2 * i)
            pointRow(t0 + i * 10 * hour + 2 * hour, 1000, lat = 2 * i + 1)
        }
        db.recalculatePathDates(batchSize = 3)
        assertEquals((0 until 7).flatMap { listOf(60 * it, 60 * it + 30) }, offsets())
    }

    @Test
    fun anEmptyDatabaseGetsNoRowAtAll() {
        assertNull(db.recalculatePathDatesOnce())
        assertEquals(0L, db.recalculatePathDates())
        assertEquals(0L, db.metaDao().count())
    }

    // ---- 0.1 이 저장한 DB(고정 표본) ----

    @Test
    fun aDatabaseSavedByVersion01IsFixedOnceAndOnlyTheOffsetsAndDatesChange() {
        storeLikeVersion01(fixtureBytes("segments-basic"))
        assertNull(rule())
        val before = db.pathPointDao().all()
        val otherTables = db.snapshot()
        val oldPerDate = perDate()
        assertEquals(387, before.size)
        assertEquals(62, oldPerDate[20250303])

        val changed = db.recalculatePathDatesOnce()!!

        val after = db.pathPointDao().all()
        assertEquals("행 수·키·rowid 순서·lastImportId", before.map { listOf(it.timeUtcMs, it.latE7, it.lngE7, it.lastImportId) }, after.map { listOf(it.timeUtcMs, it.latE7, it.lngE7, it.lastImportId) })
        assertEquals(otherTables.places, db.placeDao().all())
        assertEquals(otherTables.visits, db.visitDao().all())
        assertEquals(otherTables.activities, db.activityDao().all())
        assertEquals("돌려 준 수 = 바뀐 행", before.zip(after).count { (a, b) -> a != b }.toLong(), changed)
        assertEquals("날짜가 바뀐 점", 90, before.zip(after).count { (a, b) -> a.localDate != b.localDate })
        val delta = (oldPerDate.keys + perDate().keys).associateWith { (perDate()[it] ?: 0) - (oldPerDate[it] ?: 0) }.filterValues { it != 0 }
        assertEquals(mapOf(20250303 to -33, 20250304 to 33, 20250306 to 38, 20250307 to -38, 20250308 to 19, 20250309 to -19), delta)
        assertDatesInsideCrossingMovements()
        assertEquals("2", rule())

        assertNull("두 번째 시작에서는 돌지 않는다", db.recalculatePathDatesOnce())
        assertEquals("다시 계산해도 바뀌는 행이 없다", 0L, db.recalculatePathDates())
        assertEquals(after, db.pathPointDao().all())
    }

    private fun assertDatesInsideCrossingMovements() {
        val crossing = db.activityDao().all().filter { it.startOffsetMin != it.endOffsetMin }
        assertTrue(crossing.isNotEmpty())
        var inside = 0
        for (p in db.pathPointDao().all()) {
            for (a in crossing.filter { p.timeUtcMs in it.startUtcMs..it.endUtcMs }) {
                inside++
                assertTrue(p.localDate in minOf(a.startLocalDate, a.endLocalDate)..maxOf(a.startLocalDate, a.endLocalDate))
            }
        }
        assertTrue(inside > 0)
    }

    @Test
    fun importingTheFixturesGivesThePointCountsPerDateOfTheCheckTable() {
        val expected = mapOf("segments-basic" to 90, "segments-timezones" to 54)
        for ((name, moved) in expected) {
            db.clearAllTables()
            storeLikeVersion01(fixtureBytes(name))
            val old = dates()
            db.clearAllTables()
            assertTrue(env.importAndWait(BytesSource(fixtureBytes(name))) is ImportOutcome.Done)
            assertEquals(name, moved, old.zip(dates()).count { (a, b) -> a != b })
            assertEquals("$name: 가져오기가 표시도 남긴다", "2", rule())
            assertDatesInsideCrossingMovements()
        }
        db.clearAllTables()
        env.importAndWait(BytesSource(fixtureBytes("segments-basic")))
        // 옛 값(3/3 62, 3/4 103, 3/7 95, 3/8 51, 3/9 74, 3/10 2)에 검산표의 이동(3/3→3/4 33, 3/7→3/6 38, 3/9→3/8 19)을 더한 것.
        assertEquals(mapOf(20250303 to 29, 20250304 to 136, 20250306 to 38, 20250307 to 57, 20250308 to 70, 20250309 to 55, 20250310 to 2), perDate())
    }

    @Test
    fun importingTheSameFileAgainAfterTheFixIsNewZeroUpdatedZeroAndKeepsTheDates() {
        val bytes = fixtureBytes("segments-basic")
        storeLikeVersion01(bytes)
        db.recalculatePathDatesOnce()
        val fixed = db.pathPointDao().all()

        val result = (env.importAndWait(BytesSource(bytes)) as ImportOutcome.Done).result

        for (c in listOf(result.visits, result.activities, result.pathPoints)) {
            assertEquals(0L, c.new)
            assertEquals("다시 계산으로 바뀐 수도 「갱신」에 넣지 않는다", 0L, c.updated)
        }
        assertEquals(387L, result.pathPoints.unchanged)
        assertEquals(fixed.map { listOf(it.offsetMin, it.localDate) }, db.pathPointDao().all().map { listOf(it.offsetMin, it.localDate) })
    }

    @Test
    fun anImportBeforeTheStartupFixAlsoFixesTheRowsAlreadyThere() {
        activityRow(t0, t0 + 10 * hour, 540, -300)
        pointRow(t0 + 5 * hour, -300)
        val result = (env.importAndWait(BytesSource(fixtureBytes("segments-minimal"))) as ImportOutcome.Done).result
        assertEquals(0L, result.pathPoints.updated)
        assertEquals(120, db.pathPointDao().all().first().offsetMin)
        assertEquals("2", rule())
    }

    // ---- 도중에 멈추면 아무것도 안 바뀐다 ----

    private class Stop : RuntimeException("stop")

    @Test
    fun anExceptionMidwayLeavesEveryRowAsItWas() {
        storeLikeVersion01(fixtureBytes("segments-basic"))
        val before = db.snapshot()
        var calls = 0
        try {
            db.recalculatePathDates(checkCancelled = { if (++calls == 30) throw Stop() }, batchSize = 10)
            fail("멈춰야 한다")
        } catch (_: Stop) {
        }
        assertEquals("점을 읽는 중에 멈췄다(구간 다음의 묶음)", 30, calls)
        assertEquals(before, db.snapshot())
        assertNull("표시도 남지 않아 다음에 다시 한다", rule())
        assertTrue(db.recalculatePathDatesOnce()!! > 0)
    }

    @Test
    fun aFailureLaterInTheCallersTransactionAlsoRollsTheDatesBack() {
        storeLikeVersion01(fixtureBytes("segments-basic"))
        val before = db.snapshot()
        try {
            db.runInTransaction {
                assertTrue(db.recalculatePathDates() > 0)
                throw Stop()
            }
        } catch (_: Stop) {
        }
        assertEquals(before, db.snapshot())
        assertNull(rule())
    }

    @Test
    fun cancellingWhileTheDatesAreRecalculatedKeepsNothingOfTheImport() {
        var job: (() -> Unit) = {}
        env.close()
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>(), beforePathDatesHook = { job() })
        val started = java.util.concurrent.CountDownLatch(1)
        job = {
            started.await()
            env.runner.activeJob!!.cancel()
        }
        val outcome = kotlinx.coroutines.runBlocking {
            val j = env.runner.start(BytesSource(fixtureBytes("segments-basic")))
            started.countDown()
            j.await()
        }
        assertTrue("$outcome", outcome is ImportOutcome.Cancelled)
        assertTrue(db.snapshot().isEmpty)
        assertNull(rule())
    }

    @Test
    fun aFailureAfterTheRecalculationRollsBackTheImportAndTheOldRows() {
        env.close()
        env = ImportEnv(ApplicationProvider.getApplicationContext<Context>(), inTransactionHook = { throw Stop() })
        activityRow(t0, t0 + 10 * hour, 540, -300)
        pointRow(t0 + 5 * hour, -300)
        val before = db.snapshot()
        assertTrue(env.importAndWait(BytesSource(fixtureBytes("segments-minimal"))) is ImportOutcome.Failed)
        assertEquals(before, db.snapshot())
        assertNull(rule())
    }

    // ---- 날짜가 거꾸로 가는 이동 ----

    @Test
    fun aMovementThatArrivesOnAnEarlierDateShowsOnBothDaysAndInTheCalendar() {
        // 현지 4/1 00:30(+13)에 떠나 3/31 03:30(-10)에 닿는다: 도착 날이 앞선다.
        val start = t0 + 21 * 24 * hour + 11 * hour + hour / 2 // 3/31 11:30 UTC
        activityRow(start, start + 2 * hour, 780, -600)
        visitRow(start + 100 * 24 * hour, start + 100 * 24 * hour + hour, 0)
        val a = db.activityDao().all().single()
        assertEquals(20250401, a.startLocalDate)
        assertEquals(20250331, a.endLocalDate)
        val repo = TimelineRepository(db)
        for (date in listOf(20250331, 20250401)) {
            assertEquals("$date", 1, repo.dayBlocking(date).activityCount)
            assertEquals("$date 지도", 1, repo.mapDayBlocking(date).acts.size)
        }
        assertEquals(0, repo.dayBlocking(20250330).items.size)
        assertEquals(0, repo.dayBlocking(20250402).items.size)
        assertEquals(setOf(20250331), repo.monthMarksBlocking(2025, 3))
        assertEquals(setOf(20250401), repo.monthMarksBlocking(2025, 4))
        assertEquals("가장 이른 날은 도착 날", 20250331, repo.overviewBlocking().firstDate)
    }

    @Test
    fun aVisitWhoseDatesRunBackwardsIsAlsoFoundAndStretchesTheOverviewBothWays() {
        // 방문도 시작·끝 오프셋이 따로라 거꾸로 갈 수 있다.
        visitRow(t0 + 11 * hour + hour / 2, t0 + 12 * hour, 780, -780) // 3/11 00:30 → 3/9 23:00
        val repo = TimelineRepository(db)
        for (date in listOf(20250309, 20250310, 20250311)) assertEquals("$date", 1, repo.dayBlocking(date).visitCount)
        assertEquals(setOf(20250309, 20250310, 20250311), repo.monthMarksBlocking(2025, 3))
        val o = repo.overviewBlocking()
        assertEquals(20250309, o.firstDate)
        assertEquals(20250311, o.lastDate)
    }

    @Test
    fun theSchemaDidNotChange() {
        db.openHelper.writableDatabase.query("SELECT identity_hash FROM room_master_table").use {
            assertTrue(it.moveToFirst())
            assertEquals("51d54dc37a56ce9f5f0ac36ccb303f48", it.getString(0))
        }
    }
}
