package com.sgshs.simple.handprint

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.sgshs.simple.handprint.core.backup.BackupFormat
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.isAway
import com.sgshs.simple.handprint.inbox.InboxImportSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import com.sgshs.simple.handprint.importer.ImportEntry
import com.sgshs.simple.handprint.importer.IncomingIntent
import com.sgshs.simple.handprint.importer.UriImportSource
import com.sgshs.simple.handprint.ui.AppTheme
import com.sgshs.simple.handprint.ui.AppRoot
import java.time.LocalDate
import java.util.UUID

/**
 * 단일 액티비티. 파일은 세 길로 들어온다(0.1-plan.md T7): ① 앱 안 「파일 고르기」(SAF `ACTION_OPEN_DOCUMENT`, 권한 없음)
 * ② 공유 시트(`ACTION_SEND`) ③ 「다른 앱으로 열기」(`ACTION_VIEW`). ①은 사용자가 직접 고른 것이라 [ImportEntry.submit] 으로 바로 가고,
 * ②③은 외부 앱이 보낸 것이라 [ImportEntry.propose] 로 확인 화면에서 멈춘다(T8).
 * 가져오기는 앱 범위에서 돌므로 화면 회전·이동에도 이어진다.
 *
 * 백업 파일도 같은 세 길과 받은 파일함으로 들어온다(어느 쪽인지는 입구가 첫 바이트로 가른다). 백업을 만들 곳은 시스템 저장 화면에서 고른다([CreateBackupDocument]).
 */
class MainActivity : ComponentActivity() {
    private val entry: ImportEntry get() = (application as HandprintApp).importEntry

    /**
     * 이 화면이 **외부 앱이 보낸 파일 때문에 새로 만들어졌는가**(0.2-plan.md T8). 그렇다면 보내던 앱의 화면 묶음 위에 있으므로,
     * 취소·닫기로 할 일이 끝나면 이 앱의 홈을 남기지 않고 닫는다. 이미 떠 있던 화면이 [onNewIntent] 로 받은 것은 해당하지 않는다.
     * 「달력에서 보기」를 누르면 꺼진다(사용자가 이 앱에 머물기로 한 것이다).
     */
    private var returnsToSender = false

    // singleTop: 이미 떠 있는 화면에 공유가 오면 새 화면을 쌓지 않고 [onNewIntent] 로 받는다.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyDebugExtras(intent)
        // 인텐트는 처음 만들어질 때 한 번만 처리한다. 화면 회전·프로세스 복원으로 다시 만들어질 때(savedInstanceState != null)
        // 같은 인텐트를 또 처리하면 같은 파일이 두 번 들어간다. 「최근 앱」에서 되살린 경우도 처리하지 않는다.
        if (savedInstanceState == null) {
            if (!launchedFromHistory(intent)) {
                returnsToSender = IncomingIntent.uriOf(intent) != null
                handleIncoming(intent)
            }
        } else {
            returnsToSender = savedInstanceState.getBoolean(STATE_RETURNS_TO_SENDER)
            // 예외 하나: 보낸 파일 때문에 만들어진 화면이 **프로세스가 죽었다 살아난** 경우에는 입구의 확인 화면도 함께 사라져 빈 홈이 남는다.
            // 같은 파일을 확인 화면에 다시 올린다(「열기」를 눌러야 시작하므로 모르게 두 번 들어가지 않는다). 프로세스가 그대로면 입구가 상태를 쥐고 있다.
            // 결과·안내를 이미 보고 있던 화면은 다시 묻지 않는다. 그 화면을 닫으면 「최근 앱」에서 눌렀는데 잠깐 떴다 꺼져 죽은 것처럼 보이므로,
            // 닫지 않고 홈을 보인다(이제부터는 보내던 앱으로 돌아갈 화면이 아니다).
            val died = savedInstanceState.getString(STATE_PROCESS) != PROCESS_ID
            if (returnsToSender && died) {
                if (savedInstanceState.getBoolean(STATE_ENDED)) {
                    returnsToSender = false
                } else if (entry.state.value is ImportUiState.Idle) {
                    handleIncoming(intent)
                }
            }
        }
        if (returnsToSender) finishWhenDone()
        offerInboxWhenIdle()

        setContent {
            AppTheme {
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    // 사용자가 직접 고른 파일이라 확인 단계 없이 가져온다(외부 앱이 보낸 파일만 확인한다 — [handleIncoming]).
                    if (uri != null) accept(entry.submit(UriImportSource(contentResolver, uri)))
                }
                val saver = rememberLauncherForActivityResult(CreateBackupDocument()) { uri ->
                    // 주소의 권한은 이 화면에 왔다: 입구가 여기서 바로 지속 권한을 잡는다. 고르지 않고 닫았으면 아무 일도 없었던 것으로 한다.
                    if (uri == null) entry.leaveBackupReady() else accept(entry.startBackup(uri))
                }
                AppRoot(
                    app = application as HandprintApp,
                    // 앱 안에서 고를 때는 모든 파일을 보인다: 사용자가 직접 고르는 길이라 남의 공유 화면에 끼어드는 일이 없고,
                    // 파일 앱이 .json 에 붙이는 MIME 이 제각각이어도 고를 수 있어야 한다. 엉뚱한 파일은 첫머리 확인이 거른다.
                    onPickFile = { picker.launch(arrayOf("*/*")) },
                    onMakeBackup = { accept(entry.prepareBackup()) },
                    onChooseBackupTarget = {
                        try {
                            saver.launch(backupFileName())
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(this@MainActivity, R.string.backup_no_picker, Toast.LENGTH_LONG).show()
                        }
                    },
                    closesWhenIdle = { returnsToSender },
                    onStayOpen = { returnsToSender = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_RETURNS_TO_SENDER, returnsToSender)
        outState.putString(STATE_PROCESS, PROCESS_ID)
        outState.putBoolean(STATE_ENDED, entry.state.value is ImportUiState.Ended)
    }

    /**
     * 보낸 파일의 일이 끝나면(입구가 [ImportUiState.Idle] 로 돌아오면: 확인 화면의 취소·닫기·뒤로 가기, 확인 중 취소, 미리 보기 닫기, 끝 안내 닫기) 화면을 닫는다.
     * 취소가 듣지 않는 확인을 떠난 경우([isAway])도 닫는다: 일은 앱 범위에서 계속 정리된다.
     * 화면이 안 보이는 동안 끝나도(같은 앱의 다른 화면에서 닫은 경우) 닫는다 — 돌아왔을 때 홈이 남지 않게.
     */
    private fun finishWhenDone() {
        lifecycleScope.launch {
            entry.state.collect { if ((it is ImportUiState.Idle || it.isAway) && returnsToSender) finish() }
        }
    }

    /**
     * 공유·「다른 앱으로 열기」로 들어온 파일. **바로 가져오지 않고 확인 화면에서 멈춘다**(0.1-plan.md T8, T7 검증 nit 3) —
     * 외부 앱이 사용자 몰래 가짜 기록을 넣을 수 없게, 사용자가 이름·크기를 보고 「열기」를 눌러야 시작한다.
     */
    private fun handleIncoming(intent: Intent?) {
        val uri = IncomingIntent.uriOf(intent) ?: return
        accept(entry.propose(UriImportSource(contentResolver, uri)))
    }

    /**
     * 시스템 저장 화면에서 이 앱을 저장 위치로 골라 저장된 파일(받은 파일함)을 **확인 화면에 올린다**(spike). 화면이 보이는 동안
     * 입구가 한가해질 때마다(앱을 열었을 때·앞선 가져오기 안내를 닫았을 때) 가장 오래된 한 개를 [ImportEntry.propose] 한다 —
     * 외부 앱이 보낸 파일과 같은 확인 단계다(사용자가 이름·크기를 보고 「열기」를 눌러야 시작한다). 이 길은 백그라운드에서 화면을 띄우지 않는다.
     * 다 쓰이지 않은 파일은 올리지 않는다([com.sgshs.simple.handprint.inbox.Inbox.nextReady] 는 `.ready` 만 본다).
     */
    private fun offerInboxWhenIdle() {
        val app = application as HandprintApp
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // 화면이 보이기 시작할 때: 지난 일의 끝 안내가 남아 있고 새로 받은 파일이 있으면 그 안내를 닫는다(저장하고 돌아왔는데 묵은 결과 화면이 막지 않게).
                // 백업의 끝은 남긴다.
                // 보낸 앱으로 돌아갈 화면은 받은 파일함을 건드리지 않는다(곧 닫힌다. 그 파일은 앱을 열 때 올라온다).
                if (!returnsToSender) launch(Dispatchers.IO) { if (app.inbox.nextReady() != null) entry.dismissOldNotice() }
                // 입구 상태가 바뀔 때뿐 아니라 받은 파일함이 바뀔 때(막 취소한 파일이 다 지워졌을 때 등)도 다시 올려 본다.
                combine(entry.state, app.inbox.version) { st, _ -> st }.collect { s ->
                    if (s is ImportUiState.Idle && !returnsToSender) launch(Dispatchers.IO) {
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

    /** 「심플 손자취 2026-12-25.handprint」: 표시 이름은 문자열 자원, 날짜는 폰의 오늘, 확장자는 형식의 상수. */
    private fun backupFileName(): String =
        getString(R.string.backup_file_name, getString(R.string.app_name), LocalDate.now().toString()) + BackupFormat.FILE_EXTENSION

    private fun launchedFromHistory(intent: Intent?): Boolean =
        intent != null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

    internal companion object {
        private const val EXTRA_DEBUG_NO_WEBGL = "com.sgshs.simple.handprint.debug.NO_WEBGL"
        const val STATE_RETURNS_TO_SENDER = "returnsToSender"
        const val STATE_PROCESS = "process"
        private const val STATE_ENDED = "ended"

        /** 이 프로세스의 표식. 저장 상태에 함께 넣어, 되살아난 화면이 같은 프로세스인지 가른다. */
        private val PROCESS_ID: String = UUID.randomUUID().toString()
    }
}

/**
 * 백업 파일을 만들 곳을 고르는 시스템 저장 화면(docs/tech/0.2-plan.md 「만들기」 1번). 권한이 필요 없다.
 * `EXTRA_EXCLUDE_SELF` 로 저장 위치 목록에서 이 앱(받은 파일함)을 뺀다. 지키지 않는 화면이 있어도 실행기가 authority 를 한 번 더 본다.
 */
internal class CreateBackupDocument : ActivityResultContracts.CreateDocument(BackupFormat.MIME_TYPE) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(DocumentsContract.EXTRA_EXCLUDE_SELF, true)
}
