package com.sgshs.simple.handprint.ui

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 의견 설문의 미리 채우기 주소. 방식과 설문·칸 번호는 https://github.com/genishs/app-feedback 의 `client/android/FeedbackLauncher.kt` 를 따른다.
 * 채우는 것은 **앱 이름·앱 버전·안드로이드 버전·접수번호뿐**이다. 원본에 있는 기기 모델 칸은 채우지 않는다.
 * 접수번호는 누를 때마다 새로 만드는 무작위 값이고(월일 + 4글자) 기기 고유값에서 만들지 않으며 어디에도 저장하지 않는다.
 * 앱 이름은 설문의 「앱」 목록 값과 글자까지 같아야 미리 채워진다.
 */
internal object FeedbackLink {
    const val FORM_URL = "https://docs.google.com/forms/d/e/1FAIpQLSfIe-A4AY3lewTNyvv-B9t-Jp4SvVPJrA-4l_IsUe4oGPajrQ/viewform"
    const val ENTRY_APP = "entry.922463102"
    const val ENTRY_VERSION = "entry.1100377854"
    const val ENTRY_ANDROID = "entry.1570171565"
    const val ENTRY_RECEIPT = "entry.1352207067"
    private const val RECEIPT_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun url(appName: String, appVersion: String, androidRelease: String = Build.VERSION.RELEASE, receipt: String = newReceiptNumber()): String =
        Uri.parse(FORM_URL).buildUpon()
            .appendQueryParameter("usp", "pp_url")
            .appendQueryParameter(ENTRY_APP, appName)
            .appendQueryParameter(ENTRY_VERSION, appVersion)
            .appendQueryParameter(ENTRY_ANDROID, "Android $androidRelease")
            .appendQueryParameter(ENTRY_RECEIPT, receipt)
            .build()
            .toString()

    /** `FB-월일-무작위4자`. */
    fun newReceiptNumber(): String {
        val random = SecureRandom()
        val tail = CharArray(4) { RECEIPT_CHARS[random.nextInt(RECEIPT_CHARS.length)] }.concatToString()
        return "FB-${SimpleDateFormat("MMdd", Locale.US).format(Date())}-$tail"
    }
}

/**
 * 「의견 보내기」 앞 화면(docs/tech/0.3-plan.md 「정보 화면에 더할 것」). 앱은 아무것도 보내지 않고 설문을 브라우저로 연다.
 * [openLink] 는 시험이 바꿔 끼운다. false 를 돌려주면(브라우저 없음) 주소를 글로 보여 준다.
 */
@Composable
fun FeedbackScreen(onBack: () -> Unit, openLink: ((String) -> Boolean)? = null) {
    val context = LocalContext.current
    val version = appVersion(context)
    val appName = stringResource(R.string.feedback_app_name)
    val open = rememberLinkOpener(openLink)
    ScreenScaffold(title = stringResource(R.string.feedback_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().testTag("feedback-warning"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Text(stringResource(R.string.feedback_warning), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            }
            Text(stringResource(R.string.feedback_body))
            Button(
                onClick = { open(FeedbackLink.url(appName, "${version.name} (${version.code ?: "?"})")) },
                modifier = Modifier.fillMaxWidth().testTag("feedback-open"),
            ) { Text(stringResource(R.string.feedback_open)) }
            Text(stringResource(R.string.feedback_prefilled), style = MaterialTheme.typography.bodySmall)
        }
    }
}
