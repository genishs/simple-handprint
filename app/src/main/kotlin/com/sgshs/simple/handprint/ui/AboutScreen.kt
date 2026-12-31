package com.sgshs.simple.handprint.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.sgshs.simple.handprint.R
import kotlinx.coroutines.launch

/** 설치된 이 앱의 버전. 읽지 못하면 이름은 `?`, 번호는 null. */
internal data class AppVersion(val name: String, val code: Long?)

@Composable
internal fun appVersion(context: Context): AppVersion = remember(context) {
    val info = try {
        context.packageManager.getPackageInfo(context.packageName, 0)
    } catch (_: Exception) {
        null
    }
    AppVersion(info?.versionName ?: "?", info?.let { PackageInfoCompat.getLongVersionCode(it) })
}

/**
 * 정보 화면(0.1-plan.md T8·T9, 0.3-plan.md T6). 처음 보이는 것은 버전, 개인정보처리방침 단추, 중요한 세 줄(기록·지도·지우는 법)뿐이다.
 * 저장되는 것·지도 때문에 나가는 것·지우는 법의 전부는 접힌 「더 자세히」에 두고, 지도 자료 출처와 라이선스는 「오픈소스 고지」 화면에 있다.
 * 그 아래에 「이 앱이 하는 일」·「의견 보내기」·「오픈소스 고지」, 타일 캐시 지우기, 「기기 안 데이터 전부 지우기」(확인 2단계).
 * [unbackedRecords] 면(백업한 적이 없거나 마지막 백업 뒤에 새 기록이 있으면) 두 확인창의 맨 위에 그 사실을 먼저 말한다.
 */
@Composable
fun AboutScreen(
    wipeAllowed: Boolean,
    onWipe: () -> Unit,
    onBack: () -> Unit,
    onClearTileCache: suspend () -> Unit = {},
    onOpenWhatItDoes: () -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenLicenses: () -> Unit,
    unbackedRecords: Boolean = false,
) {
    val version = appVersion(LocalContext.current)
    AboutContent(
        versionName = version.name,
        versionCode = version.code,
        wipeAllowed = wipeAllowed,
        onWipe = onWipe,
        onBack = onBack,
        onClearTileCache = onClearTileCache,
        onOpenWhatItDoes = onOpenWhatItDoes,
        onOpenFeedback = onOpenFeedback,
        onOpenLicenses = onOpenLicenses,
        unbackedRecords = unbackedRecords,
    )
}

/** [openLink] 는 시험이 바꿔 끼운다. false 를 돌려주면(브라우저 없음) 주소를 글로 보여 준다. */
@Composable
fun AboutContent(
    versionName: String,
    versionCode: Long?,
    wipeAllowed: Boolean,
    onWipe: () -> Unit,
    onBack: () -> Unit,
    onClearTileCache: suspend () -> Unit = {},
    onOpenWhatItDoes: () -> Unit = {},
    onOpenFeedback: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
    unbackedRecords: Boolean = false,
    openLink: ((String) -> Boolean)? = null,
) {
    // 지우기 확인 단계: 0 = 닫힘, 1 = 첫 확인, 2 = 마지막 확인. 회전해도 남는다.
    var step by rememberSaveable { mutableIntStateOf(0) }
    // 타일 캐시 지우기: 0 = 아직, 1 = 지우는 중, 2 = 지웠음.
    var cacheStep by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val open = rememberLinkOpener(openLink)
    ScreenScaffold(title = stringResource(R.string.about_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.about_version, versionName, versionCode?.toString() ?: "?"), modifier = Modifier.testTag("about-version"))
            OutlinedButton(onClick = { open(PRIVACY_POLICY_URL) }, modifier = Modifier.fillMaxWidth().testTag("about-privacy")) {
                Text(stringResource(R.string.about_privacy_button))
            }
            Card(modifier = Modifier.fillMaxWidth().testTag("about-key")) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.about_key_records))
                    Text(stringResource(R.string.about_key_map))
                    Text(stringResource(R.string.about_key_delete))
                }
            }
            ExpandableDetails(tag = "about-more") {
                Heading(R.string.about_data_title)
                Text(stringResource(R.string.about_data_body), modifier = Modifier.testTag("about-data-body"))
                Heading(R.string.about_map_title)
                Text(stringResource(R.string.about_map_body), modifier = Modifier.testTag("about-map-body"))
                Heading(R.string.about_map_cache_title)
                Text(stringResource(R.string.about_map_cache_desc))
                Heading(R.string.about_delete_title)
                Text(stringResource(R.string.about_delete_body), modifier = Modifier.testTag("about-delete-body"))
            }
            HorizontalDivider()
            OutlinedButton(onClick = onOpenWhatItDoes, modifier = Modifier.fillMaxWidth().testTag("about-what")) { Text(stringResource(R.string.what_title)) }
            OutlinedButton(onClick = onOpenFeedback, modifier = Modifier.fillMaxWidth().testTag("about-feedback")) { Text(stringResource(R.string.feedback_title)) }
            OutlinedButton(onClick = onOpenLicenses, modifier = Modifier.fillMaxWidth().testTag("about-licenses")) { Text(stringResource(R.string.licenses_title)) }
            HorizontalDivider()
            OutlinedButton(
                onClick = {
                    cacheStep = 1
                    scope.launch {
                        onClearTileCache()
                        cacheStep = 2
                    }
                },
                enabled = cacheStep != 1,
                modifier = Modifier.fillMaxWidth().testTag("about-clear-tiles"),
            ) { Text(stringResource(R.string.about_map_cache_button)) }
            if (cacheStep == 2) Text(stringResource(R.string.about_map_cache_done), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("about-clear-tiles-done"))
            HorizontalDivider()
            Heading(R.string.about_wipe_title)
            Text(stringResource(R.string.about_wipe_desc))
            Button(
                onClick = { step = 1 },
                enabled = wipeAllowed,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                modifier = Modifier.fillMaxWidth().testTag("about-wipe"),
            ) { Text(stringResource(R.string.about_wipe_button)) }
            if (!wipeAllowed) Text(stringResource(R.string.about_wipe_busy), style = MaterialTheme.typography.bodySmall)
        }
    }

    if (step == 1) {
        AlertDialog(
            onDismissRequest = { step = 0 },
            text = {
                WipeQuestion(
                    warning = if (unbackedRecords) stringResource(R.string.wipe_confirm1_unbacked) else null,
                    title = stringResource(R.string.wipe_confirm1_title),
                    body = stringResource(R.string.wipe_confirm1_body),
                )
            },
            confirmButton = { TextButton(onClick = { step = 2 }, modifier = Modifier.testTag("wipe-step1-next")) { Text(stringResource(R.string.wipe_confirm1_next)) } },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.wipe_cancel)) } },
        )
    }
    if (step == 2) {
        AlertDialog(
            onDismissRequest = { step = 0 },
            text = {
                WipeQuestion(
                    warning = if (unbackedRecords) stringResource(R.string.wipe_confirm2_unbacked) else null,
                    title = stringResource(R.string.wipe_confirm2_title),
                    body = stringResource(R.string.wipe_confirm2_body),
                )
            },
            confirmButton = {
                TextButton(onClick = { step = 0; onWipe() }, modifier = Modifier.testTag("wipe-step2-go")) {
                    Text(stringResource(R.string.wipe_confirm2_go), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.wipe_cancel)) } },
        )
    }
}

/**
 * 지우기 확인창의 글: 경고, 물음, 설명의 순서. 물음을 창의 제목 자리에 두지 않는다 — 큰 글자의 제목이 고정돼 있으면 낮은 화면에서
 * 그 아래에 한 줄밖에 남지 않아 경고가 안 보인다. 전체를 함께 스크롤하고 경고를 맨 위에 둔다.
 */
@Composable
private fun WipeQuestion(warning: String?, title: String, body: String) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (warning != null) Text(warning, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("wipe-unbacked"))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = AlertDialogDefaults.titleContentColor,
            modifier = Modifier.semantics { heading() },
        )
        Text(body)
    }
}
