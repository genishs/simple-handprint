package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.data.ActivityItem
import com.sgshs.simple.handprint.data.DayData
import com.sgshs.simple.handprint.data.DayItem
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.data.VisitItem
import com.sgshs.simple.handprint.map.MapGate
import com.sgshs.simple.handprint.map.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 하루(0.1-plan.md T8): 시간순 방문·이동 목록(현지 시각, 머문 시간, 장소 종류, 이동 수단·거리), 그날 경로 점 수, 이전·다음 날.
 * **장소는 이름이 없어(decisions.md 4절) 종류와 시각으로 보인다 — 좌표·장소 ID 는 화면에 내지 않는다.**
 * 지도 자리는 [MapPanel] 이다(0.1-plan.md T9): 목록 위의 보조 영역이라 지도를 껐거나 못 그려도 목록은 그대로다.
 * 지도가 떠 있을 때 목록 항목을 누르면 그 지점으로 날아간다.
 * 이전·다음 날은 같은 화면에서 날짜만 바꾼다(뒤로 가기는 달력으로 간다). 보고 있는 날은 회전에도 남는다.
 */
@Composable
fun DayScreen(
    repo: TimelineRepository,
    dataVersion: Int,
    initialDate: Int,
    onBack: () -> Unit,
    map: MapEnv? = null,
    onOpenSettings: () -> Unit = {},
    onOpenTerrainCredits: () -> Unit = {},
) {
    var date by rememberSaveable { mutableIntStateOf(initialDate) }
    val overview by rememberLoad(dataVersion) { repo.overview() }
    val day by rememberLoad(date, dataVersion) { repo.day(date) }
    val ov = (overview as? Load.Ready)?.value

    // 지도가 켜져 있을 때만 좌표를 읽는다(꺼져 있으면 좌표 모델을 아예 만들지 않는다).
    val settingsState by (map?.settings?.state ?: NO_MAP).collectAsStateWithLifecycle()
    val mapActive = map != null && settingsState.gate == MapGate.ACTIVE
    val mapDay by rememberLoad(date, dataVersion, mapActive) { if (mapActive) repo.mapDay(date) else null }
    var fly by remember { mutableStateOf<FlyRequest?>(null) }

    DayContent(
        date = date,
        day = day,
        canPrev = ov?.firstDate?.let { date > it } ?: false,
        canNext = ov?.lastDate?.let { date < it } ?: false,
        onPrev = { date = DisplayFormat.addDays(date, -1) },
        onNext = { date = DisplayFormat.addDays(date, 1) },
        onBack = onBack,
        onItemClick = if (mapActive) { index -> fly = FlyRequest(index, (fly?.seq ?: 0) + 1) } else null,
        mapSlot = {
            if (map != null) {
                val loaded = mapDay
                MapPanel(
                    env = map,
                    day = when (loaded) {
                        is Load.Ready -> loaded.value?.let { Load.Ready(it) } ?: Load.Loading
                        Load.Failed -> Load.Failed
                        Load.Loading -> Load.Loading
                    },
                    flyRequest = fly,
                    onOpenSettings = onOpenSettings,
                    onOpenTerrainCredits = onOpenTerrainCredits,
                )
            }
        },
    )
}

private val NO_MAP = MutableStateFlow(MapSettings.State(enabled = false, acknowledged = false))

/** 상태를 받아 그리기만 하는 하루 화면(시험이 직접 그린다). */
@Composable
fun DayContent(
    date: Int,
    day: Load<DayData>,
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onItemClick: ((Int) -> Unit)? = null,
    mapSlot: @Composable () -> Unit = {},
) {
    val weekday = stringArrayResource(R.array.weekday_short)[DisplayFormat.weekday(date)]
    val title = stringResource(R.string.day_title, DisplayFormat.year(date), DisplayFormat.month(date), DisplayFormat.day(date), weekday)
    ScreenScaffold(title = title, onBack = onBack) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPrev, enabled = canPrev, modifier = Modifier.weight(1f).testTag("day-prev")) { Text(stringResource(R.string.day_prev), textAlign = TextAlign.Center) }
            OutlinedButton(onClick = onNext, enabled = canNext, modifier = Modifier.weight(1f).testTag("day-next")) { Text(stringResource(R.string.day_next), textAlign = TextAlign.Center) }
        }
        mapSlot()
        when (day) {
            Load.Loading -> Text(stringResource(R.string.loading), modifier = Modifier.padding(24.dp))
            Load.Failed -> Text(stringResource(R.string.load_failed), modifier = Modifier.padding(24.dp))
            is Load.Ready -> DayList(date, day.value, onItemClick)
        }
    }
}

@Composable
private fun DayList(date: Int, data: DayData, onItemClick: ((Int) -> Unit)?) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.day_summary, data.visitCount, data.activityCount, count(data.pathPointCount)),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).testTag("day-summary"),
        )
        if (data.items.isEmpty()) {
            Text(stringResource(R.string.day_empty), modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            return@Column
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().testTag("day-list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            itemsIndexed(data.items) { index, item -> DayItemCard(date, item, onClick = onItemClick?.let { click -> { click(index) } }) }
        }
    }
}

@Composable
private fun DayItemCard(shownDate: Int, item: DayItem, onClick: (() -> Unit)?) {
    val res = LocalContext.current.resources
    val start = Labels.time(res, shownDate, item.startUtcMs, item.startOffsetMin, item.startLocalDate)
    val end = Labels.time(res, shownDate, item.endUtcMs, item.endOffsetMin, item.endLocalDate)
    val range = stringResource(R.string.day_time_range, start, end)
    val duration = Labels.duration(res, item.endUtcMs - item.startUtcMs)
    val cardModifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }
    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (item) {
                is VisitItem -> {
                    Text(
                        stringResource(R.string.day_visit, stringResource(Labels.visitType(item.semanticType))),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text("$range · $duration")
                    Text(Labels.level(res, item.hierarchyLevel), style = MaterialTheme.typography.bodySmall)
                }
                is ActivityItem -> {
                    Text(
                        stringResource(R.string.day_activity, stringResource(Labels.activityMode(item.mode))),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val distance = Labels.distance(res, item.distanceMeters)
                    Text(if (distance != null) "$range · $duration · $distance" else "$range · $duration")
                }
            }
        }
    }
    if (onClick != null) Card(onClick = onClick, modifier = cardModifier) { body() } else Card(modifier = cardModifier) { body() }
}
