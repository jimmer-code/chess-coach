package app.chessy.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.game.CoachUiState
import app.chessy.game.FakeGameController
import app.chessy.practice.FakePracticeController
import app.chessy.practice.PuzzleStatus
import app.chessy.ui.settings.SettingsRepository
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 对方第一步还没播完（INTRO / THINKING / SOLUTION）时按钮置灰，轮到你走才亮。
 * 这里用带延迟的假控制器（stepDelayMs = 1500）留出看 INTRO 的时间。
 */
@RunWith(AndroidJUnit4::class)
class PracticeIntroTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var practice: FakePracticeController

    @Before
    fun setUp() {
        practice = FakePracticeController(stepDelayMs = 1500)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = SettingsRepository(context)
        compose.setContent {
            ChessyUi(
                controller = FakeGameController(),
                settings = settings,
                coach = TestCoachController(CoachUiState(enabled = false)),
                practice = practice,
            )
        }
    }

    @Test(timeout = 120_000)
    fun intro_disablesButtons_untilYourTurn() {
        compose.onNodeWithTag("home_practice").performClick()
        compose.onNodeWithTag("practice_entry_mid-fork").performScrollTo().performClick()
        compose.waitUntil(5_000) { practice.state.value.status == PuzzleStatus.INTRO }

        compose.onNodeWithTag("btn_hint").assertIsNotEnabled()
        compose.onNodeWithTag("btn_solution").assertIsNotEnabled()

        compose.waitUntil(10_000) { practice.state.value.status == PuzzleStatus.YOUR_TURN }
        compose.onNodeWithTag("btn_hint").assertIsEnabled()
        compose.onNodeWithTag("btn_solution").assertIsEnabled()
    }
}
