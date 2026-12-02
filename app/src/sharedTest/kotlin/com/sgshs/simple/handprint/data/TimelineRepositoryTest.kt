package com.sgshs.simple.handprint.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.synthBytes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 화면이 읽는 조회(0.1-plan.md T8): 홈 요약·달력의 기록 있는 날·하루 목록. 값은 전부 합성이다.
 * 달력 표시는 **시험 안에서 따로 쓴 기준 계산**(전체 행을 훑어 날짜를 펼친다)과 견준다.
 */
@RunWith(AndroidJUnit4::class)
class TimelineRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: TimelineRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        repo = TimelineRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private var seq = 0

    private fun visit(
        startDate: Int, endDate: Int = startDate, level: Int = 0, startMs: Long, endMs: Long = startMs + 3_600_000, type: String? = "UNKNOWN", deleted: Boolean = false,
        startOffset: Int = 540, endOffset: Int = 540,
    ) {
        db.visitDao().insertIgnore(
            VisitEntity(
                id = "v${seq++}", startUtcMs = startMs, endUtcMs = endMs, hierarchyLevel = level, startOffsetMin = startOffset, endOffsetMin = endOffset,
                startLocalDate = startDate, endLocalDate = endDate, placeRef = null, latE7 = 375_665_000, lngE7 = 1_269_780_000,
                semanticType = type, probability = null, candidateProbability = null, firstImportId = "i", lastImportId = "i",
                createdAt = 1, updatedAt = 1, deletedAt = if (deleted) 5L else null,
            ),
        )
    }

    private fun activity(startDate: Int, endDate: Int = startDate, startMs: Long, endMs: Long = startMs + 600_000, mode: String? = "WALKING", meters: Double? = 800.0) {
        db.activityDao().insertIgnore(
            ActivityEntity(
                id = "a${seq++}", startUtcMs = startMs, endUtcMs = endMs, startOffsetMin = 540, endOffsetMin = 540, startLocalDate = startDate, endLocalDate = endDate,
                startLatE7 = 375_665_000, startLngE7 = 1_269_780_000, endLatE7 = 375_700_000, endLngE7 = 1_269_900_000, distanceMeters = meters, mode = mode,
                modeProbability = null, probability = null, parkingLatE7 = null, parkingLngE7 = null, parkingUtcMs = null,
                firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 1,
            ),
        )
    }

    private fun point(date: Int, timeMs: Long, lat: Int = 375_665_000) {
        db.pathPointDao().insertIgnore(PathPointEntity(timeMs, lat, 1_269_780_000, 540, date, "i"))
    }

    @Test
    fun anEmptyDatabaseHasAnEmptyOverviewAndNoMarks() {
        val o = repo.overviewBlocking()
        assertTrue(o.isEmpty)
        assertNull(o.firstDate)
        assertNull(o.lastDate)
        assertNull(o.lastImport)
        assertTrue(repo.monthMarksBlocking(2025, 3).isEmpty())
        val d = repo.dayBlocking(20250301)
        assertTrue(d.items.isEmpty())
        assertEquals(0L, d.pathPointCount)
    }

    @Test
    fun theOverviewCountsVisibleRowsAndFindsTheFirstAndLastDateAcrossAllThreeTables() {
        visit(20250305, startMs = 1_000)
        visit(20250306, startMs = 2_000, deleted = true) // 지운 방문은 세지 않는다
        activity(20250302, startMs = 3_000) // 가장 이른 날은 이동
        point(20250310, 4_000) // 가장 늦은 날은 경로 점
        val o = repo.overviewBlocking()
        assertEquals(1L, o.visits)
        assertEquals(1L, o.activities)
        assertEquals(1L, o.pathPoints)
        assertEquals(20250302, o.firstDate)
        assertEquals(20250310, o.lastDate)
        assertFalse(o.isEmpty)
    }

    @Test
    fun deletedRowsDoNotStretchTheOverviewPeriod() {
        visit(20240101, startMs = 1, deleted = true)
        visit(20250305, startMs = 2)
        val o = repo.overviewBlocking()
        assertEquals(20250305, o.firstDate)
        assertEquals(20250305, o.lastDate)
    }

    @Test
    fun marksCoverTheDaysAMultiDayItemSpansAndNotTheDeletedOnes() {
        visit(20250228, 20250302, startMs = 10) // 2월 28일 ~ 3월 2일(걸친 구간)
        visit(20250310, startMs = 20)
        visit(20250311, startMs = 30, deleted = true)
        activity(20250315, 20250316, startMs = 40) // 자정을 넘긴 이동
        point(20250320, 50)
        assertEquals(setOf(20250301, 20250302, 20250310, 20250315, 20250316, 20250320), repo.monthMarksBlocking(2025, 3))
        assertEquals("2월에는 걸친 앞쪽만", setOf(20250228), repo.monthMarksBlocking(2025, 2))
        assertTrue("기록이 없는 달", repo.monthMarksBlocking(2025, 4).isEmpty())
    }

    @Test
    fun aVisitCoveringAWholeMonthMarksEveryDayOfItAndNothingOutsideIt() {
        visit(20250125, 20250305, startMs = 10) // 2월 전체를 덮는 방문
        assertEquals((1..28).map { 20250200 + it }.toSet(), repo.monthMarksBlocking(2025, 2))
    }

    @Test
    fun marksOfAnImportedSyntheticFileEqualAnIndependentExpansionOfEveryRow() {
        val env = ImportEnv(ApplicationProvider.getApplicationContext<Context>())
        try {
            val (bytes, _) = synthBytes(SyntheticConfig(days = 20))
            assertTrue(env.importAndWait(BytesSource(bytes)) is ImportOutcome.Done)
            val r = TimelineRepository(env.db)
            // 기준 계산: 전체 행에서 날짜를 펼친다
            val all = HashSet<Int>()
            fun addRange(s: Int, e: Int) {
                var d = s
                while (d <= e) {
                    all += d
                    d = com.sgshs.simple.handprint.ui.DisplayFormat.addDays(d, 1)
                }
            }
            env.db.visitDao().all().filter { it.deletedAt == null }.forEach { addRange(it.startLocalDate, it.endLocalDate) }
            env.db.activityDao().all().filter { it.deletedAt == null }.forEach { addRange(it.startLocalDate, it.endLocalDate) }
            env.db.pathPointDao().all().forEach { all += it.localDate }
            assertTrue(all.isNotEmpty())
            val months = all.map { it / 100 }.toSortedSet()
            val union = HashSet<Int>()
            for (ym in months) {
                val marks = r.monthMarksBlocking(ym / 100, ym % 100)
                assertEquals("달 $ym 의 표시", all.filter { it / 100 == ym }.toSet(), marks)
                union += marks
            }
            assertEquals(all, union)
            val o = r.overviewBlocking()
            assertEquals(all.min(), o.firstDate)
            assertEquals(all.max(), o.lastDate)
            assertEquals(env.db.visitDao().count(), o.visits)
            assertEquals(env.db.activityDao().count(), o.activities)
            assertEquals(env.db.pathPointDao().count(), o.pathPoints)
            assertEquals("마지막 가져오기를 알려 준다", env.db.importRecordDao().all().single().id, o.lastImport!!.id)
        } finally {
            env.close()
        }
    }

    @Test
    fun aDayListsVisitsAndActivitiesInTimeOrderWithBothHierarchyLevelsOfAnOverlappingVisit() {
        val t = 1_740_000_000_000L // 합성 시각
        visit(20250305, level = 1, startMs = t, endMs = t + 3_600_000, type = "INFERRED_WORK")
        visit(20250305, level = 0, startMs = t, endMs = t + 3_600_000, type = "WORK") // 같은 시각의 겹친 방문(인수 기준 8)
        activity(20250305, startMs = t + 3_600_000, endMs = t + 4_200_000, mode = "IN_SUBWAY", meters = 5200.0)
        visit(20250305, level = -1, startMs = t + 5_000_000, endMs = t + 6_000_000, type = null)
        activity(20250304, startMs = t - 9_000_000) // 다른 날
        point(20250305, t + 10)
        point(20250305, t + 20)
        point(20250306, t + 30)

        val d = repo.dayBlocking(20250305)
        assertEquals(listOf("방문0", "방문1", "이동", "방문-1"), d.items.map {
            when (it) {
                is VisitItem -> "방문${it.hierarchyLevel}"
                is ActivityItem -> "이동"
            }
        })
        assertEquals("겹친 방문 둘 다 있다(계층 0 이 먼저)", listOf("WORK", "INFERRED_WORK"), d.items.filterIsInstance<VisitItem>().take(2).map { it.semanticType })
        assertEquals(3, d.visitCount)
        assertEquals(1, d.activityCount)
        assertEquals("그날 경로 점 수", 2L, d.pathPointCount)
        assertEquals(5200.0, (d.items[2] as ActivityItem).distanceMeters!!, 0.0)
        // 모델에는 좌표·장소 ID 가 없고 문자열 형태에도 값이 없다
        assertFalse(d.items.any { it.toString().contains("375") })
        assertEquals("DayData(items=4, pathPoints=2)", d.toString())
    }

    @Test
    fun aMidnightCrossingItemAppearsOnBothDaysWithItsOwnLocalDates() {
        visit(20250305, 20250306, startMs = 100, endMs = 100 + 8 * 3_600_000, startOffset = 540, endOffset = 540)
        val d5 = repo.dayBlocking(20250305).items.single() as VisitItem
        val d6 = repo.dayBlocking(20250306).items.single() as VisitItem
        assertEquals(20250305, d5.startLocalDate)
        assertEquals(20250306, d5.endLocalDate)
        assertEquals(d5, d6)
        assertTrue(repo.dayBlocking(20250307).items.isEmpty())
        assertTrue(repo.dayBlocking(20250304).items.isEmpty())
    }

    @Test
    fun aDifferentTimeZoneItemKeepsItsOwnOffsetForDisplay() {
        // 다른 시간대(UTC-5)에서 찍힌 방문: 현지 날짜·오프셋이 기록 자신의 값이다
        visit(20250305, startMs = 1_741_190_400_000, endMs = 1_741_194_000_000, startOffset = -300, endOffset = -300)
        val v = repo.dayBlocking(20250305).items.single() as VisitItem
        assertEquals(-300, v.startOffsetMin)
        assertEquals(-300, v.endOffsetMin)
    }

    @Test
    fun deletedRowsNeverAppearInADay() {
        visit(20250305, startMs = 1, deleted = true)
        assertTrue(repo.dayBlocking(20250305).items.isEmpty())
    }
}
