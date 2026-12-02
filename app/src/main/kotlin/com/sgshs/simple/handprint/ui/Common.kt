package com.sgshs.simple.handprint.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.importer.UtcRange
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat

/** 읽어 오는 중인 값. 화면은 [Loading]·[Failed]·[Ready] 셋을 모두 그린다(로딩·오류 상태를 빼먹지 않는다). */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>

    data object Failed : Load<Nothing>

    data class Ready<T>(val value: T) : Load<T>
}

/** [keys] 가 바뀔 때마다 [block] 을 다시 돌려 읽는다(`block` 은 IO 에서 도는 suspend 함수여야 한다). 값이 오기 전에는 [Load.Loading]. */
@Composable
fun <T> rememberLoad(vararg keys: Any?, block: suspend () -> T): State<Load<T>> =
    produceState<Load<T>>(Load.Loading, *keys) {
        value = try {
            Load.Ready(block())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 예외 메시지에 값이 섞일 수 있어 담지 않는다.
            Load.Failed
        }
    }

/**
 * 모든 화면의 틀: 위에 「뒤로」와 제목, 아래에 내용. 안전 영역(상태 표시줄·내비게이션 막대) 안에 그린다.
 * 글꼴이 커져도 제목이 잘리지 않도록 「뒤로」와 제목을 두 줄로 쌓는다. 내용의 스크롤은 각 화면이 정한다.
 */
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            if (onBack != null) {
                val backDesc = stringResource(R.string.back_desc)
                TextButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = backDesc }) {
                    Text("← " + stringResource(R.string.back))
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
            )
            content()
        }
    }
}

/** 세로로 쌓는 간격. */
val ContentSpacing = Arrangement.spacedBy(12.dp)

/** 천 단위 쉼표를 넣은 건수 문자열. */
fun count(n: Long): String = NumberFormat.getIntegerInstance().format(n)

fun dateLabel(res: Resources, date: Int): String =
    res.getString(R.string.date_ymd, DisplayFormat.year(date), DisplayFormat.month(date), DisplayFormat.day(date))

/** UTC 시각 둘로 이루어진 기간을 폰의 시간대 날짜로 보인다(가져오기 기간 표시, [DisplayFormat]). */
fun periodLabel(res: Resources, range: UtcRange, template: Int): String =
    res.getString(template, dateLabel(res, DisplayFormat.deviceDate(range.startUtcMs)), dateLabel(res, DisplayFormat.deviceDate(range.endUtcMs)))

/** 폰의 시간대로 본 「2026년 12월 3일 10:20」 꼴. */
fun deviceDateTimeLabel(res: Resources, utcMs: Long): String {
    val date = DisplayFormat.deviceDate(utcMs)
    return res.getString(R.string.date_ymd_time, DisplayFormat.year(date), DisplayFormat.month(date), DisplayFormat.day(date), DisplayFormat.deviceClock(utcMs))
}
