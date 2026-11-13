package app.chessy.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.game.CoachUiState
import app.chessy.game.FakeGameController
import app.chessy.ui.settings.SettingsRepository
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 界面主流程测试（用 FakeGameController，不依赖真实引擎和模型）：
 * 首页 → 新对局 → 开始 → 对局页走一步 → 状态更新；认输确认后出现结束卡片；开局时悔棋置灰。
 * 每个测试 120 秒超时。
 */
@RunWith(AndroidJUnit4::class)
class ChessyFlowTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var controller: FakeGameController

    @Before
    fun setUp() {
        controller = FakeGameController()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = SettingsRepository(context)
        compose.setContent {
            ChessyUi(
                controller = controller,
                settings = settings,
                coach = TestCoachController(CoachUiState(enabled = false)),
            )
        }
    }

    private fun startGame() {
        compose.onNodeWithTag("home_new_game").performClick()
        compose.onNodeWithTag("new_game_start").assertIsDisplayed().performClick()
        compose.onNodeWithTag("btn_undo").assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun homeToGame_thenMove_updatesState() {
        startGame()

        // 开局时没有可悔的棋：悔棋置灰
        compose.onNodeWithTag("btn_undo").assertIsNotEnabled()

        // 走一步白棋（e2e4），控制器状态立即更新，悔棋变成可用
        compose.runOnIdle { controller.play("e2e4") }
        compose.waitUntil(10_000) { controller.state.value?.moves?.size == 1 }
        compose.waitUntil(10_000) {
            runCatching { compose.onNodeWithTag("btn_undo").assertIsEnabled(); true }.getOrDefault(false)
        }

        // 电脑随机应一步后，状态里有两步棋（人一步 + 电脑一步）
        compose.waitUntil(15_000) { (controller.state.value?.moves?.size ?: 0) >= 2 }
        compose.onNodeWithTag("btn_undo").assertIsEnabled()
    }

    @Test(timeout = 120_000)
    fun resignConfirmation_showsEndCard() {
        startGame()

        compose.onNodeWithTag("btn_resign").assertDoesNotExist()   // 底部只剩悔棋、提示
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithTag("menu_resign").performClick()
        compose.onNodeWithText("确定认输？").assertIsDisplayed()
        compose.onNodeWithTag("confirm_ok").performClick()

        compose.onNodeWithTag("end_card").assertIsDisplayed()
        compose.onNodeWithTag("end_rematch").assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun notationCheatSheet_opensFromMenu() {
        startGame()

        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithTag("menu_notation").performClick()
        compose.onNodeWithTag("notation_sheet").assertIsDisplayed()
        compose.onNodeWithText("马（Knight，K 已经给王用了）").assertExists()
        compose.onNodeWithTag("notation_close").performClick()
        compose.onNodeWithTag("notation_sheet").assertDoesNotExist()
    }

    @Test(timeout = 120_000)
    fun adaptive_hidesDifficultySelector_andShowsEstimatedOpponent() {
        compose.onNodeWithTag("home_new_game").performClick()
        compose.onNodeWithTag("tier_1200").assertIsDisplayed()

        compose.onNodeWithText("自适应难度").performClick()
        compose.onNodeWithText("根据你的战绩自动调整", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("tier_1200").assertDoesNotExist()

        // 关掉自适应后档位回来
        compose.onNodeWithText("自适应难度").performClick()
        compose.onNodeWithTag("tier_1200").assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun undoDisabledAtStart_andNewGameFromMenu_asksConfirmation() {
        startGame()

        compose.onNodeWithTag("btn_undo").assertIsNotEnabled()

        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("新对局").performClick()
        compose.onNodeWithText("开新对局？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("开新对局？").assertDoesNotExist()
    }
}
