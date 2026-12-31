package com.sgshs.simple.handprint.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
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
 * **내보내기 파일에는 장소 이름이 없어(decisions.md 4절) 종류와 시각으로 보이고, 붙인 이름이 있으면 그것이 제목이다. 좌표·구글의 장소 ID 는
 * 화면에 내지 않는다.** 방문 카드의 작은 단추([onNamePlace])는 그 장소의 화면으로 가서 이름을 붙이게 한다. 카드를 누르는 일(지도로 날아가기)과 따로다.
 * 지도 자리는 [MapPanel] 이다(0.1-plan.md T9): 목록의 보조 영역이라 지도를 껐거나 못 그려도 목록은 그대로다.
 * 지도가 떠 있을 때 목록 항목을 누르면 그 지점으로 날아간다.
 * 이전·다음 날은 같은 화면에서 날짜만 바꾼다(뒤로 가기는 달력으로 간다). 보고 있는 날은 회전에도 남는다.
 * 목록은 날이 바뀌면 맨 위부터 보이고, 회전에는 보던 자리가 남는다.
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
    onNamePlace: ((String) -> Unit)? = null,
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
        onNamePlace = onNamePlace,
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

/**
 * 상태를 받아 그리기만 하는 하루 화면(시험이 직접 그린다).
 * 세로는 위에서부터 단추·지도·목록이다. **가로는 높이가 모자라 지도를 왼쪽, 단추·목록을 오른쪽에 나란히 둔다** —
 * 화면 전체를 스크롤하면 지도를 끄는 손짓이 스크롤과 다툰다.
 */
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
    onNamePlace: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val title = DisplayFormat.dayTitle(date, context.displayStyle().locale)
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // 날짜마다 새 상태라 다른 날은 맨 위부터 보인다. 배치 갈래보다 위에 두어 가로·세로가 같은 자리를 이어 쓴다.
    val listState = rememberSaveable(date, saver = LazyListState.Saver) { LazyListState() }
    ScreenScaffold(title = title, onBack = onBack, compactHeader = landscape) {
        val dayButtons: @Composable () -> Unit = {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPrev, enabled = canPrev, modifier = Modifier.weight(1f).testTag("day-prev")) { Text(stringResource(R.string.day_prev), textAlign = TextAlign.Center) }
                OutlinedButton(onClick = onNext, enabled = canNext, modifier = Modifier.weight(1f).testTag("day-next")) { Text(stringResource(R.string.day_next), textAlign = TextAlign.Center) }
            }
        }
        val dayRecords: @Composable () -> Unit = {
            when (day) {
                Load.Loading -> Text(stringResource(R.string.loading), modifier = Modifier.padding(24.dp))
                Load.Failed -> Text(stringResource(R.string.load_failed), modifier = Modifier.padding(24.dp))
                is Load.Ready -> DayList(date, day.value, listState, summaryScrolls = landscape, onItemClick, onNamePlace)
            }
        }
        if (landscape) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) { mapSlot() }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    dayButtons()
                    dayRecords()
                }
            }
        } else {
            dayButtons()
            mapSlot()
            dayRecords()
        }
    }
}

/** 건수 줄과 목록. [summaryScrolls] 면(가로) 건수 줄이 목록과 함께 넘어가 낮은 화면에서 목록에 자리를 내준다. */
@Composable
private fun DayList(
    date: Int,
    data: DayData,
    listState: LazyListState,
    summaryScrolls: Boolean,
    onItemClick: ((Int) -> Unit)?,
    onNamePlace: ((String) -> Unit)?,
) {
    val res = LocalContext.current.resources
    val summary: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text = Labels.counts(res, data.visitCount.toLong(), data.activityCount.toLong(), data.pathPointCount.toLong()),
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier.testTag("day-summary"),
        )
    }
    // 건수 줄은 따로 한 항목으로 두지 않고 첫 항목에 붙인다: 목록의 항목 번호가 가로·세로에서 같아야 회전해도 보던 자리가 남는다.
    val summaryInList = summaryScrolls && data.items.isNotEmpty()
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!summaryInList) summary(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (data.items.isEmpty()) {
            Text(stringResource(R.string.day_empty), modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            return@Column
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().testTag("day-list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            itemsIndexed(data.items) { index, item ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (summaryInList && index == 0) summary(Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
                    DayItemCard(date, index, item, onClick = onItemClick?.let { click -> { click(index) } }, onNamePlace)
                }
            }
        }
    }
}

@Composable
private fun DayItemCard(shownDate: Int, index: Int, item: DayItem, onClick: (() -> Unit)?, onNamePlace: ((String) -> Unit)?) {
    val context = LocalContext.current
    val res = context.resources
    val start = Labels.time(context, shownDate, item.startUtcMs, item.startOffsetMin, item.startLocalDate)
    val end = Labels.time(context, shownDate, item.endUtcMs, item.endOffsetMin, item.endLocalDate)
    val range = stringResource(R.string.day_time_range, start, end)
    val duration = Labels.duration(res, item.endUtcMs - item.startUtcMs)
    val cardModifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }
    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (item) {
                is VisitItem -> {
                    val name = item.userLabel
                    val type = stringResource(Labels.visitType(item.semanticType))
                    if (name == null) {
                        Text(stringResource(R.string.day_visit, type), style = MaterialTheme.typography.titleMedium)
                    } else {
                        Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("day-place-name"))
                        // 구글의 표시는 작은 글씨로 남긴다. 「알 수 없는 장소」·「기타」는 이름을 붙인 곳에는 뜻이 없다.
                        val marked = Labels.isPlaceMark(item.semanticType)
                        Text(
                            if (marked) stringResource(R.string.day_visit, type) else stringResource(R.string.day_visit_plain),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text("$range · $duration")
                    val placeKey = item.placeKey
                    if (placeKey != null && onNamePlace != null) {
                        // 화면 읽기에는 어느 방문의 단추인지까지 말한다.
                        val description = if (name == null) stringResource(R.string.day_name_add_desc, range)
                        else stringResource(R.string.day_name_edit_desc, name)
                        TextButton(
                            onClick = { onNamePlace(placeKey) },
                            modifier = Modifier.testTag("day-name-$index").semantics { contentDescription = description },
                        ) { Text(stringResource(if (name == null) R.string.place_name_add else R.string.place_name_edit)) }
                    }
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
