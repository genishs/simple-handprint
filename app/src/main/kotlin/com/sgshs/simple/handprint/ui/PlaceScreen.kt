package com.sgshs.simple.handprint.ui

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.data.PlaceData
import com.sgshs.simple.handprint.data.SummaryRepository

/**
 * 장소(0.3-plan.md 「요약과 자주 간 곳」): 이름, 기록이 있는 날 수와 머문 시간, 그 날들(최근부터). 날을 누르면 하루 화면이다.
 * [period] 는 요약에서 보던 기간이다(요약의 줄과 같은 숫자가 된다). [placeKey] 는 앱이 붙인 번호(`place.id`)다.
 * 전부 지우기 뒤처럼 없는 장소면 그렇다고 알리고 돌아갈 단추를 둔다.
 */
@Composable
fun PlaceScreen(
    repo: SummaryRepository,
    dataVersion: Int,
    placeKey: String,
    period: SummaryPeriod,
    onOpenDay: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val data by rememberLoad(placeKey, period, dataVersion) { repo.place(placeKey, period) }
    PlaceContent(period, data, onOpenDay, onBack)
}

/** 상태를 받아 그리기만 하는 장소 화면. [data] 가 `Ready(null)` 이면 그런 장소가 없다. */
@Composable
fun PlaceContent(period: SummaryPeriod, data: Load<PlaceData?>, onOpenDay: (Int) -> Unit, onBack: () -> Unit) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    ScreenScaffold(title = stringResource(R.string.place_title), onBack = onBack, compactHeader = landscape) {
        when (data) {
            Load.Loading -> Text(stringResource(R.string.loading), modifier = Modifier.padding(24.dp))
            Load.Failed -> Text(stringResource(R.string.load_failed), modifier = Modifier.padding(24.dp))
            is Load.Ready -> {
                val place = data.value
                if (place == null) {
                    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.place_missing), modifier = Modifier.testTag("place-missing"))
                        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().testTag("place-go-back")) {
                            Text(stringResource(R.string.place_go_back), textAlign = TextAlign.Center)
                        }
                    }
                } else {
                    PlaceDayList(period, place, onOpenDay)
                }
            }
        }
    }
}

/** 날이 수천 개여도 보이는 줄만 만든다. 보던 자리는 하루 화면에서 돌아와도, 돌려도 남는다. */
@Composable
private fun PlaceDayList(period: SummaryPeriod, place: PlaceData, onOpenDay: (Int) -> Unit) {
    val context = LocalContext.current
    val locale = context.displayStyle().locale
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val days = place.days
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().testTag("place-list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
    ) {
        item("head") {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 장소에 이름을 붙이는 칸(0.3 T4)은 이 이름 자리에 온다.
                Text(
                    placeName(place.userLabel, place.semanticType),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.testTag("place-name").semantics { heading() },
                )
                Text(periodTitle(period), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("place-period"))
                val n = days.size.toLong()
                NumberCard("place-days", R.string.summary_record_days, context.resources.plural(R.plurals.summary_day_count, n, count(n, locale)))
                NumberCard("place-stay", R.string.place_stay, Labels.summaryStay(context.resources, place.stayMs, locale))
                Text(stringResource(R.string.place_note), style = MaterialTheme.typography.bodySmall)
                if (days.isEmpty()) {
                    Text(stringResource(R.string.place_no_days), modifier = Modifier.testTag("place-no-days"))
                } else {
                    SectionTitle(R.string.place_day_list)
                }
            }
        }
        items(days.size, key = { days[it] }) { index ->
            val date = days[index]
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    DisplayFormat.dayTitle(date, locale),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().testTag("place-day-$date").clickable(role = Role.Button) { onOpenDay(date) }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 12.dp),
                )
                HorizontalDivider()
            }
        }
    }
}
