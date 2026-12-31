package com.sgshs.simple.handprint.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.place.PlaceName
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.data.PlaceData
import com.sgshs.simple.handprint.data.RenameResult
import com.sgshs.simple.handprint.data.SummaryRepository
import kotlinx.coroutines.launch

/**
 * 장소(0.3-plan.md 「요약과 자주 간 곳」): 이름, 기록이 있는 날 수와 머문 시간, 그 날들(최근부터). 날을 누르면 하루 화면이다.
 * [period] 는 요약에서 보던 기간이다(요약의 줄과 같은 숫자가 된다). [placeKey] 는 앱이 붙인 번호(`place.id`)다.
 * 전부 지우기 뒤처럼 없는 장소면 그렇다고 알리고 돌아갈 단추를 둔다.
 *
 * 이름을 붙이고 고치고 지우는 것도 여기다(「장소에 이름 붙이기」). [startEditing] 이면 이름 칸부터 연다(하루 화면에서 온 경우).
 * [onRename] 은 이름을 저장하는 길이다. 이름은 화면 주소에 싣지 않는다.
 */
@Composable
fun PlaceScreen(
    repo: SummaryRepository,
    dataVersion: Int,
    placeKey: String,
    period: SummaryPeriod,
    onOpenDay: (Int) -> Unit,
    onBack: () -> Unit,
    onRename: suspend (String) -> RenameResult,
    startEditing: Boolean = false,
) {
    val data by rememberLoad(placeKey, period, dataVersion) { repo.place(placeKey, period) }
    PlaceContent(period, data, onOpenDay, onBack, onRename, startEditing)
}

/** 상태를 받아 그리기만 하는 장소 화면. [data] 가 `Ready(null)` 이면 그런 장소가 없다. */
@Composable
fun PlaceContent(
    period: SummaryPeriod,
    data: Load<PlaceData?>,
    onOpenDay: (Int) -> Unit,
    onBack: () -> Unit,
    onRename: suspend (String) -> RenameResult = { RenameResult.UNCHANGED },
    startEditing: Boolean = false,
) {
    // 이름 칸이 열려 있는지와 쓰던 글은 회전에도, 앱이 되살아나도 남는다.
    var editing by rememberSaveable { mutableStateOf(startEditing) }
    var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    // 칸을 열 때 넣은 글. 아직 못 읽었으면 null. 쓰던 글이 이것과 같으면 손대지 않은 칸이다.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val current = (data as? Load.Ready)?.value
    val missing = data is Load.Ready && data.value == null
    fun startDraft(name: String) {
        draft = TextFieldValue(name, TextRange(name.length))
        opened = name
    }
    if (editing && !missing && data != Load.Failed) {
        val savedName = current?.let { it.userLabel.orEmpty() }
        LaunchedEffect(savedName) {
            // 손대지 않은 칸은 저장된 이름을 따라간다(칸을 연 채 밖에서 되살리고 온 경우). 고친 글은 건드리지 않는다.
            if (savedName != null && (opened == null || (draft.text == opened && savedName != opened))) startDraft(savedName)
        }
        PlaceNameEditor(
            named = current?.userLabel != null,
            opened = opened,
            draft = draft,
            onDraft = { draft = it },
            onSave = onRename,
            onClose = {
                editing = false
                opened = null
            },
        )
        return
    }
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
                    PlaceDayList(period, place, onOpenDay, onEditName = {
                        startDraft(place.userLabel.orEmpty())
                        editing = true
                    })
                }
            }
        }
    }
}

/**
 * 이름 칸. 화면 전체가 함께 스크롤된다: 자판이 올라온 낮은 화면이나 큰 글자에서도 「저장」에 닿는다(머리를 고정하면 자리가 모자란다).
 * 「뒤로」는 저장하지 않고 닫는다. 손대지 않은 칸의 「저장」도 아무것도 쓰지 않고 닫는다: 그 사이에 이름이 생겼을 수 있다.
 */
@Composable
private fun PlaceNameEditor(
    named: Boolean,
    opened: String?,
    draft: TextFieldValue,
    onDraft: (TextFieldValue) -> Unit,
    onSave: suspend (String) -> RenameResult,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(onBack = onClose)
    fun save() {
        if (saving || opened == null) return
        // 빈 채로 열린 칸에 빈칸만 있는 것도 쓰지 않는다. 지우기는 있던 이름을 사용자가 비웠을 때만이다.
        if (draft.text == opened || (opened.isEmpty() && PlaceName.normalize(draft.text) == null)) {
            onClose()
            return
        }
        saving = true
        error = 0
        scope.launch {
            try {
                when (onSave(draft.text)) {
                    RenameResult.SAVED, RenameResult.UNCHANGED -> onClose()
                    RenameResult.BUSY -> error = R.string.place_name_busy
                    RenameResult.NOT_FOUND, RenameResult.FAILED -> error = R.string.place_name_failed
                }
            } finally {
                saving = false
            }
        }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp).testTag("place-name-editor"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(if (named) R.string.place_name_edit else R.string.place_name_add),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (opened == null) {
                Text(stringResource(R.string.loading))
                return@Column
            }
            val focus = remember { FocusRequester() }
            val fieldAndButtons = remember { BringIntoViewRequester() }
            // 낮은 화면(가로)은 자판 위에 남는 높이가 작다: 단추를 칸 옆에 둔다.
            val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val field: @Composable (Modifier) -> Unit = { modifier ->
                OutlinedTextField(
                    value = draft,
                    onValueChange = { onDraft(limitedName(draft, it)) },
                    label = { Text(stringResource(R.string.place_name_label)) },
                    supportingText = { Text(stringResource(R.string.place_name_count, PlaceName.length(draft.text), PlaceName.MAX_CHARS)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = modifier.focusRequester(focus).testTag("place-name-field"),
                )
            }
            val buttons: @Composable (Modifier) -> Unit = { modifier ->
                Button(onClick = { save() }, enabled = !saving, modifier = modifier.testTag("place-name-save")) {
                    Text(stringResource(R.string.place_name_save), textAlign = TextAlign.Center)
                }
                OutlinedButton(onClick = onClose, modifier = modifier.testTag("place-name-cancel")) {
                    Text(stringResource(R.string.place_name_cancel), textAlign = TextAlign.Center)
                }
            }
            Column(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(fieldAndButtons), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (landscape) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        field(Modifier.weight(1f))
                        buttons(Modifier)
                    }
                } else {
                    field(Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        buttons(Modifier.weight(1f))
                    }
                }
                if (error != 0) {
                    Text(
                        stringResource(error),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("place-name-error").semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            Text(stringResource(R.string.place_name_help), style = MaterialTheme.typography.bodySmall)
            // 돌리면 칸이 다른 자리에 새로 놓이므로 초점을 다시 준다.
            LaunchedEffect(landscape) { focus.requestFocus() }
            // 자판이 올라오면 칸과 단추를 함께 보이는 자리로 옮긴다.
            val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
            LaunchedEffect(keyboard, error) { if (keyboard > 0) fieldAndButtons.bringIntoView() }
        }
    }
}

/**
 * 치는 동안의 제한: 줄바꿈·보이지 않는 문자를 빼고 [PlaceName.MAX_CHARS] 글자까지다. 걸릴 것이 없으면 받은 값 그대로다(조합 중인 한글을 건드리지 않는다).
 * 꽉 찬 칸에 더 치면 그대로 두고(끝 글자가 밀려 나가지 않게), 붙여 넣은 긴 글은 잘라서 받는다.
 */
internal fun limitedName(before: TextFieldValue, next: TextFieldValue): TextFieldValue {
    val cleaned = PlaceName.clean(next.text)
    if (cleaned == next.text) return next
    if (before.selection.collapsed && PlaceName.length(before.text) == PlaceName.MAX_CHARS && next.text.length > before.text.length) return before
    return TextFieldValue(cleaned, TextRange(next.selection.end.coerceAtMost(cleaned.length)))
}

/** 날이 수천 개여도 보이는 줄만 만든다. 보던 자리는 하루 화면에서 돌아와도, 돌려도 남는다. */
@Composable
private fun PlaceDayList(period: SummaryPeriod, place: PlaceData, onOpenDay: (Int) -> Unit, onEditName: () -> Unit) {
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
                Text(
                    placeName(place.userLabel, place.semanticType),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.testTag("place-name").semantics { heading() },
                )
                OutlinedButton(onClick = onEditName, modifier = Modifier.fillMaxWidth().testTag("place-name-open")) {
                    Text(stringResource(if (place.userLabel == null) R.string.place_name_add else R.string.place_name_edit), textAlign = TextAlign.Center)
                }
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
