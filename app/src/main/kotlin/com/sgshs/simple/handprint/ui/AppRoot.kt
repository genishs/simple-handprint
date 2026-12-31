package com.sgshs.simple.handprint.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.data.renamePlace
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.isAway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 화면 경로. 하루는 날짜(`yyyyMMdd`)를 인자로 받는다. */
internal object Routes {
    const val HOME = "home"
    const val CALENDAR = "calendar"
    const val DAY = "day/{date}"
    const val HISTORY = "history"

    /** 요약. `month`(`yyyyMM`)는 처음 보일 달이고, 0 이면 마지막 기록이 있는 달이다. */
    const val SUMMARY = "summary?month={month}"

    /**
     * 장소. `key` 는 앱이 붙인 번호(`place.id`), `period` 는 기간의 수([code]), `edit` 는 이름 칸부터 여는지다.
     * 좌표, 구글의 장소 ID, 붙인 이름은 주소에 넣지 않는다.
     */
    const val PLACE = "place/{key}?period={period}&edit={edit}"
    const val SETTINGS = "settings"

    /** 내보내기 안내(구글 타임라인에서 파일을 내보내는 법). 홈의 링크·빈 홈의 버튼에서 온다. */
    const val EXPORT_GUIDE = "export-guide"

    /** 「이 앱이 하는 일」(T9d). 홈(빈 홈의 버튼·기록이 있는 홈의 링크)과 정보 화면에서 온다. */
    const val WHAT_IT_DOES = "what-it-does"

    const val ABOUT = "about"

    /** 「의견 보내기」 앞 화면. 정보 화면에서 온다. */
    const val FEEDBACK = "feedback"

    /** 「오픈소스 고지」. 정보 화면과 지도 위 「지형: Mapzen, USGS 외」에서 온다. */
    const val LICENSES = "licenses"

    /** 가져오기 화면(확인·진행·결과·지우기). 입구 상태가 [ImportUiState.Idle] 이 아닐 때 홈 위에 열린다. */
    const val IMPORT = "import"

    fun day(date: Int) = "day/$date"

    fun summary(month: Int = 0) = "summary?month=$month"

    fun place(key: String, periodCode: Int, edit: Boolean = false) =
        "place/${Uri.encode(key)}?period=$periodCode" + if (edit) "&edit=true" else ""
}

/**
 * 앱의 모든 화면(0.1-plan.md T8). 단일 액티비티 안의 Navigation Compose.
 * 가져오기·지우기 입구([com.sgshs.simple.handprint.importer.ImportEntry])의 상태가 [ImportUiState.Idle] 이 아니면 어느 화면에 있든 가져오기 화면이 위에 열리고,
 * 끝 안내를 닫으면([ImportUiState.Idle]) 원래 화면으로 돌아온다(외부 앱에서 들어온 파일도 같은 길이다).
 *
 * 백업 만들기·확인·되살리기도 같은 화면이다. 「취소하는 중」인 일을 떠나면([ImportUiState.Leavable.away]) 덮지 않고 홈이 그 일을 알린다.
 *
 * [closesWhenIdle] 이 참이면(보낸 앱으로 돌아갈 화면, 0.2-plan.md T8) Idle 이 돼도 홈으로 돌아가지 않고 마지막 화면을 둔 채 액티비티가 닫힌다.
 * 「달력에서 보기」는 [onStayOpen] 으로 그 표시를 끈 뒤 평소처럼 간다.
 */
@Composable
fun AppRoot(
    app: HandprintApp,
    onPickFile: () -> Unit,
    closesWhenIdle: () -> Boolean = { false },
    onStayOpen: () -> Unit = {},
    onMakeBackup: () -> Unit = {},
    onChooseBackupTarget: () -> Unit = {},
) {
    val nav = rememberNavController()
    val entry = app.importEntry
    val state by entry.state.collectAsStateWithLifecycle()
    val dataVersion by app.dataVersion.collectAsStateWithLifecycle()
    // 읽기 전에는 null: 홈·설정이 틀린 상태를 잠깐 보이지 않는다.
    val lastBackup by remember(app) { app.lastBackup }.collectAsStateWithLifecycle(initialValue = null as LastBackup?)
    // 결과 화면의 「날짜별로 보기」: 가져오기 화면이 닫힌 다음에 갈 곳.
    var afterImport by rememberSaveable { mutableStateOf<String?>(null) }
    // 닫히는 동안 보일 마지막 가져오기 화면.
    val lastBusy = remember { arrayOf(state) }
    if (state !is ImportUiState.Idle) lastBusy[0] = state

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val overview by rememberLoad(dataVersion) { app.timeline.overview() }
            HomeScreen(
                overview = overview,
                onPickFile = onPickFile,
                onOpenCalendar = { nav.navigate(Routes.CALENDAR) },
                onOpenSummary = { nav.navigate(Routes.summary()) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenAbout = { nav.navigate(Routes.ABOUT) },
                onOpenExportGuide = { nav.navigate(Routes.EXPORT_GUIDE) },
                onOpenWhatItDoes = { nav.navigate(Routes.WHAT_IT_DOES) },
                lastBackup = lastBackup,
                onMakeBackup = onMakeBackup,
                onRestoreBackup = onPickFile,
                leftBehind = (state as? ImportUiState.Leavable)?.takeIf { it.away },
                onReturnToWork = entry::comeBack,
            )
        }
        composable(Routes.CALENDAR) {
            CalendarScreen(
                repo = app.timeline,
                dataVersion = dataVersion,
                onOpenDay = { nav.navigate(Routes.day(it)) },
                onBack = { nav.popBackStack() },
                onOpenSummary = { nav.navigate(Routes.summary(it)) },
            )
        }
        composable(Routes.SUMMARY, arguments = listOf(navArgument("month") { type = NavType.IntType; defaultValue = 0 })) { backStack ->
            SummaryScreen(
                repo = app.summaries,
                timeline = app.timeline,
                dataVersion = dataVersion,
                initialMonth = backStack.arguments?.getInt("month")?.takeIf { it > 0 },
                onOpenPlace = { key, period -> nav.navigate(Routes.place(key, period.code())) },
                onBack = { nav.popBackStack() },
            )
        }
        composable(
            Routes.PLACE,
            arguments = listOf(
                navArgument("key") { type = NavType.StringType },
                navArgument("period") { type = NavType.IntType; defaultValue = 0 },
                navArgument("edit") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { backStack ->
            val placeKey = backStack.arguments?.getString("key").orEmpty()
            PlaceScreen(
                repo = app.summaries,
                dataVersion = dataVersion,
                placeKey = placeKey,
                period = periodOfCode(backStack.arguments?.getInt("period") ?: 0),
                onOpenDay = { nav.navigate(Routes.day(it)) },
                onBack = { nav.popBackStack() },
                // 저장은 「한 번에 하나」를 지나 IO 에서 돈다.
                onRename = { name -> entry.rename { app.database.renamePlace(placeKey, name) }.await() },
                startEditing = backStack.arguments?.getBoolean("edit") ?: false,
            )
        }
        composable(Routes.DAY, arguments = listOf(navArgument("date") { type = NavType.IntType })) { backStack ->
            DayScreen(
                repo = app.timeline,
                dataVersion = dataVersion,
                initialDate = backStack.arguments?.getInt("date") ?: 0,
                onBack = { nav.popBackStack() },
                map = app.mapEnv,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenTerrainCredits = { nav.navigate(Routes.LICENSES) },
                onNamePlace = { key -> nav.navigate(Routes.place(key, SummaryPeriod.All.code(), edit = true)) },
            )
        }
        composable(Routes.HISTORY) { HistoryScreen(repo = app.timeline, dataVersion = dataVersion, onBack = { nav.popBackStack() }) }
        composable(Routes.EXPORT_GUIDE) { ExportGuideScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.WHAT_IT_DOES) {
            WhatItDoesScreen(onBack = { nav.popBackStack() }, onOpenExportGuide = { nav.navigate(Routes.EXPORT_GUIDE) })
        }
        composable(Routes.SETTINGS) {
            val overview by rememberLoad(dataVersion) { app.timeline.overview() }
            SettingsScreen(
                settings = app.mapSettings,
                onBack = { nav.popBackStack() },
                lastBackup = lastBackup,
                hasRecords = (overview as? Load.Ready)?.value?.let { !it.isEmpty },
                onMakeBackup = onMakeBackup,
                onOpenBackup = onPickFile,
                onOpenHistory = { nav.navigate(Routes.HISTORY) },
            )
        }
        composable(Routes.FEEDBACK) { FeedbackScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.LICENSES) { LicensesScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.ABOUT) {
            val overview by rememberLoad(dataVersion) { app.timeline.overview() }
            AboutScreen(
                // 기록이 없거나 백업이 최신인 것을 알 때만 덜 말한다(모르면 말하는 쪽).
                unbackedRecords = (overview as? Load.Ready)?.value?.isEmpty != true && lastBackup !is LastBackup.UpToDate,
                wipeAllowed = state is ImportUiState.Idle,
                onWipe = { entry.startWipe { app.dataWiper.wipe() } },
                onBack = { nav.popBackStack() },
                onClearTileCache = { withContext(Dispatchers.IO) { app.mapCaches.clearMapCaches() } },
                onOpenWhatItDoes = { nav.navigate(Routes.WHAT_IT_DOES) },
                onOpenFeedback = { nav.navigate(Routes.FEEDBACK) },
                onOpenLicenses = { nav.navigate(Routes.LICENSES) },
            )
        }
        composable(Routes.IMPORT) {
            ImportFlowScreen(
                state = if (state is ImportUiState.Idle && closesWhenIdle()) lastBusy[0] else state,
                onConfirm = entry::confirm,
                onCancel = entry::cancel,
                onDismiss = entry::dismiss,
                onOpenCalendar = {
                    onStayOpen()
                    afterImport = Routes.CALENDAR
                    entry.dismiss()
                },
                onChooseBackupTarget = onChooseBackupTarget,
                onRestore = { entry.confirmRestore() },
                onLeave = entry::leave,
                onPickFile = onPickFile,
            )
        }
    }

    // 입구 상태가 Idle 이 아니면(떠난 일은 빼고) 가져오기 화면을 열고, 아니게 되면 닫는다.
    // NavHost 보다 뒤에 둔다(그래야 첫 구성에서 그래프가 이미 정해져 있다).
    val route by nav.currentBackStackEntryAsState()
    val covering = state !is ImportUiState.Idle && !state.isAway
    LaunchedEffect(covering) {
        if (covering) {
            if (nav.currentDestination?.route != Routes.IMPORT) nav.navigate(Routes.IMPORT) { launchSingleTop = true }
        } else if (!closesWhenIdle()) {
            nav.popBackStack(Routes.IMPORT, inclusive = true)
            afterImport?.let {
                afterImport = null
                nav.navigate(it)
            }
        }
    }
    // 가져오기 화면이 열려 있는데 상태가 Idle 로 끝난 채 남는 일(예: 프로세스 복원)을 막는다.
    LaunchedEffect(route) {
        if (!covering && !closesWhenIdle() && route?.destination?.route == Routes.IMPORT) nav.popBackStack(Routes.IMPORT, inclusive = true)
    }
}
