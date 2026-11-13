package app.chessy.practice

import android.os.PowerManager
import app.chessy.coaching.CoachEngine
import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.puzzles.MoveJudgement
import app.chessy.sf.SfResult
import app.chessy.sf.WinChance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/**
 * 练习模式的引擎判题抽象（JVM 测试用假实现喂固定结论）。
 * 生产实现 = [SfPuzzleJudger]（Stockfish，每个局面 50 万节点）。
 */
interface PuzzleJudger {
    /**
     * 判断"在 [fenBefore] 分别走答案 [answerUci] 和人方着法 [playedUci]"，
     * 返回（答案的、人方这步的）两个 [MoveJudgement]；null = 不该算（温控 SEVERE）
     * 或算不出来——按走错处理、惩罚箭头省略（PLAN ⑧ / T-17）。
     */
    suspend fun judge(fenBefore: String, answerUci: String, playedUci: String): Pair<MoveJudgement, MoveJudgement>?

    /** "为什么"用的出题局面分析（MultiPV 1）；null = 温控 SEVERE 或算不出来。 */
    suspend fun analyze(fen: String): SfResult?
}

/**
 * Stockfish 判题：对"走完答案"和"走完人方着法"两个局面各分析一次（每局面的节点限额 [nodes]，
 * 温控 MODERATE 减半、SEVERE 不算返回 null），换算成走棋方胜率后填 [MoveJudgement]。
 *
 * 串行：StockfishEngine.analyze 内部用 analyzeMutex 串行（和教练共用同一个进程）。
 * 但它有一个抢占约定——"新的 analyze 会先取消还在跑的旧调用所在的协程 Job"。
 * 所以每次调用都起一个一次性子协程跑引擎：被挤掉时死的只是这个子协程，本协程收到
 * CancellationException 还能重试一次；父协程（控制器 job）取消时子协程也会跟着死。
 */
class SfPuzzleJudger(
    private val engine: CoachEngine,
    private val nodes: Long = 500_000,
) : PuzzleJudger {

    /** 当前允许的节点限额；null = 温控 SEVERE 不算。 */
    private fun budget(): Long? {
        val t = engine.thermalStatus.value
        if (t >= PowerManager.THERMAL_STATUS_SEVERE) return null
        return if (t >= PowerManager.THERMAL_STATUS_MODERATE) nodes / 2 else nodes
    }

    override suspend fun judge(
        fenBefore: String,
        answerUci: String,
        playedUci: String,
    ): Pair<MoveJudgement, MoveJudgement>? {
        val n = budget() ?: return null
        val pos = runCatching { Position.fromFen(fenBefore) }.getOrNull() ?: return null
        val answer = judgement(pos, answerUci, n) ?: return null
        val played = judgement(pos, playedUci, n) ?: return null
        return answer to played
    }

    override suspend fun analyze(fen: String): SfResult? {
        val n = budget() ?: return null
        return analyzeOnce(fen, n)
    }

    /**
     * 在 [pos] 走 [uci] 这步的判断：胜率换成**走这步的一方**的视角（SF 的分数是轮走方
     * 视角，走完后轮到对方，所以要 1 − w）；mateIn 同理取负号（对方被杀 N 步 = 走棋方 N 步杀）。
     */
    private suspend fun judgement(pos: Position, uci: String, nodes: Long): MoveJudgement? {
        val after = runCatching { pos.play(Move.parseUci(uci)) }.getOrNull() ?: return null
        // 终局不用问引擎：将死 = 走棋方赢（mateIn 0）；无子可动 = 和
        if (after.isCheckmate()) return MoveJudgement(win = 1.0, bestReply = null, mateIn = 0)
        if (after.isStalemate() || after.isInsufficientMaterial()) return MoveJudgement(win = 0.5, bestReply = null)
        val r = analyzeOnce(after.fen(), nodes) ?: return null
        val line = r.lines.firstOrNull()
        val reply = r.bestMove.ifEmpty { line?.moves?.firstOrNull() }
        val win = line?.let { 1.0 - WinChance.fromLine(it) } ?: 0.5
        val mate = line?.mateIn?.takeIf { it < 0 }?.let { -it }
        return MoveJudgement(win, reply, mate)
    }

    private suspend fun analyzeOnce(fen: String, nodes: Long): SfResult? {
        repeat(4) { attempt ->
            try {
                // 防抢占：engine.analyze 挤掉的是"调用方 Job"。给它一个一次性子协程，
                // 被挤时死的只是这个 async（await 抛 CancellationException 重试），
                // 我的协程还活着；反过来我的协程被取消也会连带掐死 async。
                return coroutineScope { async { engine.analyze(fen, nodes, 1) }.await() }
            } catch (e: CancellationException) {
                // 被新的 analyze（教练等）挤掉：重试一次；自己的协程也被取消了就直接放弃
                if (attempt == 3 || !coroutineContext.isActive) return null
            } catch (e: Exception) {
                // 引擎重启、进程没了等偶发失败：不重试
                return null
            }
        }
        return null
    }
}
