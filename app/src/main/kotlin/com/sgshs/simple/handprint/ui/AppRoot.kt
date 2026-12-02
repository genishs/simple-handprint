package com.sgshs.simple.handprint.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.sgshs.simple.handprint.importer.ImportUiState

/** 화면 경로. 하루는 날짜(`yyyyMMdd`)를 인자로 받는다. */
internal object Routes {
    const val HOME = "home"
    const val CALENDAR = "calendar"
    const val DAY = "day/{date}"
    const val HISTORY = "history"
    const val ABOUT = "about"

    /** 가져오기 화면(확인·진행·결과·지우기). 입구 상태가 [ImportUiState.Idle] 이 아닐 때 홈 위에 열린다. */
    const val IMPORT = "import"

    fun day(date: Int) = "day/$date"
}

/**
 * 앱의 모든 화면(0.1-plan.md T8). 단일 액티비티 안의 Navigation Compose.
 * 가져오기·지우기 입구([com.sgshs.simple.handprint.importer.ImportEntry])의 상태가 [ImportUiState.Idle] 이 아니면 어느 화면에 있든 가져오기 화면이 위에 열리고,
 * 끝 안내를 닫으면([ImportUiState.Idle]) 원래 화면으로 돌아온다(외부 앱에서 들어온 파일도 같은 길이다).
 */
@Composable
fun AppRoot(app: HandprintApp, onPickFile: () -> Unit) {
    val nav = rememberNavController()
    val entry = app.importEntry
    val state by entry.state.collectAsStateWithLifecycle()
    val dataVersion by app.dataVersion.collectAsStateWithLifecycle()
    // 결과 화면의 「날짜별로 보기」: 가져오기 화면이 닫힌 다음에 갈 곳.
    var afterImport by rememberSaveable { mutableStateOf<String?>(null) }

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val overview by rememberLoad(dataVersion) { app.timeline.overview() }
            HomeScreen(
                overview = overview,
                onPickFile = onPickFile,
                onOpenCalendar = { nav.navigate(Routes.CALENDAR) },
                onOpenHistory = { nav.navigate(Routes.HISTORY) },
                onOpenAbout = { nav.navigate(Routes.ABOUT) },
            )
        }
        composable(Routes.CALENDAR) {
            CalendarScreen(
                repo = app.timeline,
                dataVersion = dataVersion,
                onOpenDay = { nav.navigate(Routes.day(it)) },
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.DAY, arguments = listOf(navArgument("date") { type = NavType.IntType })) { backStack ->
            DayScreen(
                repo = app.timeline,
                dataVersion = dataVersion,
                initialDate = backStack.arguments?.getInt("date") ?: 0,
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.HISTORY) { HistoryScreen(repo = app.timeline, dataVersion = dataVersion, onBack = { nav.popBackStack() }) }
        composable(Routes.ABOUT) {
            AboutScreen(
                wipeAllowed = state is ImportUiState.Idle,
                onWipe = { entry.startWipe { app.dataWiper.wipe() } },
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.IMPORT) {
            ImportFlowScreen(
                state = state,
                onConfirm = entry::confirm,
                onCancel = entry::cancel,
                onDismiss = entry::dismiss,
                onOpenCalendar = {
                    afterImport = Routes.CALENDAR
                    entry.dismiss()
                },
            )
        }
    }

    // 입구 상태가 Idle 이 아니면 가져오기 화면을 열고, Idle 로 돌아오면 닫는다.
    // NavHost 보다 뒤에 둔다(그래야 첫 구성에서 그래프가 이미 정해져 있다).
    val route by nav.currentBackStackEntryAsState()
    val idle = state is ImportUiState.Idle
    LaunchedEffect(idle) {
        if (!idle) {
            if (nav.currentDestination?.route != Routes.IMPORT) nav.navigate(Routes.IMPORT) { launchSingleTop = true }
        } else {
            nav.popBackStack(Routes.IMPORT, inclusive = true)
            afterImport?.let {
                afterImport = null
                nav.navigate(it)
            }
        }
    }
    // 가져오기 화면이 열려 있는데 상태가 Idle 로 끝난 채 남는 일(예: 프로세스 복원)을 막는다.
    LaunchedEffect(route) {
        if (idle && route?.destination?.route == Routes.IMPORT) nav.popBackStack(Routes.IMPORT, inclusive = true)
    }
}
