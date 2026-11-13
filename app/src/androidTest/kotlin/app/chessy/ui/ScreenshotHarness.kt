package app.chessy.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.core.Color as ChessColor
import app.chessy.core.EndReason
import app.chessy.core.Game
import app.chessy.core.GameResult
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.game.AssistLevel
import app.chessy.game.CoachUiState
import app.chessy.game.GameController
import app.chessy.game.GameEvent
import app.chessy.game.GameUiState
import app.chessy.game.HintView
import app.chessy.game.MoveRecord
import app.chessy.game.NewGameConfig
import app.chessy.game.OpponentProfile
import app.chessy.game.Phase
import app.chessy.game.PlayerRating
import app.chessy.game.RuleCard
import app.chessy.game.RuleKind
import app.chessy.game.SavedGameSummary
import app.chessy.game.SideChoice
import app.chessy.game.WhySource
import app.chessy.game.WhyView
import app.chessy.practice.FakePracticeController
import app.chessy.practice.PracticeController
import app.chessy.practice.PracticeMode
import app.chessy.practice.PuzzleStatus
import app.chessy.practice.FakeOpeningDrillController
import app.chessy.practice.OpeningDrillController
import app.chessy.practice.OpeningDrillStatus
import app.chessy.openings.OpeningTree
import app.chessy.ui.practice.PracticeRoutes
import app.chessy.ui.settings.NewGamePrefs
import app.chessy.ui.settings.SettingsRepository
import app.chessy.ui.settings.SkinMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * 截图用的测试脚手架：用脚本控制器渲染真实界面，然后对窗口做 PixelCopy 存 PNG。
 *
 * **默认不运行**：只有传了 `-e screenshots true` 才执行，否则每个测试按 assumption skipped，
 * `connectedDebugAndroidTest` 不会写图。截图命令（先设窗口尺寸，再跑，最后 reset）：
 *
 * ```
 * adb shell wm size 1168x1712 && adb shell wm density 440
 * adb shell am instrument -w -e screenshots true -e class app.chessy.ui.ScreenshotHarness \
 *     -e suffix outer app.chessy.test/androidx.test.runner.AndroidJUnitRunner
 *
 * adb shell wm size 2364x1672 && adb shell wm density 440
 * adb shell am instrument -w -e screenshots true -e class app.chessy.ui.ScreenshotHarness \
 *     -e suffix inner app.chessy.test/androidx.test.runner.AndroidJUnitRunner
 *
 * adb shell wm size reset && adb shell wm density reset
 * ```
 * PNG 写到 app 的内部 files 目录，用 `adb pull /data/data/app.chessy/files/...` 拉出来。
 *
 * 为什么不用 `adb shell screencap`：这台模拟器是无窗口的 ATD 镜像，SurfaceFlinger 的
 * composition list 是空的，`screencap` / `screenrecord` 只能拿到全黑图；Compose 的窗口捕获
 * 仍然能拿到真实像素。截图前用 `adb shell wm size` 设成外屏 / 内屏尺寸。
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotHarness {

    @get:Rule
    val compose = createComposeRule()

    /** 没有 -e screenshots true 时整个类跳过，避免 connectedDebugAndroidTest 每次写一堆图。 */
    @Before
    fun requireScreenshotsEnabled() {
        val enabled = InstrumentationRegistry.getArguments().getString("screenshots") == "true"
        Assume.assumeTrue("截图工具：加 -e screenshots true 才会执行", enabled)
    }

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val suffix: String
        get() = InstrumentationRegistry.getArguments().getString("suffix") ?: "outer"

    // ---------- 页面 ----------

    @Test(timeout = 120_000)
    fun homeEmpty_light() = capture("home_empty_light") { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun homeEmpty_dark() = capture("home_empty_dark") { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun homeSaved_light() = capture("home_saved_light") { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(summary = summary())
    }

    @Test(timeout = 120_000)
    fun homeSaved_dark() = capture("home_saved_dark") { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(summary = summary())
    }

    @Test(timeout = 120_000)
    fun newGame_light() = capture("new_game_light", Routes.NEW_GAME) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        repo.applyNewGame(NewGamePrefs(opponentElo = 1200, side = SideChoice.WHITE, assist = AssistLevel.FULL))
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun newGame_dark() = capture("new_game_dark", Routes.NEW_GAME) { repo ->
        repo.applyTheme(SkinMode.DARK)
        repo.applyNewGame(NewGamePrefs(opponentElo = 1200, side = SideChoice.WHITE, assist = AssistLevel.FULL))
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun gameStart_light() = capture("game_start_light", Routes.GAME) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = freshGame())
    }

    @Test(timeout = 120_000)
    fun gameStart_dark() = capture("game_start_dark", Routes.GAME) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = freshGame())
    }

    @Test(timeout = 120_000)
    fun game_light() = capture("game_light", Routes.GAME) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun game_dark() = capture("game_dark", Routes.GAME) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun gameEnd_light() = capture("game_over_light", Routes.GAME) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame(over = true))
    }

    @Test(timeout = 120_000)
    fun gameEnd_dark() = capture("game_over_dark", Routes.GAME) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame(over = true))
    }

    @Test(timeout = 120_000)
    fun settings_light() = capture("settings_light", Routes.SETTINGS) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun settings_dark() = capture("settings_dark", Routes.SETTINGS) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun coachFocus_light() = capture(
        "coach_focus_light", Routes.GAME, coach = coachSampleGame(italianGame()),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        runBlocking { repo.setBoardFocus(true) }
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachFocusHint_dark() = capture(
        "coach_focus_hint_dark", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("后 d1→e2", pending = false, why = "后 d1→e2。挡住将军。")),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        runBlocking { repo.setBoardFocus(true) }
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachFlat_light() = capture(
        "coach_flat_light", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("后 d1→e2", pending = false, why = "后 d1→e2。挡住将军。")),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        runBlocking { repo.setBoardStyle(app.chessy.ui.settings.BoardStyle.FLAT) }
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachFlat_dark() = capture(
        "coach_flat_dark", Routes.GAME, coach = coachSampleGame(italianGame()),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        runBlocking { repo.setBoardStyle(app.chessy.ui.settings.BoardStyle.FLAT) }
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun settingsUpdate_light() = capture(
        "settings_update_light", Routes.SETTINGS,
        actions = { it.onNodeWithTag("update_section").performScrollTo() },
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController()
    }


    // ---------- M2 教练层 ----------

    @Test(timeout = 120_000)
    fun coachMidgame_light() = capture(
        "coach_midgame_light", Routes.GAME, coach = coachSampleGame(italianGame()),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachMidgame_dark() = capture(
        "coach_midgame_dark", Routes.GAME, coach = coachSampleGame(italianGame()),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachHintPending_light() = capture(
        "coach_hint_pending_light", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("教练还在想，稍等……", pending = true)),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachHintPending_dark() = capture(
        "coach_hint_pending_dark", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("教练还在想，稍等……", pending = true)),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachHint_light() = capture(
        "coach_hint_light", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("后 d1→e2", pending = false, why = "后 d1→e2。挡住将军。")),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachHintWhy_light() = capture(
        "coach_hint_why_light", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("后 d1→e2", pending = false, why = "后 d1→e2。挡住将军。")),
        actions = { it.onNodeWithTag("hint_why").performClick() },
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun notationSheet_light() = capture(
        "notation_sheet_light", Routes.GAME,
        coach = coachSampleGame(italianGame()),
        actions = { c ->
            c.onNodeWithContentDescription("更多").performClick(); c.waitForIdle()
            c.onNodeWithTag("menu_notation").performClick(); c.waitForIdle()
        },
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun notationSheetEnd_light() = capture(
        "notation_sheet_end_light", Routes.GAME,
        coach = coachSampleGame(italianGame()),
        actions = { c ->
            c.onNodeWithContentDescription("更多").performClick(); c.waitForIdle()
            c.onNodeWithTag("menu_notation").performClick(); c.waitForIdle()
            c.onNodeWithText("严重错误（漏着）").performScrollTo(); c.waitForIdle()
        },
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachWalk_light() = capture(
        "coach_walk_light", Routes.GAME,
        coach = coachSampleGame(italianGame()).copy(walk = philidorWalk()),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachWalkGoal_light() = capture(
        "coach_walk_goal_light", Routes.GAME,
        coach = coachSampleGame(italianGame()).copy(walk = philidorWalk()),
        actions = { it.onNodeWithTag("walk_next").performClick() },
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachWalkNext_dark() = capture(
        "coach_walk_next_dark", Routes.GAME,
        coach = coachSampleGame(italianGame()).copy(walk = philidorWalk()),
        actions = { c -> repeat(5) { c.onNodeWithTag("walk_next").performClick(); c.waitForIdle() } },
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachHint_dark() = capture(
        "coach_hint_dark", Routes.GAME,
        coach = coachSampleGame(italianGame(), hint = HintView("后 d1→e2", pending = false, why = "后 d1→e2。挡住将军。")),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachWhy_light() = capture(
        "coach_why_light", Routes.GAME, coach = coachSampleGame(italianGame(), why = sampleWhy()),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachWhy_dark() = capture(
        "coach_why_dark", Routes.GAME, coach = coachSampleGame(italianGame(), why = sampleWhy()),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachOpening_light() = capture(
        "coach_opening_light", Routes.GAME, coach = coachSampleGame(italianGame()), actions = ::openOpeningPanel,
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachOpening_dark() = capture(
        "coach_opening_dark", Routes.GAME, coach = coachSampleGame(italianGame()), actions = ::openOpeningPanel,
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachRule_light() = capture(
        "coach_rule_light", Routes.GAME, coach = coachSampleGame(italianGame(), ruleCard = sampleRuleCard()),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController(initialState = italianGame())
    }

    @Test(timeout = 120_000)
    fun coachRule_dark() = capture(
        "coach_rule_dark", Routes.GAME, coach = coachSampleGame(italianGame(), ruleCard = sampleRuleCard()),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController(initialState = italianGame())
    }

    // ---------- M2.5 练习 ----------

    @Test(timeout = 120_000)
    fun practiceHome_light() = capture(
        "practice_home_light", PracticeRoutes.PRACTICE, practice = FakePracticeController(stepDelayMs = 0),
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun practiceHome_dark() = capture(
        "practice_home_dark", PracticeRoutes.PRACTICE, practice = FakePracticeController(stepDelayMs = 0),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun practiceHomeSections_light() = capture(
        "practice_home_sections_light", PracticeRoutes.PRACTICE,
        practice = FakePracticeController(stepDelayMs = 0),
        actions = { rule ->
            rule.onNodeWithTag("practice_entry_end-mix").performScrollTo()
            rule.waitForIdle()
        },
    ) { repo ->
        repo.applyTheme(SkinMode.WOOD)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun practiceHomeSections_dark() = capture(
        "practice_home_sections_dark", PracticeRoutes.PRACTICE,
        practice = FakePracticeController(stepDelayMs = 0),
        actions = { rule ->
            rule.onNodeWithTag("practice_entry_end-mix").performScrollTo()
            rule.waitForIdle()
        },
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun puzzleYourTurn_light() {
        val practice = FakePracticeController(stepDelayMs = 0)
        capture(
            "puzzle_your_turn_light", PracticeRoutes.puzzle(PracticeMode.Daily), practice = practice,
            actions = { rule ->
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
            },
        ) { repo ->
            repo.applyTheme(SkinMode.WOOD)
            ScriptedController()
        }
    }

    @Test(timeout = 120_000)
    fun puzzleYourTurn_dark() {
        val practice = FakePracticeController(stepDelayMs = 0)
        capture(
            "puzzle_your_turn_dark", PracticeRoutes.puzzle(PracticeMode.Daily), practice = practice,
            actions = { rule ->
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
            },
        ) { repo ->
            repo.applyTheme(SkinMode.DARK)
            ScriptedController()
        }
    }

    @Test(timeout = 120_000)
    fun puzzleWrong_light() {
        val practice = FakePracticeController(stepDelayMs = 0)
        capture(
            "puzzle_wrong_light", PracticeRoutes.puzzle(PracticeMode.Daily), practice = practice,
            actions = { rule ->
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
                rule.runOnIdle { practice.play("g1f1") }
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.WRONG }
            },
        ) { repo ->
            repo.applyTheme(SkinMode.WOOD)
            ScriptedController()
        }
    }

    @Test(timeout = 120_000)
    fun puzzleWrong_dark() {
        val practice = FakePracticeController(stepDelayMs = 0)
        capture(
            "puzzle_wrong_dark", PracticeRoutes.puzzle(PracticeMode.Daily), practice = practice,
            actions = { rule ->
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
                rule.runOnIdle { practice.play("g1f1") }
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.WRONG }
            },
        ) { repo ->
            repo.applyTheme(SkinMode.DARK)
            ScriptedController()
        }
    }

    @Test(timeout = 120_000)
    fun puzzleFinished_light() {
        val practice = FakePracticeController(stepDelayMs = 0)
        capture(
            "puzzle_finished_light", PracticeRoutes.puzzle(PracticeMode.Daily), practice = practice,
            actions = { rule ->
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
                rule.runOnIdle { practice.showSolution() }
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.FINISHED }
            },
        ) { repo ->
            repo.applyTheme(SkinMode.WOOD)
            ScriptedController()
        }
    }

    @Test(timeout = 120_000)
    fun puzzleFinished_dark() {
        val practice = FakePracticeController(stepDelayMs = 0)
        capture(
            "puzzle_finished_dark", PracticeRoutes.puzzle(PracticeMode.Daily), practice = practice,
            actions = { rule ->
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
                rule.runOnIdle { practice.showSolution() }
                rule.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.FINISHED }
            },
        ) { repo ->
            repo.applyTheme(SkinMode.DARK)
            ScriptedController()
        }
    }

    // ---------- P2 开局路线训练 ----------

    @Test(timeout = 120_000)
    fun openingRoutes_light() {
        val started = System.nanoTime()
        OpeningTree.load()
        println("OPENING_TREE_LOAD_MS ${(System.nanoTime() - started) / 1_000_000.0}")
        capture(
            "opening_routes_light", PracticeRoutes.OPENING_LIST,
            openingDrill = FakeOpeningDrillController(),
        ) { repo ->
            repo.applyTheme(SkinMode.WOOD)
            ScriptedController()
        }
    }

    @Test(timeout = 120_000)
    fun openingRoutes_dark() = capture(
        "opening_routes_dark", PracticeRoutes.OPENING_LIST,
        openingDrill = FakeOpeningDrillController(),
    ) { repo ->
        repo.applyTheme(SkinMode.DARK)
        ScriptedController()
    }

    @Test(timeout = 120_000)
    fun openingDrillYourTurn_light() = openingDrillShot("opening_drill_your_turn_light", SkinMode.WOOD) { }

    @Test(timeout = 120_000)
    fun openingDrillWrong_dark() = openingDrillShot("opening_drill_wrong_dark", SkinMode.DARK, learn = false) { c ->
        c.play("e2e4")
        compose.waitUntil(10_000) { c.state.value.status == OpeningDrillStatus.YOUR_TURN && c.state.value.moves.size == 2 }
        c.play("d2d4")
    }

    @Test(timeout = 120_000)
    fun openingDrillFinished_light() = openingDrillShot("opening_drill_finished_light", SkinMode.WOOD, learn = false) { c ->
        followArrows(c)
        compose.waitUntil(10_000) { c.state.value.status == OpeningDrillStatus.FINISHED }
    }

    /** 没练过的路线先走学习遍：箭头画出该走的那步，练完后按钮是"凭记忆走一遍"。 */
    @Test(timeout = 120_000)
    fun openingDrillLearnFinished_dark() = openingDrillShot("opening_drill_learn_finished_dark", SkinMode.DARK) { c ->
        followArrows(c)
        compose.waitUntil(10_000) { c.state.value.status == OpeningDrillStatus.FINISHED }
    }

    @Test(timeout = 120_000)
    fun openingDrillHint_light() = openingDrillShot("opening_drill_hint_light", SkinMode.WOOD, learn = false) { c ->
        c.play("e2e4")
        compose.waitUntil(10_000) { c.state.value.status == OpeningDrillStatus.YOUR_TURN && c.state.value.moves.size == 2 }
        c.hint()
    }

    private fun followArrows(c: OpeningDrillController) {
        repeat(20) {
            compose.waitUntil(10_000) { c.state.value.status == OpeningDrillStatus.YOUR_TURN || c.state.value.status == OpeningDrillStatus.FINISHED }
            if (c.state.value.status != OpeningDrillStatus.YOUR_TURN) return
            compose.runOnIdle {
                if (!c.state.value.learn) c.hint()
                val a = c.state.value.overlay.arrows.single()
                c.play(a.from + a.to)
            }
        }
    }

    @Test(timeout = 300_000)
    fun realDrillFlow() {
        val treeStarted = System.nanoTime()
        OpeningTree.load()
        println("OPENING_TREE_LOAD_MS ${(System.nanoTime() - treeStarted) / 1_000_000.0}")
        var opening: OpeningDrillController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            opening = app.chessy.AppGraph.openingDrillController(context)
        }
        val controller = opening!!
        val routeId = "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -"
        capture(
            "real_drill_wrong", PracticeRoutes.openingDrill(routeId), openingDrill = controller,
            actions = { rule ->
                rule.waitUntil(60_000) { controller.state.value.status == OpeningDrillStatus.YOUR_TURN }
                rule.runOnIdle { controller.start(routeId, learn = false) }
                rule.waitUntil(60_000) { controller.state.value.status == OpeningDrillStatus.YOUR_TURN && !controller.state.value.learn }
                val judgeStarted = System.nanoTime()
                rule.runOnIdle { controller.play("d2d4") }
                rule.waitUntil(180_000) { controller.state.value.bubble?.text?.contains("这里走") == true }
                println("OPENING_DRILL_JUDGE_MS ${(System.nanoTime() - judgeStarted) / 1_000_000.0}")
            },
        ) { repo ->
            repo.applyTheme(SkinMode.WOOD)
            ScriptedController()
        }
    }

    // ---------- 渲染 + 截图 ----------

    /**
     * 真实练习控制器（真题库 + 真 Stockfish）走一遍今天的每日 10 题第一题：
     * 轮到你 → 走一步不是答案的棋（判错，红箭头）→ 再试一次 → 走答案 → 结果卡。每一步截一张。
     */
    @Test(timeout = 300_000)
    fun realPuzzleFlow() {
        var practice: PracticeController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            practice = app.chessy.AppGraph.practiceController(context)
        }
        val p = practice!!
        fun shot(name: String) {
            compose.waitForIdle()
            Thread.sleep(500)
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val file = File(context.filesDir, "${name}_$suffix.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("SHOT ${file.absolutePath} ${p.state.value.status} ${p.state.value.bubble?.text}")
        }
        fun onMain(block: () -> Unit) = compose.runOnUiThread(block)
        capture(
            "real_puzzle_start", PracticeRoutes.puzzle(PracticeMode.Daily), practice = p,
            actions = { rule -> rule.waitUntil(30_000) { p.state.value.status == PuzzleStatus.YOUR_TURN } },
        ) { repo ->
            repo.applyTheme(SkinMode.WOOD)
            ScriptedController()
        }
        val id = p.state.value.puzzleId!!
        val dir = File(context.filesDir, "puzzles")
        val dbFile = dir.listFiles()!!.first { it.name.endsWith(".db") }
        val moves = android.database.sqlite.SQLiteDatabase.openDatabase(dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT moves FROM puzzles WHERE id = ?", arrayOf(id)).use { c -> c.moveToFirst(); c.getString(0) }
        }.split(" ")
        val answer = moves[1]
        val pos = Position.fromFen(p.state.value.fen)
        val wrong = pos.legalMoves().map { it.uci() }.first { it != answer && !pos.play(Move.parseUci(it)).isCheckmate() }
        println("REAL puzzle=$id answer=$answer wrong=$wrong")
        onMain { p.play(wrong) }
        compose.waitUntil(60_000) { p.state.value.status == PuzzleStatus.WRONG }
        shot("real_puzzle_wrong")
        onMain { p.retry() }
        compose.waitUntil(10_000) { p.state.value.status == PuzzleStatus.YOUR_TURN }
        onMain { p.hint() }
        shot("real_puzzle_hint")
        onMain { p.play(answer) }
        compose.waitUntil(60_000) { p.state.value.status == PuzzleStatus.FINISHED || p.state.value.status == PuzzleStatus.YOUR_TURN }
        while (p.state.value.status == PuzzleStatus.YOUR_TURN || p.state.value.status == PuzzleStatus.THINKING) {
            // 多步题：后面的答案用看答案走完
            onMain { p.showSolution() }
            compose.waitUntil(60_000) { p.state.value.status == PuzzleStatus.FINISHED }
        }
        shot("real_puzzle_finished")
        onMain { p.askWhy() }
        compose.waitUntil(60_000) { p.state.value.walk != null }
        shot("real_puzzle_why")
        // 下一题直接看答案：打开一步一页的讲解，翻到最后一页
        onMain { p.dismissWhy(); p.next() }
        compose.waitUntil(60_000) { p.state.value.status == PuzzleStatus.YOUR_TURN }
        onMain { p.showSolution() }
        compose.waitUntil(60_000) { p.state.value.walk != null }
        shot("real_puzzle_answer")
        compose.onNodeWithTag("btn_walk_next").performClick()
        shot("real_puzzle_answer2")
    }

    private fun capture(
        name: String,
        route: String = Routes.HOME,
        coach: CoachUiState? = null,
        practice: PracticeController? = null,
        openingDrill: OpeningDrillController? = null,
        actions: (ComposeTestRule) -> Unit = {},
        setup: (SettingsRepository) -> GameController,
    ) {
        val repo = SettingsRepository(context)
        val controller = setup(repo)
        // 永远传一个测试教练，避免走到 AppGraph 里真实的引擎 / 数据库。
        val coachController = TestCoachController(coach ?: CoachUiState())
        compose.setContent {
            ChessyUi(
                controller = controller,
                settings = repo,
                startRoute = route,
                coach = coachController,
                practice = practice,
                openingDrill = openingDrill,
            )
        }
        compose.waitForIdle()
        // 让 DataStore 的皮肤 / 新对局偏好先落地，再等一帧稳定
        Thread.sleep(900)
        compose.waitForIdle()
        actions(compose)
        compose.waitForIdle()
        Thread.sleep(450)
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val file = File(context.filesDir, "${name}_$suffix.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
        // 顺便把棋盘的实际像素尺寸打出来，验收时核对“教练没有挤小棋盘”。
        val boards = compose.onAllNodesWithTag("board").fetchSemanticsNodes()
        if (boards.isNotEmpty()) {
            println("BOARD ${name}_$suffix ${boards.first().size.width}x${boards.first().size.height}")
        }
    }

    private fun openingDrillShot(name: String, skin: SkinMode, learn: Boolean? = null, action: (OpeningDrillController) -> Unit) {
        val controller = FakeOpeningDrillController()
        val routeId = "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -"
        capture(name, PracticeRoutes.openingDrill(routeId), openingDrill = controller, actions = {
            it.waitUntil(10_000) { controller.state.value.status == OpeningDrillStatus.YOUR_TURN }
            if (learn != null) {
                it.runOnIdle { controller.start(routeId, learn) }
                it.waitUntil(10_000) { controller.state.value.status == OpeningDrillStatus.YOUR_TURN && controller.state.value.learn == learn }
            }
            action(controller)
        }) { repo ->
            repo.applyTheme(skin)
            ScriptedController()
        }
    }

    /** 外屏点顶栏开局条，内屏点右侧面板的开局卡片。 */
    private fun openOpeningPanel(rule: ComposeTestRule) {
        val wide = rule.onAllNodesWithTag("opening_card").fetchSemanticsNodes().isNotEmpty()
        rule.onNodeWithTag(if (wide) "opening_card" else "opening_title").performClick()
    }

    private fun sampleWhy() = WhyView(
        ply = 11,
        question = "为什么它的后走到 e4 将军？",
        loading = false,
        text = "它把后放到中心，一是将军逼你挡，二是顺手吃掉 e4 的兵。你挡将以后，它多半会退后，" +
            "所以先别急着追，先把王前的兵保住。",
        source = WhySource.ONLINE,
    )

    private fun sampleRuleCard() = RuleCard(
        RuleKind.EN_PASSANT,
        "吃过路兵",
        "对方的兵一次走两格、正好停在你的兵旁边时，你可以像它只走了一格那样斜着吃掉它，只能在下一步马上吃。",
    )

    /** 深色 / 浅色皮肤先写进 DataStore，首帧之后就会切过来。 */
    private fun SettingsRepository.applyTheme(mode: SkinMode) = runBlocking {
        setBoardFocus(false)
        setBoardStyle(app.chessy.ui.settings.BoardStyle.THREE_D)
        setSkin(mode)
        setSound(true)
        setHaptics(true)
        setShowCoordinates(true)
    }

    private fun SettingsRepository.applyNewGame(prefs: NewGamePrefs) = runBlocking {
        setNewGamePrefs(prefs)
    }

    private fun summary() = SavedGameSummary(
        gameId = 7,
        opponent = OpponentProfile("老周", 1200, "1200 分 · 初级"),
        moveCount = 23,
        humanColor = ChessColor.WHITE,
        updatedAtMillis = System.currentTimeMillis() - 4 * 60_000,
    )

    /** 刚开局的空棋盘：没有可悔的棋，底部"悔棋"置灰。 */
    private fun freshGame(): GameUiState {
        val position = Position.START
        return GameUiState(
            gameId = 41,
            fen = position.fen(),
            humanColor = ChessColor.WHITE,
            sideToMove = ChessColor.WHITE,
            phase = Phase.HUMAN_TO_MOVE,
            moves = emptyList(),
            lastMove = null,
            checkSquare = null,
            legalMoves = position.legalMoves().groupBy({ it.from.name }, { it.uci() }),
            opponent = OpponentProfile("老周", 1200, "1200 分 · 初级"),
            result = GameResult.ONGOING,
            endReason = EndReason.NONE,
            capturedByWhite = emptyList(),
            capturedByBlack = emptyList(),
            materialDiff = 0,
            canUndo = false,
            config = NewGameConfig(opponentElo = 1200, side = SideChoice.WHITE),
        )
    }

    /**
     * 意大利开局走到 Blackburne Shilling 的一路：双方都有吃子，最后黑后 Qxe4+ 将军。
     * 白方轮走且在将军状态，正好看教练气泡、吃子条和将军格。
     */
    private fun italianGame(over: Boolean = false): GameUiState {
        val uciMoves = listOf(
            "e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "c6d4",
            "f3e5", "d8g5", "e5f7", "g5g2", "h1f1", "g2e4",
        )
        val game = Game()
        val records = ArrayList<MoveRecord>()
        for ((index, uci) in uciMoves.withIndex()) {
            val move = Move.parseUci(uci)
            val san = game.current.san(move)
            game.play(move)
            records += MoveRecord(uci, san, game.current.fen(), byHuman = index % 2 == 0)
        }
        if (over) game.resign(ChessColor.WHITE)
        val position = game.current

        val capturedByWhite = ArrayList<PieceType>()
        val capturedByBlack = ArrayList<PieceType>()
        game.moves.forEachIndexed { i, m ->
            val before = game.positions[i]
            if (before.isCapture(m)) {
                val victim = if (before.isEnPassant(m)) PieceType.PAWN else before.pieceAt(m.to)!!.type
                if (before.sideToMove == ChessColor.WHITE) capturedByWhite += victim else capturedByBlack += victim
            }
        }
        val value = { t: PieceType ->
            when (t) {
                PieceType.PAWN -> 1
                PieceType.KNIGHT, PieceType.BISHOP -> 3
                PieceType.ROOK -> 5
                PieceType.QUEEN -> 9
                PieceType.KING -> 0
            }
        }
        val human = ChessColor.WHITE
        val phase = if (over) Phase.GAME_OVER else Phase.HUMAN_TO_MOVE
        val legal = if (phase == Phase.HUMAN_TO_MOVE) {
            position.legalMoves().groupBy({ it.from.name }, { it.uci() })
        } else {
            emptyMap()
        }
        return GameUiState(
            gameId = 42,
            fen = position.fen(),
            humanColor = human,
            sideToMove = position.sideToMove,
            phase = phase,
            moves = records,
            lastMove = uciMoves.last(),
            checkSquare = if (position.isCheck()) position.kingSquare(position.sideToMove).name else null,
            legalMoves = legal,
            opponent = OpponentProfile("老周", 1200, "1200 分 · 初级"),
            result = if (over) game.result else GameResult.ONGOING,
            endReason = if (over) EndReason.RESIGNATION else EndReason.NONE,
            capturedByWhite = capturedByWhite,
            capturedByBlack = capturedByBlack,
            materialDiff = capturedByWhite.sumOf(value) - capturedByBlack.sumOf(value),
            canUndo = records.isNotEmpty(),
            config = NewGameConfig(opponentElo = 1200, side = SideChoice.WHITE),
        )
    }

    private class ScriptedController(
        private val summary: SavedGameSummary? = null,
        initialState: GameUiState? = null,
    ) : GameController {
        private val _state = MutableStateFlow(initialState)
        override val state: StateFlow<GameUiState?> = _state
        private val _events = MutableSharedFlow<GameEvent>(extraBufferCapacity = 8)
        override val events: SharedFlow<GameEvent> = _events

        override suspend fun playerRating() = PlayerRating(rating = 1180, games = 12)
        override suspend fun savedGameSummary(): SavedGameSummary? = summary
        override suspend fun resumeLast(): Boolean = summary != null
        override fun newGame(config: NewGameConfig) {}
        override fun play(uci: String) {}
        override fun undo() {}
        override fun resign() {}
        override fun offerDraw() {}
        override fun exportPgn(): String = ""
        override fun onAppBackground() {}
        override fun onAppForeground() {}
    }
}

/** 截图用：用真的讲解生成器，对菲利多尔防御兑换变例（3...exd4 之后）讲 Nxd4。 */
private fun philidorWalk(): app.chessy.game.WalkView {
    val fen = "rnbqkbnr/ppp2ppp/3p4/8/3pP3/5N2/PPP2PPP/RNBQKB1R w KQkq - 0 4"
    val walk = app.chessy.coach.Insights.walkthrough(
        fen, listOf("f3d4", "g8f6", "b1c3", "f8e7", "c1f4"), 0.6,
        openingName = "菲利多尔防御 · 兑换变例",
        openingIdeas = listOf("2...d6 保护 e5 兵，代价是象的活动被自己的兵挡住"),
    )
    return app.chessy.game.WalkView(walk.steps.map { st ->
        app.chessy.game.WalkPage(
            st.title, st.text, st.fen, st.lastMove,
            app.chessy.ui.board.BoardOverlay(
                arrows = st.arrows.map { app.chessy.ui.board.BoardArrow(it.from, it.to, if (it.mine) app.chessy.ui.board.MarkKind.HINT else app.chessy.ui.board.MarkKind.THREAT) },
                marks = st.marks.map {
                    app.chessy.ui.board.SquareMark(it.square, when (it.kind) {
                        app.chessy.coach.WalkMarkKind.FOCUS -> app.chessy.ui.board.MarkKind.HINT
                        app.chessy.coach.WalkMarkKind.GOOD -> app.chessy.ui.board.MarkKind.CHANCE
                        app.chessy.coach.WalkMarkKind.BAD -> app.chessy.ui.board.MarkKind.DANGER
                    }, pulse = it.kind == app.chessy.coach.WalkMarkKind.FOCUS)
                },
            ),
        )
    })
}
