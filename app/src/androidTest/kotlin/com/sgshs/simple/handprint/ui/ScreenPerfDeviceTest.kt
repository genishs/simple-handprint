package com.sgshs.simple.handprint.ui

import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.ImportRunner
import com.sgshs.simple.handprint.importer.OriginalCopies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedOutputStream
import java.io.File

/**
 * **오래 쓴 계정 규모의 합성 DB 에서 달력 월 이동과 하루 열기가 빠른가**(0.1-plan.md T8 완료 기준). 평소 계측 시험에서는 건너뛴다 — 켜는 법:
 *
 *     adb shell am instrument -w -e perf 1 [-e sizeMb 150] -e class com.sgshs.simple.handprint.ui.ScreenPerfDeviceTest \
 *         com.sgshs.simple.handprint.test/androidx.test.runner.AndroidJUnitRunner
 *
 * 합성 150MB 파일을 기기 안에서 만들어 **파일 DB** 에 가져온 뒤(수만 건 방문·수십만 경로 점) 둘을 잰다. 각각 10번 돌린 중앙값으로 판정한다.
 * ① DAO 조회(달력 월 표시 한 달치·하루 한 날치)를 직접 재어 100ms 이하.
 * ② Compose UI: **누르기에서 화면의 데이터가 다 보일 때까지**(달력은 그 달의 기록 표시가 눌러질 때, 하루는 목록이 그려질 때)를 재어 0.5초 이하.
 *    데이터 읽기가 IO 스레드에서 돌아 `waitForIdle()` 만으로는 읽기 끝을 모르므로, 화면에 데이터가 나타나는 것을 기다리는 `waitUntil` 뒤에 `waitForIdle()` 을 부른다.
 * 에뮬레이터는 실기기보다 느리므로 여기서 통과하면 충분하다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class ScreenPerfDeviceTest {
    @get:Rule
    val rule = createComposeRule()

    private fun report(key: String, value: Any) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "perf.$key=$value\n") })
    }

    private fun median(values: List<Long>) = values.sorted()[values.size / 2]

    private fun ms(block: () -> Unit): Long {
        val t0 = System.nanoTime()
        block()
        return (System.nanoTime() - t0) / 1_000_000
    }

    @Composable
    private fun Host(repo: TimelineRepository) {
        var open by remember { mutableStateOf<Int?>(null) }
        val d = open
        if (d == null) CalendarScreen(repo, 0, onOpenDay = { open = it }, onBack = {}) else DayScreen(repo, 0, d, onBack = { open = null })
    }

    @Test
    fun monthMovesAndDayOpensAreFastOnYearsOfRecords() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("perf=1 일 때만 돈다", args.getString("perf") == "1")
        val sizeMb = args.getString("sizeMb")?.toLong() ?: 150L
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 합성 파일을 만들어 파일 DB 에 가져온다(값은 전부 합성이다).
        val file = File(context.cacheDir, "perf-screens.fixture.json")
        BufferedOutputStream(file.outputStream(), 1 shl 16).use { SyntheticExport(SyntheticConfig(seed = 20260101L, targetBytes = sizeMb shl 20)).write(it) }
        val dbName = "perf-screens.db"
        for (suffix in listOf("", "-wal", "-shm", "-journal")) context.getDatabasePath(dbName + suffix).delete()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        val copiesDir = File(context.cacheDir, "perf-screens-originals").also { it.deleteRecursively() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val importMs = ms {
                val outcome = runBlocking { ImportRunner(db, OriginalCopies(copiesDir), scope).start(FileImportSource(file)).await() }
                assertTrue("가져오기가 끝나야 한다: ${outcome::class.simpleName}", outcome is ImportOutcome.Done)
            }
            file.delete()
            val repo = TimelineRepository(db)
            val overview = repo.overviewBlocking()
            val first = overview.firstDate!!
            val last = overview.lastDate!!
            report("importMs", importMs)
            report("rows.visit", overview.visits)
            report("rows.activity", overview.activities)
            report("rows.pathPoint", overview.pathPoints)
            // 기간의 길이(년·달): 값은 합성이다
            val monthsTotal = (last / 10_000 - first / 10_000) * 12 + (last / 100 % 100 - first / 100 % 100) + 1
            report("span.months", monthsTotal)
            report("db.mb", context.getDatabasePath(dbName).length() shr 20)

            // 기록이 있는 달을 모은다(마지막 달에서 거꾸로)
            val months = ArrayList<Int>()
            var ym = last / 100
            while (ym >= first / 100) {
                if (repo.monthMarksBlocking(ym / 100, ym % 100).isNotEmpty()) months += ym
                ym = DisplayFormat.shiftMonth(ym / 100, ym % 100, -1).let { it.first * 100 + it.second }
            }
            assertTrue("기록이 있는 달이 충분하다(${months.size})", months.size >= 11)
            report("months.withRecords", months.size)

            // ① DAO 시간: 서로 다른 달 10 개(기간 전체에 고르게)와 서로 다른 날 10 개
            val monthPick = (0 until 10).map { months[it * (months.size - 1) / 9] }
            repo.monthMarksBlocking(monthPick[0] / 100, monthPick[0] % 100) // 데우기
            val monthDao = monthPick.map { m -> ms { repo.monthMarksBlocking(m / 100, m % 100) } }
            val allMarked = monthPick.map { m -> repo.monthMarksBlocking(m / 100, m % 100).sorted() }
            val dayPick = allMarked.map { it[it.size / 2] }
            repo.dayBlocking(dayPick[0])
            val dayDao = dayPick.map { d -> ms { repo.dayBlocking(d) } }
            // 가장 기록이 많은 날(최악): 뽑은 달들 안에서 항목이 가장 많은 날
            val busiest = allMarked.flatten().maxByOrNull { repo.dayBlocking(it).items.size }!!
            val busiestItems = repo.dayBlocking(busiest).items.size
            val busiestMs = ms { repo.dayBlocking(busiest) }
            report("dao.monthMs.all", monthDao)
            report("dao.monthMs.median", median(monthDao))
            report("dao.dayMs.all", dayDao)
            report("dao.dayMs.median", median(dayDao))
            report("dao.busiestDay.items", busiestItems)
            report("dao.busiestDay.ms", busiestMs)
            report("dao.maxMs", maxOf(monthDao.max(), dayDao.max(), busiestMs))

            // ② UI 시간
            rule.setContent { AppTheme { Host(repo) } }
            val clickableDay = { date: Int -> hasClickAction().and(hasTestTag("day-$date")) }
            // 마지막 달의 기록 표시가 눌러질 때까지 기다린 뒤 시작한다(첫 그리기·데우기는 재지 않는다)
            val lastMarked = repo.monthMarksBlocking(months[0] / 100, months[0] % 100).min()
            rule.waitUntil(60_000) { rule.onAllNodes(clickableDay(lastMarked)).fetchSemanticsNodes().isNotEmpty() }
            rule.waitForIdle()
            // 달력(처음엔 마지막 기록의 달)에서 기록 있는 날을 눌러 하루 화면이 목록까지 그려질 때까지 10 번(날은 달 안에 고르게). 시험 틀(Host)은 화면 상태를 붙잡지 않아 뒤로 가면 그 마지막 달로 돌아온다.
            val currentMonth = months[0]
            val daysHere = repo.monthMarksBlocking(currentMonth / 100, currentMonth % 100).sorted()
            val dayUi = ArrayList<Long>()
            for (i in 0 until 10) {
                val d = daysHere[(daysHere.size - 1) * i / 9]
                val expectItems = repo.dayBlocking(d).items.isNotEmpty()
                val elapsed = ms {
                    rule.onNodeWithTag("day-$d").performClick()
                    rule.waitUntil(30_000) { rule.onAllNodesWithTag(if (expectItems) "day-list" else "day-summary").fetchSemanticsNodes().isNotEmpty() }
                    rule.waitForIdle()
                }
                dayUi += elapsed
                rule.onNodeWithContentDescription(context.getString(R.string.back_desc)).performClick()
                rule.waitUntil(30_000) { rule.onAllNodes(clickableDay(d)).fetchSemanticsNodes().isNotEmpty() }
                rule.waitForIdle()
            }
            report("ui.dayMs.all", dayUi)
            report("ui.dayMs.median", median(dayUi))

            val monthUi = ArrayList<Long>()
            for (i in 1..10) {
                val target = months[i] // 한 달씩 거꾸로
                val firstMarked = repo.monthMarksBlocking(target / 100, target % 100).min()
                val elapsed = ms {
                    rule.onNodeWithTag("calendar-prev").performClick()
                    rule.waitUntil(30_000) { rule.onAllNodes(clickableDay(firstMarked)).fetchSemanticsNodes().isNotEmpty() }
                    rule.waitForIdle()
                }
                monthUi += elapsed
            }
            report("ui.monthMs.all", monthUi)
            report("ui.monthMs.median", median(monthUi))

            assertTrue("DAO 중앙값(월) ${median(monthDao)}ms ≤ 100", median(monthDao) <= 100)
            assertTrue("DAO 중앙값(하루) ${median(dayDao)}ms ≤ 100", median(dayDao) <= 100)
            assertTrue("UI 중앙값(월 이동) ${median(monthUi)}ms ≤ 500", median(monthUi) <= 500)
            assertTrue("UI 중앙값(하루 열기) ${median(dayUi)}ms ≤ 500", median(dayUi) <= 500)
        } finally {
            db.close()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) context.getDatabasePath(dbName + suffix).delete()
            copiesDir.deleteRecursively()
            file.delete()
        }
    }
}
