package com.sgshs.simple.handprint.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportProgress
import com.sgshs.simple.handprint.importer.ImportUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 가져오기 화면의 뒤로 가기(T8 검증 nit #13-4): 확인 화면에서는 취소, 끝 안내에서는 닫기이고 **열기·가져오기·지우기 중에는 막는다**
 * (가져오기는 앱 범위에서 계속 도는데 화면만 닫히면 사용자가 진행을 볼 수도 멈출 수도 없게 된다).
 */
@RunWith(AndroidJUnit4::class)
class ImportFlowBackTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun pressBackOn(state: ImportUiState): List<String> {
        val calls = ArrayList<String>()
        rule.setContent {
            AppTheme {
                ImportFlowScreen(state, onConfirm = { calls += "confirm" }, onCancel = { calls += "cancel" }, onDismiss = { calls += "dismiss" }, onOpenCalendar = { calls += "calendar" })
            }
        }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        return calls
    }

    @Test
    fun backCancelsAtTheConfirmScreen() = assertEquals(listOf("cancel"), pressBackOn(ImportUiState.Confirm("a.json", 10, overLimit = false)))

    @Test
    fun backClosesAnEndNotice() = assertEquals(listOf("dismiss"), pressBackOn(ImportUiState.Ended(ImportEnd.Cancelled)))

    @Test
    fun backDoesNothingWhileOpening() {
        assertEquals(emptyList<String>(), pressBackOn(ImportUiState.Opening()))
    }

    @Test
    fun backDoesNothingWhileRunning() {
        assertEquals(emptyList<String>(), pressBackOn(ImportUiState.Running(ImportProgress(ImportProgress.Phase.READING, 10, 100, 1))))
    }

    @Test
    fun backDoesNothingWhileWiping() {
        assertEquals(emptyList<String>(), pressBackOn(ImportUiState.Wiping))
    }
}
