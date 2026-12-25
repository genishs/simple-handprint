package com.sgshs.simple.handprint.ui

import android.content.Context
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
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
import java.util.Locale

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
 * [compactHeader] 는 높이가 낮은 화면(가로)용으로 둘을 한 줄에 둔다(제목은 남는 폭에서 줄바꿈한다).
 */
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    compactHeader: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            val backButton: @Composable () -> Unit = {
                if (onBack != null) {
                    val backDesc = stringResource(R.string.back_desc)
                    TextButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = backDesc }) {
                        Text("← " + stringResource(R.string.back))
                    }
                }
            }
            val titleText: @Composable (Modifier) -> Unit = { titleModifier ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = titleModifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                )
            }
            if (compactHeader) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    backButton()
                    titleText(Modifier.weight(1f))
                }
            } else {
                backButton()
                titleText(Modifier.fillMaxWidth())
            }
            content()
        }
    }
}

/** 세로로 쌓는 간격. */
val ContentSpacing = Arrangement.spacedBy(12.dp)

/** 천 단위 구분을 넣은 건수 문자열(기기 언어의 숫자 표기). */
fun count(n: Long, locale: Locale = Locale.getDefault()): String = NumberFormat.getIntegerInstance(locale).format(n)

/** 복수형이 필요한 건수 문구. 수가 `Int` 를 넘으면 가장 큰 `Int` 로 본다(복수형 규칙에는 차이가 없다). */
fun Resources.plural(@PluralsRes id: Int, n: Long, vararg args: Any): String =
    getQuantityString(id, n.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(), *args)

fun dateLabel(context: Context, date: Int): String = DisplayFormat.fullDate(date, context.displayStyle().locale)

/** UTC 시각 둘로 이루어진 기간을 폰의 시간대 날짜로 보인다(가져오기 기간 표시, [DisplayFormat]). */
fun periodLabel(context: Context, range: UtcRange, template: Int): String =
    context.getString(template, dateLabel(context, DisplayFormat.deviceDate(range.startUtcMs)), dateLabel(context, DisplayFormat.deviceDate(range.endUtcMs)))

/** 폰의 시간대로 본 「2026년 12월 3일 10:20」 꼴(기기 언어·12/24시간제를 따른다). */
fun deviceDateTimeLabel(context: Context, utcMs: Long): String {
    val style = context.displayStyle()
    return DisplayFormat.deviceDateTime(utcMs, style.locale, style.is24Hour)
}
