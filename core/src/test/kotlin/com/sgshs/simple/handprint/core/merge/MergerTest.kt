package com.sgshs.simple.handprint.core.merge

import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 합치기 규칙 1~6(decisions.md 6절)을 메모리 표 위에서 시험한다. **CI 가 이 규칙을 직접 지킨다.**
 * 진짜 SQLite 위에서는 `:app` 의 `MergeDbTest` 가 **따로 쓴** 시나리오로 같은 규칙을 시험하고, 둘이 어긋나는 틈은 난수 시나리오를 둘에 나란히 넣는
 * `MergeDifferentialTest` 가 지킨다(이 시험은 [InMemoryDb] 를 그 기준 구현으로 쓴다).
 */
class MergerTest {
    private val t0 = 1_741_564_800_000L // 합성 시각(2025-03-10 00:00 UTC)
    private val hour = 3_600_000L

    private fun visit(
        start: Long = t0, end: Long = t0 + hour, level: Int = 0, placeId: String? = "SYNTH-A",
        lat: Int = 375_663_000, lng: Int = 1_269_779_000, prob: Double? = 0.9, offset: Int = 540, type: String? = "HOME",
    ) = Visit(start, end, offset, offset, 20250310, 20250310, level, placeId, lat, lng, type, prob, 0.8)

    private fun activity(
        start: Long = t0, end: Long = t0 + hour, distance: Double? = 1200.0, mode: String? = "WALKING", parkingLat: Int? = null,
    ) = Activity(start, end, 540, 540, 20250310, 20250310, 375_663_000, 1_269_779_000, 375_700_000, 1_270_000_000, distance, mode, 0.7, 0.6, parkingLat, parkingLat, null)

    private fun point(time: Long = t0, lat: Int = 375_663_000, lng: Int = 1_269_779_000, offset: Int = 540, date: Int = 20250310) =
        PathPoint(time, lat, lng, offset, date)

    // ---- 규칙 1·2: 새로 / 변화 없음 / 갱신 ----

    @Test
    fun aNewBatchIsAllNewAndTheSameBatchAgainChangesNothing() {
        val db = InMemoryDb()
        val vs = listOf(visit(), visit(start = t0 + 2 * hour, end = t0 + 3 * hour))
        val acts = listOf(activity(), activity(start = t0 + hour, end = t0 + 2 * hour))
        val pts = listOf(point(), point(time = t0 + 60_000))
        val first = db.import { it.mergeVisits(vs); it.mergeActivities(acts); it.mergePathPoints(pts) }
        assertEquals(2L, first.visits.new); assertEquals(2L, first.activities.new); assertEquals(2L, first.pathPoints.new)
        val ids = db.visits.rows.values.map { it.id }

        val second = db.import { it.mergeVisits(vs); it.mergeActivities(acts); it.mergePathPoints(pts) }
        for (c in listOf(second.visits, second.activities, second.pathPoints)) {
            assertEquals(0L, c.new); assertEquals(0L, c.updated); assertEquals(2L, c.unchanged)
        }
        assertEquals(2, db.visits.size); assertEquals(2, db.activities.size); assertEquals(2, db.pathPoints.size)
        assertEquals("id 는 그대로", ids, db.visits.rows.values.map { it.id })
    }

    @Test
    fun unchangedRowsKeepTheirValuesAndUpdatedAtButGetTheNewLastImportId() {
        val db = InMemoryDb()
        db.import { it.mergeVisits(listOf(visit())) }
        val row = db.visits[visit()]!!
        val updatedAt = row.updatedAt
        db.import { it.mergeVisits(listOf(visit())) }
        assertEquals("값이 같으면 updatedAt 도 손대지 않는다", updatedAt, row.updatedAt)
        assertEquals(db.lastImportId, row.lastImportId)
        assertNotEquals(row.firstImportId, row.lastImportId)
    }

    @Test
    fun aChangedValueIsUpdatedInPlaceAndKeepsTheId() {
        val db = InMemoryDb()
        db.import { it.mergeVisits(listOf(visit(placeId = "SYNTH-A"))) }
        val row = db.visits[visit()]!!
        val id = row.id
        val created = row.createdAt
        val first = row.firstImportId
        val m = db.import { it.mergeVisits(listOf(visit(placeId = "SYNTH-B", prob = 0.5))) }
        assertEquals(1L, m.visits.updated); assertEquals(0L, m.visits.new)
        assertEquals(1, db.visits.size)
        assertEquals("SYNTH-B", row.value.placeId)
        assertEquals(id, row.id); assertEquals(created, row.createdAt); assertEquals(first, row.firstImportId)
        assertTrue("updatedAt 은 갱신된다", row.updatedAt > created)
        assertEquals(db.lastImportId, row.lastImportId)
    }

    @Test
    fun everyValueColumnCountsAsAChange() {
        val base = visit()
        val changed = listOf(
            visit(lat = base.latE7 + 1), visit(lng = base.lngE7 + 1), visit(prob = 0.1), visit(prob = null), visit(placeId = null),
            visit(type = "WORK"), visit(offset = 480), base.copy(candidateProbability = 0.1), base.copy(endLocalDate = 20250311),
        )
        for (v in changed) {
            val db = InMemoryDb()
            db.import { it.mergeVisits(listOf(base)) }
            val m = db.import { it.mergeVisits(listOf(v)) }
            assertEquals(1L, m.visits.updated)
        }
        val a = activity()
        val actChanged = listOf(
            a.copy(distanceMeters = 5.0), a.copy(distanceMeters = null), a.copy(mode = "IN_BUS"), a.copy(modeProbability = 0.1),
            a.copy(probability = null), a.copy(endLatE7 = a.endLatE7 + 1), a.copy(parkingLatE7 = 1, parkingLngE7 = 2), a.copy(parkingUtcMs = 5L),
        )
        for (x in actChanged) {
            val db = InMemoryDb()
            db.import { it.mergeActivities(listOf(a)) }
            assertEquals(1L, db.import { it.mergeActivities(listOf(x)) }.activities.updated)
        }
    }

    @Test
    fun negativeZeroAndZeroAreTheSameValue() {
        // SQLite 가 정수꼴 실수를 정수로 저장해 부호를 잃는다. 이것이 다시 가져올 때마다 「갱신」을 만들면 안 된다.
        assertTrue(visit(prob = -0.0).sameValue(visit(prob = 0.0)))
        assertTrue(activity(distance = -0.0).sameValue(activity(distance = 0.0)))
        assertFalse(visit(prob = 0.0).sameValue(visit(prob = null)))
    }

    // ---- 키 ----

    @Test
    fun keysAreInstantsAndTheLevelNotThePlace() {
        // 같은 순간 · 다른 오프셋/장소 → 같은 키
        assertEquals(visit().mergeKey(), visit(placeId = "SYNTH-Z", offset = 60).mergeKey())
        assertNotEquals(visit(level = 0).mergeKey(), visit(level = 1).mergeKey())
        assertNotEquals(visit(level = -1).mergeKey(), visit(level = 0).mergeKey())
        assertEquals(activity().mergeKey(), activity(distance = 1.0, mode = "IN_BUS").mergeKey())
        assertNotEquals(point().mergeKey(), point(lat = 375_663_001).mergeKey())
        assertNotEquals(point().mergeKey(), point(time = t0 + 1).mergeKey())
        assertEquals("오프셋은 점 키가 아니다", point().mergeKey(), point(offset = 0, date = 20250309).mergeKey())
    }

    @Test
    fun theSameStartAndEndWithLevelZeroAndOneAreBothKept() {
        val db = InMemoryDb()
        val m = db.import { it.mergeVisits(listOf(visit(level = 0), visit(level = 1, placeId = "SYNTH-B"))) }
        assertEquals(2L, m.visits.new)
        assertEquals(2, db.visits.size)
        assertEquals(2L, db.import { it.mergeVisits(listOf(visit(level = 0), visit(level = 1, placeId = "SYNTH-B"))) }.visits.unchanged)
    }

    @Test
    fun aVisitWithoutALevelIsOneRowNoMatterHowOftenItIsImported() {
        val db = InMemoryDb()
        repeat(3) { db.import { m -> m.mergeVisits(listOf(visit(level = Visit.NO_LEVEL))) } }
        assertEquals(1, db.visits.size)
        assertEquals(Visit.NO_LEVEL, db.visits.values.single().hierarchyLevel)
        // -1 방문이 나중에 단계를 갖고 오면 다른 키 → 두 줄(알려진 제약, decisions.md 6절)
        db.import { it.mergeVisits(listOf(visit(level = 0))) }
        assertEquals(2, db.visits.size)
    }

    // ---- 규칙 3: 지우지 않는다 ----

    @Test
    fun recordsMissingFromTheNewFileAreNeverRemoved() {
        val db = InMemoryDb()
        val all = (0 until 6).map { visit(start = t0 + it * 2 * hour, end = t0 + it * 2 * hour + hour) }
        db.import { it.mergeVisits(all) }
        val half = db.import { it.mergeVisits(all.take(3)) }
        assertEquals(3L, half.visits.unchanged)
        assertEquals(6, db.visits.size)
    }

    // ---- 규칙 4: 지운 기록은 되살리지 않는다 ----

    @Test
    fun aDeletedRowIsNeverRevivedNorUpdatedAndCountsAsUnchanged() {
        val db = InMemoryDb()
        db.import { it.mergeVisits(listOf(visit())) }
        db.visits.markDeleted(visit(), nowMs = 77L)
        val row = db.visits[visit()]!!
        val storedValue = row.value
        val updatedAt = row.updatedAt

        // 값이 같아도 달라도 같은 결과: 변화 없음, 되살리지 않음, 값·updatedAt 그대로
        for (incoming in listOf(visit(), visit(placeId = "SYNTH-NEW", prob = 0.1))) {
            val m = db.import { it.mergeVisits(listOf(incoming)) }
            assertEquals(1L, m.visits.unchanged)
            assertEquals(0L, m.visits.new + m.visits.updated)
            assertEquals(77L, row.deletedAt)
            assertEquals(storedValue, row.value)
            assertEquals(updatedAt, row.updatedAt)
            assertEquals("삭제 표시 행도 lastImportId 는 고친다", db.lastImportId, row.lastImportId)
        }
        assertEquals(1, db.visits.size)
    }

    @Test
    fun aDeletedRowSeenTwiceInOneFileFollowsTheOrdinaryInFileRule() {
        val db = InMemoryDb()
        db.import { it.mergeVisits(listOf(visit())) }
        db.visits.markDeleted(visit())
        // 처음 만남 → 변화 없음. 같은 파일에서 또 만남 → 저장된 값과 견줘 같으면 파일 내 중복, 다르면 키 충돌.
        val m = db.import { it.mergeVisits(listOf(visit(), visit(), visit(prob = 0.1))) }
        assertEquals(1L, m.visits.unchanged)
        assertEquals(1L, m.visits.inFileDup)
        assertEquals(1L, m.visits.keyConflict)
        // 같은 파일을 다시 넣어도 건수가 같다(가져오기마다 lastImportId 가 새로 바뀌므로)
        val again = db.import { it.mergeVisits(listOf(visit(), visit(), visit(prob = 0.1))) }
        assertEquals(m.visits.toString(), again.visits.toString())
    }

    @Test
    fun deletingOneRowDoesNotAffectTheOthers() {
        val db = InMemoryDb()
        val a = visit(); val b = visit(start = t0 + 2 * hour, end = t0 + 3 * hour)
        db.import { it.mergeVisits(listOf(a, b)) }
        db.visits.markDeleted(a)
        val m = db.import { it.mergeVisits(listOf(a, b.copy(placeId = "SYNTH-Q"))) }
        assertEquals(1L, m.visits.unchanged)
        assertEquals(1L, m.visits.updated)
        assertNotNull(db.visits[a]!!.deletedAt)
        assertNull(db.visits[b]!!.deletedAt)
    }

    // ---- 규칙 6: 한 파일 안 키 겹침 — 먼저 나온 것 ----

    @Test
    fun inFileDuplicatesAndKeyConflictsKeepTheFirstOccurrence() {
        val db = InMemoryDb()
        val first = visit(placeId = "SYNTH-FIRST")
        val file = listOf(first, first, first.copy(placeId = "SYNTH-LATER"), first.copy(probability = 0.2))
        val m = db.import { it.mergeVisits(file) }
        assertEquals(1L, m.visits.new)
        assertEquals(1L, m.visits.inFileDup)
        assertEquals(2L, m.visits.keyConflict)
        assertEquals("뒤의 것이 앞의 것을 덮어쓰지 않는다", first, db.visits.values.single())
        assertEquals(4L, m.visits.total)
    }

    @Test
    fun aFileWithOverlapsImportedTwiceIsNewZeroUpdatedZeroWithTheSameOverlapCounts() {
        val db = InMemoryDb()
        val v = visit(placeId = "SYNTH-FIRST")
        val a = activity()
        val file: (Merger) -> Unit = {
            it.mergeVisits(listOf(v, v.copy(placeId = "SYNTH-X"), v)) // 충돌 1, 중복 1
            it.mergeActivities(listOf(a, a.copy(distanceMeters = 9.0), a)) // 충돌 1, 중복 1
            it.mergePathPoints(listOf(point(), point(), point(offset = 0, date = 20250309))) // 경로 점은 늘 중복 2
        }
        val first = db.import(file)
        val second = db.import(file)
        assertEquals(1L, first.visits.new); assertEquals(1L, first.visits.keyConflict); assertEquals(1L, first.visits.inFileDup)
        assertEquals(1L, first.activities.keyConflict); assertEquals(1L, first.activities.inFileDup)
        assertEquals(2L, first.pathPoints.inFileDup); assertEquals(0L, first.pathPoints.keyConflict)
        for ((x, y) in listOf(first.visits to second.visits, first.activities to second.activities, first.pathPoints to second.pathPoints)) {
            assertEquals(0L, y.new); assertEquals(0L, y.updated)
            assertEquals(x.inFileDup, y.inFileDup); assertEquals(x.keyConflict, y.keyConflict)
            assertEquals(1L, y.unchanged)
        }
        assertEquals(v, db.visits.values.single())
        assertEquals(a, db.activities.values.single())
        assertEquals("경로 점은 먼저 나온 것", point(), db.pathPoints.values.single())
    }

    @Test
    fun theFirstOccurrenceWinsEvenWhenItIsAnUpdateOfAnOlderImport() {
        val db = InMemoryDb()
        db.import { it.mergeVisits(listOf(visit(placeId = "SYNTH-OLD"))) }
        val m = db.import { it.mergeVisits(listOf(visit(placeId = "SYNTH-1"), visit(placeId = "SYNTH-2"))) }
        assertEquals(1L, m.visits.updated)
        assertEquals(1L, m.visits.keyConflict)
        assertEquals("SYNTH-1", db.visits.values.single().placeId)
    }

    // ---- 경로 점 ----

    @Test
    fun pathPointsSameMinuteSameCoordinateIsOneRowDifferentCoordinateIsTwo() {
        val db = InMemoryDb()
        val m = db.import {
            it.mergePathPoints(listOf(point(), point(), point(lat = 375_663_005), point(lng = 1_269_779_005)))
        }
        assertEquals(3L, m.pathPoints.new)
        assertEquals(1L, m.pathPoints.inFileDup)
        assertEquals(3, db.pathPoints.size)
    }

    @Test
    fun aPathPointWithTheSameKeyIsUnchangedEvenWhenItsOffsetAndDateDiffer() {
        // 오프셋·날짜는 합친 뒤에 다시 계산하는 값이다(7절). 저장된(계산을 마친) 값을 파일의 임시값이 덮지 않는다.
        val db = InMemoryDb()
        db.import { it.mergePathPoints(listOf(point(offset = 540, date = 20250310))) }
        val m = db.import { it.mergePathPoints(listOf(point(offset = 780, date = 20250311))) }
        assertEquals(0L, m.pathPoints.updated)
        assertEquals(1L, m.pathPoints.unchanged)
        assertEquals(540, db.pathPoints.values.single().offsetMinutes)
    }

    @Test
    fun pathPointsKeepFileOrderWithinOneFile() {
        val db = InMemoryDb()
        val pts = listOf(point(lat = 3), point(lat = 1), point(lat = 2)) // 같은 분, 파일 순서는 3,1,2
        db.import { it.mergePathPoints(pts) }
        assertEquals(listOf(3, 1, 2), db.pathPoints.values.map { it.latE7 })
    }

    // ---- 알려진 제약 A3: 파일 둘이 순서를 바꿔 키 충돌하면 값이 번갈아 바뀐다 ----

    @Test
    fun twoFilesThatConflictInOppositeOrdersMakeTheValueAlternate() {
        val db = InMemoryDb()
        val v1 = visit(placeId = "SYNTH-1")
        val v2 = visit(placeId = "SYNTH-2")
        val fileX: (Merger) -> Unit = { it.mergeVisits(listOf(v1, v2)) }
        val fileY: (Merger) -> Unit = { it.mergeVisits(listOf(v2, v1)) }
        db.import(fileX)
        assertEquals("SYNTH-1", db.visits.values.single().placeId)
        val y = db.import(fileY)
        assertEquals("나중에 가져온 파일의 먼저 나온 값으로 바뀐다", "SYNTH-2", db.visits.values.single().placeId)
        assertEquals(1L, y.visits.updated)
        val x2 = db.import(fileX)
        assertEquals("SYNTH-1", db.visits.values.single().placeId)
        assertEquals(1L, x2.visits.updated)
        // 같은 파일을 연달아 넣으면 안정이다(번갈아 바뀌는 것은 서로 다른 두 파일을 번갈아 넣을 때만)
        assertEquals(0L, db.import(fileX).visits.updated)
    }

    // ---- 규칙 5: 마지막 가져오기가 이긴다 ----

    @Test
    fun anOlderFileImportedLaterWinsForTheSameKey() {
        val db = InMemoryDb()
        db.import { it.mergeVisits(listOf(visit(placeId = "SYNTH-NEWER"))) }
        db.import { it.mergeVisits(listOf(visit(placeId = "SYNTH-OLDER"))) }
        assertEquals("SYNTH-OLDER", db.visits.values.single().placeId)
    }

    // ---- 파서와 한 줄로: 합성 표본 ----

    @Test
    fun theSinkAdapterFeedsAllThreeKinds() {
        val db = InMemoryDb()
        val m = db.import {
            val sink = it.asSink()
            sink.onVisits(listOf(visit())); sink.onActivities(listOf(activity())); sink.onPathPoints(listOf(point()))
        }
        assertEquals(3L, m.visits.new + m.activities.new + m.pathPoints.new)
    }

    @Test
    fun anUnexpectedMissingRowFailsWithoutLeakingValues() {
        val broken = object : MergeTable<Visit> {
            override fun insertIfAbsent(item: Visit, importId: String, nowMs: Long) = false
            override fun find(item: Visit): ExistingRow<Visit>? = null
            override fun touch(item: Visit, importId: String) = Unit
            override fun update(item: Visit, importId: String, nowMs: Long) = Unit
        }
        val m = Merger("i", broken, InMemoryTable<ActivityKey, Activity> { it.mergeKey() }, InMemoryTable<PathPointKey, PathPoint> { it.mergeKey() })
        try {
            m.mergeVisits(listOf(visit(placeId = "SYNTH-SECRET")))
            org.junit.Assert.fail("실패해야 한다")
        } catch (e: IllegalStateException) {
            assertFalse(e.message!!, e.message!!.contains("SYNTH-SECRET") || e.message!!.contains("375"))
        }
    }
}
