package com.sgshs.simple.handprint.ui

import android.content.Context
import android.os.Bundle
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.data.RenameResult
import com.sgshs.simple.handprint.data.ActivityEntity
import com.sgshs.simple.handprint.data.PathPointEntity
import com.sgshs.simple.handprint.data.PlaceEntity
import com.sgshs.simple.handprint.data.SummaryRepository
import com.sgshs.simple.handprint.data.VisitEntity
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
import java.time.LocalDate
import kotlin.random.Random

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

    // ---- 요약 읽기(0.3-plan.md 「읽는 방법과 성능」) ----
    //
    // 읽기와 계산을 잰 뒤, 같은 자료로 「누르기 → 화면」(요약의 달·해·전체, 장소의 날 목록)을 잰다. 켜는 법은 위와 같고 `-e class …ScreenPerfDeviceTest#<메서드>` 로 하나씩 돌린다.
    // 달·해는 기록의 처음·가운데·끝을 따로 잰다(날짜 색인이 걸러 주는 양이 다르다). 각각 10번의 중앙값이다.

    /** 40만 건이 30년에 퍼진 합성 내보내기(가져오기를 거친다). */
    @Test
    fun summaryReadsAreFastOnYearsOfRecords() = measureSummaries("spread", "perf-summary-spread.db") { context, db ->
        val sizeMb = InstrumentationRegistry.getArguments().getString("sizeMb")?.toLong() ?: 150L
        val file = File(context.cacheDir, "perf-summary.fixture.json")
        val copiesDir = File(context.cacheDir, "perf-summary-originals").also { it.deleteRecursively() }
        try {
            BufferedOutputStream(file.outputStream(), 1 shl 16).use { SyntheticExport(SyntheticConfig(seed = 20260101L, targetBytes = sizeMb shl 20)).write(it) }
            val outcome = runBlocking { ImportRunner(db, OriginalCopies(copiesDir), CoroutineScope(SupervisorJob() + Dispatchers.Default)).start(FileImportSource(file)).await() }
            assertTrue("가져오기가 끝나야 한다: ${outcome::class.simpleName}", outcome is ImportOutcome.Done)
        } finally {
            file.delete()
            copiesDir.deleteRecursively()
        }
    }

    /**
     * 같은 규모가 6년에 몰린 경우: 한 해에 방문 약 1만·이동 약 9천·경로 점 약 4만 7천. 표에 바로 넣는다.
     * 집·직장에 방문이 몰리고, 열에 하나는 같은 시각의 작은 장소(단계 1)가 겹친다.
     */
    @Test
    fun summaryReadsAreFastOnBusyYears() = measureSummaries("busy", "perf-summary-busy.db") { _, db ->
        val rnd = Random(20260101)
        val ids = UuidV7.shared
        val places = List(1500) { ids.next().toString() }
        val first = LocalDate.of(2020, 1, 1).toEpochDay()
        val days = 2192
        db.runInTransaction {
            places.forEachIndexed { i, id -> db.placeDao().insertIgnore(PlaceEntity(id, "perf-$i", 375_665_000, 1_269_780_000, createdAt = 1, updatedAt = 1)) }
            for (day in first until first + days) {
                val date = LocalDate.ofEpochDay(day).let { it.year * 10_000 + it.monthValue * 100 + it.dayOfMonth }
                val midnight = day * 86_400_000L - 540 * 60_000L
                for (slot in 0 until 24) {
                    val start = midnight + slot * 3_600_000L
                    val place = when (rnd.nextInt(10)) {
                        in 0..3 -> 0
                        4, 5 -> 1
                        else -> (rnd.nextDouble() * rnd.nextDouble() * (places.size - 2)).toInt() + 2
                    }
                    val type = if (place == 0) "HOME" else if (place == 1) "WORK" else "UNKNOWN"
                    fun visit(placeIndex: Int, level: Int) = VisitEntity(
                        id = ids.next().toString(), startUtcMs = start, endUtcMs = start + 2_400_000, hierarchyLevel = level, startOffsetMin = 540, endOffsetMin = 540,
                        startLocalDate = date, endLocalDate = date, placeRef = places[placeIndex], latE7 = 375_665_000, lngE7 = 1_269_780_000,
                        semanticType = type, probability = 0.5, candidateProbability = 0.5, firstImportId = places[0], lastImportId = places[0],
                        createdAt = 1, updatedAt = 1,
                    )
                    db.visitDao().insertIgnore(visit(place, 0))
                    // 하루 방문 약 27건: 24 + 작은 장소 약 3.
                    if (rnd.nextInt(8) == 0) db.visitDao().insertIgnore(visit(rnd.nextInt(2, places.size), 1))
                    db.activityDao().insertIgnore(
                        ActivityEntity(
                            id = ids.next().toString(), startUtcMs = start + 2_400_000, endUtcMs = start + 3_600_000, startOffsetMin = 540, endOffsetMin = 540,
                            startLocalDate = date, endLocalDate = date, startLatE7 = 375_665_000, startLngE7 = 1_269_780_000,
                            endLatE7 = 375_700_000, endLngE7 = 1_269_900_000, distanceMeters = rnd.nextInt(100, 20_000).toDouble(),
                            mode = listOf("WALKING", "IN_BUS", "IN_SUBWAY", "IN_PASSENGER_VEHICLE")[rnd.nextInt(4)],
                            modeProbability = 0.5, probability = 0.5, parkingLatE7 = null, parkingLngE7 = null, parkingUtcMs = null,
                            firstImportId = places[0], lastImportId = places[0], createdAt = 1, updatedAt = 1,
                        ),
                    )
                }
                for (i in 0 until 130) {
                    db.pathPointDao().insertIgnore(PathPointEntity(midnight + i * 660_000L, 375_000_000 + rnd.nextInt(1_000_000), 1_269_000_000, 540, date, places[0]))
                }
            }
        }
    }

    /** 요약 화면과 장소 화면만 잇는 시험 틀. 「열기」 → 요약 → 자주 간 곳 → 장소. */
    @Composable
    private fun SummaryHost(timeline: TimelineRepository, repo: SummaryRepository) {
        var open by remember { mutableStateOf(false) }
        var place by remember { mutableStateOf<Pair<String, SummaryPeriod>?>(null) }
        val shown = place
        when {
            !open -> Button(onClick = { open = true }, modifier = Modifier.testTag("perf-open")) { Text("open") }
            shown == null -> SummaryScreen(repo, timeline, 0, null, onOpenPlace = { key, period -> place = key to period }, onBack = { open = false })
            else -> PlaceScreen(repo, 0, shown.first, shown.second, onOpenDay = {}, onBack = { place = null }, onRename = { RenameResult.UNCHANGED })
        }
    }

    /** 누르기에서 값이 보일 때까지를 10번씩 재어 중앙값을 돌려준다. 달은 마지막 기록의 달(처음 열리는 달), 장소는 전체 기간에서 가장 자주 간 곳이다. */
    private fun measureSummaryScreens(set: String, timeline: TimelineRepository, repo: SummaryRepository): Map<String, Long> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        rule.setContent { AppTheme { SummaryHost(timeline, repo) } }
        fun exists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        fun await(tag: String) {
            rule.waitUntil(60_000) { exists(tag) }
            rule.waitForIdle()
        }
        fun press(tag: String, until: String): Long = ms {
            rule.onNodeWithTag(tag).performClick()
            await(until)
        }
        fun back() {
            rule.onNodeWithContentDescription(context.getString(R.string.back_desc)).performClick()
            rule.waitForIdle()
        }
        val times = linkedMapOf("month" to ArrayList<Long>(), "year" to ArrayList(), "all" to ArrayList(), "place" to ArrayList())
        for (i in -1 until 10) { // 첫 번은 데우기
            val month = press("perf-open", "summary-days")
            val year = press("summary-kind-year", "summary-days")
            val all = press("summary-kind-all", "summary-days")
            rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-place-1"))
            val place = press("summary-place-1", "place-days")
            back() // 장소 → 요약(처음 상태로 다시 열린다)
            await("summary-list")
            back()
            await("perf-open")
            if (i >= 0) {
                times.getValue("month") += month
                times.getValue("year") += year
                times.getValue("all") += all
                times.getValue("place") += place
            }
        }
        return times.mapValues { (name, list) ->
            report("summary.$set.ui.$name.ms", "${median(list)} $list")
            median(list)
        }
    }

    private fun measureSummaries(set: String, dbName: String, fill: (Context, AppDatabase) -> Unit) {
        assumeTrue("perf=1 일 때만 돈다", InstrumentationRegistry.getArguments().getString("perf") == "1")
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun delete() {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) context.getDatabasePath(dbName + suffix).delete()
        }
        delete()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        try {
            report("summary.$set.fillMs", ms { fill(context, db) })
            db.checkpointTruncate()
            val overview = TimelineRepository(db).overviewBlocking()
            report("summary.$set.rows", listOf(overview.visits, overview.activities, overview.pathPoints))
            val first = overview.firstDate!!
            val last = overview.lastDate!!
            report("summary.$set.years", "${first / 10_000}..${last / 10_000}")
            val repo = SummaryRepository(db)
            val medians = HashMap<String, Long>()
            fun <T> measure(what: String, block: suspend () -> T): T {
                var result = runBlocking { block() } // 데우기
                val times = List(10) { ms { result = runBlocking { block() } } }
                medians[what] = median(times)
                report("summary.$set.$what.ms", "${median(times)} $times")
                return result
            }
            val middleYear = (first / 10_000 + last / 10_000) / 2
            val months = listOf("month.first" to first, "month.middle" to middleYear * 10_000 + 615, "month.last" to last)
            for ((name, date) in months) {
                val data = measure(name) { repo.summary(SummaryPeriod.Month(date / 10_000, date / 100 % 100)) }
                report("summary.$set.$name.recordDays", data.summary.recordDays)
            }
            for ((name, year) in listOf("year.first" to first / 10_000, "year.middle" to middleYear, "year.last" to last / 10_000)) {
                measure(name) { repo.summary(SummaryPeriod.Year(year)) }
            }
            val all = measure("all") { repo.summary(SummaryPeriod.All) }
            report("summary.$set.all.places", all.summary.placeCount)
            val page = measure("place") { repo.place(all.topPlaces.first().placeKey) }
            report("summary.$set.place.days", page!!.days.size)

            fun worst(prefix: String) = medians.filterKeys { it.startsWith(prefix) }.values.max()
            val over = listOf("month" to 100L, "year" to 300L, "all" to 1000L, "place" to 200L).filter { (name, limit) -> worst(name) > limit }
            val ui = measureSummaryScreens(set, TimelineRepository(db), repo)
            assertTrue("목표를 넘은 읽기: ${over.map { "${it.first} ${worst(it.first)}ms > ${it.second}ms" }}", over.isEmpty())
            val uiOver = listOf("month" to 500L, "year" to 700L, "all" to 1500L, "place" to 500L).filter { (name, limit) -> ui.getValue(name) > limit }
            assertTrue("목표를 넘은 화면: ${uiOver.map { "${it.first} ${ui[it.first]}ms > ${it.second}ms" }}", uiOver.isEmpty())
        } finally {
            db.close()
            delete()
        }
    }
}
