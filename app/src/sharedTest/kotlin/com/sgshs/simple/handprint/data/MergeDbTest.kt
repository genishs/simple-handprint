package com.sgshs.simple.handprint.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.merge.Merger
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportReader
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * 합치기(decisions.md 6절)를 **진짜 SQLite(Room, 메모리 DB)** 위에서 시험한다. 0.1-plan.md T5 완료 기준 그대로다.
 *
 * 이 소스는 두 곳에서 돈다(`app/build.gradle.kts` 의 `sourceSets`): JVM 단위 시험(Robolectric — CI 가 돌린다)과 에뮬레이터 계측 시험.
 * 합치기 **규칙** 자체는 `:core` 의 `MergerTest` 가 메모리 표로 따로 지킨다. 여기는 SQL(UNIQUE 색인, INSERT OR IGNORE, 조회·갱신,
 * rowid 순서, 트랜잭션)이 그 규칙대로 움직이는지 본다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class MergeDbTest {
    private lateinit var db: AppDatabase
    private val importNo = AtomicInteger()
    private var clockMs = 1_000L

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() {
        db.close()
    }

    private val t0 = 1_741_564_800_000L // 합성 시각(2025-03-10 00:00 UTC)
    private val hour = 3_600_000L

    private fun visit(
        start: Long = t0, end: Long = t0 + hour, level: Int = 0, placeId: String? = "SYNTH-A",
        lat: Int = 375_663_000, lng: Int = 1_269_779_000, prob: Double? = 0.9, startDate: Int = 20250310, endDate: Int = 20250310,
    ) = Visit(start, end, 540, 540, startDate, endDate, level, placeId, lat, lng, "HOME", prob, 0.8)

    private fun activity(start: Long = t0, end: Long = t0 + hour, distance: Double? = 1200.0, mode: String? = "WALKING") =
        Activity(start, end, 540, 540, 20250310, 20250310, 375_663_000, 1_269_779_000, 375_700_000, 1_270_000_000, distance, mode, 0.7, 0.6, null, null, null)

    private fun point(time: Long = t0, lat: Int = 375_663_000, lng: Int = 1_269_779_000, offset: Int = 540, date: Int = 20250310) =
        PathPoint(time, lat, lng, offset, date)

    /** 가져오기 하나 = 트랜잭션 하나. 새 import id 로 돌리고 [Merger] 를 돌려 준다(건수를 읽는다). */
    private fun import(body: (Merger) -> Unit): Merger =
        db.mergeImport("import-${importNo.incrementAndGet()}", clock = { clockMs++ }) { m -> body(m); m }

    // ---- 규칙 1·2: 같은 묶음을 두 번 → 새로 0·갱신 0, 전체 건수 불변 ----

    @Test
    fun theSameBatchTwiceIsNewZeroUpdatedZeroAndTotalsDoNotChange() {
        val vs = (0 until 5).map { visit(start = t0 + it * 2 * hour, end = t0 + it * 2 * hour + hour, placeId = "SYNTH-${it % 2}") }
        val acts = (0 until 4).map { activity(start = t0 + it * hour, end = t0 + (it + 1) * hour) }
        val pts = (0 until 30).map { point(time = t0 + it * 60_000L, lat = 375_663_000 + it) }
        val first = import { it.mergeVisits(vs); it.mergeActivities(acts); it.mergePathPoints(pts) }
        assertEquals(5L, first.visits.new); assertEquals(4L, first.activities.new); assertEquals(30L, first.pathPoints.new)
        val ids = db.visitDao().all().map { it.id }
        val places = db.placeDao().count()

        val second = import { it.mergeVisits(vs); it.mergeActivities(acts); it.mergePathPoints(pts) }
        assertEquals(0L, second.visits.new + second.visits.updated); assertEquals(5L, second.visits.unchanged)
        assertEquals(0L, second.activities.new + second.activities.updated); assertEquals(4L, second.activities.unchanged)
        assertEquals(0L, second.pathPoints.new + second.pathPoints.updated); assertEquals(30L, second.pathPoints.unchanged)
        assertEquals(5L, db.visitDao().count()); assertEquals(4L, db.activityDao().count()); assertEquals(30L, db.pathPointDao().count())
        assertEquals("id 그대로", ids, db.visitDao().all().map { it.id })
        assertEquals("장소 행도 늘지 않는다", places, db.placeDao().count())
        assertTrue(db.visitDao().all().all { it.lastImportId == "import-2" })
    }

    @Test
    fun realisticFractionsRoundTripSoTheyAreNeverSeenAsChanged() {
        val v = visit(prob = 0.1 + 0.2).copy(candidateProbability = 1.0 / 3.0)
        val a = activity(distance = 1234.56789)
        import { it.mergeVisits(listOf(v)); it.mergeActivities(listOf(a)) }
        val m = import { it.mergeVisits(listOf(v)); it.mergeActivities(listOf(a)) }
        assertEquals(1L, m.visits.unchanged); assertEquals(1L, m.activities.unchanged)
        assertEquals(0L, m.visits.updated + m.activities.updated)
    }

    // ---- 갱신: 값 하나를 바꿔 다시 넣으면 갱신 1, id 그대로 ----

    @Test
    fun aChangedValueIsUpdatedInPlaceWithTheSameId() {
        import { it.mergeVisits(listOf(visit(prob = 0.9))); it.mergeActivities(listOf(activity(distance = 10.0))); it.mergePathPoints(listOf(point(offset = 540, date = 20250310))) }
        val v0 = db.visitDao().all().single(); val a0 = db.activityDao().all().single()

        val m = import {
            it.mergeVisits(listOf(visit(prob = 0.2, placeId = "SYNTH-B")))
            it.mergeActivities(listOf(activity(distance = 99.0)))
            it.mergePathPoints(listOf(point(offset = 780, date = 20250311)))
        }
        assertEquals(1L, m.visits.updated); assertEquals(1L, m.activities.updated)
        // 경로 점은 키가 같으면 같은 점이다. 오프셋·날짜는 합친 뒤 다시 계산한다(PathDatesTest).
        assertEquals(0L, m.pathPoints.updated); assertEquals(1L, m.pathPoints.unchanged)
        val v1 = db.visitDao().all().single(); val a1 = db.activityDao().all().single()
        assertEquals(v0.id, v1.id); assertEquals(a0.id, a1.id)
        assertEquals(0.2, v1.probability!!, 0.0); assertEquals(99.0, a1.distanceMeters!!, 0.0)
        assertEquals(v0.createdAt, v1.createdAt); assertTrue(v1.updatedAt > v0.updatedAt)
        assertEquals(v0.firstImportId, v1.firstImportId); assertEquals("import-2", v1.lastImportId)
        assertEquals(540, db.pathPointDao().all().single().offsetMin)
        // 장소가 바뀌면 방문이 새 장소를 가리킨다
        val placeB = db.placeDao().all().single { it.googlePlaceId == "SYNTH-B" }
        assertEquals(placeB.id, v1.placeRef)
    }

    // ---- 같은 시작·끝의 hierarchyLevel 0/1 방문은 둘 다 ----

    @Test
    fun visitsWithTheSameStartAndEndButLevelZeroAndOneAreBothKept() {
        val m = import { it.mergeVisits(listOf(visit(level = 0), visit(level = 1, placeId = "SYNTH-B"))) }
        assertEquals(2L, m.visits.new)
        assertEquals(listOf(0, 1), db.visitDao().all().map { it.hierarchyLevel }.sorted())
        assertEquals(2L, import { it.mergeVisits(listOf(visit(level = 0), visit(level = 1, placeId = "SYNTH-B"))) }.visits.unchanged)
        assertEquals(2L, db.visitDao().count())
    }

    @Test
    fun aVisitWithoutALevelIsStoredAsMinusOneAndStaysOneRow() {
        repeat(3) { import { m -> m.mergeVisits(listOf(visit(level = Visit.NO_LEVEL))) } }
        val row = db.visitDao().all().single()
        assertEquals(-1, row.hierarchyLevel)
    }

    // ---- 파일 안 키 겹침: 먼저 나온 것만 들어가고, 다시 넣어도 새로 0·갱신 0 ----

    @Test
    fun inFileOverlapsKeepTheFirstOccurrenceAndSurviveReimport() {
        val v = visit(placeId = "SYNTH-FIRST")
        val a = activity()
        val file: (Merger) -> Unit = {
            it.mergeVisits(listOf(v, v.copy(placeId = "SYNTH-LATER"), v, v.copy(probability = 0.1))) // 중복 1, 충돌 2
            it.mergeActivities(listOf(a, a.copy(distanceMeters = 5.0), a)) // 중복 1, 충돌 1
            it.mergePathPoints(listOf(point(), point(), point(offset = 0, date = 20250309))) // 늘 중복 2
        }
        val first = import(file)
        assertEquals(1L, first.visits.new); assertEquals(1L, first.visits.inFileDup); assertEquals(2L, first.visits.keyConflict)
        assertEquals(1L, first.activities.new); assertEquals(1L, first.activities.inFileDup); assertEquals(1L, first.activities.keyConflict)
        assertEquals(1L, first.pathPoints.new); assertEquals(2L, first.pathPoints.inFileDup); assertEquals(0L, first.pathPoints.keyConflict)
        assertEquals(1L, db.visitDao().count()); assertEquals(1L, db.activityDao().count()); assertEquals(1L, db.pathPointDao().count())
        assertEquals("뒤의 것이 앞의 것을 덮어쓰지 않는다", 0.9, db.visitDao().all().single().probability!!, 0.0)
        assertEquals(1200.0, db.activityDao().all().single().distanceMeters!!, 0.0)
        assertEquals(540, db.pathPointDao().all().single().offsetMin)
        assertEquals("충돌한 기록의 장소는 만들어지지 않는다", listOf("SYNTH-FIRST"), db.placeDao().all().map { it.googlePlaceId })

        val second = import(file)
        for ((x, y) in listOf(first.visits to second.visits, first.activities to second.activities, first.pathPoints to second.pathPoints)) {
            assertEquals(0L, y.new); assertEquals(0L, y.updated); assertEquals(1L, y.unchanged)
            assertEquals(x.inFileDup, y.inFileDup); assertEquals(x.keyConflict, y.keyConflict)
        }
        assertEquals(listOf("SYNTH-FIRST"), db.placeDao().all().map { it.googlePlaceId })
    }

    @Test
    fun aParsedFileWithOverlapsGivesTheSameResultThroughTheRealParser() {
        fun seg(extra: String) = """{"startTime":"2025-03-10T09:00:00.000+09:00","endTime":"2025-03-10T10:00:00.000+09:00",$extra}"""
        fun vis(placeId: String, prob: String) =
            seg(""""visit":{"hierarchyLevel":0,"probability":$prob,"topCandidate":{"placeId":"$placeId","placeLocation":{"latLng":"37.5663°, 126.9779°"}}}""")
        val json = """{"semanticSegments":[${vis("SYNTHx", "0.9")},${vis("SYNTHx", "0.9")},${vis("SYNTHy", "0.1")}]}"""
        fun importJson(): Merger = import { m -> ExportReader().read(ByteArrayInputStream(json.toByteArray()), m.asSink()) }
        val first = importJson()
        assertEquals(1L, first.visits.new); assertEquals(1L, first.visits.inFileDup); assertEquals(1L, first.visits.keyConflict)
        val second = importJson()
        assertEquals(0L, second.visits.new + second.visits.updated)
        assertEquals(1L, second.visits.inFileDup); assertEquals(1L, second.visits.keyConflict)
        assertEquals("SYNTHx", db.placeDao().all().single().googlePlaceId)
    }

    // ---- 규칙 3: 지우지 않는다 ----

    @Test
    fun aSmallerFileLaterNeverRemovesExistingRecords() {
        val all = (0 until 8).map { visit(start = t0 + it * 2 * hour, end = t0 + it * 2 * hour + hour) }
        import { it.mergeVisits(all) }
        val m = import { it.mergeVisits(all.take(4)) }
        assertEquals(4L, m.visits.unchanged)
        assertEquals(8L, db.visitDao().count())
    }

    // ---- 규칙 4·A5: 지운 행은 되살리지 않는다 ----

    @Test
    fun aDeletedRowIsNotRevivedNorUpdatedAndStillGetsTheNewLastImportId() {
        import { it.mergeVisits(listOf(visit(prob = 0.9))); it.mergeActivities(listOf(activity(distance = 10.0))) }
        val v0 = db.visitDao().all().single(); val a0 = db.activityDao().all().single()
        db.visitDao().markDeleted(v0.id, 77L); db.activityDao().markDeleted(a0.id, 78L)

        val m = import { it.mergeVisits(listOf(visit(prob = 0.1, placeId = "SYNTH-NEW"))); it.mergeActivities(listOf(activity(distance = 99.0))) }
        assertEquals(1L, m.visits.unchanged); assertEquals(1L, m.activities.unchanged)
        assertEquals(0L, m.visits.new + m.visits.updated + m.activities.new + m.activities.updated)
        val v1 = db.visitDao().all().single(); val a1 = db.activityDao().all().single()
        assertEquals(77L, v1.deletedAt); assertEquals(78L, a1.deletedAt)
        assertEquals("값은 손대지 않는다", 0.9, v1.probability!!, 0.0); assertEquals(10.0, a1.distanceMeters!!, 0.0)
        assertEquals(v0.updatedAt, v1.updatedAt)
        assertEquals("lastImportId 는 고친다(A5)", "import-2", v1.lastImportId); assertEquals("import-2", a1.lastImportId)
        assertEquals("지운 행 때문에 새 장소를 만들지 않는다", listOf("SYNTH-A"), db.placeDao().all().map { it.googlePlaceId })
        // 하루 화면에는 지운 것이 나오지 않는다
        assertTrue(db.visitDao().onDate(20250310).isEmpty()); assertTrue(db.activityDao().onDate(20250310).isEmpty())
    }

    // ---- 경로 점 ----

    @Test
    fun pathPointsSameMinuteSameCoordinateIsOneRowDifferentCoordinateIsTwo() {
        val m = import { it.mergePathPoints(listOf(point(), point(), point(lat = 375_663_005))) }
        assertEquals(2L, m.pathPoints.new); assertEquals(1L, m.pathPoints.inFileDup)
        assertEquals(2L, db.pathPointDao().count())
    }

    @Test
    fun theDaysPathComesBackInFileOrderEvenWithinTheSameMinute() {
        // 같은 분(시각이 같다)의 점 다섯 개를 파일 순서(위도 5,3,4,1,2)대로 넣는다. ORDER BY timeUtcMs, rowid 가 그 순서를 지킨다.
        val sameMinute = listOf(5, 3, 4, 1, 2).map { point(lat = 375_000_000 + it) }
        val later = point(time = t0 + 60_000L, lat = 375_000_100)
        val earlier = point(time = t0 - 60_000L, lat = 375_000_200)
        import { it.mergePathPoints(listOf(later) + sameMinute + listOf(earlier)) } // 시각이 뒤섞여 들어와도 시각순
        val day = db.pathPointDao().onDate(20250310)
        assertEquals(listOf(375_000_200) + sameMinute.map { it.latE7 } + listOf(375_000_100), day.map { it.latE7 })
        // 다시 가져와도(변화 없음) 순서는 그대로다 — rowid 가 안 바뀐다
        import { it.mergePathPoints(listOf(later) + sameMinute + listOf(earlier)) }
        assertEquals(day, db.pathPointDao().onDate(20250310))
    }

    @Test
    fun pathOrderAcrossTwoFilesFollowsTheFirstImportNotTheLaterFile() {
        // A4(알려진 제약): 같은 분의 점 순서는 「처음 가져온 파일에 나온 순서」다. 나중 파일의 순서로 바뀌지 않는다.
        import { it.mergePathPoints(listOf(point(lat = 1), point(lat = 2))) }
        import { it.mergePathPoints(listOf(point(lat = 2), point(lat = 1), point(lat = 3))) }
        assertEquals(listOf(1, 2, 3), db.pathPointDao().onDate(20250310).map { it.latE7 })
    }

    // ---- 날짜 조회 ----

    @Test
    fun aVisitAcrossMidnightAppearsOnBothDaysAndTheOrderIsStable() {
        val across = visit(start = t0 + 14 * hour, end = t0 + 20 * hour, startDate = 20250310, endDate = 20250311, placeId = "SYNTH-X")
        val morning = visit(start = t0, end = t0 + hour, level = 1)
        val twin = visit(start = t0, end = t0 + hour, level = 0, placeId = "SYNTH-B")
        val nextDayOnly = visit(start = t0 + 30 * hour, end = t0 + 31 * hour, startDate = 20250311, endDate = 20250311)
        import { it.mergeVisits(listOf(across, morning, twin, nextDayOnly)) }
        assertEquals(listOf(0, 1, 0), db.visitDao().onDate(20250310).map { it.hierarchyLevel })
        assertEquals(listOf(t0, t0, t0 + 14 * hour), db.visitDao().onDate(20250310).map { it.startUtcMs })
        assertEquals(listOf(t0 + 14 * hour, t0 + 30 * hour), db.visitDao().onDate(20250311).map { it.startUtcMs })
        assertTrue(db.visitDao().onDate(20250312).isEmpty())
    }

    // ---- 장소 ----

    @Test
    fun visitsOfTheSamePlaceShareOneRowAndAVisitWithoutAPlaceHasNoReference() {
        import {
            it.mergeVisits(
                listOf(
                    visit(start = t0, end = t0 + hour, placeId = "SYNTH-A", lat = 1),
                    visit(start = t0 + 2 * hour, end = t0 + 3 * hour, placeId = "SYNTH-A", lat = 2),
                    visit(start = t0 + 4 * hour, end = t0 + 5 * hour, placeId = null),
                ),
            )
        }
        val places = db.placeDao().all()
        assertEquals(1, places.size)
        assertEquals("마지막으로 본 대표 좌표", 2, places.single().latE7)
        val refs = db.visitDao().all().map { it.placeRef }
        assertEquals(listOf(places.single().id, places.single().id, null), refs)
        // 장소 ID 가 없다가 생긴 것도 갱신(값이 다르다)
        val m = import { it.mergeVisits(listOf(visit(start = t0 + 4 * hour, end = t0 + 5 * hour, placeId = "SYNTH-C"))) }
        assertEquals(1L, m.visits.updated)
        assertNotNull(db.visitDao().all().last().placeRef)
    }

    // ---- 한 파일 = 한 트랜잭션 ----

    @Test
    fun anExceptionMidImportRollsEverythingBack() {
        import { it.mergeVisits(listOf(visit(start = t0 + 10 * hour, end = t0 + 11 * hour))) }
        val before = Triple(db.visitDao().count(), db.placeDao().count(), db.pathPointDao().count())
        try {
            import {
                it.mergeVisits((0 until 20).map { i -> visit(start = t0 + i * 2 * hour, end = t0 + i * 2 * hour + hour, placeId = "SYNTH-$i") })
                it.mergePathPoints((0 until 20).map { i -> point(time = t0 + i * 60_000L) })
                throw IllegalStateException("취소·실패")
            }
            fail("예외가 나와야 한다")
        } catch (e: IllegalStateException) {
            assertEquals("취소·실패", e.message)
        }
        assertEquals("기록 테이블 변화 0", before, Triple(db.visitDao().count(), db.placeDao().count(), db.pathPointDao().count()))
        assertEquals(0L, db.activityDao().count())
        // 그리고 같은 파일을 다시 넣으면 정상이다
        val m = import { it.mergeVisits((0 until 20).map { i -> visit(start = t0 + i * 2 * hour, end = t0 + i * 2 * hour + hour) }) }
        assertEquals(19L, m.visits.new); assertEquals(1L, m.visits.unchanged)
    }

    // ---- import_record · ownerId · 전부 지우기 ----

    @Test
    fun importRecordsAreStoredWithTheirCounts() {
        val rec = ImportRecordEntity(
            id = "import-x", startedAt = 5L, finishedAt = null, status = ImportStatus.DONE.name, sourceName = "synthetic.json", sizeBytes = 10L,
            sha256 = "00", formatKind = "DEVICE_EXPORT", rangeStartUtcMs = t0, rangeEndUtcMs = t0 + hour, visitsNew = 3, visitsKeyConflict = 1,
        )
        db.importRecordDao().insert(rec)
        assertEquals(rec, db.importRecordDao().get("import-x"))
        db.importRecordDao().update(rec.copy(finishedAt = 9L, pathPointsNew = 7))
        assertEquals(9L, db.importRecordDao().get("import-x")!!.finishedAt)
        assertEquals(7L, db.importRecordDao().get("import-x")!!.pathPointsNew)
        assertNull(db.importRecordDao().get("none"))
    }

    @Test
    fun ownerIdIsCreatedOnceAndWipingAllDataClearsEverythingIncludingIt() {
        val meta = MetaStore(db)
        val owner = meta.ownerId()
        assertEquals(owner, meta.ownerId())
        assertEquals(36, owner.length)
        assertEquals('7', owner[14])
        assertNotNull(meta.dbCreatedAt())

        import { it.mergeVisits(listOf(visit())); it.mergeActivities(listOf(activity())); it.mergePathPoints(listOf(point())) }
        db.importRecordDao().insert(ImportRecordEntity("r", 1L, null, ImportStatus.DONE.name, null, null, null, null, null, null))
        db.wipeAllData()
        assertEquals(0L, db.visitDao().count()); assertEquals(0L, db.activityDao().count()); assertEquals(0L, db.pathPointDao().count())
        assertTrue(db.placeDao().all().isEmpty()); assertTrue(db.importRecordDao().all().isEmpty())
        assertNull(db.metaDao().get(MetaStore.OWNER_ID))
        assertNotEquals("새로 설치한 것과 같다: 새 ownerId", owner, meta.ownerId())
        // 지운 뒤에도 가져오기가 정상이다
        assertEquals(1L, import { it.mergeVisits(listOf(visit())) }.visits.new)
    }

    @Test
    fun theUniqueIndexesAreWhatMakeTheKeys() {
        // 키 열 구성이 바뀌면(예: hierarchyLevel 이 빠지면) 위 시험이 깨진다. 여기서는 색인이 실제로 UNIQUE 인지 직접 본다.
        val c = db.openHelper.readableDatabase
        fun uniqueIndexColumns(table: String): Set<List<String>> {
            val result = HashSet<List<String>>()
            c.query("PRAGMA index_list(`$table`)").use { idx ->
                while (idx.moveToNext()) {
                    if (idx.getInt(idx.getColumnIndexOrThrow("unique")) == 1) {
                        val name = idx.getString(idx.getColumnIndexOrThrow("name"))
                        val cols = ArrayList<String>()
                        c.query("PRAGMA index_info(`$name`)").use { info -> while (info.moveToNext()) cols += info.getString(info.getColumnIndexOrThrow("name")) }
                        result += cols
                    }
                }
            }
            return result
        }
        assertTrue(listOf("startUtcMs", "endUtcMs", "hierarchyLevel") in uniqueIndexColumns("visit"))
        assertTrue(listOf("startUtcMs", "endUtcMs") in uniqueIndexColumns("activity"))
        assertTrue(listOf("timeUtcMs", "latE7", "lngE7") in uniqueIndexColumns("path_point"))
        assertTrue(listOf("googlePlaceId") in uniqueIndexColumns("place"))
        assertFalse("경로 점 표는 rowid 표다", c.query("SELECT sql FROM sqlite_master WHERE name = 'path_point'").use { it.moveToFirst(); it.getString(0).contains("WITHOUT ROWID") })
    }
}
