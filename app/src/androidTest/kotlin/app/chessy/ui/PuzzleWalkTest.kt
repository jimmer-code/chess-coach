package app.chessy.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.game.CoachUiState
import app.chessy.game.FakeGameController
import app.chessy.game.WalkPage
import app.chessy.game.WalkView
import app.chessy.practice.FakePracticeController
import app.chessy.practice.PracticeController
import app.chessy.practice.PracticeHome
import app.chessy.practice.PracticeMode
import app.chessy.practice.PuzzleResult
import app.chessy.practice.PuzzleStatus
import app.chessy.practice.PuzzleUiState
import app.chessy.practice.SessionProgress
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import app.chessy.ui.board.SquareMark
import app.chessy.ui.practice.PracticeRoutes
import app.chessy.ui.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 结果页的"为什么"：walk 非空时用 WalkCard 翻页（棋盘跟着换演示页局面），
 * 关掉后回到题目局面。假控制器的 askWhy 是空实现，这里用固定 walk 状态的控制器。
 */
@RunWith(AndroidJUnit4::class)
class PuzzleWalkTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var walk: WalkController

    @Before
    fun setUp() {
        walk = WalkController()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = SettingsRepository(context)
        compose.setContent {
            ChessyUi(
                controller = FakeGameController(),
                settings = settings,
                startRoute = PracticeRoutes.puzzle(PracticeMode.Daily),
                coach = TestCoachController(CoachUiState(enabled = false)),
                practice = walk,
            )
        }
    }

    @Test(timeout = 120_000)
    fun walkCard_pagesAndCloses() {
        compose.onNodeWithTag("walk_card").assertIsDisplayed()
        compose.onNodeWithText("1/3").assertIsDisplayed()
        compose.onNodeWithText("守住底线", substring = true).assertIsDisplayed()

        compose.onNodeWithTag("btn_walk_next").performClick()
        compose.onNodeWithText("2/3").assertIsDisplayed()
        compose.onNodeWithText("车已经杀进去了", substring = true).assertIsDisplayed()

        compose.onNodeWithTag("btn_walk_prev").performClick()
        compose.onNodeWithText("1/3").assertIsDisplayed()

        compose.onNodeWithTag("walk_close").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("walk_card").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("puzzle_result").assertIsDisplayed()
    }
}

/** 固定的"演示中"状态；其余方法转发给假控制器，保证 start / leave 不出错。 */
private class WalkController(
    private val delegate: FakePracticeController = FakePracticeController(stepDelayMs = 0),
) : PracticeController by delegate {

    private val fixed = MutableStateFlow(walkState())

    override val home: StateFlow<PracticeHome> = MutableStateFlow(PracticeHome(loading = false, dueReviews = 2, reviewTotal = 9))

    override val state: StateFlow<PuzzleUiState> = fixed

    override fun refreshHome() = Unit

    override fun start(mode: PracticeMode) = Unit

    override fun dismissWhy() {
        fixed.value = fixed.value.copy(walk = null)
    }

    override fun leave() = Unit
}

private const val WALK_FEN = "6k1/2r2ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1"
private const val WALK_AFTER = "3R2k1/2r2ppp/8/8/8/8/5PPP/6K1 b - - 0 1"

private fun walkState(): PuzzleUiState = PuzzleUiState(
    mode = PracticeMode.Daily,
    status = PuzzleStatus.FINISHED,
    puzzleId = "fake1",
    fen = WALK_FEN,
    lastMove = "d7c7",
    prompt = "白先 · 找出将杀",
    rating = 820,
    progress = SessionProgress(1, 10),
    result = PuzzleResult(
        solved = false,
        puzzleRating = 820,
        rated = true,
        ratingBefore = 812,
        ratingAfter = 804,
        themes = listOf("底线杀 back rank mate"),
        reviewNote = "已加入错题本，明天再练",
    ),
    walk = WalkView(
        listOf(
            WalkPage(
                "第一步", "守住底线：把车放到 d8，王就没有退路了。", WALK_FEN, "d7c7",
                BoardOverlay(arrows = listOf(BoardArrow("d1", "d8", MarkKind.HINT))),
            ),
            WalkPage(
                "车已经杀进去了", "现在黑王没有安全格，这是典型的底线杀。", WALK_AFTER, "d1d8",
                BoardOverlay(
                    arrows = listOf(BoardArrow("d1", "d8", MarkKind.HINT)),
                    marks = listOf(SquareMark("g8", MarkKind.DANGER, pulse = true)),
                ),
            ),
            WalkPage(
                "接下来", "黑方只能挡一手，你下一步吃掉它就行。", WALK_AFTER, "d1d8",
                BoardOverlay(arrows = listOf(BoardArrow("c7", "c1", MarkKind.THREAT))),
            ),
        ),
    ),
)
