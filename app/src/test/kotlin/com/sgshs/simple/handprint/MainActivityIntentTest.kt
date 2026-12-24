package com.sgshs.simple.handprint

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.importer.ImportUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * 외부 앱이 보낸 파일(공유·「다른 앱으로 열기」)은 **확인 화면에서 멈춘다**(0.1-plan.md T8, T8 검증 nit #13-1).
 * `MainActivity.handleIncoming` 이 `propose` 대신 `submit` 을 부르게 바뀌면(확인 없이 바로 가져옴) 이 시험이 실패한다.
 * `content://` 주소는 합성이고 그 제공자는 없다 — 확인 단계는 파일을 열지 않으므로 이름·크기를 모른 채 멈춘다.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityIntentTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val uri: Uri = Uri.parse("content://com.example.synthetic.files/doc/1")

    @Before
    fun clean() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
    }

    @After
    fun cleanAfter() = clean()

    private fun awaitState(what: String, pred: (ImportUiState) -> Boolean): ImportUiState {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            val s = app.importEntry.state.value
            if (pred(s)) return s
            Thread.sleep(20)
        }
        error("$what 에 이르지 못함: ${app.importEntry.state.value::class.simpleName}")
    }

    @Test
    fun aViewIntentFromAnotherAppStopsAtTheConfirmScreen() {
        val intent = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java).setDataAndType(uri, "application/json")
        ActivityScenario.launch<MainActivity>(intent).use {
            awaitState("확인 화면") { it is ImportUiState.Confirm }
            assertTrue(app.importEntry.state.value is ImportUiState.Confirm)
        }
    }

    @Test
    fun aShareIntentFromAnotherAppStopsAtTheConfirmScreen() {
        val intent = Intent(Intent.ACTION_SEND).setClass(app, MainActivity::class.java).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
        ActivityScenario.launch<MainActivity>(intent).use {
            awaitState("확인 화면") { it is ImportUiState.Confirm }
        }
    }

    @Test
    fun anIntentThatIsNotAContentUriNeverReachesTheEntry() {
        val intent = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java).setDataAndType(Uri.parse("file:///sdcard/a.json"), "application/json")
        ActivityScenario.launch<MainActivity>(intent).use {
            Thread.sleep(300)
            assertEquals(ImportUiState.Idle, app.importEntry.state.value)
        }
    }

    @Test
    fun launchingNormallyDoesNotStartAnything() {
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(200)
            assertEquals(ImportUiState.Idle, app.importEntry.state.value)
        }
    }
}
