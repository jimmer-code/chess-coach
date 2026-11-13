package app.chessy.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.game.AssistLevel
import app.chessy.game.BubbleTone
import app.chessy.game.CoachBubble
import app.chessy.game.CoachUiState
import app.chessy.game.EvalView
import app.chessy.game.GameUiState
import app.chessy.game.OpeningBranch
import app.chessy.game.OpeningLine
import app.chessy.game.RuleCard
import app.chessy.game.RuleKind
import app.chessy.ui.settings.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 教练界面测试：用可控的 [TestCoachController] 和固定局面，不碰 Stockfish / Maia / 开局库。
 * 每个测试 120 秒超时。
 */
@RunWith(AndroidJUnit4::class)
class CoachUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun launch(coach: TestCoachController, game: GameUiState = coachTestGame()) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = SettingsRepository(context)
        // 不要让上一次跑测试留下的设置影响断言。
        runBlocking {
            settings.setShowEvalNumbers(false)
            settings.setAllowOnlineExplain(true)
            settings.setSkin(app.chessy.ui.settings.SkinMode.WOOD)
            settings.setBoardFocus(false)
            settings.setBoardStyle(app.chessy.ui.settings.BoardStyle.THREE_D)
        }
        compose.setContent {
            ChessyUi(
                controller = FixedGameController(game),
                settings = settings,
                startRoute = Routes.GAME,
                coach = coach,
            )
        }
        compose.waitForIdle()
    }

    private fun hasTag(tag: String): Boolean =
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test(timeout = 120_000)
    fun hintButton_oneTapShowsTheAnswer() {
        val coach = TestCoachController(
            CoachUiState(enabled = true, eval = EvalView(0.5f, "势均力敌", null)),
        )
        launch(coach)

        compose.onNodeWithTag("btn_hint").assertIsDisplayed().performClick()
        compose.onNodeWithTag("hint_card").assertIsDisplayed()
        compose.onNodeWithTag("hint_text").assertTextEquals(TestCoachController.HINT_TEXT)
        compose.onNodeWithTag("hint_more").assertDoesNotExist()
        assertEquals(1, coach.hintRequests, "点一次提示就该给出答案")

        // "为什么"：在棋盘上一页一页讲，讲解时按钮行让位给讲解卡
        compose.onNodeWithTag("hint_why").performClick()
        assertEquals(1, coach.hintWhyRequests)
        compose.onNodeWithTag("walk_text").assertTextEquals(TestCoachController.HINT_WHY)
        compose.onNodeWithTag("walk_count").assertTextEquals("1/3")
        compose.onNodeWithTag("btn_hint").assertDoesNotExist()
        compose.onNodeWithTag("walk_next").performClick()
        compose.onNodeWithTag("walk_title").assertTextEquals("开局目标 1/2")
        compose.onNodeWithTag("walk_text").performClick()   // 点正文也翻页
        compose.onNodeWithTag("walk_count").assertTextEquals("3/3")
        compose.onNodeWithTag("walk_prev").performClick()
        compose.onNodeWithTag("walk_count").assertTextEquals("2/3")
        compose.onNodeWithTag("walk_close").performClick()
        compose.onNodeWithTag("walk_card").assertDoesNotExist()
        compose.onNodeWithTag("btn_hint").assertIsDisplayed()

        compose.onNodeWithTag("hint_close").performClick()
        compose.onNodeWithTag("hint_card").assertDoesNotExist()
    }

    @Test(timeout = 120_000)
    fun boardFocus_hidesCoachPanel_andStillShowsHint() {
        val coach = TestCoachController(
            CoachUiState(
                enabled = true,
                eval = EvalView(0.5f, "势均力敌", null),
                bubble = CoachBubble("它想把后调到 h5。", BubbleTone.INFO, null),
            ),
        )
        launch(coach)
        compose.onNodeWithTag("coach_bubble").assertExists()

        compose.onNodeWithTag("btn_focus").performClick()
        compose.waitUntil(5_000) { !hasTag("coach_bubble") }
        compose.onNodeWithTag("board").assertIsDisplayed()

        // 棋盘模式下点提示照样给答案
        compose.onNodeWithTag("btn_hint").performClick()
        compose.onNodeWithTag("hint_text").assertTextEquals(TestCoachController.HINT_TEXT)

        // 收起提示、退出棋盘模式后气泡回来（提示卡和气泡共用一个位置）
        compose.onNodeWithTag("hint_close").performClick()
        compose.onNodeWithTag("btn_focus").performClick()
        compose.waitUntil(5_000) { hasTag("coach_bubble") }
    }

    @Test(timeout = 120_000)
    fun whyButton_opensPanel_showsLoadingThenText() {
        val coach = TestCoachController(
            CoachUiState(
                enabled = true,
                bubble = CoachBubble("它的象正瞄着你 f7 的兵。", BubbleTone.WARN, ply = 3),
            ),
        )
        launch(coach)

        compose.onNodeWithTag("btn_why").assertIsDisplayed().performClick()
        compose.onNodeWithTag("why_question").assertIsDisplayed()
        compose.onNodeWithTag("why_loading").assertExists()
        compose.onNodeWithTag("why_text").assertDoesNotExist()
        assertEquals(3, coach.lastWhyPly, "点“为什么？”要把气泡对应的 ply 传下去")

        compose.runOnIdle { coach.completeWhy("（测试讲解）这一步让马更活跃。") }
        compose.onNodeWithTag("why_text").assertTextEquals("（测试讲解）这一步让马更活跃。")
        compose.onNodeWithTag("why_source").assertTextEquals("教练讲解（联网）")
        compose.onNodeWithTag("why_loading").assertDoesNotExist()

        compose.onNodeWithTag("why_close").performClick()
        compose.onNodeWithTag("why_question").assertDoesNotExist()
    }

    @Test(timeout = 120_000)
    fun offAssist_hidesHintButtonEvalBarAndWhy() {
        val coach = TestCoachController(
            CoachUiState(
                enabled = false,
                opening = OpeningLine("已离开开局库（第 7 步）", "C55", inBook = false, idea = null),
            ),
        )
        launch(coach, coachTestGame(assist = AssistLevel.OFF))

        compose.onNodeWithTag("btn_hint").assertDoesNotExist()
        compose.onNodeWithTag("eval_bar").assertDoesNotExist()
        compose.onNodeWithTag("btn_why").assertDoesNotExist()
        // 开局条还在（OFF 档也给出 opening）
        assertTrue(hasTag("opening_title") || hasTag("opening_card"), "OFF 档也要保留开局条")
    }

    @Test(timeout = 120_000)
    fun ruleCard_okButtonDismisses() {
        val coach = TestCoachController(
            CoachUiState(
                enabled = true,
                ruleCard = RuleCard(RuleKind.CASTLING, "王车易位", "王向车的方向走两格，车跳到王的另一边。"),
            ),
        )
        launch(coach)

        compose.onNodeWithTag("rule_card").assertIsDisplayed()
        compose.onNodeWithText("王车易位").assertIsDisplayed()
        compose.onNodeWithTag("rule_ok").performClick()
        compose.onNodeWithTag("rule_card").assertDoesNotExist()
        assertTrue(coach.ruleCardDismissed, "点“知道了”应该调用 dismissRuleCard")
    }

    @Test(timeout = 120_000)
    fun openingBar_opensBranchList() {
        val coach = TestCoachController(
            CoachUiState(
                enabled = true,
                opening = OpeningLine("意大利开局 · 双马防御", "C55", inBook = true, idea = null),
                openingBranches = listOf(
                    OpeningBranch("Nf3", "g1f3", 46, "意大利开局", true),
                    OpeningBranch("Bc4", "f1c4", 31, "意大利开局", true),
                    OpeningBranch("d3", "d2d3", 23, null, false),
                ),
            ),
        )
        launch(coach)

        // 外屏是顶栏开局条 + 底部面板；内屏是右侧面板的开局卡片 + 内联展开。
        val wide = hasTag("opening_card")
        compose.onNodeWithTag(if (wide) "opening_card" else "opening_title")
            .assertIsDisplayed()
            .performClick()

        compose.onNodeWithTag("opening_panel").assertExists()
        compose.onNodeWithText("你这个等级的棋手常这么走").assertIsDisplayed()
        compose.onNodeWithTag("opening_branch_0").assertIsDisplayed()
        compose.onNodeWithText("46%").assertIsDisplayed()
        // 两条分支都可能到达同一个开局，用集合判断。
        assertTrue(
            compose.onAllNodesWithText("意大利开局").fetchSemanticsNodes().isNotEmpty(),
            "分支要显示到达的开局中文名",
        )
    }

    @Test(timeout = 120_000)
    fun coachPreferences_arePushedToController() {
        val coach = TestCoachController(CoachUiState(enabled = true))
        launch(coach)
        compose.waitUntil(10_000) { coach.prefsCalls > 0 }
        assertTrue(coach.prefsCalls > 0, "App 启动时要把设置里的教练开关推给控制器")
    }
}
