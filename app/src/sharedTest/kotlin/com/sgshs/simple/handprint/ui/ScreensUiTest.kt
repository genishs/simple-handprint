package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.R
import org.junit.Assert.assertFalse
import com.sgshs.simple.handprint.map.MapDay
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.sgshs.simple.handprint.data.ActivityItem
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.data.VisitItem
import com.sgshs.simple.handprint.data.WipeReport
import com.sgshs.simple.handprint.importer.FailureKind
import com.sgshs.simple.handprint.importer.ImportCounts
import com.sgshs.simple.handprint.importer.ImportDoneSummary
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportProgress
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.MergeCounts
import com.sgshs.simple.handprint.importer.BACKUP_FORMAT_KIND
import com.sgshs.simple.handprint.importer.UtcRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 화면 하나하나의 그림과 눌렀을 때의 반응(0.1-plan.md T8). 상태를 받아 그리기만 하는 화면을 직접 그려 본다 — DB 도 앱도 필요 없다.
 * JVM(Robolectric)과 에뮬레이터 둘 다 돈다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class ScreensUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)
    private fun p(@PluralsRes id: Int, n: Long, vararg args: Any) = context.resources.plural(id, n, *args)

    /** 시험 기기의 언어(Robolectric 은 en-US, 에뮬레이터는 그 기기의 언어)로 기대값을 만든다 — 어느 언어에서도 같은 시험이 통과해야 한다. 언어별 표기는 `LocaleDisplayTest` 가 못 박는다. */
    private val locale get() = context.displayStyle().locale

    private fun counts(
        new: MergeCounts = MergeCounts(10, 5, 200, 0, 0), updated: MergeCounts = MergeCounts(0, 0, 0, 0, 0), unchanged: MergeCounts = MergeCounts(0, 0, 0, 0, 0),
        noLevel: Long = 0, skipped: Long = 0, unknownKinds: Long = 0,
    ) = ImportCounts(
        visits = MergeCounts(new.new, updated.new, unchanged.new, new.inFileDup, new.keyConflict),
        activities = MergeCounts(new.updated, updated.updated, unchanged.updated, 0, 0),
        pathPoints = MergeCounts(new.unchanged, updated.unchanged, unchanged.unchanged, 0, 0),
        visitsNoLevel = noLevel, skippedSegments = skipped, unknownKinds = unknownKinds, memoriesSeen = 0,
    )

    private fun done(
        counts: ImportCounts = counts(), already: Boolean = false, range: UtcRange? = UtcRange(1_741_132_800_000, 1_741_132_800_000 + 86_400_000L * 30),
        previous: UtcRange? = null,
    ) = ImportEnd.Done(ImportDoneSummary(counts, already, range, previous, sizeBytes = 1_000, elapsedMs = 10))

    private fun showFlow(state: ImportUiState, onConfirm: () -> Unit = {}, onCancel: () -> Unit = {}, onDismiss: () -> Unit = {}, onCalendar: () -> Unit = {}) {
        rule.setContent { AppTheme { ImportFlowScreen(state, onConfirm, onCancel, onDismiss, onCalendar) } }
    }

    // ---- 가져오기 확인(외부 앱이 보낸 파일) ----

    @Test
    fun theConfirmScreenShowsNameAndSizeAndOnlyThePressedButtonActs() {
        var confirmed = 0
        var cancelled = 0
        showFlow(ImportUiState.Confirm("from-other-app.json", 1_500_000, overLimit = false), onConfirm = { confirmed++ }, onCancel = { cancelled++ })
        rule.onNodeWithText(s(R.string.confirm_title)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.confirm_name, "from-other-app.json")).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.confirm_from_other_app)).assertIsDisplayed()
        assertEquals("보이기만 해서는 시작하지 않는다", 0, confirmed)
        rule.onNodeWithText(s(R.string.confirm_cancel)).performClick()
        assertEquals(1, cancelled)
        assertEquals(0, confirmed)
        rule.onNodeWithText(s(R.string.confirm_go)).performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun theConfirmScreenCopesWithAnUnknownNameAndSize() {
        showFlow(ImportUiState.Confirm(null, null, overLimit = false))
        rule.onNodeWithText(s(R.string.confirm_name_unknown)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.confirm_size_unknown)).assertIsDisplayed()
    }

    @Test
    fun aFileOverTheLimitOffersNoImportButtonOnlyClose() {
        var cancelled = 0
        showFlow(ImportUiState.Confirm("huge.json", 5L shl 30, overLimit = true), onCancel = { cancelled++ })
        rule.onNodeWithText(s(R.string.import_too_large)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.confirm_go)).assertCountEquals(0)
        rule.onNodeWithText(s(R.string.import_close)).performClick()
        assertEquals(1, cancelled)
    }

    // ---- 진행 ----

    @Test
    fun progressShowsAPercentWithACancelButton() {
        var cancelled = 0
        showFlow(ImportUiState.Running(ImportProgress(ImportProgress.Phase.READING, 50, 100, 7)), onCancel = { cancelled++ })
        rule.onNodeWithText(s(R.string.import_running_percent, 50)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.import_cancel)).performClick()
        assertEquals(1, cancelled)
    }

    @Test
    fun withoutAKnownSizeProgressShowsTheNumberOfItemsRead() {
        showFlow(ImportUiState.Running(ImportProgress(ImportProgress.Phase.READING, 50, null, 7)))
        rule.onNodeWithText(p(R.plurals.import_running_segments, 7, 7)).assertIsDisplayed()
    }

    // ---- 결과 ----

    @Test
    fun theResultShowsThePeriodAndTheThreeRowsAndHidesRowsThatAreZero() {
        showFlow(ImportUiState.Ended(done()))
        rule.onNodeWithText(s(R.string.result_title_done)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.result_row_new, "10", "5", "200")).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.result_row_updated, "0", "0", "0")).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.result_row_unchanged, "0", "0", "0")).assertIsDisplayed()
        // 0 이 아닐 때만 보이는 줄들
        rule.onAllNodesWithText(p(R.plurals.result_in_file_dup, 0, "0"), substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(p(R.plurals.result_key_conflict, 0, "0"), substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(p(R.plurals.result_skipped, 0, "0"), substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(p(R.plurals.result_unknown_kinds, 0, "0"), substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(s(R.string.import_already)).assertCountEquals(0)
        rule.onAllNodesWithTag("result-period-note").assertCountEquals(0)
    }

    @Test
    fun inFileDuplicatesKeyConflictsAndSkippedAreShownWhenNotZeroButNotTheMissingLevel() {
        val c = counts(new = MergeCounts(10, 5, 200, 3, 2), noLevel = 4, skipped = 6, unknownKinds = 1)
        showFlow(ImportUiState.Ended(done(counts = c)))
        // 파일 내 중복은 방문 3 (경로 점 합은 0), 키 충돌은 방문 2
        rule.onNodeWithText(p(R.plurals.result_in_file_dup, 3, "3")).assertIsDisplayed()
        rule.onNodeWithText(p(R.plurals.result_key_conflict, 2, "2")).assertIsDisplayed()
        // 계층이 없는 방문의 수는 자료에만 남는다. 「계층」·「모름」은 화면의 말이 아니다.
        rule.onAllNodesWithText("계층", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("모름", substring = true).assertCountEquals(0)
        rule.onNodeWithText(p(R.plurals.result_skipped, 6, "6")).assertIsDisplayed()
        rule.onNodeWithText(p(R.plurals.result_unknown_kinds, 1, "1")).assertIsDisplayed()
    }

    private val day = 86_400_000L
    private val prevRange = UtcRange(1_700_000_000_000, 1_741_132_800_000)

    @Test
    fun aFileThatStartsLaterSaysSoWithoutCallingItShorter() {
        // 앞은 늦지만 뒤로는 더 긴 파일(기록이 더 많을 수 있다): 늦게 시작한다는 사실만 말한다
        showFlow(ImportUiState.Ended(done(range = UtcRange(prevRange.startUtcMs + 30 * day, prevRange.endUtcMs + 90 * day), previous = prevRange)))
        rule.onNodeWithText(s(R.string.result_starts_later)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.result_ends_earlier)).assertCountEquals(0)
        rule.onAllNodesWithText("기간이 줄었", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("기간이 짧", substring = true).assertCountEquals(0)
    }

    @Test
    fun aFileWithOnlyTheFirstHalfSaysItEndsEarlier() {
        // 0.1 인수 기준 3: 앞쪽 절반만 담은 파일에 알림이 뜬다
        val half = (prevRange.startUtcMs + prevRange.endUtcMs) / 2
        showFlow(ImportUiState.Ended(done(range = UtcRange(prevRange.startUtcMs, half), previous = prevRange)))
        rule.onNodeWithText(s(R.string.result_ends_earlier)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.result_starts_later)).assertCountEquals(0)
    }

    @Test
    fun aDifferenceOfUpToOneDayShowsNoPeriodNote() {
        showFlow(ImportUiState.Ended(done(range = UtcRange(prevRange.startUtcMs + day, prevRange.endUtcMs - day), previous = prevRange)))
        rule.onAllNodesWithTag("result-period-note").assertCountEquals(0)
    }

    @Test
    fun thePeriodNoteRule() {
        fun of(range: UtcRange?, previous: UtcRange?) = ImportDoneSummary(counts(), false, range, previous, 1, 1).let { it.startsLater to it.endsEarlier }
        val s = prevRange.startUtcMs
        val e = prevRange.endUtcMs
        assertEquals("앞이 하루 넘게 늦음", true to false, of(UtcRange(s + day + 1, e), prevRange))
        assertEquals("앞이 딱 하루 늦음", false to false, of(UtcRange(s + day, e), prevRange))
        assertEquals("뒤가 하루 넘게 이름", false to true, of(UtcRange(s, e - day - 1), prevRange))
        assertEquals("뒤가 딱 하루 이름", false to false, of(UtcRange(s, e - day), prevRange))
        assertEquals("둘 다", true to true, of(UtcRange(s + 2 * day, e - 2 * day), prevRange))
        assertEquals("같은 기간", false to false, of(prevRange, prevRange))
        assertEquals("더 넓음", false to false, of(UtcRange(s - 100 * day, e + 100 * day), prevRange))
        assertEquals("처음 가져오는 것", false to false, of(prevRange, null))
        assertEquals("이번 파일에 구간이 없음(따로 말한다)", false to false, of(null, prevRange))
    }

    // ---- 작은 화면 수정(0.2-plan.md T7) ----

    @Test
    fun beforeTheFirstDrawingASmallProgressPillSitsAtTheTopLeftOfTheMap() {
        rule.setContent { AppTheme { Box(Modifier.size(300.dp).testTag("box")) { MapNoteOverlay(MapNote.LOADING) } } }
        rule.onNodeWithTag("map-progress", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.map_loading)).assertIsDisplayed()
        val box = rule.onNodeWithTag("box").getBoundsInRoot()
        val note = rule.onNodeWithTag("map-note").getBoundsInRoot()
        val mark = rule.onNodeWithTag("map-progress", useUnmergedTree = true).getBoundsInRoot()
        val text = rule.onNodeWithText(s(R.string.map_loading), useUnmergedTree = true).getBoundsInRoot()
        assertTrue("왼쪽 위: $note / $box", note.left - box.left <= 12.dp && note.top - box.top <= 12.dp)
        assertTrue("가운데를 가리지 않는다: $note", note.bottom < box.top + 60.dp)
        assertTrue("표시와 글이 한 줄: $mark / $text", mark.right <= text.left && mark.top < text.bottom && text.top < mark.bottom)
    }

    @Test
    fun theLoadingMarkDoesNotSwallowTouchesOnTheMap() {
        var taps = 0
        rule.setContent {
            AppTheme {
                Box(Modifier.size(300.dp)) {
                    Box(Modifier.size(300.dp).testTag("under").clickable { taps++ })
                    MapNoteOverlay(MapNote.LOADING)
                }
            }
        }
        val under = rule.onNodeWithTag("under").fetchSemanticsNode().boundsInRoot
        val pill = rule.onNodeWithTag("map-note").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("under").performTouchInput { click(pill.center - under.topLeft) }
        rule.waitForIdle()
        assertEquals("알약 위를 눌러도 아래의 지도에 닿는다", 1, taps)
    }

    @Test
    fun theOtherMapNotesHaveNoProgressMark() {
        var note by mutableStateOf<MapNote?>(MapNote.OFFLINE)
        rule.setContent { AppTheme { Box(Modifier.size(300.dp)) { MapNoteOverlay(note) } } }
        for (n in listOf(MapNote.OFFLINE, MapNote.NO_LOCATION, MapNote.LOAD_FAILED, null)) {
            note = n
            rule.waitForIdle()
            rule.onAllNodesWithTag("map-progress", useUnmergedTree = true).assertCountEquals(0)
            rule.onAllNodesWithTag("map-note").assertCountEquals(if (n == null) 0 else 1)
        }
    }

    @Test
    fun theProgressMarkGoesAwayWhenDrawnOrWhenTilesCannotBeFetched() {
        val some: Load<MapDay> = Load.Ready(MapDay(listOf(intArrayOf(1, 2, 3, 4)), emptyList(), emptyList()))
        assertEquals(MapNote.LOADING, mapNote(offline = false, day = some, drawn = false))
        assertEquals(MapNote.LOADING, mapNote(offline = false, day = Load.Loading, drawn = false))
        assertEquals("그려지면 치운다", null, mapNote(offline = false, day = some, drawn = true))
        assertEquals("타일을 못 받으면 치운다", MapNote.OFFLINE, mapNote(offline = true, day = some, drawn = false))
        assertEquals(MapNote.OFFLINE, mapNote(offline = true, day = some, drawn = true))
        assertEquals(MapNote.LOAD_FAILED, mapNote(offline = false, day = Load.Failed, drawn = false))
        assertEquals(MapNote.NO_LOCATION, mapNote(offline = false, day = Load.Ready(MapDay(emptyList(), emptyList(), emptyList())), drawn = false))
    }

    @Test
    fun aCancelledImportIsTitledAsCancelledNotAsAFailure() {
        showFlow(ImportUiState.Ended(ImportEnd.Cancelled))
        rule.onNodeWithText(s(R.string.result_title_cancelled)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.result_title_problem)).assertCountEquals(0)
    }

    @Test
    fun aFailedImportKeepsTheProblemTitle() {
        showFlow(ImportUiState.Ended(ImportEnd.NotJson))
        rule.onNodeWithText(s(R.string.result_title_problem)).assertIsDisplayed()
    }

    @Test
    fun theMapTextOnTheAboutScreenHasOneParagraphPerBulletAndNoBackticks() {
        val body = s(R.string.about_map_body)
        val lines = body.split('\n')
        assertEquals("글머리표 다섯 줄", 5, lines.size)
        assertTrue("줄마다 글머리표로 시작한다", lines.all { it.startsWith("• ") })
        assertFalse("백틱이 보이지 않는다", body.contains('`'))
    }

    @Test
    fun everyTextStyleWrapsByWords() {
        var styles: List<TextStyle> = emptyList()
        var ambient: TextStyle? = null
        rule.setContent {
            AppTheme {
                val t = MaterialTheme.typography
                styles = listOf(
                    t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
                    t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall,
                )
                ambient = LocalTextStyle.current
            }
        }
        rule.waitForIdle()
        assertEquals(15, styles.size)
        assertTrue("글 모양 전부", styles.all { it.lineBreak.wordBreak == LineBreak.WordBreak.Phrase })
        assertEquals("모양을 지정하지 않은 글도", LineBreak.WordBreak.Phrase, ambient!!.lineBreak.wordBreak)
        // 폰 언어가 아니라 문구의 언어로 끊는다
        assertTrue("글의 언어", styles.all { it.localeList == LocaleList("ko-KR") })
        assertEquals(LocaleList("ko-KR"), ambient!!.localeList)
    }

    @Test
    fun aFileImportedBeforeIsSaidSo() {
        showFlow(ImportUiState.Ended(done(already = true)))
        rule.onNodeWithText(s(R.string.import_already)).assertIsDisplayed()
    }

    @Test
    fun anEmptyFileSaysThereWasNothingToImportAndOffersNoCalendarButton() {
        showFlow(ImportUiState.Ended(done(counts = counts(new = MergeCounts(0, 0, 0, 0, 0)), range = null)))
        rule.onNodeWithText(s(R.string.result_no_period)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.result_open_calendar)).assertCountEquals(0)
    }

    @Test
    fun aDoneResultOffersTheCalendarAndTheOkButtonDismisses() {
        var dismissed = 0
        var calendar = 0
        showFlow(ImportUiState.Ended(done()), onDismiss = { dismissed++ }, onCalendar = { calendar++ })
        rule.onNodeWithText(s(R.string.result_open_calendar)).performClick()
        assertEquals(1, calendar)
        rule.onNodeWithText(s(R.string.import_ok)).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun everyKindOfProblemSaysNothingChanged() {
        val cases: Map<ImportEnd, Int> = mapOf(
            ImportEnd.UnsupportedFormat to R.string.import_unsupported,
            ImportEnd.Failed(FailureKind.TRUNCATED) to R.string.import_failed_broken,
            ImportEnd.Failed(FailureKind.SYNTAX) to R.string.import_failed_broken,
            ImportEnd.Failed(FailureKind.OTHER) to R.string.import_failed_other,
            ImportEnd.Failed(FailureKind.IO) to R.string.import_failed_other,
            ImportEnd.Cancelled to R.string.import_cancelled,
            ImportEnd.NotJson to R.string.import_not_json,
            ImportEnd.EmptyFile to R.string.import_empty_file,
            ImportEnd.CannotOpen to R.string.import_cannot_open,
            ImportEnd.TooLarge to R.string.import_too_large,
        )
        for ((end, text) in cases) {
            val message = s(text)
            assertEquals("끝 안내는 「아무것도 바뀌지 않았습니다」를 말한다: $end", true, message.contains("아무것도 바뀌지 않았습니다"))
        }
        // 화면 하나를 실제로 그려 확인한다(하나씩 다시 그리려면 새 화면이 필요해 대표 두 가지만)
        showFlow(ImportUiState.Ended(ImportEnd.UnsupportedFormat))
        rule.onNodeWithText(s(R.string.result_title_problem)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.import_unsupported)).assertIsDisplayed()
    }

    @Test
    fun theWipeResultSaysWhatIsLeft() {
        showFlow(ImportUiState.Ended(ImportEnd.Wiped(WipeReport(0, 0, 0))))
        rule.onNodeWithText(s(R.string.wipe_done_title)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.wipe_done_clean)).assertIsDisplayed()
    }

    @Test
    fun aWipeThatLeftSomethingBehindIsNotReportedAsDone() {
        showFlow(ImportUiState.Ended(ImportEnd.Wiped(WipeReport(rowsLeft = 3, copiesLeft = 1, otherFilesLeft = 2))))
        rule.onNodeWithText(s(R.string.wipe_left_title)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.wipe_left_body, "3", "1", "2")).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.wipe_done_clean)).assertCountEquals(0)
    }

    @Test
    fun theWipingStateShowsAProgressNote() {
        showFlow(ImportUiState.Wiping)
        rule.onNodeWithText(s(R.string.wipe_running)).assertIsDisplayed()
    }

    // ---- 홈 ----

    private fun home(o: Load<Overview>, onPick: () -> Unit = {}, onCal: () -> Unit = {}, onSettings: () -> Unit = {}, onAbout: () -> Unit = {}, onGuide: () -> Unit = {}, onWhat: () -> Unit = {}) {
        rule.setContent { AppTheme { HomeScreen(o, onPick, onCal, onSettings, onAbout, onGuide, onWhat) } }
    }

    private fun record(id: String = "r1", status: String = "DONE", format: String? = "DEVICE_EXPORT", name: String? = "my-export.json") = ImportRecordEntity(
        id = id, startedAt = 1_741_132_800_000, finishedAt = 1_741_132_805_000, status = status, sourceName = name, sizeBytes = 2_500_000, sha256 = null, formatKind = format,
        rangeStartUtcMs = 1_700_000_000_000, rangeEndUtcMs = 1_741_132_800_000, visitsNew = 12, activitiesNew = 8, pathPointsNew = 300, visitsUnchanged = 1,
    )

    @Test
    fun theEmptyHomeSaysThereIsNothingYetAndTheButtonsReact() {
        var picked = 0
        var settings = 0
        var about = 0
        home(Load.Ready(Overview(0, 0, 0, null, null, null)), onPick = { picked++ }, onSettings = { settings++ }, onAbout = { about++ })
        rule.onNodeWithText(s(R.string.home_empty)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.import_pick_file)).performScrollTo().performClick()
        rule.onNodeWithText(s(R.string.home_open_settings)).performScrollTo().performClick()
        rule.onNodeWithText(s(R.string.home_open_about)).performScrollTo().performClick()
        assertEquals(listOf(1, 1, 1), listOf(picked, settings, about))
        // 비어 있으면 볼 날이 없다. 「가져오기 기록」은 설정에 있다.
        rule.onAllNodesWithText(s(R.string.home_open_calendar)).assertCountEquals(0)
        rule.onAllNodesWithText(s(R.string.home_open_history)).assertCountEquals(0)
    }

    @Test
    fun theHomeLinksToTheExportGuideWhetherOrNotThereAreRecords() {
        var guide = 0
        home(Load.Ready(Overview(1234, 567, 89_000, 20240301, 20250305, record())), onGuide = { guide++ })
        rule.onNodeWithText(s(R.string.home_export_guide_link)).performScrollTo().performClick()
        assertEquals(1, guide)
        // 기록이 있으면 빈 화면용 버튼은 없다
        rule.onAllNodesWithTag("home-empty-guide").assertCountEquals(0)
    }

    @Test
    fun theEmptyHomeOffersTheExportGuideOnlyOnce() {
        var guide = 0
        home(Load.Ready(Overview(0, 0, 0, null, null, null)), onGuide = { guide++ })
        rule.onNodeWithText(s(R.string.home_empty_guide_hint)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("home-empty-guide").performScrollTo().performClick()
        assertEquals(1, guide)
        // 비어 있으면 카드의 단추 하나뿐이다: 아래 링크는 없다
        rule.onAllNodesWithTag("home-export-guide").assertCountEquals(0)
        rule.onAllNodesWithText("내보내는 법", substring = true).assertCountEquals(1)
    }

    @Test
    fun theHomeShowsPeriodCountsAndTheLastImport() {
        home(Load.Ready(Overview(1234, 567, 89_000, 20240301, 20250305, record())))
        rule.onNodeWithText(s(R.string.home_summary_title)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.home_period, DisplayFormat.fullDate(20240301, locale), DisplayFormat.fullDate(20250305, locale))).assertIsDisplayed()
        rule.onNodeWithText(Labels.counts(context.resources, 1234, 567, 89_000)).assertIsDisplayed()
        rule.onNodeWithText("320", substring = true).assertIsDisplayed() // 새로 들어온 방문 12 + 이동 8 + 경로 점 300 (이 줄의 나머지 문구는 번역마다 다르다)
    }

    @Test
    fun theHomeCopesWithLoadingAndFailure() {
        home(Load.Loading)
        rule.onNodeWithText(s(R.string.loading)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.import_pick_file)).assertIsEnabled()
    }

    @Test
    fun theHomeShowsAFailureNote() {
        home(Load.Failed)
        rule.onNodeWithText(s(R.string.load_failed)).assertIsDisplayed()
    }

    // ---- 달력 ----

    private fun dayNumberWeight(date: Int, number: String): FontWeight? {
        val results = ArrayList<TextLayoutResult>()
        rule.onNode(hasText(number).and(hasAnyAncestor(hasTestTag("day-$date"))), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().layoutInput.style.fontWeight
    }

    @Test
    fun aDayWithRecordsHasARoundBackgroundAndABoldNumber() {
        calendar(marks = setOf(20250305))
        rule.onNodeWithTag("day-mark-20250305", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("day-mark-20250306", useUnmergedTree = true).assertDoesNotExist()
        // 색만으로 가르지 않는다
        assertEquals(FontWeight.Bold, dayNumberWeight(20250305, "5"))
        assertEquals(FontWeight.Normal, dayNumberWeight(20250306, "6"))
        rule.onNodeWithText(s(R.string.calendar_hint)).performScrollTo().assertIsDisplayed()
        assertFalse("점이 아니라 바탕으로 말한다", s(R.string.calendar_hint).contains("점이"))
    }

    @Test
    fun theRoundBackgroundStaysInsideItsCellWithRoomAboveAndBelow() {
        calendar(marks = setOf(20250305, 20250312))
        val cell = rule.onNodeWithTag("day-20250305").getBoundsInRoot()
        val mark = rule.onNodeWithTag("day-mark-20250305", useUnmergedTree = true).getBoundsInRoot()
        val below = rule.onNodeWithTag("day-mark-20250312", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("위 여백", mark.top - cell.top >= 3.dp)
        assertTrue("아래 여백", cell.bottom - mark.bottom >= 3.dp)
        assertTrue("윗줄과 아랫줄의 바탕이 붙지 않는다", below.top - mark.bottom >= 7.dp)
    }

    private fun calendar(
        marks: Set<Int>?, canPrev: Boolean = true, canNext: Boolean = true, hasRecords: Boolean = true, loading: Boolean = false,
        onDay: (Int) -> Unit = {}, onPrev: () -> Unit = {}, onNext: () -> Unit = {}, onFirst: () -> Unit = {}, onLast: () -> Unit = {},
    ) {
        rule.setContent {
            AppTheme {
                CalendarContent(2025, 3, marks, false, hasRecords, loading, canPrev, canNext, true, onPrev, onNext, onFirst, onLast, onDay, onBack = {})
            }
        }
    }

    @Test
    fun onlyDaysWithRecordsCanBePressedAndPressingOpensThatDay() {
        val opened = ArrayList<Int>()
        calendar(setOf(20250305, 20250310), onDay = { opened += it })
        rule.onNodeWithText(DisplayFormat.monthYear(2025, 3, locale)).assertIsDisplayed()
        rule.onNodeWithTag("day-20250305").assertHasClickAction()
        rule.onNodeWithTag("day-20250306").assert(hasNoClickAction())
        rule.onNodeWithTag("day-20250305").performClick()
        rule.onNodeWithTag("day-20250310").performClick()
        assertEquals(listOf(20250305, 20250310), opened)
        // 모든 날(31 개)이 그려진다
        for (d in 1..31) rule.onNodeWithTag("day-${20250300 + d}").assertExists()
        rule.onNodeWithTag("day-20250332").assertDoesNotExist()
    }

    @Test
    fun theMonthButtonsReactAndTheLimitsAreDisabled() {
        var prev = 0
        var next = 0
        var first = 0
        var last = 0
        calendar(emptySet(), canPrev = true, canNext = false, onPrev = { prev++ }, onNext = { next++ }, onFirst = { first++ }, onLast = { last++ })
        rule.onNodeWithTag("calendar-prev").assertIsEnabled().performClick()
        rule.onNodeWithTag("calendar-next").assertIsNotEnabled()
        rule.onNodeWithTag("calendar-first").performClick()
        rule.onNodeWithTag("calendar-last").performClick()
        assertEquals(listOf(1, 0, 1, 1), listOf(prev, next, first, last))
    }

    @Test
    fun whileTheMarksAreStillLoadingTheGridIsThereWithoutDotsOrClicks() {
        calendar(null)
        rule.onNodeWithTag("calendar-grid").assertIsDisplayed()
        rule.onNodeWithTag("day-20250305").assert(hasNoClickAction())
    }

    @Test
    fun aCalendarWithoutRecordsSaysSo() {
        calendar(emptySet(), hasRecords = false)
        rule.onNodeWithText(s(R.string.calendar_empty)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.calendar_prev)).assertCountEquals(0)
    }

    // ---- 하루 ----

    private val t0 = 1_741_132_800_000L // 2025-03-05T00:00Z = +9 시간대로 09:00

    private fun visit(level: Int, type: String?, startMin: Int, lenMin: Int, offset: Int = 540, startDate: Int = 20250305, endDate: Int = startDate) =
        VisitItem(t0 + startMin * 60_000L, t0 + (startMin + lenMin) * 60_000L, offset, offset, startDate, endDate, level, type)

    private fun day(date: Int = 20250305, data: Load<DayData>, canPrev: Boolean = true, canNext: Boolean = true, onPrev: () -> Unit = {}, onNext: () -> Unit = {}) {
        rule.setContent { AppTheme { DayContent(date, data, canPrev, canNext, onPrev, onNext, {}) } }
    }

    @Test
    fun theDayListsVisitsAndActivitiesWithTypesDurationsAndBothOverlappingLevels() {
        val items = listOf(
            visit(0, "WORK", 0, 90),
            visit(1, "INFERRED_WORK", 0, 90), // 같은 시각의 겹친 방문 — 둘 다 보인다(인수 기준 8)
            ActivityItem(t0 + 90 * 60_000L, t0 + 120 * 60_000L, 540, 540, 20250305, 20250305, "IN_SUBWAY", 5200.0),
            visit(-1, null, 150, 30), // 계층 없음 = 모름
            visit(0, "SOMETHING_NEW", 200, 1),
        )
        day(data = Load.Ready(DayData(20250305, items, 1234)))
        rule.onNodeWithText(DisplayFormat.dayTitle(20250305, locale)).assertIsDisplayed()
        rule.onNodeWithTag("day-summary").assertIsDisplayed()
        rule.onNodeWithText(Labels.counts(context.resources, 4, 1, 1234)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.day_visit, s(R.string.type_work))).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.day_visit, s(R.string.type_inferred_work))).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.day_activity, s(R.string.mode_subway))).assertIsDisplayed()
        rule.onNodeWithText(Labels.distance(context.resources, 5200.0)!!, substring = true).assertIsDisplayed()
        // 계층은 쓰는 사람에게 뜻이 없어 보이지 않는다(값 -1 도)
        rule.onAllNodesWithText("계층", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("-1", substring = true).assertCountEquals(0)
        // 표에 없는 값은 「기타」, 1분 길이는 「1분」
        rule.onNodeWithText(s(R.string.day_visit, s(R.string.type_other))).assertIsDisplayed()
    }

    @Test
    fun aMidnightCrossingItemShowsTheOtherDaysDateAndADifferentZoneShowsItsOffset() {
        // 3월 4일 23:00(+9) 에 시작해 3월 5일 아침에 끝난 방문을 5일 화면에서 본다
        val v = VisitItem(t0 - 60 * 60_000L, t0 + 60 * 60_000L, 540, 540, 20250304, 20250305, 0, "HOME")
        // 오프셋이 다른 방문: 폰(시험 기기)의 오프셋과 다른 -300 이라 UTC-5 가 붙는다
        val v2 = VisitItem(t0 + 600 * 60_000L, t0 + 660 * 60_000L, -300, -300, 20250305, 20250305, 1, "UNKNOWN")
        day(data = Load.Ready(DayData(20250305, listOf(v, v2), 0)))
        rule.onNodeWithText(DisplayFormat.shortDate(20250304, locale), substring = true).assertIsDisplayed()
        rule.onNodeWithText("UTC-5", substring = true).assertIsDisplayed()
    }

    @Test
    fun anEmptyDayLoadingAndFailureAllHaveAMessage() {
        day(data = Load.Ready(DayData(20250305, emptyList(), 0)))
        rule.onNodeWithText(s(R.string.day_empty)).assertIsDisplayed()
    }

    @Test
    fun theDayCopesWithLoadingAndFailure() {
        day(data = Load.Loading)
        rule.onNodeWithText(s(R.string.loading)).assertIsDisplayed()
    }

    @Test
    fun theDayShowsAFailureNote() {
        day(data = Load.Failed)
        rule.onNodeWithText(s(R.string.load_failed)).assertIsDisplayed()
    }

    @Test
    fun thePreviousAndNextDayButtonsReactAndCanBeDisabledAtTheEnds() {
        var prev = 0
        var next = 0
        day(data = Load.Ready(DayData(20250305, emptyList(), 0)), canPrev = false, canNext = true, onPrev = { prev++ }, onNext = { next++ })
        rule.onNodeWithTag("day-prev").assertIsNotEnabled()
        rule.onNodeWithTag("day-next").assertIsEnabled().performClick()
        assertEquals(0, prev)
        assertEquals(1, next)
    }

    // ---- 가져오기 이력 ----

    @Test
    fun theHistoryShowsEveryKindWithItsOwnLabelAndFailuresAreNotCountedAsImports() {
        val records = listOf(
            record("a", "DONE", "DEVICE_EXPORT", "good.json"),
            record("b", "FAILED", "IPHONE", "iphone.json"),
            record("c", "FAILED", "DEVICE_EXPORT", "broken.json"),
            record("d", "CANCELLED", "DEVICE_EXPORT", "cancelled.json"),
            record("e", "FAILED", null, null),
        )
        rule.setContent { AppTheme { HistoryContent(Load.Ready(records), {}) } }
        rule.onNodeWithText("good.json").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.history_counts, "320", "0", "1"), substring = true).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.history_status_unsupported)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.history_status_cancelled)).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.history_status_failed)).assertCountEquals(2)
        rule.onNodeWithText(s(R.string.history_no_name)).assertIsDisplayed()
    }

    @Test
    fun theSizeOfAFailedOrCancelledImportIsMarkedAsReadWhileTheOthersShowTheFileSize() {
        // T8 검증 nit #13-8: 끝내지 못한 가져오기의 크기는 파일 크기가 아니라 거기까지 읽은 양일 수 있다 → 「읽음」. 끝낸 것·지원하지 않는 형식(파일을 다 본 것)에는 붙이지 않는다.
        val records = listOf(
            record("a", "DONE", "DEVICE_EXPORT", "done.json"),
            record("b", "FAILED", "DEVICE_EXPORT", "failed.json"),
            record("c", "CANCELLED", "DEVICE_EXPORT", "cancelled.json"),
            record("d", "FAILED", "IPHONE", "unsupported.json"),
            record("e", "FAILED", null, "early-failure.json"),
        )
        rule.setContent { AppTheme { HistoryContent(Load.Ready(records), {}) } }
        fun card(name: String) = hasText(name)
        val read = hasText("읽음", substring = true)
        rule.onNode(card("failed.json") and read).assertExists()
        rule.onNode(card("cancelled.json") and read).assertExists()
        rule.onNode(card("early-failure.json") and read).assertExists()
        rule.onNode(card("done.json") and read).assertDoesNotExist()
        rule.onNode(card("unsupported.json") and read).assertDoesNotExist()
        rule.onAllNodes(read).assertCountEquals(3)
    }

    @Test
    fun theHistoryCopesWithEmptyLoadingAndFailure() {
        rule.setContent { AppTheme { HistoryContent(Load.Ready(emptyList()), {}) } }
        rule.onNodeWithText(s(R.string.history_empty)).assertIsDisplayed()
    }

    // ---- 정보·전부 지우기 ----

    @Test
    fun theEmptyHomeIntroducesTheAppAndKeepsTheExportGuideAsTheMainButton() {
        var what = 0
        var guide = 0
        home(Load.Ready(Overview(0, 0, 0, null, null, null)), onGuide = { guide++ }, onWhat = { what++ })
        rule.onNodeWithText(s(R.string.what_headline)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("home-empty-what").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(s(R.string.home_what_button)).performClick()
        assertEquals(1, what)
        assertEquals("설명 단추는 안내를 열지 않는다", 0, guide)
        // 순서: 「내보내는 법 보기」가 설명 단추보다 위에 있다
        val guideTop = rule.onNodeWithTag("home-empty-guide").fetchSemanticsNode().positionInRoot.y
        val whatTop = rule.onNodeWithTag("home-empty-what").fetchSemanticsNode().positionInRoot.y
        assertTrue(guideTop < whatTop)
        // 빈 홈에는 아래쪽 링크를 겹쳐 두지 않는다
        rule.onAllNodesWithTag("home-what").assertCountEquals(0)
    }

    @Test
    fun theHomeWithRecordsHasOneQuietLinkToWhatTheAppDoes() {
        var what = 0
        home(Load.Ready(Overview(1234, 567, 89_000, 20240301, 20250305, record())), onWhat = { what++ })
        rule.onNodeWithTag("home-what").performScrollTo().performClick()
        assertEquals(1, what)
        rule.onAllNodesWithTag("home-empty-what").assertCountEquals(0)
        rule.onAllNodesWithText(s(R.string.what_headline)).assertCountEquals(0)
    }

    @Test
    fun theAboutScreenLinksToWhatTheAppDoes() {
        var what = 0
        rule.setContent { AppTheme { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, onOpenWhatItDoes = { what++ }) } }
        rule.onNodeWithTag("about-what").performScrollTo().performClick()
        assertEquals(1, what)
    }

    private fun awaitTag(tag: String) = rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun awaitNoText(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    // 긴 정보 화면의 아래쪽 버튼은 먼저 스크롤해서 누른다. 대화상자는 따로 창이라 열리는 것을 기다린다(에뮬레이터에서는 한 박자 늦다).
    private fun pressWipe() {
        rule.onNodeWithTag("about-wipe").performScrollTo().performClick()
    }

    @Test
    fun wipingEverythingNeedsTwoConfirmationsAndEitherCancelStopsIt() {
        var wiped = 0
        rule.setContent { AppTheme { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = { wiped++ }, onBack = {}) } }
        rule.onNodeWithTag("about-version").assertIsDisplayed()
        // 1단계에서 취소
        pressWipe()
        awaitTag("wipe-step1-next")
        rule.onNodeWithText(s(R.string.wipe_confirm1_title)).assertExists()
        rule.onNodeWithText(s(R.string.wipe_cancel)).performClick()
        awaitNoText(s(R.string.wipe_confirm1_title))
        assertEquals(0, wiped)
        // 2단계에서 취소
        pressWipe()
        awaitTag("wipe-step1-next")
        rule.onNodeWithTag("wipe-step1-next").performClick()
        awaitTag("wipe-step2-go")
        rule.onNodeWithText(s(R.string.wipe_confirm2_title)).assertExists()
        assertEquals("첫 확인만으로는 지우지 않는다", 0, wiped)
        rule.onNodeWithText(s(R.string.wipe_cancel)).performClick()
        awaitNoText(s(R.string.wipe_confirm2_title))
        assertEquals(0, wiped)
        // 두 번 모두 확인
        pressWipe()
        awaitTag("wipe-step1-next")
        rule.onNodeWithTag("wipe-step1-next").performClick()
        awaitTag("wipe-step2-go")
        rule.onNodeWithTag("wipe-step2-go").performClick()
        awaitNoText(s(R.string.wipe_confirm2_title))
        assertEquals(1, wiped)
    }

    @Test
    fun wipingIsDisabledWithANoteWhileSomethingElseIsRunning() {
        rule.setContent { AppTheme { AboutContent("0.1.1", 1L, wipeAllowed = false, onWipe = {}, onBack = {}) } }
        rule.onNodeWithTag("about-wipe").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText(s(R.string.about_wipe_busy)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theAboutScreenKeepsTheImportantFactsInSightAndTheRestOneTapAway() {
        rule.setContent { AppTheme { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}) } }
        rule.onNodeWithText(s(R.string.about_version, "0.1.1", "1")).assertIsDisplayed()
        for (line in listOf(R.string.about_key_records, R.string.about_key_map, R.string.about_key_delete)) {
            rule.onNodeWithText(s(line)).performScrollTo().assertIsDisplayed()
        }
        // 접혀 있을 때는 긴 글이 없다
        for (tag in listOf("about-data-body", "about-map-body", "about-delete-body")) rule.onAllNodesWithTag(tag).assertCountEquals(0)
        rule.onNodeWithTag("about-more").performScrollTo().performClick()
        for (tag in listOf("about-data-body", "about-map-body", "about-delete-body")) rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(s(R.string.about_map_cache_desc)).performScrollTo().assertIsDisplayed()
        for (tag in listOf("about-privacy", "about-what", "about-feedback", "about-licenses", "about-clear-tiles", "about-wipe")) {
            rule.onNodeWithTag(tag).performScrollTo().assertHasClickAction()
        }
    }

    @Test
    fun theLicensesScreenListsWhatIsReallyInThisBuildAndTheMapDataCredits() {
        rule.setContent { AppTheme { LicensesScreen(onBack = {}) } }
        val list = rule.onNodeWithTag("licenses-list")
        fun see(text: String) {
            list.performScrollToNode(hasText(text))
            rule.onNodeWithText(text).assertIsDisplayed()
        }
        see(s(R.string.about_license_item, "OpenStreetMap 데이터(배경 타일)", "ODbL"))
        see(s(R.string.about_license_item, "Room · SQLite", "Apache-2.0"))
        see(s(R.string.about_license_item, "JSpecify", "Apache-2.0"))
        see(s(R.string.about_license_item, "CesiumJS (지도 엔진, 앱에 포함)", "Apache-2.0"))
        for (tag in listOf("about-osm-copyright", "about-osm-fixthemap")) {
            list.performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertHasClickAction()
        }
    }

    @Test
    fun theTerrainCreditListIsTheFullEnglishTextFromTheTilezenAttributionDocument() {
        rule.setContent { AppTheme { LicensesScreen(onBack = {}) } }
        val list = rule.onNodeWithTag("licenses-list")
        for (line in com.sgshs.simple.handprint.map.MapConfig.TERRAIN_ATTRIBUTIONS) {
            list.performScrollToNode(hasText("• $line"))
            rule.onNodeWithText("• $line").assertIsDisplayed()
        }
        assertEquals(12, com.sgshs.simple.handprint.map.MapConfig.TERRAIN_ATTRIBUTIONS.size)
        val usgs = "• United States 3DEP (formerly NED) and global GMTED2010 and SRTM terrain data courtesy of the U.S. Geological Survey."
        list.performScrollToNode(hasText(usgs))
        rule.onNodeWithText(usgs, substring = false).assertIsDisplayed()
    }

    @Test
    fun aRestoreIsShownAsRestoredInTheHistoryWhileAnImportStaysImported() {
        val records = listOf(
            record("a", "DONE", BACKUP_FORMAT_KIND, "my.backup"),
            record("b", "DONE", "DEVICE_EXPORT", "my-export.json"),
        )
        rule.setContent { AppTheme { HistoryContent(Load.Ready(records), {}) } }
        rule.onAllNodesWithText(s(R.string.history_status_restored)).assertCountEquals(1)
        rule.onAllNodesWithText(s(R.string.history_status_done)).assertCountEquals(1)
        assertEquals("되살림", s(R.string.history_status_restored))
    }

    @Test
    fun clearingTheMapCacheRunsTheCallbackAndSaysSo() {
        var cleared = 0
        rule.setContent { AppTheme { AboutContent("0.1.1", 1L, wipeAllowed = true, onWipe = {}, onBack = {}, onClearTileCache = { cleared++ }) } }
        rule.onAllNodesWithTag("about-clear-tiles-done").assertCountEquals(0)
        rule.onNodeWithTag("about-clear-tiles").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("about-clear-tiles-done").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, cleared)
    }

    @Test
    fun theSettingsScreenHasOneMapSwitchThatReportsTheNewValue() {
        var value = true
        var changes = 0
        rule.setContent { AppTheme { SettingsContent(mapEnabled = value, onMapEnabledChange = { value = it; changes++ }, onBack = {}) } }
        rule.onNodeWithText(s(R.string.settings_map_title)).assertIsDisplayed()
        rule.onNodeWithTag("settings-map-row").performClick()
        assertEquals(1, changes)
        assertEquals(false, value)
    }
}
