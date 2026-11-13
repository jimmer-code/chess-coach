package app.chessy.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.game.CoachUiState
import app.chessy.game.FakeGameController
import app.chessy.practice.FakePracticeController
import app.chessy.practice.PracticeController
import app.chessy.practice.PracticeEntry
import app.chessy.practice.PracticeHome
import app.chessy.practice.PracticeMode
import app.chessy.practice.PracticeSection
import app.chessy.puzzles.PuzzlePhase
import app.chessy.ui.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 开局一节分类多时用"展开全部"（不是横向滚动）：收起时只显示前 6 类，展开后全部可见、按钮变"收起"。
 * 假控制器只有 4 个开局大类，这里包一层，给练习页一个有很多开局大类的 home。
 */
@RunWith(AndroidJUnit4::class)
class PracticeExpandTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var practice: ManyOpeningsController

    @Before
    fun setUp() {
        practice = ManyOpeningsController()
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
    fun openingSection_expandsAndCollapses() {
        compose.onNodeWithTag("home_practice").performClick()

        // 收起：前 6 类可见，第 8 类不存在，"展开全部（13 类）"在开局一节末尾。
        compose.onNodeWithTag("practice_entry_open-1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("practice_entry_open-8").assertDoesNotExist()
        compose.onNodeWithTag("practice_expand_opening").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("展开全部（13 类）").assertIsDisplayed()

        // 展开：第 8、13 类都能看到，按钮变"收起"。
        compose.onNodeWithTag("practice_expand_opening").performClick()
        compose.onNodeWithTag("practice_entry_open-8").assertExists()
        compose.onNodeWithTag("practice_entry_open-12").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("practice_expand_opening").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("收起").assertIsDisplayed()

        // 收起：又只剩 6 类。
        compose.onNodeWithTag("practice_expand_opening").performClick()
        compose.onNodeWithTag("practice_entry_open-8").assertDoesNotExist()
    }
}

/** 不放题，只给练习页一个"开局有很多大类"的 home；其余方法全部转发给假控制器。 */
private class ManyOpeningsController(
    private val delegate: FakePracticeController = FakePracticeController(stepDelayMs = 0),
) : PracticeController by delegate {

    private val many = MutableStateFlow(homeWithManyOpenings())

    override val home: StateFlow<PracticeHome> = many

    // 固定数据，不重新统计。
    override fun refreshHome() = Unit
}

private fun homeWithManyOpenings(): PracticeHome = PracticeHome(
    loading = false,
    rating = 812,
    ratedCount = 14,
    solvedToday = 3,
    attemptedToday = 5,
    dailyDone = 4,
    dailyTotal = 10,
    dueReviews = 2,
    reviewTotal = 9,
    sections = listOf(
        PracticeSection(
            PuzzlePhase.OPENING, "开局", "开局阶段的陷阱和战术",
            listOf(PracticeEntry(PracticeMode.Category("open-mix"), "混合", null, 15000, 12)) +
                (1..12).map { i ->
                    PracticeEntry(
                        mode = PracticeMode.Opening("open-$i"),
                        title = "开局 $i",
                        subtitle = "Opening $i",
                        total = 1000 + i,
                        solved = i,
                    )
                },
        ),
        PracticeSection(
            PuzzlePhase.MIDDLEGAME, "中局", "双击、牵制、杀王这些战术",
            listOf(PracticeEntry(PracticeMode.Category("mid-mix"), "混合", null, 50000, 40)),
        ),
        PracticeSection(
            PuzzlePhase.ENDGAME, "残局", "子少了以后怎么赢、怎么守",
            listOf(PracticeEntry(PracticeMode.Category("end-mix"), "混合", null, 35000, 9)),
        ),
    ),
)
