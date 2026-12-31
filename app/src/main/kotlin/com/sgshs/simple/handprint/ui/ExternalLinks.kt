package com.sgshs.simple.handprint.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R

/** 개인정보처리방침의 공개 주소. 이 주소는 여기 한 곳에만 둔다. */
internal const val PRIVACY_POLICY_URL = "https://genishs.github.io/adrddday-privacy/simplehandprint-privacy.html"

/**
 * 주소를 기기 브라우저로 연다(WebView 안에서 열지 않는다). 앱은 아무것도 보내지 않고 주소를 넘길 뿐이다.
 * 열어 줄 앱이 없거나 막혀 있으면 false.
 */
internal fun openInBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/** 브라우저가 없을 때: 주소를 글로 보여 주고 복사하게 한다. */
@Composable
internal fun NoBrowserDialog(url: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var copied by remember(url) { mutableStateOf(false) }
    val appName = stringResource(R.string.app_name)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            // 제목까지 함께 스크롤한다. 제목을 고정하면 낮은 가로 화면에서 글꼴이 클 때 주소가 보일 자리가 남지 않는다.
            // 단추는 대화상자 아래에 늘 남는다.
            Column(
                modifier = Modifier.testTag("link-text").verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.no_browser_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(R.string.no_browser_body))
                SelectionContainer { Text(url, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("link-url")) }
                if (copied) {
                    Text(
                        stringResource(R.string.no_browser_copied),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("link-copied"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.let {
                        it.setPrimaryClip(ClipData.newPlainText(appName, url))
                        copied = true
                    }
                },
                modifier = Modifier.testTag("link-copy"),
            ) { Text(stringResource(R.string.no_browser_copy)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("link-close")) { Text(stringResource(R.string.no_browser_close)) } },
    )
}

/**
 * 화면의 바깥 링크를 여는 함수를 만든다. 열지 못하면 [NoBrowserDialog] 를 띄운다.
 * 주소는 화면 상태로 저장하지 않는다(의견 보내기 주소에는 접수번호가 들어 있고, 접수번호는 어디에도 저장하지 않는다). 그래서 화면을 돌리면 대화상자는 닫힌다.
 */
@Composable
internal fun rememberLinkOpener(open: ((String) -> Boolean)? = null): (String) -> Unit {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf<String?>(null) }
    blocked?.let { NoBrowserDialog(it) { blocked = null } }
    return { url -> if (!(open?.invoke(url) ?: openInBrowser(context, url))) blocked = url }
}
