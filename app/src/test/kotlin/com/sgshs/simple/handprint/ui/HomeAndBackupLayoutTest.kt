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
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.backup.BackupFailure
import com.sgshs.simple.handprint.backup.BackupProgress
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.backup.BackupStep
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.backup.RecordCounts
import com.sgshs.simple.handprint.backup.RestoreComparison
import com.sgshs.simple.handprint.backup.RestorePreview
import com.sgshs.simple.handprint.core.backup.BackupCounts
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 홈·설정·백업 화면의 배치(0.2-plan.md T6): 320dp 에서 글꼴 2.0, 낮은 가로 화면, 영어 폰의 어두운 화면에서 **글이 잘리거나 겹치지 않는다.**
 * 글자 폭을 실제로 재는 그래픽 모드를 쓴다([DayScreenLayoutTest] 방식). 값은 합성이다.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeAndBackupLayoutTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private var screen by mutableStateOf<@Composable () -> Unit>({})
    private var shown = false

    private fun show(fontScale: Float, content: @Composable () -> Unit) {
        rule.runOnUiThread { screen = content }
        if (!shown) {
            shown = true
            rule.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    AppTheme { androidx.compose.runtime.key(screen) { screen() } }
                }
            }
        }
        rule.waitForIdle()
    }

    private val texts = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    /** 모든 글을 하나씩 스크롤해 불러온 뒤, 화면 안에 전부 보이고 글자가 넘치지 않는지, 서로 겹치지 않는지 본다. */
    private fun assertNothingIsClippedOrOverlapping(name: String, dialogOnly: Boolean = false) {
        val matcher = if (dialogOnly) texts.and(hasAnyAncestor(isDialog())) else texts
        val nodes = rule.onAllNodes(matcher, useUnmergedTree = true)
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("$name: 글이 없다", count > 0)
        for (i in 0 until count) {
            val node = nodes[i]
            val label = node.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
            if (hasAnyAncestor(hasScrollAction()).matches(node.fetchSemanticsNode())) node.performScrollTo()
            val seen = node.fetchSemanticsNode()
            assertEquals("$name 「$label」 가로가 잘렸다", seen.size.width.toFloat(), seen.boundsInRoot.width, 1f)
            assertEquals("$name 「$label」 세로가 잘렸다", seen.size.height.toFloat(), seen.boundsInRoot.height, 1f)
            val results = ArrayList<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            // `hasVisualOverflow` 는 여기서 쓰지 않는다: 이 동작이 돌려주는 배치는 문단 폭이 노드 폭이 아니라 최대 폭이라 늘 「넘침」이 된다.
            // 줄마다의 실제 폭과 높이가 노드 안에 드는지, 줄임표로 잘리지 않았는지를 본다.
            val r = results.single()
            for (line in 0 until r.lineCount) {
                assertTrue("$name 「$label」 ${line}번째 줄이 넘쳤다", r.getLineRight(line) - r.getLineLeft(line) <= seen.size.width + 1f)
                assertFalse("$name 「$label」 줄임표", r.isLineEllipsized(line))
            }
            assertTrue("$name 「$label」 아래가 잘렸다", r.getLineBottom(r.lineCount - 1) <= seen.size.height + 1f)
            // 겹침: 지금 보이는 부분끼리 견준다(고정된 머리줄 아래로 올라간 글은 잘려서 겹치지 않는다).
            val mine = seen.boundsInRoot
            for ((j, other) in nodes.fetchSemanticsNodes().withIndex()) {
                val rect = other.boundsInRoot
                if (j == i || rect.width <= 0f || rect.height <= 0f) continue
                val common = mine.intersect(rect)
                assertFalse("$name 겹침: 「$label」 / ${other.config[SemanticsProperties.Text]}", common.width > 1f && common.height > 1f)
            }
        }
    }

    private val records = Overview(12_345, 6_789, 1_234_567, 20190301, 20261230, null)
    private val longAgo = 1_640_000_000_000L

    @Composable
    private fun Home(overview: Overview, lastBackup: LastBackup) = HomeScreen(
        overview = Load.Ready(overview), onPickFile = {}, onOpenCalendar = {}, onOpenSettings = {}, onOpenAbout = {}, onOpenExportGuide = {},
        onOpenWhatItDoes = {}, lastBackup = lastBackup,
    )

    @Composable
    private fun Flow(state: ImportUiState) = ImportFlowScreen(state, onConfirm = {}, onCancel = {}, onDismiss = {}, onOpenCalendar = {})

    private fun preview(toAdd: Long, onlyOnPhone: Long, changed: Long) = ImportUiState.Preview(
        RestorePreview(
            createdAtUtcMs = longAgo, range = com.sgshs.simple.handprint.importer.UtcRange(1_500_000_000_000L, longAgo),
            inFile = RecordCounts(12_345, 6_789, 1_234_567),
            comparison = RestoreComparison(RecordCounts(toAdd, 0, 0), RecordCounts(onlyOnPhone, 0, 0), changed),
            differentOwner = true, file = File("synthetic"), sourceName = null, recordsBytes = 0,
        ),
    )

    private fun everyScreen(fontScale: Float) {
        val screens: List<Pair<String, @Composable () -> Unit>> = listOf(
            "홈(새 기록)" to { Home(records, LastBackup.NewRecordsSince(longAgo)) },
            "홈(백업 없음)" to { Home(records, LastBackup.Never) },
            "홈(빈 앱)" to { Home(Overview(0, 0, 0, null, null, null), LastBackup.Never) },
            "설정" to {
                SettingsContent(mapEnabled = true, onMapEnabledChange = {}, onBack = {}, lastBackup = LastBackup.NewRecordsSince(longAgo), hasRecords = true)
            },
            "저장 전" to { Flow(ImportUiState.BackupReady) },
            "만드는 중" to { Flow(ImportUiState.BackingUp(BackupProgress(BackupStep.CREATING, 1, 10))) },
            "취소하는 중" to { Flow(ImportUiState.Opening(cancelling = true)) },
            "완료" to { Flow(ImportUiState.Ended(ImportEnd.BackupEnded(BackupResult.Completed(1L, BackupCounts(12_345, 6_789, 1_234_567, 10, 3))))) },
            "확인 못 함" to { Flow(ImportUiState.Ended(ImportEnd.BackupEnded(BackupResult.Unverified))) },
            "실패" to { Flow(ImportUiState.Ended(ImportEnd.BackupEnded(BackupResult.Failed(BackupFailure.WRITE, true, true)))) },
            "미리 보기(더할 것)" to { Flow(preview(toAdd = 1_234_567, onlyOnPhone = 2_000, changed = 30)) },
            "미리 보기(더할 것 없음)" to { Flow(preview(toAdd = 0, onlyOnPhone = 2_000, changed = 30)) },
        )
        for ((name, content) in screens) {
            show(fontScale, content)
            assertNothingIsClippedOrOverlapping(name)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-port")
    fun onANarrowScreenWithTheLargestFont() = everyScreen(2f)

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inLandscapeWithTheLargestFont() = everyScreen(2f)

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h640dp-port-night")
    fun onAnEnglishPhoneInTheDark() = everyScreen(1f)

    @Test
    @Config(qualifiers = "w320dp-h640dp-port")
    fun theWipeQuestionWithItsExtraLineCanBeReadOnANarrowScreenWithTheLargestFont() {
        show(2f) { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, unbackedRecords = true) }
        rule.onNodeWithTag("about-wipe").performScrollTo().performClick()
        rule.waitForIdle()
        assertNothingIsClippedOrOverlapping("전부 지우기 첫 확인", dialogOnly = true)
    }

    /** 백업이 최신이면 단추에 바탕색이 없다(눈에 덜 띈다). 그렇지 않으면 카드와 다른 바탕이 있다. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-port")
    fun theBackupButtonIsQuietOnlyWhenTheBackupIsCurrent() {
        var state by mutableStateOf<LastBackup>(LastBackup.UpToDate(longAgo))
        show(1f) { Home(records, state) }

        /** 단추 왼쪽 안쪽의 색과 카드의 색. 화면 전체를 비트맵에 그려 읽는다. */
        fun colors(): Pair<Int, Int> {
            rule.waitForIdle()
            val view = rule.activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(bitmap)) }
            val button = rule.onNodeWithTag("home-backup").fetchSemanticsNode().boundsInWindow
            val card = rule.onNodeWithTag("home-backup-card").fetchSemanticsNode().boundsInWindow
            val y = button.center.y.toInt()
            return bitmap.getPixel((button.left + button.width / 8).toInt(), y) to bitmap.getPixel((card.left + 4).toInt(), y)
        }
        val quiet = colors()
        assertEquals("최신: 카드와 같은 바탕", quiet.second, quiet.first)
        state = LastBackup.NewRecordsSince(longAgo)
        rule.waitForIdle()
        val loud = colors()
        assertNotEquals("새 기록: 바탕색이 있는 단추", loud.second, loud.first)
    }

    // ---- 전부 지우기의 경고: 되돌릴 수 없는 일이라 스크롤하기 전에 다 보여야 한다 ----
    // 확인창은 따로 뜨는 창이라 [show] 가 바꾼 글꼴 크기가 닿지 않는다. 기기 설정(`fontScale`)으로 키운다.

    private fun assertFullyVisibleWithoutScrolling(what: String) {
        val node = rule.onNodeWithTag("wipe-unbacked", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("$what: 경고가 잘렸다", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
        assertTrue("$what: 경고의 높이 0", node.size.height > 0)
        assertEquals("$what: 글꼴이 커지지 않았다", 2.0f, node.layoutInfo.density.fontScale, 0.01f)
    }

    private fun wipeQuestions(name: String) {
        show(2.0f) { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, unbackedRecords = true) }
        rule.onNodeWithTag("about-wipe").performScrollTo().performClick()
        rule.waitForIdle()
        assertFullyVisibleWithoutScrolling("$name 첫 확인")
        rule.onNodeWithTag("wipe-step1-next").performClick()
        rule.waitForIdle()
        assertFullyVisibleWithoutScrolling("$name 마지막 확인")
        assertNothingIsClippedOrOverlapping("$name 마지막 확인", dialogOnly = true)
    }

    @Test
    @Config(qualifiers = "ko-w320dp-h569dp", fontScale = 2.0f)
    fun theWipeWarningShowsAtOnceOnANarrowScreenWithLargeText() = wipeQuestions("320x569")

    @Test
    @Config(qualifiers = "ko-w569dp-h296dp-land", fontScale = 2.0f)
    fun theWipeWarningShowsAtOnceOnALowLandscapeScreenWithLargeText() = wipeQuestions("569x296")
}
