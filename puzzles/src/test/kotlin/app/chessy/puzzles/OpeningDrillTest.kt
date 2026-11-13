package app.chessy.puzzles

import app.chessy.openings.OpeningTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpeningDrillTest {
    private val tree = OpeningTree.load()
    private val line = requireNotNull(tree.line("r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -"))

    @Test
    fun routeAndExtensionAcceptLibraryMoves() {
        val d = OpeningDrill(line, tree)
        assertEquals(OpeningDrillTurn.YOU, d.turn())
        assertTrue(d.play("e2e4") is OpeningSubmit.Correct)
        assertTrue(d.opponentMove("e7e5"))
        assertTrue(d.play("g1f3") is OpeningSubmit.Correct)
        assertTrue(d.opponentMove("b8c6"))
        val target = d.play("f1c4") as OpeningSubmit.Correct
        assertTrue(!target.finished)
        val reply = d.opponentCandidates().first().uci
        assertTrue(d.opponentMove(reply))
        val mine = d.opponentCandidates()
        assertEquals(OpeningDrillTurn.YOU, d.turn())
        assertTrue(mine.isEmpty() || d.play(tree.children(d.state.positionKey).keys.first()) is OpeningSubmit.Correct)
    }

    @Test
    fun outsideMoveSoftMissAndWrongRetry() {
        val d = OpeningDrill(line, tree)
        val p = d.play("d2d4") as OpeningSubmit.NeedsJudge
        assertTrue(d.resolve(p, 0.05) is OpeningJudged.SoftMiss)
        d.retry()
        assertEquals(0, d.state.wrongMoves)
        val p2 = d.play("d2d4") as OpeningSubmit.NeedsJudge
        assertTrue(d.resolve(p2, 0.20) is OpeningJudged.Wrong)
        assertEquals(1, d.state.wrongMoves)
        d.retry()
        assertEquals(OpeningDrillTurn.YOU, d.turn())
    }
}
