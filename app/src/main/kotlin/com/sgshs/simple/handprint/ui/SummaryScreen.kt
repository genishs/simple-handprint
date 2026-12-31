package com.sgshs.simple.handprint.ui

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.summary.Summary
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.core.summary.TravelMode
import com.sgshs.simple.handprint.data.Overview
import com.sgshs.simple.handprint.data.RankedPlace
import com.sgshs.simple.handprint.data.SummaryData
import com.sgshs.simple.handprint.data.SummaryRepository
import com.sgshs.simple.handprint.data.TimelineRepository

/** 요약에서 고르는 기간의 종류. */
enum class SummaryKind { MONTH, YEAR, ALL }

/**
 * 기간을 화면 주소와 저장 상태에 담는 수: 전체 `0`, 해 `yyyy`, 달 `yyyyMM`. 주소에는 이 수와 앱이 붙인 장소 번호만 간다
 * (좌표·구글의 장소 ID 는 없다).
 */
internal fun SummaryPeriod.code(): Int = when (this) {
    is SummaryPeriod.Month -> year * 100 + month
    is SummaryPeriod.Year -> year
    SummaryPeriod.All -> 0
}

internal fun periodOfCode(code: Int): SummaryPeriod = when {
    code >= 100_000 && code % 100 in 1..12 -> SummaryPeriod.Month(code / 100, code % 100)
    code in 1..9999 -> SummaryPeriod.Year(code)
    else -> SummaryPeriod.All
}

/** [ym](`yyyyMM`)을 [kind] 로 본 기간. */
internal fun periodOf(kind: SummaryKind, ym: Int): SummaryPeriod = when (kind) {
    SummaryKind.MONTH -> SummaryPeriod.Month(ym / 100, ym % 100)
    SummaryKind.YEAR -> SummaryPeriod.Year(ym / 100)
    SummaryKind.ALL -> SummaryPeriod.All
}

/** 「2026년 3월」·「2026년」·「전체 기간」. */
@Composable
internal fun periodTitle(period: SummaryPeriod): String {
    val locale = LocalContext.current.displayStyle().locale
    return when (period) {
        is SummaryPeriod.Month -> DisplayFormat.monthYear(period.year, period.month, locale)
        is SummaryPeriod.Year -> DisplayFormat.yearTitle(period.year, locale)
        SummaryPeriod.All -> stringResource(R.string.summary_period_all)
    }
}

/**
 * 요약(0.3-plan.md 「요약과 자주 간 곳」): 달·해·전체의 숫자 넷과 자주 간 곳. 처음에는 **마지막 기록이 있는 달**이다
 * ([initialMonth] `yyyyMM` 이 있으면 그 달 — 달력의 「이 달 요약」). 고른 종류와 달은 회전·되돌아오기에도 남고,
 * 화면을 떠나면 읽기가 취소된다. 기록이 바뀌면([dataVersion]) 다시 읽는다.
 */
@Composable
fun SummaryScreen(
    repo: SummaryRepository,
    timeline: TimelineRepository,
    dataVersion: Int,
    initialMonth: Int?,
    onOpenPlace: (String, SummaryPeriod) -> Unit,
    onBack: () -> Unit,
) {
    val overview by rememberLoad(dataVersion) { timeline.overview() }
    var kind by rememberSaveable { mutableStateOf(SummaryKind.MONTH) }
    // 고른 달(`yyyyMM`). 해를 볼 때도 달을 기억해 둔다(달로 돌아오면 보던 자리다). 고른 적이 없으면 마지막 기록의 달.
    var chosen by rememberSaveable { mutableStateOf(initialMonth) }
    val ov = (overview as? Load.Ready)?.value
    val first = ov?.firstDate?.div(100)
    val last = ov?.lastDate?.div(100)
    // 기록이 바뀌어 고른 달이 범위 밖이 되면 가까운 끝을 보인다.
    val ym = if (first != null && last != null) (chosen ?: last).coerceIn(first, last) else null
    val period = ym?.let { periodOf(kind, it) }
    // 기간을 바꾸면 앞 기간의 값을 버린다(제목과 숫자가 어긋나 보이지 않게). 같은 기간을 다시 읽는 동안에는 앞의 값을 둔다.
    val data = key(period) { rememberLoad(dataVersion) { period?.let { repo.summary(it) } } }.value

    SummaryContent(
        overview = overview,
        kind = kind,
        period = period,
        data = data,
        canPrev = ym != null && first != null && if (kind == SummaryKind.YEAR) ym / 100 > first / 100 else ym > first,
        canNext = ym != null && last != null && if (kind == SummaryKind.YEAR) ym / 100 < last / 100 else ym < last,
        onKind = { kind = it },
        onStep = { delta ->
            if (ym != null && first != null && last != null) {
                chosen = if (kind == SummaryKind.YEAR) {
                    (ym + delta * 100).coerceIn(first, last)
                } else {
                    DisplayFormat.shiftMonth(ym / 100, ym % 100, delta).let { it.first * 100 + it.second }
                }
            }
        },
        onOpenMonth = { month ->
            if (ym != null) {
                chosen = ym / 100 * 100 + month
                kind = SummaryKind.MONTH
            }
        },
        onOpenPlace = { if (period != null) onOpenPlace(it, period) },
        onBack = onBack,
    )
}

/** 상태를 받아 그리기만 하는 요약(시험이 직접 그린다). [data] 가 [Load.Loading] 이면 「전체」만 「계산하는 중」을 보인다. */
@Composable
fun SummaryContent(
    overview: Load<Overview>,
    kind: SummaryKind,
    period: SummaryPeriod?,
    data: Load<SummaryData?>,
    canPrev: Boolean,
    canNext: Boolean,
    onKind: (SummaryKind) -> Unit,
    onStep: (Int) -> Unit,
    onOpenMonth: (Int) -> Unit,
    onOpenPlace: (String) -> Unit,
    onBack: () -> Unit,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    ScreenScaffold(title = stringResource(R.string.summary_title), onBack = onBack, compactHeader = landscape) {
        if (overview == Load.Failed) {
            Text(stringResource(R.string.load_failed), modifier = Modifier.padding(24.dp))
            return@ScreenScaffold
        }
        val ov = (overview as? Load.Ready)?.value ?: return@ScreenScaffold
        if (ov.isEmpty || period == null) {
            Text(stringResource(R.string.home_empty), modifier = Modifier.padding(24.dp).testTag("summary-nothing"))
            return@ScreenScaffold
        }
        val ready = (data as? Load.Ready)?.value
        // 보던 자리는 값이 있을 때만 이어 쓴다. 읽는 중의 짧은 목록에 붙이면 자리가 맨 위로 밀린다.
        val loadingState = rememberLazyListState()
        val listState = if (ready != null) {
            rememberSaveable(period.code(), saver = LazyListState.Saver) { LazyListState() }
        } else {
            loadingState
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().testTag("summary-list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item("kind") { KindRow(kind, onKind) }
            if (kind != SummaryKind.ALL) item("step") { StepRow(kind, canPrev, canNext, onStep) }
            item("title") {
                Text(
                    text = periodTitle(period),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("summary-period").semantics { heading() },
                )
            }
            when {
                data == Load.Failed -> item("failed") { Text(stringResource(R.string.load_failed)) }
                ready == null -> if (period == SummaryPeriod.All) {
                    item("calculating") { Text(stringResource(R.string.summary_calculating), modifier = Modifier.testTag("summary-calculating")) }
                }
                ready.summary.recordDays == 0 -> item("empty") {
                    Text(
                        stringResource(
                            when (period) {
                                is SummaryPeriod.Month -> R.string.summary_empty_month
                                is SummaryPeriod.Year -> R.string.summary_empty_year
                                SummaryPeriod.All -> R.string.home_empty
                            },
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("summary-empty"),
                    )
                }
                else -> {
                    item("days") { NumberCard("summary-days", R.string.summary_record_days, daysText(ready.summary.recordDays)) }
                    item("places") { NumberCard("summary-places", R.string.summary_places, placesText(ready.summary.placeCount)) }
                    item("distance") { DistanceCard(ready.summary) }
                    item("modes") { ModesCard(ready.summary) }
                    item("note") { Text(stringResource(R.string.summary_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("summary-note")) }
                    if (ready.monthDays.isNotEmpty()) {
                        item("months") { SectionTitle(R.string.summary_months) }
                        ready.monthDays.forEachIndexed { i, days -> item("month-${i + 1}") { MonthRow(i + 1, days, onOpenMonth) } }
                    }
                    item("top") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SectionTitle(R.string.summary_top)
                            Text(
                                stringResource(if (ready.topPlaces.isEmpty()) R.string.summary_no_places else R.string.summary_top_order),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    ready.topPlaces.forEachIndexed { i, place -> item("place-${i + 1}") { PlaceRow(i + 1, place, onOpenPlace) } }
                    if (ready.summary.unknownPlaceVisits > 0) {
                        item("unknown") {
                            val n = ready.summary.unknownPlaceVisits.toLong()
                            val context = LocalContext.current
                            Text(
                                context.resources.plural(R.plurals.summary_unknown_visits, n, count(n, context.displayStyle().locale)),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("summary-unknown"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 「달 / 해 / 전체」. 고른 것은 채운 단추다(색만이 아니라 모양이 다르고, 화면 읽기에는 「선택됨」으로 읽힌다). */
@Composable
private fun KindRow(kind: SummaryKind, onKind: (SummaryKind) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in SummaryKind.entries) {
            val (label, desc, tag) = when (option) {
                SummaryKind.MONTH -> Triple(R.string.summary_kind_month, R.string.summary_kind_month_desc, "summary-kind-month")
                SummaryKind.YEAR -> Triple(R.string.summary_kind_year, R.string.summary_kind_year_desc, "summary-kind-year")
                SummaryKind.ALL -> Triple(R.string.summary_kind_all, R.string.summary_kind_all_desc, "summary-kind-all")
            }
            val description = stringResource(desc)
            val modifier = Modifier.weight(1f).testTag(tag).semantics {
                selected = option == kind
                contentDescription = description
            }
            val content: @Composable () -> Unit = { Text(stringResource(label), textAlign = TextAlign.Center) }
            val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            if (option == kind) {
                Button(onClick = { onKind(option) }, modifier = modifier, contentPadding = padding) { content() }
            } else {
                OutlinedButton(onClick = { onKind(option) }, modifier = modifier, contentPadding = padding) { content() }
            }
        }
    }
}

/** 이전·다음. 글에 「달」·「해」가 있어 화면 읽기에도 무엇의 이전·다음인지 들린다. 기록이 있는 범위의 끝에서 꺼진다. */
@Composable
private fun StepRow(kind: SummaryKind, canPrev: Boolean, canNext: Boolean, onStep: (Int) -> Unit) {
    val year = kind == SummaryKind.YEAR
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onStep(-1) }, enabled = canPrev, modifier = Modifier.weight(1f).testTag("summary-prev")) {
            Text(stringResource(if (year) R.string.summary_prev_year else R.string.calendar_prev), textAlign = TextAlign.Center)
        }
        OutlinedButton(onClick = { onStep(1) }, enabled = canNext, modifier = Modifier.weight(1f).testTag("summary-next")) {
            Text(stringResource(if (year) R.string.summary_next_year else R.string.calendar_next), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun daysText(days: Int): String {
    val context = LocalContext.current
    return context.resources.plural(R.plurals.summary_day_count, days.toLong(), count(days.toLong(), context.displayStyle().locale))
}

@Composable
private fun placesText(places: Int): String {
    val context = LocalContext.current
    return context.resources.plural(R.plurals.summary_place_count, places.toLong(), count(places.toLong(), context.displayStyle().locale))
}

@Composable
internal fun SectionTitle(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
}

/** 이름과 큰 숫자 하나. 화면 읽기는 카드 하나를 한 번에 읽는다. */
@Composable
internal fun NumberCard(tag: String, label: Int, value: String, extra: @Composable () -> Unit = {}) {
    Card(modifier = Modifier.fillMaxWidth().testTag(tag).semantics(mergeDescendants = true) { }) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
            Text(value, style = MaterialTheme.typography.headlineSmall)
            extra()
        }
    }
}

/** 이동 거리. 비행은 넣지 않고 아래 한 줄로 따로 보인다. */
@Composable
private fun DistanceCard(summary: Summary) {
    val context = LocalContext.current
    val locale = context.displayStyle().locale
    val value = if (summary.distanceMeters > 0) Labels.summaryDistance(context.resources, summary.distanceMeters, locale)
    else stringResource(R.string.summary_none)
    NumberCard("summary-distance", R.string.summary_distance, value) {
        if (summary.flightMeters > 0) {
            Text(stringResource(R.string.summary_flight, Labels.summaryDistance(context.resources, summary.flightMeters, locale)))
        }
    }
}

/**
 * 이동 수단 셋과 남은 것 한 줄. 줄의 미터를 더하면 이동 거리와 같다. 화면의 km 는 줄마다 반올림해, 더하면 1~2 km 다를 수 있다.
 * 셋은 이름이 있는 수단에서 고르고, 남은 것은 넷째부터가 있으면 「그 밖」, 모르는 수단뿐이면 「기타」다.
 */
@Composable
private fun ModesCard(summary: Summary) {
    val context = LocalContext.current
    val locale = context.displayStyle().locale
    Card(modifier = Modifier.fillMaxWidth().testTag("summary-modes").semantics(mergeDescendants = true) { }) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.summary_modes), style = MaterialTheme.typography.bodyMedium)
            val lines = modeLines(summary)
            if (lines.isEmpty()) Text(stringResource(R.string.summary_none), style = MaterialTheme.typography.headlineSmall)
            for ((label, meters) in lines) {
                Text(
                    stringResource(R.string.summary_mode_line, stringResource(label), Labels.summaryDistance(context.resources, meters, locale)),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/** (이름 자원, m) 의 줄들. */
internal fun modeLines(summary: Summary): List<Pair<Int, Long>> {
    val named = summary.modes.filter { it.mode != TravelMode.OTHER }
    val shown = named.take(3)
    val lines = shown.mapTo(ArrayList()) { Labels.activityMode(it.mode.name) to it.meters }
    val rest = summary.distanceMeters - shown.sumOf { it.meters }
    if (rest > 0) lines += (if (named.size > shown.size) R.string.summary_mode_rest else R.string.mode_other) to rest
    return lines
}

/** 해를 볼 때의 한 달. 기록이 있는 달만 누를 수 있다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthRow(month: Int, days: Int, onOpenMonth: (Int) -> Unit) {
    val name = DisplayFormat.monthName(month, LocalContext.current.displayStyle().locale)
    val value = if (days > 0) daysText(days) else stringResource(R.string.summary_month_none)
    val base = Modifier.fillMaxWidth().testTag("summary-month-$month")
    val modifier = if (days > 0) base.clickable(role = Role.Button) { onOpenMonth(month) } else base.semantics(mergeDescendants = true) { }
    FlowRow(
        modifier = modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 16.dp))
        Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.align(Alignment.CenterVertically))
    }
}

/** 장소의 이름: 붙인 이름 → 구글의 「집·직장」 표시 → 「이름 없는 곳」. */
@Composable
internal fun placeName(userLabel: String?, semanticType: String?): String =
    userLabel ?: stringResource(semanticType?.let { Labels.visitType(it) } ?: R.string.place_unnamed)

/** 자주 간 곳 한 줄. 이름 없는 곳이 여럿이면 앞의 번호로 가린다. */
@Composable
private fun PlaceRow(rank: Int, place: RankedPlace, onOpenPlace: (String) -> Unit) {
    val context = LocalContext.current
    val locale = context.displayStyle().locale
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("summary-place-$rank").clickable(role = Role.Button) { onOpenPlace(place.placeKey) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                stringResource(R.string.summary_place_rank, rank, placeName(place.userLabel, place.semanticType)),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(R.string.summary_place_stats, daysText(place.days), Labels.summaryStay(context.resources, place.stayMs, locale)))
            Text(stringResource(R.string.summary_place_last, DisplayFormat.fullDate(place.lastDate, locale)), style = MaterialTheme.typography.bodySmall)
        }
    }
}
