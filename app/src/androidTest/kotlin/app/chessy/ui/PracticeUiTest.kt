package app.chessy.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.game.CoachUiState
import app.chessy.game.FakeGameController
import app.chessy.practice.FakePracticeController
import app.chessy.practice.PuzzleStatus
import app.chessy.ui.board.MarkKind
import app.chessy.ui.settings.SettingsRepository
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 练习界面的主流程测试（FakePracticeController(stepDelayMs = 0)，不查题库、不算 Stockfish）：
 * 首页 → 练习页 → 分类 → 走错 / 再试一次 / 走对 / 下一题；每日 10 题做到 EMPTY；
 * 错题本看完答案后 FINISHED、不计分。每个测试 120 秒超时。
 */
@RunWith(AndroidJUnit4::class)
class PracticeUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var practice: FakePracticeController

    @Before
    fun setUp() {
        practice = FakePracticeController(stepDelayMs = 0)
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

    private fun waitFor(status: PuzzleStatus) {
        compose.waitUntil(10_000) { practice.state.value.status == status }
    }

    private fun openMidFork() {
        compose.onNodeWithTag("home_practice").performClick()
        compose.onNodeWithTag("practice_daily").assertIsDisplayed()
        compose.onNodeWithTag("practice_entry_mid-fork").performScrollTo().performClick()
        waitFor(PuzzleStatus.YOUR_TURN)
    }

    @Test(timeout = 120_000)
    fun homeShowsPracticeEntry_withDueReviews() {
        compose.onNodeWithTag("home_practice").assertIsDisplayed()
        // 首页回到前台会 refreshHome()，到期数随数据流回来。
        // 卡片本身可点，子节点在合并后的语义树里，要用 unmerged tree 找。
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("home_practice_due", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("错题 2 道到期").assertIsDisplayed()

        compose.onNodeWithTag("home_practice").performClick()
        compose.onNodeWithTag("practice_screen").assertIsDisplayed()
        compose.onNodeWithTag("practice_rating").assertIsDisplayed()
        compose.onNodeWithTag("practice_provisional").assertIsDisplayed()
        compose.onNodeWithText("定级中").assertExists()
        compose.onNodeWithText("做对 3 · 做了 5 道").assertIsDisplayed()
        compose.onNodeWithTag("practice_entry_mid-fork").performScrollTo().assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun category_wrongThenRetryThenCorrect_showsNext() {
        openMidFork()

        compose.onNodeWithTag("puzzle_prompt").assertIsDisplayed()
        compose.onNodeWithTag("btn_hint").assertIsEnabled()

        // 走错一步：出现"再试一次"和"看答案"，棋盘上有对方惩罚的红箭头。
        compose.runOnIdle { practice.play("g1f1") }
        waitFor(PuzzleStatus.WRONG)
        compose.onNodeWithTag("btn_retry").assertIsDisplayed()
        compose.onNodeWithText("再试一次").assertIsDisplayed()
        compose.onNodeWithTag("btn_solution").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(
                "走错后应该有红箭头",
                practice.state.value.overlay.arrows.any { it.kind == MarkKind.THREAT },
            )
        }

        // 再试一次：回到轮你走。
        compose.onNodeWithTag("btn_retry").performClick()
        waitFor(PuzzleStatus.YOUR_TURN)

        // 走对答案这一步，题目结束（假控制器第一道是 d1d8 一步杀）。
        compose.runOnIdle { practice.play("d1d8") }
        waitFor(PuzzleStatus.FINISHED)

        compose.onNodeWithTag("puzzle_result").assertIsDisplayed()
        compose.onNodeWithText("没做对").assertIsDisplayed()
        compose.onNodeWithTag("btn_next").assertIsEnabled().assertIsDisplayed()

        // 下一题：回到轮你走，题目换了一道。
        compose.onNodeWithTag("btn_next").performClick()
        waitFor(PuzzleStatus.YOUR_TURN)
        compose.onNodeWithTag("btn_next").assertDoesNotExist()
    }

    @Test(timeout = 120_000)
    fun solveFirstTry_showsSolvedResult() {
        openMidFork()
        compose.runOnIdle { practice.play("d1d8") }
        waitFor(PuzzleStatus.FINISHED)

        compose.onNodeWithTag("puzzle_result").assertIsDisplayed()
        compose.onNodeWithText("一次做对").assertIsDisplayed()
        compose.onNodeWithTag("puzzle_rating_change").assertIsDisplayed()
        compose.onNodeWithText("812 → 820").assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun daily_tenPuzzles_reachesEmpty() {
        compose.onNodeWithTag("home_practice").performClick()
        compose.onNodeWithTag("practice_daily").performClick()
        waitFor(PuzzleStatus.YOUR_TURN)

        repeat(10) { index ->
            compose.onNodeWithTag("btn_solution").performClick()
            waitFor(PuzzleStatus.FINISHED)
            if (index < 9) {
                compose.onNodeWithTag("btn_next").performClick()
                waitFor(PuzzleStatus.YOUR_TURN)
            }
        }
        // 第 10 道做完再点"下一题"，这一组就空了。
        compose.onNodeWithTag("btn_next").performClick()
        waitFor(PuzzleStatus.EMPTY)
        compose.onNodeWithTag("puzzle_empty").assertIsDisplayed()
        compose.onNodeWithText("今天的 10 题做完了").assertIsDisplayed()
        compose.onNodeWithTag("btn_back_practice").performClick()
        compose.onNodeWithTag("practice_screen").assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun reviewSolutions_areUnrated_thenEmpty() {
        compose.onNodeWithTag("home_practice").performClick()
        compose.onNodeWithTag("practice_review").performClick()
        waitFor(PuzzleStatus.YOUR_TURN)

        repeat(2) { index ->
            compose.onNodeWithTag("btn_solution").performClick()
            waitFor(PuzzleStatus.FINISHED)
            compose.onNodeWithTag("puzzle_result").assertIsDisplayed()
            compose.onNodeWithText("复习题不计分").assertIsDisplayed()
            compose.onNodeWithTag("btn_next").performClick()
            if (index == 0) waitFor(PuzzleStatus.YOUR_TURN)
        }
        waitFor(PuzzleStatus.EMPTY)
        compose.onNodeWithText("现在没有到期的错题").assertIsDisplayed()
        compose.onNodeWithTag("btn_back_practice").assertIsDisplayed()
    }

    @Test(timeout = 120_000)
    fun showSolution_thenFinished_showsResultAndWhy() {
        openMidFork()
        compose.onNodeWithTag("btn_solution").performClick()
        waitFor(PuzzleStatus.FINISHED)

        compose.onNodeWithTag("puzzle_result").assertIsDisplayed()
        compose.onNodeWithText("没做对").assertIsDisplayed()
        compose.onNodeWithText("难度 820").assertIsDisplayed()
        compose.onNodeWithText("底线杀 back rank mate", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("puzzle_rating_change").assertIsDisplayed()
        compose.onNodeWithTag("btn_next").assertIsDisplayed()
        compose.onNodeWithTag("btn_why").assertIsDisplayed()
    }
}
