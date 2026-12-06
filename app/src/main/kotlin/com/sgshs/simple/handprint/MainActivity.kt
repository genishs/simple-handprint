package com.sgshs.simple.handprint

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.inbox.InboxImportSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import com.sgshs.simple.handprint.importer.ImportEntry
import com.sgshs.simple.handprint.importer.IncomingIntent
import com.sgshs.simple.handprint.importer.UriImportSource
import com.sgshs.simple.handprint.ui.AppTheme
import com.sgshs.simple.handprint.ui.AppRoot

/**
 * 단일 액티비티. 파일은 세 길로 들어온다(0.1-plan.md T7): ① 앱 안 「파일 고르기」(SAF `ACTION_OPEN_DOCUMENT`, 권한 없음)
 * ② 공유 시트(`ACTION_SEND`) ③ 「다른 앱으로 열기」(`ACTION_VIEW`). ①은 사용자가 직접 고른 것이라 [ImportEntry.submit] 으로 바로 가고,
 * ②③은 외부 앱이 보낸 것이라 [ImportEntry.propose] 로 확인 화면에서 멈춘다(T8).
 * 가져오기는 앱 범위에서 돌므로 화면 회전·이동에도 이어진다.
 */
class MainActivity : ComponentActivity() {
    private val entry: ImportEntry get() = (application as HandprintApp).importEntry

    // singleTop: 이미 떠 있는 화면에 공유가 오면 새 화면을 쌓지 않고 [onNewIntent] 로 받는다.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyDebugExtras(intent)
        // 인텐트는 처음 만들어질 때 한 번만 처리한다. 화면 회전·프로세스 복원으로 다시 만들어질 때(savedInstanceState != null)
        // 같은 인텐트를 또 처리하면 같은 파일이 두 번 들어간다. 「최근 앱」에서 되살린 경우도 처리하지 않는다.
        if (savedInstanceState == null && !launchedFromHistory(intent)) handleIncoming(intent)
        offerInboxWhenIdle()

        setContent {
            AppTheme {
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    // 사용자가 직접 고른 파일이라 확인 단계 없이 가져온다(외부 앱이 보낸 파일만 확인한다 — [handleIncoming]).
                    if (uri != null) accept(entry.submit(UriImportSource(contentResolver, uri)))
                }
                AppRoot(
                    app = application as HandprintApp,
                    // 앱 안에서 고를 때는 모든 파일을 보인다: 사용자가 직접 고르는 길이라 남의 공유 화면에 끼어드는 일이 없고,
                    // 파일 앱이 .json 에 붙이는 MIME 이 제각각이어도 고를 수 있어야 한다. 엉뚱한 파일은 첫머리 확인이 거른다.
                    onPickFile = { picker.launch(arrayOf("*/*")) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    /**
     * 공유·「다른 앱으로 열기」로 들어온 파일. **바로 가져오지 않고 확인 화면에서 멈춘다**(0.1-plan.md T8, T7 검증 nit 3) —
     * 외부 앱이 사용자 몰래 가짜 기록을 넣을 수 없게, 사용자가 이름·크기를 보고 「가져오기」를 눌러야 시작한다.
     */
    private fun handleIncoming(intent: Intent?) {
        val uri = IncomingIntent.uriOf(intent) ?: return
        accept(entry.propose(UriImportSource(contentResolver, uri)))
    }

    /**
     * 시스템 저장 화면에서 이 앱을 저장 위치로 골라 저장된 파일(받은 파일함)을 **확인 화면에 올린다**(spike). 화면이 보이는 동안
     * 입구가 한가해질 때마다(앱을 열었을 때·앞선 가져오기 안내를 닫았을 때) 가장 오래된 한 개를 [ImportEntry.propose] 한다 —
     * 외부 앱이 보낸 파일과 같은 확인 단계다(사용자가 이름·크기를 보고 「가져오기」를 눌러야 시작한다). 이 길은 백그라운드에서 화면을 띄우지 않는다.
     * 다 쓰이지 않은 파일은 올리지 않는다([com.sgshs.simple.handprint.inbox.Inbox.nextReady] 는 `.ready` 만 본다).
     */
    private fun offerInboxWhenIdle() {
        val app = application as HandprintApp
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // 화면이 보이기 시작할 때: 지난 가져오기의 끝 안내가 남아 있고 새로 받은 파일이 있으면 그 안내를 닫는다(저장하고 돌아왔는데 묵은 결과 화면이 막지 않게).
                launch(Dispatchers.IO) { if (app.inbox.nextReady() != null) entry.dismiss() }
                // 입구 상태가 바뀔 때뿐 아니라 받은 파일함이 바뀔 때(막 취소한 파일이 다 지워졌을 때 등)도 다시 올려 본다.
                combine(entry.state, app.inbox.version) { st, _ -> st }.collect { s ->
                    if (s is ImportUiState.Idle) launch(Dispatchers.IO) {
                        val next = app.inbox.claimNext() ?: return@launch
                        val source = InboxImportSource(app.inbox, next)
                        if (!entry.propose(source)) source.abandon() // 바쁘면 못 올렸다 — 파일은 그대로 남는다.
                    }
                }
            }
        }
    }

    /**
     * 디버그 빌드 전용(배포 빌드에서는 무시): `-e`·`--ez` 로 넘긴 시험 스위치. 지금은 하나다 —
     * `--ez com.sgshs.simple.handprint.debug.NO_WEBGL true` 로 시작하면 지도 페이지가 WebGL 을 못 얻은 경우를 흉내 낸다(0.1-plan.md T9 완료 기준).
     */
    private fun applyDebugExtras(intent: Intent?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0 || intent == null) return
        if (intent.hasExtra(EXTRA_DEBUG_NO_WEBGL)) (application as HandprintApp).debugForceNoWebGl = intent.getBooleanExtra(EXTRA_DEBUG_NO_WEBGL, false)
    }

    private fun accept(started: Boolean) {
        if (!started) Toast.makeText(this, R.string.import_busy, Toast.LENGTH_SHORT).show()
    }

    private fun launchedFromHistory(intent: Intent?): Boolean =
        intent != null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

    private companion object {
        const val EXTRA_DEBUG_NO_WEBGL = "com.sgshs.simple.handprint.debug.NO_WEBGL"
    }
}
