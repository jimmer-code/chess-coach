package app.chessy.acceptance

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.AppGraph
import app.chessy.MainActivity
import app.chessy.core.Color
import app.chessy.core.GameResult
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.game.GameUiState
import app.chessy.game.Phase
import app.chessy.ui.board.BoardSkin
import app.chessy.ui.board.TestBoardMetrics
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M1 收尾验收（上级写，只在 `-e acceptance true` 时运行）：
 * 真实 App（MainActivity + 真实控制器 + Maia），从首页开新局，人方每步都在棋盘上**点击**走子，
 * 下到终局；第 3、6、9、12 步前在外屏 1168x1712 / 内屏 2364x1672 之间切换，确认对局不中断、状态不丢。
 *
 * ```
 * adb shell am instrument -w -e acceptance true -e class app.chessy.acceptance.M1AcceptanceTest \
 *     app.chessy.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 * 截图在 App 的 files/acc_*.png。
 */
@RunWith(AndroidJUnit4::class)
class M1AcceptanceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = instr.targetContext
    private val controller get() = AppGraph.gameController(ctx)
    private val rnd = Random(20261112)
    private val log = StringBuilder()

    @Before
    fun gate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("acceptance") == "true")
        shell("wm size 1168x1712")
        shell("wm density 440")
    }

    @After
    fun restore() {
        File(ctx.filesDir, "acc_log.txt").writeText(log.toString())
        shell("wm size 1168x1712")
    }

    @Test(timeout = 25 * 60_000L)
    fun fullGame_withFoldSwitches() {
        val ratingBefore = runBlocking { controller.playerRating() }
        note("rating before: $ratingBefore")

        compose.onNodeWithTag("home_new_game").performClick()
        compose.onNodeWithTag("new_game_start").assertIsDisplayed().performClick()
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithTag("board").assertIsDisplayed(); true }.getOrDefault(false)
        }
        val gameId = state().gameId
        note("game ${gameId}, human=${state().humanColor}, opponent=${state().opponent}")
        shot("acc_00_start_outer")

        val switchAt = mapOf(3 to "2364x1672", 6 to "1168x1712", 9 to "2364x1672", 12 to "1168x1712")
        var humanMoves = 0
        while (true) {
            // 等到轮到人走或对局结束（Maia 思考最多约 6 秒）
            compose.waitUntil(30_000) {
                val s = controller.state.value
                s != null && (s.phase == Phase.HUMAN_TO_MOVE || s.phase == Phase.GAME_OVER)
            }
            compose.waitForIdle()
            val s = state()
            if (s.phase == Phase.GAME_OVER) break
            if (humanMoves >= 150) {
                note("150 human moves reached, resigning")
                controller.let { c -> compose.runOnIdle { c.resign() } }
                break
            }

            switchAt[humanMoves]?.let { size ->
                val before = state()
                val boardBefore = boardWidth()
                shell("wm size $size")
                Thread.sleep(1500)
                compose.waitForIdle()
                val after = state()
                assertEquals(before.gameId, after.gameId, "gameId changed after fold switch")
                assertEquals(before.fen, after.fen, "position changed after fold switch")
                assertEquals(before.moves.size, after.moves.size)
                assertEquals(Phase.HUMAN_TO_MOVE, after.phase)
                compose.onNodeWithTag("board").assertIsDisplayed()
                val boardAfter = boardWidth()
                note("switch to $size at human move $humanMoves: board ${boardBefore}px -> ${boardAfter}px")
                assertTrue(boardAfter != boardBefore, "board size did not change after switching to $size")
                shot("acc_${"%02d".format(humanMoves)}_switch_${if (size.startsWith("2364")) "inner" else "outer"}")
            }

            // M2 起第一次易位 / 吃过路兵 / 升变会弹规则卡，挡住棋盘：像用户一样点"知道了"
            if (runCatching { compose.onNodeWithTag("rule_card").assertExists(); true }.getOrDefault(false)) {
                note("rule card shown at human move $humanMoves, dismissing")
                shot("acc_rule_card_$humanMoves")
                compose.onNodeWithTag("rule_ok").performClick()
                compose.waitForIdle()
            }
            val move = chooseMove(Position.fromFen(s.fen))
            tapMove(s, move)
            humanMoves++
            // 点击走子必须被控制器接受（人方步数 +1）
            compose.waitUntil(10_000) {
                val n = controller.state.value
                n != null && n.moves.count { it.byHuman } == s.moves.count { it.byHuman } + 1
            }
            note("${humanMoves}. ${move.uci()}  -> ${controller.state.value?.moves?.lastOrNull()?.san}")
            if (humanMoves == 10) shot("acc_10_midgame")
        }

        compose.waitUntil(10_000) {
            runCatching { compose.onNodeWithTag("end_card").assertIsDisplayed(); true }.getOrDefault(false)
        }
        val end = state()
        note("result=${end.result} reason=${end.endReason} plies=${end.moves.size}")
        shot("acc_99_end")
        assertTrue(end.result != GameResult.ONGOING)
        assertEquals(gameId, end.gameId)
        val ratingAfter = runBlocking { controller.playerRating() }
        note("rating after: $ratingAfter")
        assertEquals(ratingBefore.games + 1, ratingAfter.games, "rated game count should increase by 1")
        note(controller.exportPgn())
    }

    // ---- 人方：一个很初级的选法（能将杀就将杀，能白吃就吃，否则随机走一步不送子的） ----
    private fun chooseMove(p: Position): Move {
        val moves = p.legalMoves()
        moves.firstOrNull { p.play(it).isCheckmate() }?.let { return it }
        val me = p.sideToMove
        fun value(t: PieceType?) = when (t) {
            PieceType.PAWN -> 1; PieceType.KNIGHT, PieceType.BISHOP -> 3
            PieceType.ROOK -> 5; PieceType.QUEEN -> 9; else -> 0
        }
        // 走完以后自己没有"挂着"的子（被更便宜的子攻击，或被攻击又没保护）
        fun leavesNothingHanging(m: Move): Boolean {
            val after = p.play(m)
            return after.pieces(me).none { (sq, pc) ->
                if (pc.type == PieceType.KING) return@none false
                val attackers = after.attackers(sq, me.opposite)
                if (attackers.isEmpty()) return@none false
                val cheapest = attackers.minOf { value(after.pieceAt(it)?.type) }
                cheapest < value(pc.type) || !after.isAttacked(sq, me)
            }
        }
        val safe = moves.filter(::leavesNothingHanging)
        val captures = moves.filter { p.isCapture(it) }.map { m ->
            val victim = if (p.isEnPassant(m)) 1 else value(p.pieceAt(m.to)?.type)
            val attacker = value(p.pieceAt(m.from)?.type)
            val gain = if (m in safe) victim else victim - attacker
            m to gain
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        captures.firstOrNull()?.let { return it.first }
        return (safe.ifEmpty { moves }).random(rnd)
    }

    // ---- 在棋盘上点：先点起点，再点终点；升变点后 ----
    private fun tapMove(s: GameUiState, move: Move) {
        val node = compose.onNodeWithTag("board")
        val width = node.fetchSemanticsNode().size.width
        val skin = if (compose.activity.resources.configuration.isNightModeActive) BoardSkin.DARK else BoardSkin.WOOD
        val geo = TestBoardMetrics.geometry(width, flipped = s.humanColor == Color.BLACK, skin = skin)
        val from = geo.squareCenter(move.from.name)
        val to = geo.squareCenter(move.to.name)
        node.performTouchInput { click(from) }
        compose.waitForIdle()
        node.performTouchInput { click(to) }
        compose.waitForIdle()
        if (move.promotion != null) {
            compose.onNodeWithTag("promo-q").performClick()
            compose.waitForIdle()
        }
    }

    private fun boardWidth(): Int = compose.onNodeWithTag("board").fetchSemanticsNode().size.width

    private fun state(): GameUiState = requireNotNull(controller.state.value)

    private fun shot(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.filesDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun note(line: String) {
        android.util.Log.i("M1Acceptance", line)
        log.appendLine(line)
    }

    private fun shell(cmd: String) {
        instr.uiAutomation.executeShellCommand(cmd).close()
        Thread.sleep(300)
    }
}
