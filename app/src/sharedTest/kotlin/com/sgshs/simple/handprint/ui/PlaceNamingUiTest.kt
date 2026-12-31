package com.sgshs.simple.handprint.ui

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.backup.readLastBackup
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.PlaceData
import com.sgshs.simple.handprint.data.PlaceEntity
import com.sgshs.simple.handprint.data.RenameResult
import com.sgshs.simple.handprint.data.VisitEntity
import com.sgshs.simple.handprint.data.VisitItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 장소 이름 칸과 하루 카드의 단추(0.3 T4). JVM(Robolectric)과 에뮬레이터 둘 다 돈다. 값은 전부 합성이다. */
@RunWith(AndroidJUnit4::class)
class PlaceNamingUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private fun s(@StringRes id: Int, vararg args: Any) = app.getString(id, *args)

    @Before
    fun clean() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
        runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }
    }

    @After
    fun leaveNothing() = clean()

    private val saved = ArrayList<String>()
    private var answer = RenameResult.SAVED

    private fun place(name: String?) = Load.Ready(PlaceData("p", name, "HOME", listOf(20250305), 3_600_000))

    private fun showPlace(name: String? = null, startEditing: Boolean = false) {
        rule.setContent {
            AppTheme { PlaceContent(SummaryPeriod.All, place(name), {}, {}, { saved.add(it); answer }, startEditing) }
        }
    }

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun editable() = rule.onNodeWithTag("place-name-field").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun openEditor() {
        rule.onNodeWithTag("place-list").performScrollToNode(hasTestTag("place-name-open"))
        rule.onNodeWithTag("place-name-open").performClick()
        rule.waitForIdle()
    }

    private fun press(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun anUnnamedPlaceOffersToNameItAndSavingClosesTheBox() {
        showPlace()
        rule.onNodeWithTag("place-name-open").assert(hasText(s(R.string.place_name_add)))
        openEditor()
        rule.onNodeWithText(s(R.string.place_name_help)).assertIsDisplayed()
        rule.onNodeWithTag("place-name-field").performTextInput("엄마 집")
        press("place-name-save")
        assertEquals(listOf("엄마 집"), saved)
        rule.onNodeWithTag("place-name-editor").assertDoesNotExist()
    }

    @Test
    fun aNamedPlaceStartsWithItsNameAndClearingItSavesAnEmptyName() {
        showPlace("우리 집")
        rule.onNodeWithTag("place-name-open").assert(hasText(s(R.string.place_name_edit)))
        openEditor()
        assertEquals("우리 집", editable())
        rule.onNodeWithTag("place-name-field").performTextClearance()
        rule.onNodeWithTag("place-name-field").performImeAction()
        rule.waitForIdle()
        assertEquals(listOf(""), saved)
    }

    @Test
    fun cancelSavesNothingAndTheBoxStartsOverNextTime() {
        showPlace("우리 집")
        openEditor()
        rule.onNodeWithTag("place-name-field").performTextInput("!!")
        press("place-name-cancel")
        assertEquals(emptyList<String>(), saved)
        openEditor()
        assertEquals("우리 집", editable())
    }

    @Test
    fun whenOtherWorkIsRunningTheBoxStaysWithWhatWasTyped() {
        answer = RenameResult.BUSY
        showPlace(startEditing = true)
        rule.onNodeWithTag("place-name-field").performTextInput("엄마 집")
        press("place-name-save")
        rule.onNodeWithTag("place-name-error").assert(hasText(s(R.string.place_name_busy)))
        assertEquals("엄마 집", editable())
        answer = RenameResult.FAILED
        press("place-name-save")
        rule.onNodeWithTag("place-name-error").assert(hasText(s(R.string.place_name_failed)))
        answer = RenameResult.SAVED
        press("place-name-save")
        rule.onNodeWithTag("place-name-editor").assertDoesNotExist()
    }

    @Test
    fun lineBreaksNeverEnterTheBoxAndAPasteIsCutAtFortyCharacters() {
        showPlace(startEditing = true)
        rule.onNodeWithTag("place-name-field").performTextReplacement("엄마\n\u202E집")
        assertEquals("엄마집", editable())
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        rule.onNodeWithTag("place-name-field").performTextReplacement(family.repeat(50))
        assertEquals(family.repeat(40), editable())
        rule.onNodeWithText(s(R.string.place_name_count, 40, 40)).assertIsDisplayed()
        // 꽉 찬 칸에 더 치면 그대로다(끝 글자가 밀려 나가지 않는다).
        rule.onNodeWithTag("place-name-field").performTextReplacement("가".repeat(40))
        rule.onNodeWithTag("place-name-field").performTextInput("나")
        assertEquals("가".repeat(40), editable())
    }

    @Test
    fun whatWasBeingTypedSurvivesRotationAndARestoredApp() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent { AppTheme { PlaceContent(SummaryPeriod.All, place("우리 집"), {}, {}, { saved.add(it); answer }) } }
        openEditor()
        rule.onNodeWithTag("place-name-field").performTextReplacement("쓰던 글")
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("쓰던 글", editable())
        assertEquals(emptyList<String>(), saved)
    }

    @Test
    fun theDayCardShowsTheNameAndItsButtonDoesNotFlyTheMap() {
        val t = 1_741_132_800_000L
        fun visit(type: String?, key: String?, name: String?, from: Long) =
            VisitItem(t + from, t + from + 3_600_000, 540, 540, 20250305, 20250305, 0, type, key, name)
        val items = listOf(visit("HOME", "p1", "엄마 집", 0), visit("UNKNOWN", "p2", "단골 카페", 7_200_000), visit("UNKNOWN", "p3", null, 14_400_000), visit("UNKNOWN", null, null, 21_600_000))
        val named = ArrayList<String>()
        val flown = ArrayList<Int>()
        rule.setContent {
            AppTheme {
                DayContent(20250305, Load.Ready(DayData(20250305, items, 0)), true, true, {}, {}, {}, onItemClick = { flown.add(it) }, onNamePlace = { named.add(it) })
            }
        }
        val list = rule.onNodeWithTag("day-list")
        list.performScrollToNode(hasText("엄마 집"))
        rule.onNodeWithText("엄마 집").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.day_visit, s(R.string.type_home))).assertExists()
        list.performScrollToNode(hasText("단골 카페"))
        rule.onNodeWithText(s(R.string.day_visit_plain)).assertExists()

        list.performScrollToNode(hasTestTag("day-name-2"))
        rule.onNodeWithTag("day-name-2").assertTextContains(s(R.string.place_name_add)).performClick()
        assertEquals(listOf("p3"), named)
        assertEquals(emptyList<Int>(), flown)
        list.performScrollToNode(hasTestTag("day-name-0"))
        // 화면 읽기는 어느 곳의 단추인지 말한다.
        rule.onNodeWithTag("day-name-0").assert(hasContentDescription(s(R.string.day_name_edit_desc, "엄마 집")))
        list.performScrollToNode(hasText("엄마 집"))
        rule.onNodeWithText("엄마 집").performClick()
        assertEquals(listOf(0), flown)
        // 장소를 모르는 방문에는 단추가 없다.
        list.performScrollToNode(hasTestTag("day-name-2"))
        rule.onNodeWithTag("day-name-3").assertDoesNotExist()
    }

    // ---- 진짜 앱 ----

    private fun seed() = runBlocking(Dispatchers.IO) {
        val db = app.database
        db.placeDao().insertIgnore(PlaceEntity("a", "google-secret-a", 375_665_000, 1_269_780_000, createdAt = 1, updatedAt = 1))
        db.visitDao().insertIgnore(
            VisitEntity(
                id = "v", startUtcMs = 1_741_132_800_000L, endUtcMs = 1_741_136_400_000L, hierarchyLevel = 0, startOffsetMin = 540, endOffsetMin = 540,
                startLocalDate = 20250305, endLocalDate = 20250305, placeRef = "a", latE7 = 375_665_000, lngE7 = 1_269_780_000, semanticType = "UNKNOWN",
                probability = null, candidateProbability = null, firstImportId = "i", lastImportId = "i", createdAt = 1, updatedAt = 1,
            ),
        )
        MetaStore(db).noteBackupHoldsAll(1_700_000_000_000L)
    }

    private fun waitForTag(tag: String, unmerged: Boolean = false) =
        rule.waitUntil(60_000) { rule.onAllNodesWithTag(tag, useUnmergedTree = unmerged).fetchSemanticsNodes().isNotEmpty() }

    private fun stored() = runBlocking(Dispatchers.IO) { app.database.placeDao().byId("a")!!.userLabel }

    @Test
    fun aNameGivenFromTheDayCardShowsOnThePlaceTheDayAndTheSummary() {
        seed()
        rule.setContent { AppTheme { AppRoot(app, onPickFile = {}) } }
        waitForTag("home-summary")
        rule.onNodeWithTag("home-calendar").performScrollTo().performClick()
        waitForTag("day-mark-20250305", unmerged = true)
        rule.onNodeWithTag("day-20250305").performScrollTo().performClick()
        waitForTag("day-name-0")
        rule.onNodeWithTag("day-name-0").performClick()
        // 이름 칸이 바로 열린다.
        waitForTag("place-name-field")
        rule.onNodeWithTag("place-name-field").performTextInput("  단골 카페 ")
        press("place-name-save")
        waitForTag("place-list")
        rule.waitUntil(60_000) { rule.onAllNodes(hasTestTag("place-name").and(hasText("단골 카페"))).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("단골 카페", stored())
        val backup = runBlocking(Dispatchers.IO) { app.database.readLastBackup() }
        assertEquals(LastBackup.NewRecordsSince(1_700_000_000_000L), backup)

        rule.onNode(hasContentDescription(s(R.string.back_desc))).performClick()
        waitForTag("day-place-name", unmerged = true)
        rule.onNodeWithText("단골 카페").assertIsDisplayed()
        rule.onNode(hasContentDescription(s(R.string.back_desc))).performClick()
        waitForTag("day-mark-20250305", unmerged = true)
        rule.onNode(hasContentDescription(s(R.string.back_desc))).performClick()
        waitForTag("home-summary")
        // 이름만 바뀌어도 홈 카드가 다시 권한다.
        waitForTag("home-backup-status")
        rule.waitUntil(60_000) { rule.onAllNodes(hasTestTag("home-backup-status").and(hasText(s(R.string.backup_status_new, backupDayLabel(app, 1_700_000_000_000L))))).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("home-summary").performScrollTo().performClick()
        waitForTag("summary-list")
        rule.waitUntil(60_000) { runCatching { rule.onNodeWithTag("summary-list").performScrollToNode(hasTestTag("summary-place-1")) }.isSuccess }
        rule.onNodeWithTag("summary-place-1").assert(hasText("1. 단골 카페"))
    }
}
