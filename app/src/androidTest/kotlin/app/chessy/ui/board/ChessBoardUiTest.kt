package app.chessy.ui.board

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChessBoardUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val promotionFen = "4k3/4P3/8/8/8/8/8/4K3 w - - 0 1"

    private fun TouchInjectionScope.clickSquare(square: String, flipped: Boolean = false) {
        click(TestBoardMetrics.geometry(width, flipped).squareCenter(square))
    }

    @Test(timeout = 120_000)
    fun tapOwnPieceThenTargetSendsUci() {
        var moved: String? = null
        val lifted = ArrayList<String>()
        compose.setContent {
            Board(
                fen = start,
                legalMoves = mapOf("e2" to listOf("e2e3", "e2e4")),
                onMove = { moved = it },
                onPieceLifted = { lifted += it },
            )
        }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("e2") }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("e4") }
        compose.waitForIdle()
        assertEquals(listOf("e2"), lifted)
        assertEquals("e2e4", moved)
    }

    @Test(timeout = 120_000)
    fun tappingAnotherOwnPieceChangesSelection() {
        val lifted = ArrayList<String>()
        compose.setContent {
            Board(
                fen = start,
                legalMoves = mapOf(
                    "e2" to listOf("e2e3", "e2e4"),
                    "d2" to listOf("d2d3", "d2d4"),
                ),
                onPieceLifted = { lifted += it },
            )
        }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("e2") }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("d2") }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("d4") }
        compose.waitForIdle()
        assertEquals(listOf("e2", "d2"), lifted)
    }

    @Test(timeout = 120_000)
    fun emptyLegalMovesMeansNoCallbacks() {
        var moves = 0
        var lifts = 0
        compose.setContent {
            Board(
                fen = start,
                legalMoves = emptyMap(),
                onMove = { moves++ },
                onPieceLifted = { lifts++ },
            )
        }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("e2") }
        compose.waitForIdle()
        assertEquals(0, moves)
        assertEquals(0, lifts)
    }

    @Test(timeout = 120_000)
    fun promotionPickerSendsChosenPiece() {
        var moved: String? = null
        compose.setContent {
            Board(
                fen = promotionFen,
                legalMoves = mapOf("e7" to listOf("e7e8q", "e7e8r", "e7e8b", "e7e8n")),
                onMove = { moved = it },
            )
        }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("e7") }
        compose.onNodeWithTag("board").performTouchInput { clickSquare("e8") }
        compose.onNodeWithTag("promo-n").performClick()
        compose.waitForIdle()
        assertEquals("e7e8n", moved)
    }

    @Test(timeout = 120_000)
    fun dragToIllegalSquareCallsIllegalDrop() {
        var moves = 0
        var illegal = 0
        compose.setContent {
            Board(
                fen = start,
                legalMoves = mapOf("e2" to listOf("e2e3", "e2e4")),
                onMove = { moves++ },
                onIllegalDrop = { illegal++ },
            )
        }
        compose.onNodeWithTag("board").performTouchInput {
            val geometry = TestBoardMetrics.geometry(width)
            down(geometry.squareCenter("e2"))
            moveTo(geometry.squareCenter("e6"))
            up()
        }
        compose.waitForIdle()
        assertEquals(1, illegal)
        assertEquals(0, moves)
    }

    @Test(timeout = 120_000)
    fun dragToLegalSquareSendsUci() {
        var moved: String? = null
        compose.setContent {
            Board(
                fen = start,
                legalMoves = mapOf("e2" to listOf("e2e3", "e2e4")),
                onMove = { moved = it },
            )
        }
        compose.onNodeWithTag("board").performTouchInput {
            val geometry = TestBoardMetrics.geometry(width)
            down(geometry.squareCenter("e2"))
            moveTo(geometry.squareCenter("e4"))
            up()
        }
        compose.waitForIdle()
        assertEquals("e2e4", moved)
    }

    @Test(timeout = 120_000)
    fun staticBoardDoesNotRedraw() {
        BoardRenderStats.enabled = true
        BoardRenderStats.draws = 0
        try {
            compose.setContent {
                Board(fen = start, legalMoves = emptyMap())
            }
            compose.waitForIdle()
            Thread.sleep(2500)
            compose.waitForIdle()
            val before = BoardRenderStats.draws
            Thread.sleep(3000)
            compose.waitForIdle()
            assertEquals("Canvas 在静止时应停止重绘", before, BoardRenderStats.draws)
        } finally {
            BoardRenderStats.enabled = false
        }
    }

    @androidx.compose.runtime.Composable
    private fun Board(
        fen: String,
        legalMoves: Map<String, List<String>>,
        onMove: (String) -> Unit = {},
        onIllegalDrop: () -> Unit = {},
        onPieceLifted: (String) -> Unit = {},
    ) {
        Box {
            ChessBoard(
                fen = fen,
                skin = BoardSkin.WOOD,
                legalMoves = legalMoves,
                onMove = onMove,
                onIllegalDrop = onIllegalDrop,
                onPieceLifted = onPieceLifted,
                modifier = Modifier.size(300.dp).testTag("board"),
            )
        }
    }
}
