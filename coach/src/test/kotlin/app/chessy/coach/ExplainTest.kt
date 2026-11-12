package app.chessy.coach

import app.chessy.core.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verdicts / EvalWords / Hints / Explain 的测试。 */
class ExplainTest {

    // ---------------- Verdicts / EvalWords ----------------

    @Test
    fun `Verdicts 阈值`() {
        assertEquals(Verdict.BEST, Verdicts.classify(0.5, 0.2, true))
        assertEquals(Verdict.BLUNDER, Verdicts.classify(0.6, 0.45, false))   // -0.15
        assertEquals(Verdict.MISTAKE, Verdicts.classify(0.5, 0.4, false))    // -0.10
        assertEquals(Verdict.INACCURACY, Verdicts.classify(0.5, 0.44, false))
        assertEquals(Verdict.GOOD, Verdicts.classify(0.5, 0.49, false))
        assertEquals(Verdict.GOOD, Verdicts.classify(0.5, 0.6, false))       // 胜率上升
    }

    @Test
    fun `Verdicts 大优和输定的豁免`() {
        // 大优之下随便走：1.0 → 0.90 下降 0.10 本应 MISTAKE，封顶 INACCURACY
        assertEquals(Verdict.INACCURACY, Verdicts.classify(1.0, 0.90, false))
        // 走完跌出 0.90 就不豁免
        assertEquals(Verdict.BLUNDER, Verdicts.classify(1.0, 0.80, false))
        // 输定局面：下降 0.02 本来就是 GOOD，封顶不会加重
        assertEquals(Verdict.GOOD, Verdicts.classify(0.02, 0.0, false))
    }

    @Test
    fun `EvalWords 边界`() {
        assertEquals("你大优", EvalWords.describe(0.90))
        assertEquals("你占优", EvalWords.describe(0.70))
        assertEquals("你稍好", EvalWords.describe(0.57))
        assertEquals("势均力敌", EvalWords.describe(0.56))
        assertEquals("对方稍好", EvalWords.describe(0.43))
        assertEquals("对方占优", EvalWords.describe(0.30))
        assertEquals("对方大优", EvalWords.describe(0.10))
        assertEquals("对方大优", EvalWords.describe(0.0))
    }

    // ---------------- Hints ----------------

    @Test
    fun `Hints 杀棋提问`() {
        val h = Hints.plan("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", "a1a8")
        assertTrue(h.question.contains("将杀"), h.question)
        assertFalse(h.question.contains("Ra8"))
        assertTrue(h.focusSquares.contains("a1"))
        assertTrue(h.reason.contains("Ra8"), h.reason)
        assertEquals("a1a8", h.bestUci)
        assertTrue(h.focusSquares.size in 1..3)
    }

    @Test
    fun `Hints 救子提问`() {
        // e5 马被 f6 兵打，最佳是逃 d3
        val h = Hints.plan("6k1/8/5p2/4N3/8/8/8/6K1 w - - 0 1", "e5d3")
        assertTrue(h.question.contains("e5") && h.question.contains("马"), h.question)
        assertFalse(h.question.contains("d3"))
    }

    @Test
    fun `Hints 吃挂子提问`() {
        val h = Hints.plan("6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1", "d3e5")
        assertTrue(h.question.contains("没保护好"), h.question)
    }

    @Test
    fun `Hints focusSquares 含备选起点且按字典序`() {
        val h = Hints.plan("6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1", "d3e5", listOf("g1f1"))
        assertTrue(h.focusSquares.contains("d3"))
        assertTrue(h.focusSquares.contains("g1"))
        assertEquals(h.focusSquares.sorted(), h.focusSquares)
    }

    @Test
    fun `Hints 非法着法抛异常`() {
        assertFailsWith<IllegalArgumentException> {
            Hints.plan("6k1/8/8/8/8/8/8/6K1 w - - 0 1", "a1a8")
        }
    }

    // ---------------- Explain ----------------

    @Test
    fun `opponentMove 杀棋威胁`() {
        val s = Explain.opponentMove(
            "r1bqkbnr/pppp1ppp/2n5/4p2Q/4P3/8/PPPP1PPP/RNB1KBNR w KQkq - 3 3", "f1c4", Color.BLACK)
        // 第一句必须同时指出杀的落点格和杀着 SAN
        assertTrue(s[0].contains("f7"), s.toString())
        assertTrue(s[0].contains("Qxf7"), s.toString())
        assertTrue(s[0].contains("杀"), s.toString())
        assertTrue(s.size <= 2)
    }

    @Test
    fun `opponentMove 将军说出哪个子`() {
        // 平车带将：车将军
        val s = Explain.opponentMove("4r3/3k4/8/8/8/8/8/4R1K1 w - - 0 1", "e1d1", Color.BLACK)
        assertTrue(s[0].contains("车"), s.toString())
        assertTrue(s[0].contains("将军"), s.toString())
        // 闪将：将军的是后面的象，不是刚走的马
        val s2 = Explain.opponentMove("7k/8/8/4N3/8/8/8/B5K1 w - - 0 1", "e5f3", Color.BLACK)
        assertTrue(s2[0].contains("象"), s2.toString())
        assertTrue(s2[0].contains("将军"), s2.toString())
    }

    @Test
    fun `opponentMove 双击说出目标棋子`() {
        val s = Explain.opponentMove("3q2kr/8/6P1/4N3/8/8/8/6K1 w - - 0 1", "e5f7", Color.BLACK)
        assertTrue(s[0].contains("后") && s[0].contains("车"), s.toString())
        assertTrue(s[0].contains("d8") && s[0].contains("h8"), s.toString())
        // 同一个目标不在第二句重复（d8 的后已经在双击里说过了）
        assertTrue(s.size == 1 || (!s[1].contains("d8") && !s[1].contains("h8")), s.toString())
    }

    @Test
    fun `opponentMove 牵制说出牵制者`() {
        val s = Explain.opponentMove("4q1k1/8/8/4n3/8/8/8/3R2K1 w - - 0 1", "d1e1", Color.BLACK)
        assertTrue(s[0].contains("车"), s.toString())
        assertTrue(s[0].contains("e5"), s.toString())
        assertTrue(s[0].contains("牵制"), s.toString())
    }

    @Test
    fun `输出没有汉字间空格`() {
        val cases = listOf(
            "r1bqkbnr/pppp1ppp/2n5/4p2Q/4P3/8/PPPP1PPP/RNB1KBNR w KQkq - 3 3@f1c4",
            "6k1/8/8/4p3/8/8/1N6/6K1 w - - 0 1@b2d3",
            "6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1@d3e5",
            "7k/8/8/4N3/8/8/8/B5K1 w - - 0 1@e5f3",
            "3q2kr/8/6P1/4N3/8/8/8/6K1 w - - 0 1@e5f7",
            "4q1k1/8/8/4n3/8/8/8/3R2K1 w - - 0 1@d1e1",
            "4k3/8/4n3/8/8/8/8/4R1K1 w - - 0 1@e1d1",
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1@g1f3",
            "n5k1/8/8/P7/8/5B2/8/2R3K1 w - - 0 1@f3e4",
            "6k1/8/8/2p5/2p5/8/P7/6K1 w - - 0 1@g1f2",
        )
        val bad = Regex("[\\u4e00-\\u9fff] [\\u4e00-\\u9fff]")
        val all = mutableListOf<String>()
        for (c in cases) {
            val (fen, uci) = c.split('@')
            all += Explain.opponentMove(fen, uci, Color.BLACK)
            all += Explain.opponentMove(fen, uci, Color.WHITE)
            all += Explain.ownMove(fen, uci, Verdict.GOOD, null)
            all += Explain.ownMove(fen, uci, Verdict.BLUNDER, null)
            Facts.of(fen).forEach { f ->
                all += Explain.fact(f, fen, Color.BLACK)
                all += Explain.fact(f, fen, Color.WHITE)
            }
        }
        val hits = all.filter { bad.containsMatchIn(it) }
        assertTrue(hits.isEmpty(), "汉字间不应有空格: $hits")
    }

    @Test
    fun `opponentMove 新威胁和挂子`() {
        // b2d3 让 e5 兵挂出来 → ① 新威胁 HANGING（② 不与①重复）
        val s = Explain.opponentMove("6k1/8/8/4p3/8/8/1N6/6K1 w - - 0 1", "b2d3", Color.BLACK)
        assertTrue(s.any { it.contains("e5") }, s.toString())
    }

    @Test
    fun `opponentMove 中性描述`() {
        // 没有任何威胁也没有意图时给中性描述
        val s = Explain.opponentMove("6k1/8/8/8/8/8/3N4/6K1 w - - 0 1", "d2f3", Color.BLACK)
        assertEquals(listOf("它的马走到了 f3。"), s)
    }

    @Test
    fun `opponentMove 吃子意图`() {
        val s = Explain.opponentMove("6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1", "d3e5", Color.BLACK)
        assertTrue(s.any { it.contains("吃") && it.contains("兵") }, s.toString())
    }

    @Test
    fun `ownMove 好棋说做成了什么`() {
        val s = Explain.ownMove(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            "g1f3", Verdict.GOOD, "g1f3")
        assertTrue(s.any { it.contains("Nf3") }, s.toString())
    }

    @Test
    fun `ownMove 严重错误先讲问题再讲更好的`() {
        // Nh2 跳到被 g4 兵打的 f3 → 严重错误，更好的是 Kf2
        val s = Explain.ownMove(
            "6k1/8/8/8/6p1/8/7N/6K1 w - - 0 1", "h2f3", Verdict.BLUNDER, "g1f2")
        assertTrue(s.any { it.contains("f3") && it.contains("马") }, s.toString())
        assertTrue(s.any { it.contains("更好的是") && it.contains("Kf2") }, s.toString())
    }

    @Test
    fun `fact 各类型都有中文句子且不含UCI和数字评估`() {
        val fen = "r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3"
        val fs = Facts.of(fen)
        for (f in fs) {
            val s = Explain.fact(f, fen, Color.BLACK)
            assertTrue(s.isNotBlank())
            assertFalse(Regex("[a-h][1-8][a-h][1-8]").containsMatchIn(s), "不应出现UCI: $s")
        }
        // 关键几类至少有输出
        assertTrue(fs.any { it.kind == FactKind.MATE_THREAT })
    }

    @Test
    fun `fact 同一事实可复现`() {
        val fen = "r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3"
        val f = Facts.of(fen).first { it.kind == FactKind.HANGING }
        assertEquals(Explain.fact(f, fen, Color.BLACK), Explain.fact(f, fen, Color.BLACK))
        assertTrue(Explain.fact(f, fen, Color.BLACK).contains("f7"))
    }

    @Test
    fun `factsJson 结构合法`() {
        val fen = "6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1"
        val fs = Facts.of(fen)
        val mf = MoveAnalyzer.analyze(fen, "d3e5")
        val j = Explain.factsJson(fen, fs, mf)
        assertTrue(j.startsWith("{") && j.endsWith("}"))
        assertTrue(j.contains("\"fen\":\"$fen\""))
        assertTrue(j.contains("\"turn\":\"w\""))
        assertTrue(j.contains("\"kind\":\"HANGING\""), j)
        assertTrue(j.contains("\"squares\":[\"e5\",\"d3\"]"), j)
        assertTrue(j.contains("\"san\":\"Nxe5\""), j)
        // 无 move 也合法
        val j2 = Explain.factsJson(fen, fs)
        assertFalse(j2.contains("\"move\""))
    }
}
