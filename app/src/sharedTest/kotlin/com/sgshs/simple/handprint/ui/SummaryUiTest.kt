package com.sgshs.simple.handprint.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.summary.ModeDistance
import com.sgshs.simple.handprint.core.summary.Summary
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.core.summary.TravelMode
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.data.ActivityEntity
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.PlaceEntity
import com.sgshs.simple.handprint.data.SummaryRepository
import com.sgshs.simple.handprint.data.VisitEntity
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.synthBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 요약·장소 화면(0.3-plan.md T3). 진짜 앱 객체(DB·저장소·화면 이동) 위에서 눌러 본다. JVM(Robolectric)과 에뮬레이터 둘 다 돈다.
 * 값은 전부 합성이다(좌표는 서울시청 근처의 지어낸 점).
 */
@RunWith(AndroidJUnit4::class)
class SummaryUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int, vararg args: Any) = app.getString(id, *args)
    private val locale get() = app.displayStyle().locale

    @Before
    fun clean() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
        runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }
        app.importEntry.dismiss()
    }

    @After
    fun leaveNothing() = clean()

    // ---- 합성 기록 ----

    /** 앱의 DB 는 메인 스레드에서 쓰지 못한다(계측 시험의 시험 스레드는 아니지만 Robolectric 은 메인 스레드다). */
    private fun write(block: () -> Unit) = runBlocking(Dispatchers.IO) { db.runInTransaction { block() } }

    private var seq = 0
    private val db: AppDatabase get() = app.database

    private fun utc(date: LocalDate, minuteOfDay: Int) = (date.toEpochDay() * 1440 + minuteOfDay - 540) * 60_000L
    private fun num(d: LocalDate) = d.year * 10_000 + d.monthValue * 100 + d.dayOfMonth

    private fun place(id: String) = db.placeDao().insertIgnore(PlaceEntity(id, "google-secret-$id", 375_665_000, 1_269_780_000, createdAt = 1, updatedAt = 1))

    private fun visit(date: String, fromMin: Int, minutes: Int, place: String?, type: String? = "UNKNOWN") {
        val d = LocalDate.parse(date)
        db.visitDao().insertIgnore(
            VisitEntity(
                id = "v${seq++}", startUtcMs = utc(d, fromMin), endUtcMs = utc(d, fromMin + minutes), hierarchyLevel = 0, startOffsetMin = 540, endOffsetMin = 540,
                startLocalDate = num(d), endLocalDate = num(d), placeRef = place, latE7 = 375_665_000, lngE7 = 1_269_780_000, semanticType = type,
                probability = null, candidateProbability = null, firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 1,
            ),
        )
    }

    private fun ride(date: String, fromMin: Int, meters: Double, mode: String) {
        val d = LocalDate.parse(date)
        db.activityDao().insertIgnore(
            ActivityEntity(
                id = "a${seq++}", startUtcMs = utc(d, fromMin), endUtcMs = utc(d, fromMin + 20), startOffsetMin = 540, endOffsetMin = 540,
                startLocalDate = num(d), endLocalDate = num(d), startLatE7 = 375_665_000, startLngE7 = 1_269_780_000, endLatE7 = 375_700_000,
                endLngE7 = 1_269_900_000, distanceMeters = meters, mode = mode, modeProbability = null, probability = null, parkingLatE7 = null,
                parkingLngE7 = null, parkingUtcMs = null, firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 1,
            ),
        )
    }

    /**
     * 첫 기록 2024-11, 마지막 2025-03, 2025-02 는 비었다.
     * 2025-03: 날 5, 집 5일(50시간)·이름 없는 곳 A 2일(4시간)·B 1일(30분), 장소 없는 방문 1번,
     * 이동 20,045m(자동차 12,345·지하철 4,000·버스 2,000·걷기 900·자전거 700·모름 100)와 비행 400,000m.
     */
    private fun seed() = write {
        listOf("home", "a", "b").forEach(::place)
        visit("2024-11-20", 600, 60, "a")
        visit("2025-01-10", 600, 60, "home", "HOME")
        ride("2025-01-10", 700, 1_500.0, "WALKING")
        for (day in 1..5) visit("2025-03-0$day", 0, 600, "home", "HOME")
        visit("2025-03-02", 700, 120, "a")
        visit("2025-03-03", 700, 120, "a")
        visit("2025-03-04", 700, 30, "b")
        visit("2025-03-05", 700, 30, null)
        ride("2025-03-01", 900, 12_345.0, "IN_PASSENGER_VEHICLE")
        ride("2025-03-02", 900, 4_000.0, "IN_SUBWAY")
        ride("2025-03-03", 900, 2_000.0, "IN_BUS")
        ride("2025-03-04", 900, 900.0, "WALKING")
        ride("2025-03-04", 960, 700.0, "CYCLING")
        ride("2025-03-05", 900, 100.0, "UNKNOWN_ACTIVITY_TYPE")
        ride("2025-03-05", 960, 400_000.0, "FLYING")
    }

    // ---- 도우미 ----

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitForTag(tag: String) = rule.waitUntil(60_000) { exists(tag) }

    /** 달력의 날 칸은 기록 표시를 읽은 뒤에야 표시 노드를 갖는다(칸에 합쳐진 안쪽 노드다). */
    private fun waitForMark(date: Int) = rule.waitUntil(60_000) { rule.onAllNodesWithTag("day-mark-$date", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    /** 화면 전환이 끝나 앞 화면이 버려질 때까지 기다린다(그 전에 돌아오면 앞 화면이 그대로라 되살리기를 시험하지 못한다). */
    private fun arrivedAt(tag: String, leaving: String) {
        rule.waitUntil(60_000) { exists(tag) && !exists(leaving) }
        rule.waitForIdle()
    }

    private fun back() {
        rule.onNodeWithContentDescription(s(R.string.back_desc)).performClick()
        rule.waitForIdle()
    }

    private fun inList(tag: String, list: String = "summary-list"): SemanticsNodeInteraction {
        waitForTag(list)
        rule.onNodeWithTag(list).performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag)
    }

    private fun click(tag: String, list: String = "summary-list") {
        inList(tag, list).performClick()
        rule.waitForIdle()
    }

    /** 요약의 제목이 [title] 이 되고 그 기간의 값(또는 빈 안내)이 올 때까지. */
    private fun waitForPeriod(title: String) {
        waitForTag("summary-list")
        rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-period"))
        rule.waitUntil(60_000) { rule.onAllNodes(hasTestTag("summary-period").and(hasText(title))).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(60_000) {
            runCatching { rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-days")) }.isSuccess ||
                runCatching { rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-empty")) }.isSuccess
        }
        rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-period"))
    }

    private fun month(year: Int, month: Int) = DisplayFormat.monthYear(year, month, locale)

    private fun openApp() {
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
    }

    private fun openSummary() {
        openApp()
        waitForTag("home-summary")
        rule.onNodeWithTag("home-summary").performScrollTo().performClick()
        waitForTag("summary-list")
    }

    private fun summaryOf(period: SummaryPeriod) = runBlocking { app.summaries.summary(period) }

    private fun days(n: Int) = app.resources.plural(R.plurals.summary_day_count, n.toLong(), count(n.toLong(), locale))

    // ---- 들어가고 나오기 ----

    @Test
    fun homeToSummaryToPlaceToDayTakesThreePressesAndThreeBacksReturnHome() {
        seed()
        openSummary() // 1
        waitForPeriod(month(2025, 3)) // 처음 보이는 것은 마지막 기록의 달
        click("summary-place-1") // 2
        waitForTag("place-list")
        rule.onNodeWithTag("place-name").assert(hasText(s(R.string.type_home)))
        inList("place-days", "place-list").assert(hasText(days(5)))
        inList("place-stay", "place-list").assert(hasText(app.resources.plural(R.plurals.summary_hour_count, 50, "50")))
        click("place-day-20250305", "place-list") // 3
        waitForTag("day-summary")
        rule.onNodeWithText(DisplayFormat.dayTitle(20250305, locale)).assertIsDisplayed()
        back()
        waitForTag("place-list")
        back()
        waitForTag("summary-list")
        back()
        waitForTag("home-calendar")
    }

    @Test
    fun theNumbersOnTheScreenAreTheRepositoryValues() {
        seed()
        val data = summaryOf(SummaryPeriod.Month(2025, 3))
        assertEquals(listOf(5, 3, 1), listOf(data.summary.recordDays, data.summary.placeCount, data.summary.unknownPlaceVisits))
        assertEquals(20_045L to 400_000L, data.summary.distanceMeters to data.summary.flightMeters)

        openSummary()
        waitForPeriod(month(2025, 3))
        inList("summary-days").assert(hasText(s(R.string.summary_record_days))).assert(hasText(days(5)))
        inList("summary-places").assert(hasText(app.resources.plural(R.plurals.summary_place_count, 3, "3")))
        inList("summary-distance").assert(hasText("20 km")).assert(hasText(s(R.string.summary_flight, "400 km")))
        // 셋과 「그 밖」(900+700+100) — 줄을 더하면 이동 거리다.
        val modes = inList("summary-modes").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(
            listOf(
                s(R.string.summary_modes),
                "${s(R.string.mode_car)} 12 km",
                "${s(R.string.mode_subway)} 4.0 km",
                "${s(R.string.mode_bus)} 2.0 km",
                "${s(R.string.summary_mode_rest)} 1.7 km",
            ),
            modes,
        )
        inList("summary-note").assert(hasText(s(R.string.summary_note)))
        inList("summary-unknown").assert(hasText(app.resources.plural(R.plurals.summary_unknown_visits, 1, "1")))
        inList("summary-place-1")
            .assert(hasText("1. ${s(R.string.type_home)}"))
            .assert(hasText(s(R.string.summary_place_stats, days(5), app.resources.plural(R.plurals.summary_hour_count, 50, "50"))))
            .assert(hasText(s(R.string.summary_place_last, DisplayFormat.fullDate(20250305, locale))))
    }

    @Test
    fun unnamedPlacesAreToldApartByTheirRankNumber() {
        seed()
        openSummary()
        waitForPeriod(month(2025, 3))
        inList("summary-place-2").assert(hasText("2. ${s(R.string.place_unnamed)}")).assertHasClickAction()
        inList("summary-place-3").assert(hasText("3. ${s(R.string.place_unnamed)}"))
            .assert(hasText(s(R.string.summary_place_stats, days(1), Labels.duration(app.resources, 30 * 60_000L))))
        assertFalse(exists("summary-place-4"))
    }

    @Test
    fun neitherCoordinatesNorGooglePlaceIdsReachTheScreens() {
        seed()
        openSummary()
        waitForPeriod(month(2025, 3))
        fun check() {
            val texts = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("all") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    listOfNotNull(node.config.getOrNull(SemanticsProperties.TestTag))
            }
            assertTrue(texts.isNotEmpty())
            for (t in texts) for (secret in listOf("google-secret", "37.5", "126.9", "375665", "1269780")) assertFalse("$secret in $t", secret in t)
        }
        check()
        click("summary-place-1")
        waitForTag("place-list")
        check()
        assertEquals("place/abc?period=202503", Routes.place("abc", SummaryPeriod.Month(2025, 3).code()))
        for (period in listOf(SummaryPeriod.Month(2025, 3), SummaryPeriod.Year(2025), SummaryPeriod.All)) assertEquals(period, periodOfCode(period.code()))
    }

    // ---- 기간 ----

    @Test
    fun previousAndNextStopAtTheEndsAndAnEmptyMonthSaysSoInOneLine() {
        seed()
        openSummary()
        waitForPeriod(month(2025, 3))
        rule.onNodeWithTag("summary-next").assertIsNotEnabled()
        rule.onNodeWithTag("summary-prev").assertIsEnabled().assert(hasText(s(R.string.calendar_prev))).performClick()
        waitForPeriod(month(2025, 2))
        inList("summary-empty").assert(hasText(s(R.string.summary_empty_month)))
        // 0 을 늘어놓지 않는다.
        for (tag in listOf("summary-days", "summary-places", "summary-distance", "summary-modes", "summary-note", "summary-place-1")) assertFalse(tag, exists(tag))
        for (m in listOf(2025 to 1, 2024 to 12, 2024 to 11)) {
            click("summary-prev")
            waitForPeriod(month(m.first, m.second))
        }
        rule.onNodeWithTag("summary-prev").assertIsNotEnabled()
        rule.onNodeWithTag("summary-next").assertIsEnabled().assert(hasText(s(R.string.calendar_next)))
        click("summary-next")
        waitForPeriod(month(2024, 12))
    }

    @Test
    fun aYearListsTwelveMonthsAndAMonthLineOpensThatMonth() {
        seed()
        openSummary()
        waitForPeriod(month(2025, 3))
        click("summary-kind-year")
        waitForPeriod(DisplayFormat.yearTitle(2025, locale))
        rule.onNodeWithTag("summary-kind-year").assertIsSelected()
        rule.onNodeWithTag("summary-prev").assert(hasText(s(R.string.summary_prev_year)))
        rule.onNodeWithTag("summary-next").assert(hasText(s(R.string.summary_next_year))).assertIsNotEnabled()
        val year = summaryOf(SummaryPeriod.Year(2025))
        assertEquals(listOf(1, 0, 5) + List(9) { 0 }, year.monthDays)
        inList("summary-days").assert(hasText(days(year.summary.recordDays)))
        for (m in 1..12) {
            val row = inList("summary-month-$m").assert(hasText(DisplayFormat.monthName(m, locale)))
            val n = year.monthDays[m - 1]
            if (n > 0) row.assert(hasText(days(n))).assertHasClickAction()
            else row.assert(hasText(s(R.string.summary_month_none))).assertHasNoClickAction()
        }
        click("summary-month-1")
        waitForPeriod(month(2025, 1))
        rule.onNodeWithTag("summary-kind-month").assertIsSelected()

        click("summary-kind-year")
        waitForPeriod(DisplayFormat.yearTitle(2025, locale))
        click("summary-prev")
        waitForPeriod(DisplayFormat.yearTitle(2024, locale))
        rule.onNodeWithTag("summary-prev").assertIsNotEnabled()
        rule.onNodeWithTag("summary-next").assertIsEnabled()

        click("summary-kind-all")
        waitForPeriod(s(R.string.summary_period_all))
        assertFalse(exists("summary-prev"))
        assertFalse(exists("summary-next"))
        assertFalse(exists("summary-month-1"))
        inList("summary-days").assert(hasText(days(summaryOf(SummaryPeriod.All).summary.recordDays)))
    }

    @Test
    fun theCalendarOpensTheSummaryOfTheMonthItShows() {
        seed()
        openApp()
        waitForTag("home-calendar")
        rule.onNodeWithTag("home-calendar").performScrollTo().performClick()
        waitForMark(20250305)
        rule.onNodeWithTag("calendar-prev").performClick()
        rule.onNodeWithTag("calendar-prev").performClick()
        waitForMark(20250110)
        rule.onNodeWithTag("calendar-summary").performScrollTo().assert(hasText(s(R.string.calendar_month_summary))).performClick()
        waitForPeriod(month(2025, 1))
        back()
        waitForMark(20250110)
    }

    // ---- 되살아남·보던 자리 ----

    @Test
    fun theChosenPeriodSurvivesRecreation() {
        seed()
        val restoration = StateRestorationTester(rule)
        restoration.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForTag("home-summary")
        rule.onNodeWithTag("home-summary").performScrollTo().performClick()
        waitForPeriod(month(2025, 3))
        click("summary-prev")
        waitForPeriod(month(2025, 2))
        restoration.emulateSavedInstanceStateRestore()
        waitForPeriod(month(2025, 2))
        click("summary-kind-year")
        waitForPeriod(DisplayFormat.yearTitle(2025, locale))
        click("summary-prev")
        waitForPeriod(DisplayFormat.yearTitle(2024, locale))
        restoration.emulateSavedInstanceStateRestore()
        waitForPeriod(DisplayFormat.yearTitle(2024, locale))
        rule.onNodeWithTag("summary-kind-year").assertIsSelected()
    }

    /** 자주 간 곳 10곳과, 날이 아주 많은 곳 하나. */
    private fun seedLong() = write {
        val first = LocalDate.of(2024, 1, 1)
        (0..11).forEach { place("p$it") }
        for (i in 0 until 400) visit(first.plusDays(i.toLong()).toString(), 60, 60, "p0")
        for (i in 1..11) for (d in 0 until 20 - i) visit(first.plusDays(d.toLong()).toString(), 100 + i * 60, 30, "p$i")
    }

    @Test
    fun comingBackKeepsThePlaceInTheSummaryAndInTheDayList() {
        seedLong()
        // 창이 크면 열 곳이 다 보여 보던 자리를 시험하지 못한다. 작은 폰 크기의 상자에 그린다.
        rule.setContent { AppTheme { Box(Modifier.size(320.dp, 420.dp)) { AppRoot(app, onPickFile = {}) } } }
        waitForTag("home-summary")
        rule.onNodeWithTag("home-summary").performScrollTo().performClick()
        waitForTag("summary-list")
        click("summary-kind-all")
        waitForPeriod(s(R.string.summary_period_all))
        inList("summary-place-10").assertIsDisplayed()
        assertFalse("열 곳까지", exists("summary-place-11"))
        assertFalse("위 줄은 화면 밖이다", exists("summary-kind-month"))
        rule.onNodeWithTag("summary-place-10").performClick()
        arrivedAt("place-list", leaving = "summary-list")
        back()
        waitForTag("summary-place-10")
        rule.onNodeWithTag("summary-place-10").assertIsDisplayed()

        assertFalse("돌아온 뒤에도 내려 본 자리다", exists("summary-kind-month"))

        click("summary-place-1")
        arrivedAt("place-list", leaving = "summary-list")
        val far = num(LocalDate.of(2024, 1, 1).plusDays(30))
        click("place-day-$far", "place-list")
        arrivedAt("day-summary", leaving = "place-list")
        back()
        waitForTag("place-day-$far")
        rule.onNodeWithTag("place-day-$far").assertIsDisplayed()
        assertFalse("머리는 화면 밖이다", exists("place-name"))
    }

    // ---- 없는 장소·바뀐 기록 ----

    @Test
    fun aPlaceThatIsGoneSaysSoAndLeadsBack() {
        seed()
        openSummary()
        waitForPeriod(month(2025, 3))
        click("summary-place-1")
        waitForTag("place-list")
        assertTrue(app.importEntry.startWipe { app.dataWiper.wipe() })
        rule.waitUntil(60_000) { rule.onAllNodes(hasText(s(R.string.wipe_done_title))).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(s(R.string.import_ok)).performClick()
        waitForTag("place-missing")
        rule.onNodeWithTag("place-go-back").performScrollTo().performClick()
        waitForTag("summary-nothing")
        rule.onNodeWithTag("summary-nothing").assert(hasText(s(R.string.home_empty)))
        back()
        rule.waitUntil(60_000) { rule.onAllNodes(hasText(s(R.string.home_empty))).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theSummaryShowsTheNewRecordsAfterAnImport() {
        seed()
        openSummary()
        waitForPeriod(month(2025, 3))
        click("summary-kind-all")
        waitForPeriod(s(R.string.summary_period_all))
        val before = summaryOf(SummaryPeriod.All).summary.recordDays
        inList("summary-days").assert(hasText(days(before)))
        val (bytes, _) = synthBytes(SyntheticConfig(days = 12))
        assertTrue(app.importEntry.propose(BytesSource(bytes, displayName = "another.json")))
        rule.waitUntil(60_000) { rule.onAllNodes(hasText(s(R.string.confirm_go))).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(s(R.string.confirm_go)).performClick()
        rule.waitUntil(120_000) { rule.onAllNodes(hasText(s(R.string.result_title_done))).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(s(R.string.import_ok)).performScrollTo().performClick()
        val after = summaryOf(SummaryPeriod.All).summary.recordDays
        assertTrue("$before -> $after", after > before)
        waitForTag("summary-list")
        // 가져오기 화면에서 돌아오면 요약은 새로 그려져 잠깐 「읽는 중」이다. 그때는 그 줄이 없으니 조건이 던지지 않고 「아직」이어야 한다.
        rule.waitUntil(60_000) {
            runCatching { rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-days")) }.isSuccess &&
                rule.onAllNodes(hasTestTag("summary-days").and(hasText(days(after)))).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** 화면이 보이는 채로 기록이 바뀌는 때(뒤에서 끝난 일): 화면을 새로 만들지 않아도 다시 읽는다. */
    @Test
    fun theScreenThatIsShownReadsAgainWhenTheDataVersionRises() {
        seed()
        var version by mutableStateOf(0)
        rule.setContent { AppTheme { SummaryScreen(app.summaries, app.timeline, version, null, { _, _ -> }, {}) } }
        waitForPeriod(month(2025, 3))
        inList("summary-days").assert(hasText(days(5)))
        write { visit("2025-03-20", 600, 60, "a") }
        version++
        rule.waitUntil(60_000) { rule.onAllNodes(hasTestTag("summary-days").and(hasText(days(6)))).fetchSemanticsNodes().isNotEmpty() }
    }

    /** 기간을 바꾼 뒤 새 값이 올 때까지, 새 제목 아래에 앞 기간의 숫자를 보이지 않는다. */
    @Test
    fun theNumbersOfThePreviousPeriodAreNotShownUnderTheNewTitle() {
        seed()
        val hold = java.util.concurrent.atomic.AtomicBoolean(false)
        val release = CountDownLatch(1)
        val repo = SummaryRepository(db, checkpoint = { if (hold.get()) release.await(60, TimeUnit.SECONDS) })
        rule.setContent { AppTheme { SummaryScreen(repo, app.timeline, 0, null, { _, _ -> }, {}) } }
        waitForPeriod(month(2025, 3))
        try {
            hold.set(true)
            click("summary-prev")
            rule.onNodeWithTag("summary-period").assert(hasText(month(2025, 2)))
            for (tag in listOf("summary-days", "summary-distance", "summary-place-1", "summary-empty", "summary-calculating")) assertFalse(tag, exists(tag))
        } finally {
            release.countDown()
        }
        waitForTag("summary-empty")
    }

    @Test
    fun theSummaryOpensWhileAWriteIsInProgressAndShowsTheRecordsBeforeIt() {
        seed()
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = thread {
            db.runInTransaction {
                visit("2025-03-20", 600, 60, "a")
                writing.countDown()
                release.await(120, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(writing.await(30, TimeUnit.SECONDS))
            openSummary()
            waitForPeriod(month(2025, 3))
            inList("summary-days").assert(hasText(days(5)))
            assertTrue("쓰기는 아직 끝나지 않았다", writer.isAlive)
        } finally {
            release.countDown()
            writer.join(30_000)
        }
    }

    @Test
    fun leavingTheScreenCancelsTheRead() {
        seed()
        val calls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = SummaryRepository(db, checkpoint = {
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                release.await(60, TimeUnit.SECONDS)
            }
        })
        var shown by mutableStateOf(true)
        rule.setContent { AppTheme { if (shown) SummaryScreen(repo, app.timeline, 0, null, { _, _ -> }, {}) } }
        rule.waitUntil(60_000) { entered.count == 0L }
        shown = false
        rule.waitForIdle()
        release.countDown()
        // 취소된 읽기는 다음 자리에서 멈춘다. 멈춘 뒤에는 트랜잭션이 풀려 쓰기가 된다.
        write { visit("2025-03-21", 600, 60, "a") }
        Thread.sleep(500)
        assertEquals(1, calls.get())
    }

    // ---- 읽는 중·실패 ----

    @Test
    fun onlyTheWholePeriodSaysItIsCalculating() {
        var period by mutableStateOf<SummaryPeriod>(SummaryPeriod.All)
        var overview by mutableStateOf<com.sgshs.simple.handprint.data.Overview?>(null)
        overview = com.sgshs.simple.handprint.data.Overview(1, 1, 1, 20250101, 20250301, null)
        rule.setContent {
            AppTheme {
                SummaryContent(Load.Ready(overview!!), SummaryKind.ALL, period, Load.Loading, false, false, {}, {}, {}, {}, {})
            }
        }
        rule.onNodeWithTag("summary-calculating").assertIsDisplayed()
        period = SummaryPeriod.Month(2025, 3)
        rule.waitForIdle()
        rule.onAllNodesWithTag("summary-calculating").assertCountEquals(0)
    }

    @Test
    fun aFailedReadSaysSo() {
        var place by mutableStateOf(false)
        rule.setContent {
            AppTheme {
                if (place) {
                    PlaceContent(SummaryPeriod.All, Load.Failed, {}, {})
                } else {
                    SummaryContent(Load.Failed, SummaryKind.MONTH, null, Load.Loading, false, false, {}, {}, {}, {}, {})
                }
            }
        }
        rule.onNodeWithText(s(R.string.load_failed)).assertIsDisplayed()
        place = true
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.load_failed)).assertIsDisplayed()
    }

    /** 남은 줄의 이름: 이름 있는 넷째 수단부터가 있으면 「그 밖」, 모르는 수단뿐이면 「기타」. 줄의 미터를 더하면 이동 거리다. */
    @Test
    fun theLastModeLineIsNamedByWhatIsLeft() {
        fun lines(vararg modes: Pair<TravelMode, Long>) = modeLines(
            Summary(1, modes.sumOf { it.second }, 0, modes.map { ModeDistance(it.first, it.second) }, emptyList(), 0),
        )
        val three = arrayOf(TravelMode.WALKING to 400L, TravelMode.IN_BUS to 300L, TravelMode.IN_SUBWAY to 200L)
        assertEquals(listOf(400L, 300L, 200L), lines(*three).map { it.second })
        assertEquals(R.string.mode_other to 100L, lines(*three, TravelMode.OTHER to 100L).last())
        assertEquals(R.string.summary_mode_rest to 150L, lines(*three, TravelMode.IN_PASSENGER_VEHICLE to 150L).last())
        assertEquals(R.string.summary_mode_rest to 250L, lines(*three, TravelMode.IN_PASSENGER_VEHICLE to 150L, TravelMode.OTHER to 100L).last())
        assertEquals(listOf(R.string.mode_other to 500L), lines(TravelMode.OTHER to 500L))
    }

    @Test
    fun distancesAndStaysAreShortenedFromTenKilometresAndTenHours() {
        fun d(m: Long) = Labels.summaryDistance(app.resources, m, java.util.Locale.KOREA)
        assertEquals(listOf("0 m", "999 m", "1.0 km", "10.0 km", "10 km", "10 km", "11 km", "1,235 km"), listOf(0L, 999, 1_000, 9_999, 10_000, 10_499, 10_500, 1_234_567).map(::d))
        fun t(ms: Long) = Labels.summaryStay(app.resources, ms, java.util.Locale.KOREA)
        val h = 3_600_000L
        assertEquals(Labels.duration(app.resources, 10 * h - 1), t(10 * h - 1))
        assertEquals(app.resources.plural(R.plurals.summary_hour_count, 10, "10"), t(10 * h))
        assertEquals(app.resources.plural(R.plurals.summary_hour_count, 10, "10"), t(10 * h + 59 * 60_000))
        assertEquals(app.resources.plural(R.plurals.summary_hour_count, 1_234, "1,234"), t(1_234 * h))
    }
}
