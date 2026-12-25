package com.sgshs.simple.handprint

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.data.ActivityEntity
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.PathPointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 앱을 시작할 때 저장된 경로 점의 날짜를 한 번 고친다(decisions.md 7절). 값은 전부 합성이다. */
@RunWith(AndroidJUnit4::class)
class PathDatesStartupTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val db: AppDatabase get() = app.database

    @Before
    fun waitForTheStartupOfThisProcess() {
        runBlocking { app.pathDatesJob!!.join() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** 앱의 DB 는 메인 스레드(시험 스레드)에서 못 읽는다. */
    private fun <T> io(block: () -> T): T = runBlocking(Dispatchers.IO) { block() }

    private fun point() = io { db.pathPointDao().all().single() }

    /** +9 → -5 비행 중의 점이 도착지 오프셋으로 저장돼 있고(0.1), 표시가 없는 DB. */
    private fun makeItLookLikeVersion01(): Unit = io {
        val t = 1_741_564_800_000L
        db.activityDao().insertIgnore(
            ActivityEntity(
                id = "a", startUtcMs = t, endUtcMs = t + 36_000_000L, startOffsetMin = 540, endOffsetMin = -300,
                startLocalDate = 20250310, endLocalDate = 20250310, startLatE7 = 1, startLngE7 = 2, endLatE7 = 3, endLngE7 = 4,
                distanceMeters = null, mode = "FLYING", modeProbability = null, probability = null,
                parkingLatE7 = null, parkingLngE7 = null, parkingUtcMs = null, firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 1,
            ),
        )
        db.pathPointDao().insertIgnore(PathPointEntity(t, 1, 2, -300, 20250309, "i"))
        forgetTheRule()
    }

    private fun forgetTheRule() = sql("DELETE FROM meta WHERE `key` = 'pathOffsetRule'")

    private fun sql(statement: String) = io { db.openHelper.writableDatabase.execSQL(statement) }

    private fun rule() = io { MetaStore(db).pathOffsetRule() }

    @Test
    fun aStartWithoutAnyPointWritesNothingSoAWipedDatabaseStaysEmpty() {
        io { app.fixStoredPathDates() }
        assertEquals(0L, io { db.metaDao().count() })
        assertEquals(0, app.dataVersion.value)
    }

    @Test
    fun startingTheAppFixesTheStoredDatesAndTellsTheScreensToReload() {
        makeItLookLikeVersion01()
        val version = app.dataVersion.value

        app.onCreate()
        runBlocking { app.pathDatesJob!!.join() }

        assertEquals(20250310, point().localDate)
        assertEquals(540, point().offsetMin)
        assertEquals("2", rule())
        assertEquals(version + 1, app.dataVersion.value)

        io { app.fixStoredPathDates() }
        assertEquals("두 번째는 화면도 건드리지 않는다", version + 1, app.dataVersion.value)
    }

    @Test
    fun aFailingRecalculationDoesNotCrashTheAppAndIsTriedAgainNextTime() {
        makeItLookLikeVersion01()
        // 쓰기가 실패하는 DB(공간 부족 등을 흉내 낸다).
        sql("CREATE TRIGGER fail_dates BEFORE UPDATE ON path_point BEGIN SELECT RAISE(ABORT, 'x'); END")
        val version = app.dataVersion.value

        io { app.fixStoredPathDates() }

        assertNull(rule())
        assertEquals(20250309, point().localDate)
        assertEquals(version, app.dataVersion.value)

        sql("DROP TRIGGER fail_dates")
        io { app.fixStoredPathDates() }
        assertEquals("2", rule())
        assertEquals(20250310, point().localDate)
    }
}
