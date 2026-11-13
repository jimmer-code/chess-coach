package app.chessy.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.chessy.AppGraph
import app.chessy.game.CoachController
import app.chessy.game.CoachPrefs
import app.chessy.game.GameController
import app.chessy.practice.PracticeController
import app.chessy.practice.OpeningDrillController
import app.chessy.ui.board.BoardSkin
import app.chessy.ui.game.GameScreen
import app.chessy.ui.game.GameViewModel
import app.chessy.ui.home.HomeScreen
import app.chessy.ui.home.HomeViewModel
import app.chessy.ui.newgame.NewGameScreen
import app.chessy.ui.newgame.NewGameViewModel
import app.chessy.ui.practice.PracticeRoutes
import app.chessy.ui.practice.PracticeScreen
import app.chessy.ui.practice.PuzzleScreen
import app.chessy.ui.practice.OpeningRouteListScreen
import app.chessy.ui.practice.OpeningDrillScreen
import app.chessy.ui.settings.AppSettings
import app.chessy.ui.settings.BoardStyle
import app.chessy.ui.settings.SettingsRepository
import app.chessy.ui.settings.SettingsScreen
import app.chessy.ui.settings.SettingsViewModel
import app.chessy.ui.settings.SkinMode
import app.chessy.ui.sound.GameSounds
import app.chessy.ui.theme.ChessyTheme
import app.chessy.ui.theme.chessyPalette
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val NEW_GAME = "new_game"
    const val GAME = "game"
    const val SETTINGS = "settings"
}

/**
 * App 根：主题（跟皮肤 / 系统亮暗切换）+ 单例音效 + 导航。
 * MainActivity 和 UI 测试都从这里进入，测试可以传自己的 GameController。
 */
@Composable
fun ChessyUi(
    controller: GameController,
    settings: SettingsRepository,
    startRoute: String = Routes.HOME,
    /** 教练控制器；为 null 时走 AppGraph.coachController(context)（真实 App）。测试和截图可以传自己的。 */
    coach: CoachController? = null,
    /** 练习控制器；为 null 时走 AppGraph.practiceController(context)。测试和截图可以传自己的。 */
    practice: PracticeController? = null,
    openingDrill: OpeningDrillController? = null,
) {
    val systemDark = isSystemInDarkTheme()
    val appSettings by settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val dark = when (appSettings.skin) {
        SkinMode.SYSTEM -> systemDark
        SkinMode.WOOD -> false
        SkinMode.DARK -> true
    }
    val flat = appSettings.boardStyle == BoardStyle.FLAT
    val boardSkin = when {
        dark && flat -> BoardSkin.DARK_FLAT
        dark -> BoardSkin.DARK
        flat -> BoardSkin.WOOD_FLAT
        else -> BoardSkin.WOOD
    }
    val context = LocalContext.current
    val sounds = remember { GameSounds(context.applicationContext) }
    val coachController = remember(coach) { coach ?: AppGraph.coachController(context) }
    val practiceController = remember(practice) { practice ?: AppGraph.practiceController(context) }
    val openingController = remember(openingDrill) { openingDrill ?: AppGraph.openingDrillController(context) }
    val coachPrefs = CoachPrefs(
        showNumbers = appSettings.showEvalNumbers,
        allowOnline = appSettings.allowOnlineExplain,
    )
    // App 启动时调一次；设置里的两个教练开关变化时再调。
    LaunchedEffect(coachController, coachPrefs) {
        coachController.setPreferences(coachPrefs)
    }
    LaunchedEffect(openingController) {
        openingController.refreshHome()
    }
    DisposableEffect(Unit) {
        onDispose { sounds.release() }
    }

    ChessyTheme(darkTheme = dark) {
        CompositionLocalProvider(
            LocalAppSettings provides appSettings,
            LocalBoardSkin provides boardSkin,
            LocalSounds provides sounds,
        ) {
            SystemBarIcons(dark = dark)
            Box(Modifier.fillMaxSize().background(chessyPalette().background)) {
                ChessyNavHost(
                    controller = controller,
                    settings = settings,
                    startRoute = startRoute,
                    coach = coachController,
                    practice = practiceController,
                    openingDrill = openingController,
                )
            }
        }
    }
}

/** 状态栏 / 导航栏图标颜色跟随主题。 */
@Composable
private fun SystemBarIcons(dark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
}

@Composable
private fun ChessyNavHost(
    controller: GameController,
    settings: SettingsRepository,
    startRoute: String,
    coach: CoachController,
    practice: PracticeController,
    openingDrill: OpeningDrillController,
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    NavHost(navController = navController, startDestination = startRoute) {
        composable(Routes.HOME) {
            val factory = remember(controller) {
                viewModelFactory { initializer { HomeViewModel(controller) } }
            }
            val vm: HomeViewModel = viewModel(factory = factory)
            val practiceHome by practice.home.collectAsStateWithLifecycle()
            HomeScreen(
                viewModel = vm,
                onOpenGame = { navController.navigate(Routes.GAME) { launchSingleTop = true } },
                onNewGame = { navController.navigate(Routes.NEW_GAME) { launchSingleTop = true } },
                onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onPractice = { navController.navigate(PracticeRoutes.PRACTICE) { launchSingleTop = true } },
                dueReviews = practiceHome.dueReviews,
                onRefreshPractice = { practice.refreshHome() },
            )
        }

        composable(Routes.NEW_GAME) {
            val factory = remember(controller, settings) {
                viewModelFactory { initializer { NewGameViewModel(controller, settings) } }
            }
            val vm: NewGameViewModel = viewModel(factory = factory)
            NewGameScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onStarted = {
                    navController.navigate(Routes.GAME) {
                        popUpTo(Routes.HOME)
                        launchSingleTop = true
                    }
                },
            )
        }

        composable(Routes.GAME) {
            val factory = remember(controller, coach) {
                viewModelFactory { initializer { GameViewModel(controller, coach) } }
            }
            val vm: GameViewModel = viewModel(factory = factory)
            GameScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onNewGame = { navController.navigate(Routes.NEW_GAME) { launchSingleTop = true } },
                onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onBoardFocus = { on -> scope.launch { settings.setBoardFocus(on) } },
                onHome = {
                    if (!navController.popBackStack(Routes.HOME, inclusive = false)) {
                        navController.navigate(Routes.HOME) { launchSingleTop = true }
                    }
                },
            )
        }

        composable(Routes.SETTINGS) {
            val factory = remember(settings) {
                viewModelFactory { initializer { SettingsViewModel(settings) } }
            }
            val vm: SettingsViewModel = viewModel(factory = factory)
            SettingsScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }

        composable(PracticeRoutes.PRACTICE) {
            PracticeScreen(
                controller = practice,
                onBack = { navController.popBackStack() },
                onStart = { mode ->
                    navController.navigate(PracticeRoutes.puzzle(mode)) { launchSingleTop = true }
                },
                openingHome = openingDrill.home.collectAsStateWithLifecycle().value,
                onOpeningRoutes = { navController.navigate(PracticeRoutes.OPENING_LIST) },
            )
        }

        composable(PracticeRoutes.OPENING_LIST) {
            OpeningRouteListScreen(
                controller = openingDrill,
                onBack = { navController.popBackStack() },
                onStart = { id -> navController.navigate(PracticeRoutes.openingDrill(id)) },
            )
        }

        composable(
            PracticeRoutes.OPENING_DRILL,
            arguments = listOf(navArgument(PracticeRoutes.OPENING_ARG) { type = NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString(PracticeRoutes.OPENING_ARG)
            if (id.isNullOrBlank()) {
                LaunchedEffect(Unit) { navController.popBackStack() }
            } else {
                OpeningDrillScreen(
                    controller = openingDrill,
                    routeId = id,
                    onBack = { navController.popBackStack() },
                    onOpenRoute = { next ->
                        navController.navigate(PracticeRoutes.openingDrill(next)) {
                            popUpTo(PracticeRoutes.OPENING_DRILL) { inclusive = true }
                        }
                    },
                )
            }
        }

        composable(
            route = PracticeRoutes.PUZZLE,
            arguments = listOf(navArgument(PracticeRoutes.MODE_ARG) { type = NavType.StringType }),
        ) { entry ->
            val mode = PracticeRoutes.decode(entry.arguments?.getString(PracticeRoutes.MODE_ARG))
            if (mode != null) {
                PuzzleScreen(
                    controller = practice,
                    mode = mode,
                    onBack = { navController.popBackStack() },
                )
            } else {
                // 路由参数坏了就回练习页，不崩。
                LaunchedEffect(Unit) { navController.popBackStack() }
            }
        }
    }
}
