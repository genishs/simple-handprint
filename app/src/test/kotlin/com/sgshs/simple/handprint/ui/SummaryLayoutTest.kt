package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.summary.ModeDistance
import com.sgshs.simple.handprint.core.summary.PlaceSummary
import com.sgshs.simple.handprint.core.summary.Summary
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.core.summary.TravelMode
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.data.PlaceData
import com.sgshs.simple.handprint.data.RankedPlace
import com.sgshs.simple.handprint.data.SummaryData
import com.sgshs.simple.handprint.data.VisitItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 요약·장소 화면과 거기로 가는 홈·달력의 배치(0.3-plan.md T3): 글자 1.0·1.5·2.0 × 폭 320·360·411dp × 세로·가로, 어두운 화면에서
 * **모든 단추에 닿고 글이 잘리거나 겹치지 않는다.** 글자 폭을 실제로 재는 그래픽 모드를 쓴다([DayScreenLayoutTest] 방식). 값은 합성이다.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SummaryLayoutTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private var screen by mutableStateOf<Pair<Float, @Composable () -> Unit>>(1f to {})
    private var shown = false

    private fun show(fontScale: Float, content: @Composable () -> Unit) {
        rule.runOnUiThread { screen = fontScale to content }
        if (!shown) {
            shown = true
            rule.setContent {
                val density = LocalDensity.current
                val (scale, body) = screen
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    AppTheme { androidx.compose.runtime.key(screen) { body() } }
                }
            }
        }
        rule.waitForIdle()
    }

    private val texts = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    /** 지금 그려진 글: 옆으로 잘리지 않고, 줄이 넘치거나 줄임표가 되지 않고, 보이는 부분끼리 겹치지 않는다. */
    private fun assertTextsFit(name: String) {
        val nodes = rule.onAllNodes(texts, useUnmergedTree = true)
        val all = nodes.fetchSemanticsNodes()
        assertTrue("$name: 글이 없다", all.isNotEmpty())
        for ((i, node) in all.withIndex()) {
            val label = node.config[SemanticsProperties.Text].joinToString()
            val rect = node.boundsInRoot
            if (rect.width > 0f && rect.height > 0f) assertEquals("$name 「$label」 가로가 잘렸다", node.size.width.toFloat(), rect.width, 1f)
            val results = ArrayList<TextLayoutResult>()
            nodes[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val r = results.single()
            for (line in 0 until r.lineCount) {
                assertTrue("$name 「$label」 ${line}번째 줄이 넘쳤다", r.getLineRight(line) - r.getLineLeft(line) <= node.size.width + 1f)
                assertFalse("$name 「$label」 줄임표", r.isLineEllipsized(line))
            }
            assertTrue("$name 「$label」 아래가 잘렸다", r.getLineBottom(r.lineCount - 1) <= node.size.height + 1f)
            for ((j, other) in all.withIndex()) {
                val o = other.boundsInRoot
                if (j == i || o.width <= 0f || o.height <= 0f) continue
                val common = rect.intersect(o)
                assertFalse("$name 겹침: 「$label」 / ${other.config[SemanticsProperties.Text]}", common.width > 1f && common.height > 1f)
            }
        }
    }

    /**
     * 지금 그려진 누를 수 있는 것(꺼진 단추 포함)마다 스크롤해 가면 화면에 통째로 보인다. 번호가 아니라 노드의 id 로 집는다
     * (게으른 목록은 스크롤하면 그려진 것이 바뀐다. 그 사이에 사라진 것은 다른 자리에서 본다).
     */
    private fun assertButtonsReachable(name: String, seen: MutableSet<String>) {
        val ids = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.id }
        for (id in ids) {
            val byId = SemanticsMatcher("id $id") { it.id == id }
            if (rule.onAllNodes(byId).fetchSemanticsNodes().isEmpty()) continue
            var node = rule.onNode(byId).fetchSemanticsNode()
            val label = (node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString()).orEmpty()
            if (hasAnyAncestor(hasScrollAction()).matches(node)) rule.onNode(byId).performScrollTo()
            node = rule.onNode(byId).fetchSemanticsNode()
            assertEquals("$name 단추 「$label」 가로", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
            assertEquals("$name 단추 「$label」 세로", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
            seen += label
        }
    }

    /** [listTag] 가 있으면 게으른 목록의 항목을 하나씩 불러 가며 본다. 누를 수 있는 것의 이름들을 돌려준다. */
    private fun check(name: String, listTag: String?): Set<String> {
        val seen = HashSet<String>()
        if (listTag == null || rule.onAllNodesWithTag(listTag).fetchSemanticsNodes().isEmpty()) {
            assertButtonsReachable(name, seen)
            assertTextsFit(name)
            return seen
        }
        var index = 0
        while (true) {
            try {
                rule.onNodeWithTag(listTag).performScrollToIndex(index)
            } catch (_: IllegalArgumentException) {
                break
            }
            rule.waitForIdle()
            assertTextsFit("$name #$index")
            assertButtonsReachable("$name #$index", seen)
            index++
        }
        assertTrue("$name: 항목이 없다", index > 0)
        return seen
    }

    private val overview = Overview(12_345, 6_789, 1_234_567, 20190301, 20261230, null)
    private val longName = "아주 긴 이름을 붙인 동네 골목 안쪽의 단골 가게 그리고 그 옆 작은 공원"

    private val summary = Summary(
        recordDays = 10_770,
        distanceMeters = 1_234_567_000,
        flightMeters = 9_876_543_000,
        modes = listOf(
            ModeDistance(TravelMode.IN_PASSENGER_VEHICLE, 900_000_000), ModeDistance(TravelMode.MOTORCYCLING, 200_000_000),
            ModeDistance(TravelMode.IN_SUBWAY, 100_000_000), ModeDistance(TravelMode.WALKING, 34_567_000),
        ),
        places = List(12_345) { PlaceSummary("p$it", 1, 1, 20260101) },
        unknownPlaceVisits = 12_345,
    )
    private val places = listOf(
        RankedPlace("p0", 10_770, 123_456 * 3_600_000L, 20261230, null, "INFERRED_HOME"),
        RankedPlace("p1", 1_234, 9 * 3_600_000L + 59 * 60_000, 20261230, null, null),
        RankedPlace("p2", 3, 0, 20190301, longName, null),
    )

    private fun data(period: SummaryPeriod, records: Boolean = true) = Load.Ready(
        SummaryData(
            period,
            if (records) summary else Summary(0, 0, 0, emptyList(), emptyList(), 0),
            if (records) places else emptyList(),
            if (records && period is SummaryPeriod.Year) listOf(31, 0, 31, 30, 0, 0, 31, 31, 30, 31, 30, 31) else emptyList(),
        ),
    )

    @Composable
    private fun Summary(kind: SummaryKind, period: SummaryPeriod, data: Load<SummaryData?>) =
        SummaryContent(Load.Ready(overview), kind, period, data, canPrev = true, canNext = false, {}, {}, {}, {}, {})

    private fun everyScreen() {
        val march = SummaryPeriod.Month(2026, 12)
        val year = SummaryPeriod.Year(2026)
        val none: () -> Unit = {}
        val screens: List<Triple<String, String?, @Composable () -> Unit>> = listOf(
            Triple("요약(달)", "summary-list") { Summary(SummaryKind.MONTH, march, data(march)) },
            Triple("요약(해)", "summary-list") { Summary(SummaryKind.YEAR, year, data(year)) },
            Triple("요약(전체, 계산 중)", "summary-list") { Summary(SummaryKind.ALL, SummaryPeriod.All, Load.Loading) },
            Triple("요약(빈 달)", "summary-list") { Summary(SummaryKind.MONTH, march, data(march, records = false)) },
            Triple("요약(기록 없음)", null) { SummaryContent(Load.Ready(Overview(0, 0, 0, null, null, null)), SummaryKind.MONTH, null, Load.Loading, false, false, {}, {}, {}, {}, none) },
            Triple("장소", "place-list") { PlaceContent(march, Load.Ready(PlaceData("p", longName, null, listOf(20261230, 20261201, 20260909), 123_456 * 3_600_000L)), {}, none) },
            Triple("장소(날 없음)", "place-list") { PlaceContent(march, Load.Ready(PlaceData("p", null, null, emptyList(), 0)), {}, none) },
            Triple("이름 칸", null) { PlaceContent(march, Load.Ready(PlaceData("p", longName, null, listOf(20261230), 1)), {}, none, startEditing = true) },
            Triple("이름 칸(이름 없음)", null) { PlaceContent(march, Load.Ready(PlaceData("p", null, "HOME", listOf(20261230), 1)), {}, none, startEditing = true) },
            Triple("하루(이름)", "day-list") {
                val t = 1_741_132_800_000L
                val items = listOf(
                    VisitItem(t, t + 3_600_000, 540, 540, 20261230, 20261230, 0, "INFERRED_HOME", "p0", longName),
                    VisitItem(t + 7_200_000, t + 9_000_000, 540, 540, 20261230, 20261230, 0, "UNKNOWN", "p1", null),
                )
                DayContent(20261230, Load.Ready(DayData(20261230, items, 3)), true, false, none, none, none, onNamePlace = {})
            },
            Triple("없는 장소", null) { PlaceContent(march, Load.Ready(null), {}, none) },
            Triple("홈", null) {
                HomeScreen(Load.Ready(overview), none, none, none, none, none, none)
            },
            Triple("달력", null) {
                CalendarContent(2026, 12, setOf(20261203), false, true, false, true, true, true, none, none, none, none, {}, none)
            },
        )
        val mustHave = mapOf(
            "요약(달)" to listOf("한 달 보기", "한 해 보기", "전체 기간 보기", "이전 달", "다음 달", "1. 집(추정)", "3. $longName"),
            "요약(해)" to listOf("이전 해", "다음 해", "12월", "3. $longName"),
            "장소" to listOf("2026년 9월 9일", "이전 화면으로"),
            "이름 칸" to listOf("저장", "취소"),
            "이름 칸(이름 없음)" to listOf("저장", "취소"),
            "하루(이름)" to listOf("이름 고치기", "이름 붙이기"),
            "없는 장소" to listOf("돌아가기"),
            "홈" to listOf("날짜별로 보기", "요약 보기"),
            "달력" to listOf("이 달 요약"),
        )
        for (scale in listOf(1f, 1.5f, 2f)) {
            for ((name, list, content) in screens) {
                show(scale, content)
                val seen = check("$name ×$scale", list)
                // Robolectric 의 언어는 en-US 라 날짜·달 이름은 영어다. 글자 자원(한국어)만 이름으로 확인한다.
                for (want in mustHave[name].orEmpty().filter { w -> listOf("12월", "2026년", "1. ", "3. ").none { w.startsWith(it) } }) {
                    assertTrue("$name ×$scale: 「$want」 에 닿지 못했다: $seen", seen.any { want in it })
                }
                if (name == "요약(달)") assertTrue("$name: 장소 줄에 닿는다 $seen", seen.any { longName in it })
                if (name == "요약(해)") assertTrue("$name: 달 줄에 닿는다 $seen", seen.size >= 10 + places.size)
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-port")
    fun portrait320() = everyScreen()

    @Test
    @Config(qualifiers = "w360dp-h800dp-port")
    fun portrait360() = everyScreen()

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portrait411() = everyScreen()

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun landscape320() = everyScreen()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun landscape360() = everyScreen()

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscape411() = everyScreen()

    @Test
    @Config(qualifiers = "w320dp-h640dp-port-night")
    fun darkPortrait() = everyScreen()

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-night")
    fun darkLandscape() = everyScreen()
}
