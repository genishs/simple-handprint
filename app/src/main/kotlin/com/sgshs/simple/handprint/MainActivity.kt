package com.sgshs.simple.handprint

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sgshs.simple.handprint.importer.ImportEntry
import com.sgshs.simple.handprint.importer.IncomingIntent
import com.sgshs.simple.handprint.importer.UriImportSource
import com.sgshs.simple.handprint.ui.AppTheme
import com.sgshs.simple.handprint.ui.HomeScreen

/**
 * 단일 액티비티. 파일은 세 길로 들어온다(0.1-plan.md T7): ① 앱 안 「파일 고르기」(SAF `ACTION_OPEN_DOCUMENT`, 권한 없음)
 * ② 공유 시트(`ACTION_SEND`) ③ 「다른 앱으로 열기」(`ACTION_VIEW`). 셋 다 [ImportEntry.submit] 하나로 모인다.
 * 가져오기는 앱 범위에서 돌므로 화면 회전·이동에도 이어진다.
 */
class MainActivity : ComponentActivity() {
    private val entry: ImportEntry get() = (application as HandprintApp).importEntry

    // singleTop: 이미 떠 있는 화면에 공유가 오면 새 화면을 쌓지 않고 [onNewIntent] 로 받는다.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 인텐트는 처음 만들어질 때 한 번만 처리한다. 화면 회전·프로세스 복원으로 다시 만들어질 때(savedInstanceState != null)
        // 같은 인텐트를 또 처리하면 같은 파일이 두 번 들어간다. 「최근 앱」에서 되살린 경우도 처리하지 않는다.
        if (savedInstanceState == null && !launchedFromHistory(intent)) handleIncoming(intent)

        setContent {
            AppTheme {
                val state by entry.state.collectAsStateWithLifecycle()
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) submit(UriImportSource(contentResolver, uri))
                }
                HomeScreen(
                    state = state,
                    // 앱 안에서 고를 때는 모든 파일을 보인다: 사용자가 직접 고르는 길이라 남의 공유 화면에 끼어드는 일이 없고,
                    // 파일 앱이 .json 에 붙이는 MIME 이 제각각이어도 고를 수 있어야 한다. 엉뚱한 파일은 첫머리 확인이 거른다.
                    onPickFile = { picker.launch(arrayOf("*/*")) },
                    onCancel = entry::cancel,
                    onDismiss = entry::dismiss,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        val uri = IncomingIntent.uriOf(intent) ?: return
        submit(UriImportSource(contentResolver, uri))
    }

    private fun submit(source: UriImportSource) {
        if (!entry.submit(source)) Toast.makeText(this, R.string.import_busy, Toast.LENGTH_SHORT).show()
    }

    private fun launchedFromHistory(intent: Intent?): Boolean =
        intent != null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
}
