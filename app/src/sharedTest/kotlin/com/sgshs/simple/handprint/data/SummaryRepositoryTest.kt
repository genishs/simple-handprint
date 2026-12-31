package com.sgshs.simple.handprint.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.summary.Summarizer
import com.sgshs.simple.handprint.core.summary.SummaryActivity
import com.sgshs.simple.handprint.core.summary.SummaryInput
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.core.summary.SummaryVisit
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 요약 읽기(0.3-plan.md T2). 진짜 SQLite(Robolectric·에뮬레이터)에서 돈다. 값은 전부 합성이다. */
@RunWith(AndroidJUnit4::class)
class SummaryRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(FILE_DB)
    }

    private var seq = 0

    private fun repo(of: AppDatabase = db, checkpoint: () -> Unit = {}) = SummaryRepository(of, checkpoint = checkpoint)

    private fun summary(period: SummaryPeriod, of: AppDatabase = db) = runBlocking { repo(of).summary(period) }

    private fun place(key: String, period: SummaryPeriod = SummaryPeriod.All, of: AppDatabase = db) = runBlocking { repo(of).place(key, period) }

    // ---- 행 만들기: 현지 시각 글자 → 순간과 현지 날짜 ----

    private fun utc(local: String, offsetMin: Int) = LocalDateTime.parse(local).toEpochSecond(ZoneOffset.ofTotalSeconds(offsetMin * 60)) * 1000

    private fun date(local: String) = local.substring(0, 10).replace("-", "").toInt()

    private fun addPlace(id: String, label: String? = null, into: AppDatabase = db) {
        into.placeDao().insertIgnore(PlaceEntity(id, "google-$id", 375_665_000, 1_269_780_000, userLabel = label, createdAt = 1, updatedAt = 1))
    }

    private fun visit(
        start: String, end: String, place: String? = null, level: Int = 0, type: String? = "UNKNOWN", deleted: Boolean = false,
        offset: Int = 540, endOffset: Int = offset, into: AppDatabase = db,
    ) {
        into.visitDao().insertIgnore(
            VisitEntity(
                id = "v${seq++}", startUtcMs = utc(start, offset), endUtcMs = utc(end, endOffset), hierarchyLevel = level,
                startOffsetMin = offset, endOffsetMin = endOffset, startLocalDate = date(start), endLocalDate = date(end), placeRef = place,
                latE7 = 375_665_000, lngE7 = 1_269_780_000, semanticType = type, probability = null, candidateProbability = null,
                firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 1, deletedAt = if (deleted) 5L else null,
            ),
        )
    }

    private fun ride(
        start: String, end: String, meters: Double? = 1000.0, mode: String? = "WALKING", deleted: Boolean = false,
        offset: Int = 540, endOffset: Int = offset, into: AppDatabase = db,
    ) {
        into.activityDao().insertIgnore(
            ActivityEntity(
                id = "a${seq++}", startUtcMs = utc(start, offset), endUtcMs = utc(end, endOffset), startOffsetMin = offset, endOffsetMin = endOffset,
                startLocalDate = date(start), endLocalDate = date(end), startLatE7 = 375_665_000, startLngE7 = 1_269_780_000,
                endLatE7 = 375_700_000, endLngE7 = 1_269_900_000, distanceMeters = meters, mode = mode, modeProbability = null,
                probability = null, parkingLatE7 = null, parkingLngE7 = null, parkingUtcMs = null, firstImportId = "i", lastImportId = "i",
                createdAt = 1, updatedAt = 1, deletedAt = if (deleted) 5L else null,
            ),
        )
    }

    private fun point(day: String, into: AppDatabase = db) {
        into.pathPointDao().insertIgnore(PathPointEntity(utc("${day}T12:00", 540) + seq++, 375_665_000, 1_269_780_000, 540, date(day), "i"))
    }

    /** 조회를 거치지 않고 전체 행으로 만든 입력(기준). */
    private fun everything(of: AppDatabase) = SummaryInput(
        of.visitDao().all().map {
            SummaryVisit(it.startUtcMs, it.endUtcMs, it.startOffsetMin, it.startLocalDate, it.endLocalDate, it.hierarchyLevel, it.placeRef, it.deletedAt != null)
        },
        of.activityDao().all().map {
            SummaryActivity(it.startUtcMs, it.endUtcMs, it.startLocalDate, it.endLocalDate, it.distanceMeters, it.mode, it.deletedAt != null)
        },
        of.pathPointDao().all().map { it.localDate },
    )

    private fun months(first: Int, last: Int): List<SummaryPeriod.Month> = buildList {
        var y = first / 10_000
        var m = first / 100 % 100
        while (y * 100 + m <= last / 100) {
            add(SummaryPeriod.Month(y, m))
            if (++m > 12) {
                m = 1
                y++
            }
        }
    }

    /**
     * 모든 달·해·전체에서: 요약이 전체 행으로 계산한 것과 같고, 날이 달력 표시와 같고, 자주 간 곳의 장소 화면 숫자가 요약과 같다.
     * 견준 달의 수를 돌려준다.
     */
    private fun checkAgainstCalendarAndFullRows(of: AppDatabase): Int {
        val timeline = TimelineRepository(of)
        val o = timeline.overviewBlocking()
        val all = everything(of)
        val months = months(o.firstDate!!, o.lastDate!!)
        val periods = months + months.map { it.year }.distinct().map { SummaryPeriod.Year(it) } + SummaryPeriod.All
        for (period in periods) {
            val at = "${period.from}~${period.to}"
            val data = summary(period, of)
            assertEquals(at, Summarizer.summarize(all, period), data.summary)
            assertEquals("$at 상위 곳", data.summary.places.take(10).map { it.placeKey }, data.topPlaces.map { it.placeKey })
            for (top in data.topPlaces.take(3)) {
                val page = place(top.placeKey, period, of)!!
                assertEquals("$at 장소의 날", top.days, page.days.size)
                assertEquals("$at 장소의 머문 시간", top.stayMs, page.stayMs)
                assertEquals("$at 마지막 날", top.lastDate, page.days.first())
                assertEquals("$at 이름", top.userLabel to top.semanticType, page.userLabel to page.semanticType)
            }
        }
        val repository = repo(of)
        for (month in months) {
            val marks = timeline.monthMarksBlocking(month.year, month.month)
            assertEquals("달력 ${month.from}", marks, Summarizer.recordDays(repository.read(month), month).toSet())
            assertEquals("달력 날 수 ${month.from}", marks.size, summary(month, of).summary.recordDays)
        }
        for (year in months.map { it.year }.distinct()) {
            assertEquals(
                "해의 달별 날 $year",
                (1..12).map { timeline.monthMarksBlocking(year, it).size },
                summary(SummaryPeriod.Year(year), of).monthDays,
            )
        }
        return months.size
    }

    // ---- 빈 DB ----

    @Test
    fun anEmptyDatabaseGivesAnEmptySummaryAndNoPlace() {
        for (period in listOf(SummaryPeriod.Month(2025, 3), SummaryPeriod.Year(2025), SummaryPeriod.All)) {
            val data = summary(period)
            assertEquals(0, data.summary.recordDays)
            assertEquals(0, data.summary.placeCount)
            assertTrue(data.topPlaces.isEmpty())
            assertEquals(if (period is SummaryPeriod.Year) List(12) { 0 } else emptyList<Int>(), data.monthDays)
        }
        assertNull(place("none"))
    }

    // ---- 지운 기록·장소 없는 방문·이름 ----

    @Test
    fun deletedRecordsAreNotReadAndVisitsWithoutAPlaceAreCountedApart() {
        addPlace("p")
        visit("2025-03-01T10:00", "2025-03-01T11:00", place = "p")
        visit("2025-03-02T10:00", "2025-03-02T11:00", place = "p", deleted = true)
        visit("2025-03-03T10:00", "2025-03-03T11:00")
        visit("2025-03-04T10:00", "2025-03-04T11:00", deleted = true)
        ride("2025-03-05T10:00", "2025-03-05T11:00", deleted = true)
        ride("2025-03-06T10:00", "2025-03-06T11:00", meters = 70.0)
        val data = summary(SummaryPeriod.Month(2025, 3))
        assertEquals(3, data.summary.recordDays)
        assertEquals(1, data.summary.unknownPlaceVisits)
        assertEquals(70L, data.summary.distanceMeters)
        assertEquals(listOf(1), data.topPlaces.map { it.days })
        assertEquals(listOf(20250301), place("p")!!.days.toList())
        assertEquals(data.summary, summary(SummaryPeriod.All).summary)
    }

    @Test
    fun theNameComesFromTheUserLabelAndTheLatestHomeOrWorkMark() {
        addPlace("named", "단골 카페")
        addPlace("home")
        addPlace("plain")
        visit("2025-01-01T10:00", "2025-01-01T11:00", place = "home", type = "INFERRED_HOME")
        visit("2025-02-01T10:00", "2025-02-01T11:00", place = "home", type = "HOME")
        visit("2025-02-02T10:00", "2025-02-02T11:00", place = "home", type = "UNKNOWN")
        visit("2025-02-03T10:00", "2025-02-03T11:00", place = "home", type = "WORK", deleted = true)
        visit("2025-02-04T10:00", "2025-02-04T11:00", place = "named", type = "SEARCHED_ADDRESS")
        visit("2025-02-05T10:00", "2025-02-05T11:00", place = "plain", type = null)
        val top = summary(SummaryPeriod.All).topPlaces.associateBy { it.placeKey }
        assertEquals(null to "HOME", top.getValue("home").run { userLabel to semanticType })
        assertEquals("단골 카페" to null, top.getValue("named").run { userLabel to semanticType })
        assertEquals(null to null, top.getValue("plain").run { userLabel to semanticType })
        // 이름은 기간과 상관없는 장소의 것이다.
        assertEquals("HOME", summary(SummaryPeriod.Month(2025, 1)).topPlaces.single().semanticType)
    }

    @Test
    fun onlyTheTopTenPlacesAreNamedAndTheCountIsOfAllPlaces() {
        for (i in 1..13) {
            addPlace("p$i", "이름 $i")
            visit("2025-03-%02dT10:00".format(i), "2025-03-%02dT11:00".format(i), place = "p$i")
        }
        val data = summary(SummaryPeriod.Month(2025, 3))
        assertEquals(13, data.summary.placeCount)
        assertEquals((13 downTo 4).map { "p$it" }, data.topPlaces.map { it.placeKey })
        assertEquals("이름 13", data.topPlaces.first().userLabel)
    }

    @Test
    fun aPlacePageHidesSmallVisitsCoveredByABigVisitOfAnotherPlace() {
        addPlace("mall")
        addPlace("shop")
        visit("2025-03-01T10:00", "2025-03-01T14:00", place = "mall")
        visit("2025-03-01T11:00", "2025-03-01T12:00", place = "shop", level = 1)
        visit("2025-05-02T11:00", "2025-05-02T12:00", place = "shop", level = 1)
        val data = summary(SummaryPeriod.All)
        assertEquals(mapOf("mall" to 1, "shop" to 1), data.topPlaces.associate { it.placeKey to it.days })
        val page = place("shop")!!
        assertEquals(listOf(20250502), page.days.toList())
        assertEquals(3_600_000L, page.stayMs)
        assertTrue(place("shop", SummaryPeriod.Month(2025, 3))!!.days.isEmpty())
    }

    // ---- 달력·전체 행과의 대조 ----

    @Test
    fun theReadRangeDoesNotChangeTheNumbersAtTheEdges() {
        addPlace("big")
        addPlace("small")
        // 3월 1일의 작은 방문을, 2월 날짜만 가진 큰 방문이 덮는다(오프셋이 다르다).
        visit("2025-02-28T08:00", "2025-02-28T12:00", place = "big", offset = -720)
        visit("2025-03-01T11:00", "2025-03-01T12:00", place = "small", level = 1, offset = 840)
        // 3월에 시작한 이동을 2월에 시작한 이동이 감싼다.
        ride("2025-02-27T00:00", "2025-03-01T02:00", meters = 500.0)
        ride("2025-03-01T00:30", "2025-03-01T01:00", meters = 70.0)
        val march = summary(SummaryPeriod.Month(2025, 3)).summary
        assertEquals(0L, march.distanceMeters)
        assertTrue(march.places.isEmpty())
        checkAgainstCalendarAndFullRows(db)
    }

    @Test
    fun everyMonthAgreesWithTheCalendarAndWithTheFullRows() {
        val env = ImportEnv(context)
        try {
            val (bytes, _) = synthBytes(SyntheticConfig(days = 100, tripEveryDays = 15, longStayEveryEpisodes = 20))
            assertTrue(env.importAndWait(BytesSource(bytes)) is ImportOutcome.Done)
            val target = env.db
            // 지운 기록, 날짜변경선, 여러 달에 걸친 구간, 경로 점만 있는 날, 장소 없는 방문.
            addPlace("extra", "지어낸 곳", into = target)
            visit("2024-11-20T10:00", "2025-02-10T11:00", place = "extra", into = target)
            visit("2024-09-01T10:00", "2024-09-01T11:00", place = "extra", deleted = true, into = target)
            visit("2024-10-05T10:00", "2024-10-05T11:00", place = "extra", into = target)
            ride("2025-08-01T00:30", "2025-07-31T03:00", offset = 720, endOffset = -600, into = target)
            ride("2025-09-15T10:00", "2025-09-15T11:00", deleted = true, into = target)
            visit("2025-10-31T23:00", "2025-11-01T01:00", into = target)
            point("2025-12-24", into = target)
            assertTrue(checkAgainstCalendarAndFullRows(target) >= 12)
        } finally {
            env.close()
        }
    }

    // ---- 같은 시점·취소 ----

    private fun fileDb(): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, FILE_DB)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).allowMainThreadQueries().build()

    private fun seed(target: AppDatabase) {
        addPlace("p", into = target)
        visit("2025-03-01T10:00", "2025-03-01T11:00", place = "p", into = target)
        ride("2025-03-01T12:00", "2025-03-01T13:00", meters = 100.0, into = target)
        point("2025-03-01", into = target)
    }

    private fun writeMore(target: AppDatabase) {
        visit("2025-03-02T10:00", "2025-03-02T11:00", place = "p", into = target)
        ride("2025-03-02T12:00", "2025-03-02T13:00", meters = 900.0, into = target)
        point("2025-03-03", into = target)
    }

    @Test
    fun aWriteCommittedWhileReadingDoesNotChangeThatSummary() {
        val file = fileDb()
        try {
            seed(file)
            var checks = 0
            var committed = false
            val reader = repo(file) {
                // 두 번째 자리 = 방문을 다 읽은 뒤. 이동과 경로 점은 아직이다.
                if (++checks == 2) {
                    val writer = thread { file.runInTransaction { writeMore(file) } }
                    writer.join(10_000)
                    committed = !writer.isAlive
                }
            }
            val data = runBlocking { reader.summary(SummaryPeriod.Month(2025, 3)) }
            assertTrue("읽는 동안 쓰기가 막히지 않는다", committed)
            assertEquals(1, data.summary.recordDays)
            assertEquals(100L, data.summary.distanceMeters)
            val after = summary(SummaryPeriod.Month(2025, 3), file)
            assertEquals(3, after.summary.recordDays)
            assertEquals(1000L, after.summary.distanceMeters)
        } finally {
            file.close()
        }
    }

    @Test
    fun aSummaryDoesNotWaitForAnImportThatIsStillWriting() {
        val file = fileDb()
        try {
            seed(file)
            val written = CountDownLatch(1)
            val release = CountDownLatch(1)
            val writer = thread {
                file.runInTransaction {
                    writeMore(file)
                    written.countDown()
                    release.await(30, TimeUnit.SECONDS)
                }
            }
            assertTrue(written.await(10, TimeUnit.SECONDS))
            var result: SummaryData? = null
            var page: PlaceData? = null
            val reader = thread {
                result = summary(SummaryPeriod.All, file)
                page = place("p", of = file)
            }
            reader.join(10_000)
            val finished = !reader.isAlive
            release.countDown()
            writer.join(10_000)
            reader.join(10_000)
            assertTrue("쓰는 트랜잭션을 기다리지 않는다", finished)
            assertEquals(1, result!!.summary.recordDays)
            assertEquals(listOf(20250301), page!!.days.toList())
        } finally {
            file.close()
        }
    }

    @Test
    fun cancellingStopsTheReadAndReleasesTheTransaction() {
        val file = fileDb()
        try {
            seed(file)
            var checks = 0
            val job = Job()
            val reader = repo(file) { if (++checks == 1) job.cancel() }
            var cancelled = false
            runBlocking {
                val result = async(job + Dispatchers.Default) { reader.summary(SummaryPeriod.All) }
                try {
                    result.await()
                } catch (_: CancellationException) {
                    cancelled = true
                }
            }
            assertTrue(cancelled)
            assertEquals("첫 자리에서 멈춘다", 1, checks)
            assertFalse(file.openHelper.writableDatabase.inTransaction())
            writeMore(file)
            assertEquals(3, summary(SummaryPeriod.All, file).summary.recordDays)
        } finally {
            file.close()
        }
    }

    // ---- 스키마·색인 ----

    @Test
    fun theSchemaIdentityHashIsUnchanged() {
        val hash = db.openHelper.writableDatabase.query("SELECT identity_hash FROM room_master_table").use {
            it.moveToFirst()
            it.getString(0)
        }
        assertEquals("51d54dc37a56ce9f5f0ac36ccb303f48", hash)
    }

    private fun plan(sql: String): String {
        val literal = sql.replace(":from", "20250301").replace(":to", "20250331").replace(":placeRef", "'x'").replace(":id", "'x'")
        return db.openHelper.writableDatabase.query("EXPLAIN QUERY PLAN $literal").use {
            buildString { while (it.moveToNext()) appendLine(it.getString(it.getColumnIndexOrThrow("detail"))) }
        }
    }

    @Test
    fun theQueriesUseTheIndexes() {
        for ((sql, table) in listOf(SUMMARY_VISITS_IN to "visit", SUMMARY_ACTIVITIES_IN to "activity")) {
            val plan = plan(sql)
            assertTrue("$table 날짜 색인:\n$plan", "index_${table}_startLocalDate" in plan || "index_${table}_endLocalDate" in plan)
            assertFalse("$table 전체 훑기:\n$plan", Regex("SCAN (TABLE )?$table\\b").containsMatchIn(plan))
        }
        assertTrue(plan(SUMMARY_PATH_DATES_IN), "index_path_point_localDate" in plan(SUMMARY_PATH_DATES_IN))
        assertTrue(plan(SUMMARY_VISITS_OF_PLACE), "index_visit_placeRef" in plan(SUMMARY_VISITS_OF_PLACE))
        assertTrue(plan(SUMMARY_PLACE_TYPE), "index_visit_placeRef" in plan(SUMMARY_PLACE_TYPE))
        val big = plan(SUMMARY_BIG_VISITS_IN)
        assertTrue(big, "index_visit_" in big)
    }

    @Test
    fun theQueriesReadNoCoordinatesAndNoGooglePlaceId() {
        val all = listOf(
            SUMMARY_VISITS_IN, SUMMARY_VISITS_ALL, SUMMARY_ACTIVITIES_IN, SUMMARY_ACTIVITIES_ALL, SUMMARY_PATH_DATES_IN,
            SUMMARY_PATH_DATES_ALL, SUMMARY_VISITS_OF_PLACE, SUMMARY_BIG_VISITS_IN, SUMMARY_PLACE_TYPE, SUMMARY_PLACE_LABEL,
        )
        for (sql in all) {
            assertFalse(sql, "*" in sql)
            assertTrue(sql, listOf("latE7", "lngE7", "LatE7", "LngE7", "googlePlaceId").none { it in sql })
        }
    }

    private companion object {
        const val FILE_DB = "summary-test.db"
    }
}
