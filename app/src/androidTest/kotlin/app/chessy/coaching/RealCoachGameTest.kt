package app.chessy.coaching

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
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.game.GameUiState
import app.chessy.game.Phase
import app.chessy.game.WhySource
import app.chessy.ui.board.BoardSkin
import app.chessy.ui.board.TestBoardMetrics
import java.io.File
import kotlin.random.Random
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T-14 实机验收（只在 `-e coachreal true` 时运行）：真实 App（MainActivity → AppGraph →
 * RealCoachController + 真 Stockfish + 真 Maia），从首页开新局，人方在棋盘上点着走 ~10 个半回合，
 * 每个局面等教练分析落地后记录：分析耗时、判语、气泡、局势条。中途点一次"为什么？"看在线/离线讲解。
 *
 * ```
 * adb shell am instrument -w -e coachreal true -e class app.chessy.coaching.RealCoachGameTest \
 *     app.chessy.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 * 逐局面日志写进 App files/coach_log.txt，截图 files/coach_*.png。
 */
@RunWith(AndroidJUnit4::class)
class RealCoachGameTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = instr.targetContext
    private val controller get() = AppGraph.gameController(ctx)
    private val coach get() = AppGraph.coachController(ctx)
    private val rnd = Random(20261114)
    private val log = StringBuilder()
    private val bubbles = LinkedHashMap<Int, String>()

    @Before
    fun gate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("coachreal") == "true")
    }

    @After
    fun saveLog() {
        File(ctx.filesDir, "coach_log.txt").writeText(log.toString())
    }

    @Test(timeout = 6 * 60_000L)
    fun coachAnalysesEveryPosition() {
        compose.onNodeWithTag("home_new_game").performClick()
        compose.onNodeWithTag("new_game_start").assertIsDisplayed().performClick()
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithTag("board").assertIsDisplayed(); true }.getOrDefault(false)
        }
        note("game ${state().gameId}, human=${state().humanColor}, opponent=${state().opponent}")
        shot("coach_00_start")

        // 开局落位分析（起始局面可能已在走子前算过）
        var posClock = System.currentTimeMillis()

        var humanMoves = 0
        var whyAsked = false
        while (humanMoves < 10) {
            compose.waitUntil(30_000) {
                val s = controller.state.value
                s != null && (s.phase == Phase.HUMAN_TO_MOVE || s.phase == Phase.GAME_OVER)
            }
            compose.waitForIdle()
            val s = state()
            if (s.phase == Phase.GAME_OVER) break

            // 轮到人走：等当前局面分析落地（SEVERE 温控下 eval 会一直为空——只等 analyzing 收工）
            posClock = System.currentTimeMillis()
            val settled = waitCoachSettled(s.fen, 20_000)
            val analyzeMs = System.currentTimeMillis() - posClock
            val cs = coach.state.value
            notePosition(s, analyzeMs, settled)

            if (humanMoves == 2) shot("coach_02_board")

            // 中途问一次"为什么？"（第 3 步问人方第一步）
            if (!whyAsked && s.moves.isNotEmpty()) {
                whyAsked = true
                val ply = s.moves.indexOfLast { it.byHuman }.coerceAtLeast(0)
                compose.runOnIdle { coach.askWhy(ply) }
                compose.waitUntil(25_000) {
                    val w = coach.state.value.why
                    w != null && !w.loading
                }
                val w = coach.state.value.why!!
                note("why(ply=$ply) [${w.source}] ${w.question}\n    -> ${w.text}")
                compose.runOnIdle { coach.dismissWhy() }
            }

            if (runCatching { compose.onNodeWithTag("rule_card").assertExists(); true }.getOrDefault(false)) {
                note("rule card shown, dismissing")
                shot("coach_rule_card_$humanMoves")
                compose.onNodeWithTag("rule_ok").performClick()
                compose.waitForIdle()
            }

            val move = chooseMove(Position.fromFen(s.fen))
            tapMove(s, move)
            humanMoves++
            compose.waitUntil(10_000) {
                val n = controller.state.value
                n != null && n.moves.count { it.byHuman } == s.moves.count { it.byHuman } + 1
            }
            note("${humanMoves}. ${state().moves.lastOrNull()?.san} (${move.uci()})")
            // 人方着法的气泡在对手思考期间出现——趁等待轮走时顺手收集
            val thinkEnd = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < thinkEnd) {
                val s2 = controller.state.value
                val cs2 = coach.state.value
                cs2.bubble?.let { b -> b.ply?.let { bubbles[it] = b.text } }
                if (s2 != null && (s2.phase == Phase.HUMAN_TO_MOVE || s2.phase == Phase.GAME_OVER)) break
                Thread.sleep(100)
            }
        }

        // 走到终局前最后落位一次：等对手应着后的当前局面也分析完
        compose.waitUntil(30_000) {
            val s = controller.state.value
            s != null && (s.phase == Phase.HUMAN_TO_MOVE || s.phase == Phase.GAME_OVER)
        }
        posClock = System.currentTimeMillis()
        val settled = waitCoachSettled(state().fen, 20_000)
        notePosition(state(), System.currentTimeMillis() - posClock, settled)
        shot("coach_99_last")

        val cs = coach.state.value
        val gs = state()
        note("FINAL plies=${gs.moves.size} phase=${gs.phase} result=${gs.result} analyzing=${cs.analyzing} eval=${cs.eval} verdicts=${cs.verdicts}")
        // 验收断言：不崩；每个人方着法都有判语；eval 非空
        val humanPlies = gs.moves.indices.filter { gs.moves[it].byHuman }
        val missing = humanPlies.filter { it !in cs.verdicts }
        assertTrue(missing.isEmpty(), "人方着法缺判语：$missing，已有 ${cs.verdicts}")
        assertNotNull(cs.eval, "分析落地后 eval 不应为空（FINAL 行见 coach_log）")

        note("bubbles:")
        bubbles.forEach { (ply, text) -> note("  ply$ply: $text") }
    }

    /** 等教练把 [fen] 这个当前局面分析完（analyzing 收工且 eval 有了）。 */
    private fun waitCoachSettled(fen: String, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val cs = coach.state.value
            val gs = controller.state.value
            if (gs != null && gs.fen == fen && !cs.analyzing && cs.eval != null) {
                cs.bubble?.let { b -> b.ply?.let { bubbles[it] = b.text } }
                return true
            }
            Thread.sleep(50)
        }
        return false
    }

    private fun notePosition(s: GameUiState, analyzeMs: Long, settled: Boolean) {
        val cs = coach.state.value
        cs.bubble?.let { b -> b.ply?.let { bubbles[it] = b.text } }
        note(
            "plies=${s.moves.size} fen=${s.fen.take(40)}… settled=$settled ~${analyzeMs}ms\n" +
                "    eval=${cs.eval?.let { "${it.words} ${(it.winChance * 100).toInt()}% ${it.numberText ?: ""}" }}\n" +
                "    verdicts=${cs.verdicts}\n" +
                "    bubble=[${cs.bubble?.tone}] ${cs.bubble?.text}\n" +
                "    overlay arrows=${cs.overlay.arrows} marks=${cs.overlay.marks}\n" +
                "    opening=${cs.opening?.title} branches=${cs.openingBranches.map { "${it.san}:${it.percent}%" }}",
        )
    }

    // ---- 人方走法：和 M1 验收同一个"初学者"选法 ----
    private fun chooseMove(p: Position): Move {
        val moves = p.legalMoves()
        moves.firstOrNull { p.play(it).isCheckmate() }?.let { return it }
        val me = p.sideToMove
        fun value(t: PieceType?) = when (t) {
            PieceType.PAWN -> 1; PieceType.KNIGHT, PieceType.BISHOP -> 3
            PieceType.ROOK -> 5; PieceType.QUEEN -> 9; else -> 0
        }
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

    private fun tapMove(s: GameUiState, move: Move) {
        val node = compose.onNodeWithTag("board")
        val width = node.fetchSemanticsNode().size.width
        val skin = if (compose.activity.resources.configuration.isNightModeActive) BoardSkin.DARK else BoardSkin.WOOD
        val geo = TestBoardMetrics.geometry(width, flipped = s.humanColor == Color.BLACK, skin = skin)
        node.performTouchInput { click(geo.squareCenter(move.from.name)) }
        compose.waitForIdle()
        node.performTouchInput { click(geo.squareCenter(move.to.name)) }
        compose.waitForIdle()
        if (move.promotion != null) {
            compose.onNodeWithTag("promo-q").performClick()
            compose.waitForIdle()
        }
    }

    private fun state(): GameUiState = requireNotNull(controller.state.value)

    private fun shot(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.filesDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun note(line: String) {
        android.util.Log.i("CoachReal", line)
        log.appendLine(line)
    }
}
