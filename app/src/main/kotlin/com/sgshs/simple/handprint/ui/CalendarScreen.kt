package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.data.TimelineRepository

/**
 * 달력(0.1-plan.md T8): 월 단위, 기록 있는 날 표시, 월 이동, 첫·마지막 기록 달로 바로 가기. 기록이 있는 날을 누르면 그날의 하루 화면으로 간다.
 * 달 제목 옆 「이 달 요약」은 보고 있는 달의 요약([SummaryScreen])으로 간다.
 * 보고 있는 달은 회전·되돌아오기에도 남는다. 달을 옮기면 그 달 표시를 DB 에서 읽는다(IO). 읽는 동안에도 달력 틀은 바로 보인다.
 */
@Composable
fun CalendarScreen(
    repo: TimelineRepository,
    dataVersion: Int,
    onOpenDay: (Int) -> Unit,
    onBack: () -> Unit,
    onOpenSummary: (Int) -> Unit = {},
) {
    val overview by rememberLoad(dataVersion) { repo.overview() }
    // 보고 있는 달(연·100 + 월). 아직 정하지 않았으면 마지막 기록의 달로 시작한다.
    var shown by rememberSaveable { mutableStateOf<Int?>(null) }
    val ov = (overview as? Load.Ready)?.value
    val first = ov?.firstDate
    val last = ov?.lastDate
    val ym = shown ?: last?.let { it / 100 } ?: (java.time.LocalDate.now().let { it.year * 100 + it.monthValue })
    val year = ym / 100
    val month = ym % 100
    val marks by rememberLoad(year, month, dataVersion) { repo.monthMarks(year, month) }

    CalendarContent(
        year = year,
        month = month,
        marks = (marks as? Load.Ready)?.value,
        marksFailed = marks is Load.Failed,
        hasRecords = ov?.isEmpty == false,
        loading = overview is Load.Loading,
        canPrev = first != null && ym > first / 100,
        canNext = last != null && ym < last / 100,
        canJump = first != null && last != null,
        onPrev = { val (y, m) = DisplayFormat.shiftMonth(year, month, -1); shown = y * 100 + m },
        onNext = { val (y, m) = DisplayFormat.shiftMonth(year, month, 1); shown = y * 100 + m },
        onFirst = { first?.let { shown = it / 100 } },
        onLast = { last?.let { shown = it / 100 } },
        onOpenDay = onOpenDay,
        onBack = onBack,
        onOpenSummary = { onOpenSummary(ym) },
    )
}

/** 상태를 받아 그리기만 하는 달력(시험이 직접 그린다). [marks] 가 `null` 이면 아직 읽는 중이라 표시 없이 틀만 보인다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarContent(
    year: Int,
    month: Int,
    marks: Set<Int>?,
    marksFailed: Boolean,
    hasRecords: Boolean,
    loading: Boolean,
    canPrev: Boolean,
    canNext: Boolean,
    canJump: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onFirst: () -> Unit,
    onLast: () -> Unit,
    onOpenDay: (Int) -> Unit,
    onBack: () -> Unit,
    onOpenSummary: () -> Unit = {},
) {
    ScreenScaffold(title = stringResource(R.string.calendar_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!loading && !hasRecords) {
                Text(stringResource(R.string.calendar_empty), modifier = Modifier.padding(horizontal = 8.dp))
                return@Column
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onPrev, enabled = canPrev, modifier = Modifier.weight(1f).testTag("calendar-prev")) { Text(stringResource(R.string.calendar_prev), textAlign = TextAlign.Center) }
                OutlinedButton(onClick = onNext, enabled = canNext, modifier = Modifier.weight(1f).testTag("calendar-next")) { Text(stringResource(R.string.calendar_next), textAlign = TextAlign.Center) }
            }
            // 큰 글꼴·좁은 화면에서는 단추가 제목 아래 줄로 넘어간다.
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                Text(
                    text = DisplayFormat.monthYear(year, month, LocalContext.current.displayStyle().locale),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.align(Alignment.CenterVertically).testTag("calendar-month"),
                    textAlign = TextAlign.Center,
                )
                if (!loading) {
                    TextButton(onClick = onOpenSummary, modifier = Modifier.align(Alignment.CenterVertically).testTag("calendar-summary")) {
                        Text(stringResource(R.string.calendar_month_summary), textAlign = TextAlign.Center)
                    }
                }
            }
            MonthGrid(year, month, marks, onOpenDay)
            if (marksFailed) Text(stringResource(R.string.load_failed))
            Text(stringResource(R.string.calendar_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onFirst, enabled = canJump, modifier = Modifier.weight(1f).testTag("calendar-first")) { Text(stringResource(R.string.calendar_first), textAlign = TextAlign.Center) }
                OutlinedButton(onClick = onLast, enabled = canJump, modifier = Modifier.weight(1f).testTag("calendar-last")) { Text(stringResource(R.string.calendar_last), textAlign = TextAlign.Center) }
            }
        }
    }
}

@Composable
private fun MonthGrid(year: Int, month: Int, marks: Set<Int>?, onOpenDay: (Int) -> Unit) {
    val locale = LocalContext.current.displayStyle().locale
    val weekdays = remember(locale) { List(7) { DisplayFormat.weekdayName(it, locale) } }
    val startWeekday = DisplayFormat.weekday(DisplayFormat.firstOfMonth(year, month))
    val days = LocalDates.daysInMonth(year, month)
    val rows = (startWeekday + days + 6) / 7
    Column(modifier = Modifier.fillMaxWidth().testTag("calendar-grid")) {
        Row(modifier = Modifier.fillMaxWidth()) {
            for (w in 0 until 7) {
                Text(
                    text = weekdays[w],
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        for (r in 0 until rows) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val day = r * 7 + c - startWeekday + 1
                    if (day in 1..days) {
                        val date = year * 10_000 + month * 100 + day
                        DayCell(day, date, marked = marks?.contains(date) == true, onOpenDay)
                    } else {
                        Spacer(modifier = Modifier.weight(1f).height(48.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.DayCell(day: Int, date: Int, marked: Boolean, onOpenDay: (Int) -> Unit) {
    val dayName = DisplayFormat.monthDay(date, LocalContext.current.displayStyle().locale)
    val desc = if (marked) stringResource(R.string.calendar_day_with_records, dayName) else stringResource(R.string.calendar_day_without_records, dayName)
    val base = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("day-$date")
    // 기록이 없는 날은 눌러도 갈 곳이 없으니 누를 수 없게 둔다(읽는 중에도 같다).
    val modifier = if (marked) base.clickable(role = Role.Button, onClick = { onOpenDay(date) }) else base
    // 칸 위아래 여백: 큰 글꼴에서도 윗줄과 아랫줄의 표시가 붙지 않는다(0.2-plan.md T7 e).
    Box(modifier = modifier.semantics(mergeDescendants = true) { contentDescription = desc }.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        // 기록 있는 날은 숫자 뒤의 옅은 둥근 바탕과 굵은 글씨로 보인다(색만으로 가르지 않는다). 바탕은 글꼴이 커지면 함께 커진다.
        val mark = if (marked) {
            Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).testTag("day-mark-$date")
        } else {
            Modifier
        }
        Box(modifier = mark.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(
                text = day.toString(),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (marked) FontWeight.Bold else FontWeight.Normal,
                color = if (marked) MaterialTheme.colorScheme.onPrimaryContainer else Color.Unspecified,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
