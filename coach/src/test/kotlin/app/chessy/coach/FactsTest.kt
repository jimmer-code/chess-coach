package app.chessy.coach

import app.chessy.core.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Facts.of / Facts.newThreats 的测试：每种事实 ≥2 正例 + ≥1 反例。 */
class FactsTest {

    private fun facts(fen: String) = Facts.of(fen)
    private fun List<Fact>.has(kind: FactKind, side: Color, vararg squares: String) =
        any { it.kind == kind && it.side == side && it.squares == squares.toList() }
    private fun List<Fact>.of(kind: FactKind, side: Color) = filter { it.kind == kind && it.side == side }

    // ---------------- CHECK ----------------

    @Test
    fun `CHECK 正例`() {
        // 白车 e1 将黑王 e7
        val f = facts("4r3/4k3/8/8/8/8/8/4R1K1 b - - 0 1")
        assertTrue(f.has(FactKind.CHECK, Color.WHITE, "e7", "e1"), f.toString())
        // 黑后 f2 贴脸将白王 g1
        val f2 = facts("6k1/8/8/8/8/8/5q2/6K1 w - - 0 1")
        assertTrue(f2.has(FactKind.CHECK, Color.BLACK, "g1", "f2"), f2.toString())
    }

    @Test
    fun `CHECK 反例 - 初始局面无将军`() {
        assertFalse(facts(Position_START).any { it.kind == FactKind.CHECK })
    }

    // ---------------- MATE_THREAT ----------------

    @Test
    fun `MATE_THREAT 正例 - 轮走方一步杀`() {
        // 白车 a1 走 a8 底线杀
        val f = facts("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1")
        assertTrue(f.has(FactKind.MATE_THREAT, Color.WHITE, "a1", "a8"), f.toString())
    }

    @Test
    fun `MATE_THREAT 正例 - 空着算出的学者杀`() {
        // 黑轮走：给白方"空着"后 Qxf7# 成立 → 白有杀棋威胁
        val f = facts("r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3")
        assertTrue(f.has(FactKind.MATE_THREAT, Color.WHITE, "h5", "f7"), f.toString())
    }

    @Test
    fun `MATE_THREAT 反例`() {
        // 将军不等于杀棋：白有将军但没有一步杀（Kxf7 可以吃后）
        val f = facts("r1bqkbnr/pppp1ppp/2n5/4p2Q/4P3/8/PPPP1PPP/RNB1KBNR w KQkq - 3 3")
        assertFalse(f.of(FactKind.MATE_THREAT, Color.WHITE).isNotEmpty(), f.toString())
    }

    @Test
    fun `MATE_THREAT 轮走方被将军时不给不轮走方做空着`() {
        // 白轮走且被 f2 兵将军；黑本有 Qg2# 的一步杀，但按约定不计算 → 没有任何 MATE_THREAT
        val f = facts("6k1/8/8/8/8/8/4qp1r/R5K1 w - - 0 1")
        assertFalse(f.any { it.kind == FactKind.MATE_THREAT }, f.toString())
    }

    // ---------------- HANGING ----------------

    @Test
    fun `HANGING 正例`() {
        // 无保护的兵
        val f = facts("6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1")
        assertTrue(f.has(FactKind.HANGING, Color.WHITE, "e5", "d3"), f.toString())
        // 炸肝局面 f7：王假保护
        val f2 = facts("r1bqkb1r/pppp1ppp/2n2n2/4p1N1/2B1P3/8/PPPP1PPP/RNBQK2R b KQkq - 4 4")
        assertTrue(f2.has(FactKind.HANGING, Color.WHITE, "f7", "c4", "g5"), f2.toString())
        // 有保护但换不过（车被马吃）
        val f3 = facts("6k1/8/3p4/4r3/8/5N2/8/6K1 w - - 0 1")
        assertTrue(f3.has(FactKind.HANGING, Color.WHITE, "e5", "f3"), f3.toString())
        assertEquals(2, f3.of(FactKind.HANGING, Color.WHITE)[0].value)
    }

    @Test
    fun `HANGING 反例 - 平换不算`() {
        // 兵有兵保护，Nxe5 dxe5 白亏 → 不算挂
        val f = facts("6k1/8/3p4/4p3/8/3N4/8/6K1 w - - 0 1")
        assertFalse(f.of(FactKind.HANGING, Color.WHITE).isNotEmpty(), f.toString())
    }

    // ---------------- FORK ----------------

    @Test
    fun `FORK 正例`() {
        // Nf7 同时打 d8 后和 h8 车（g6 兵保护，王吃不了）
        val f = facts("3q2kr/5N2/6P1/8/8/8/8/6K1 w - - 0 1")
        assertTrue(f.has(FactKind.FORK, Color.WHITE, "f7", "d8", "h8"), f.toString())
        // 兵叉双马
        val f2 = facts("6k1/8/8/3n1n2/4P3/8/8/6K1 w - - 0 1")
        assertTrue(f2.has(FactKind.FORK, Color.WHITE, "e4", "d5", "f5"), f2.toString())
    }

    @Test
    fun `FORK 反例 - 目标无效或攻击者会被白吃`() {
        // 打两个等值且有保护的子 → 不算
        val f = facts("6k1/8/1p1pp3/2n3n1/4N3/8/8/6K1 w - - 0 1")
        assertFalse(f.of(FactKind.FORK, Color.WHITE).isNotEmpty(), f.toString())
        // 攻击者自己会被兵白吃且没将 → 不算
        val f2 = facts("6k1/8/2qp2r1/4N3/8/8/8/6K1 w - - 0 1")
        assertFalse(f2.of(FactKind.FORK, Color.WHITE).isNotEmpty(), f2.toString())
    }

    // ---------------- PIN ----------------

    @Test
    fun `PIN 正例`() {
        // Re1 绝对牵制 e6 马到 e8 王（注意开局 Bb5 并不牵制 c6：d7 兵挡住斜线）
        val f = facts("4k3/8/4n3/8/8/8/8/4R1K1 w - - 0 1")
        val pin = f.of(FactKind.PIN, Color.WHITE).single()
        assertEquals(listOf("e1", "e6", "e8"), pin.squares)
        assertEquals("absolute", pin.detail)
        // Re1 相对牵制 e5 马到 e8 后
        val f2 = facts("4q1k1/8/8/4n3/8/8/8/4R1K1 w - - 0 1")
        val pin2 = f2.of(FactKind.PIN, Color.WHITE).single()
        assertEquals(listOf("e1", "e5", "e8"), pin2.squares)
        assertEquals("relative", pin2.detail)
    }

    @Test
    fun `PIN 反例 - Bc4 对 f7 兵和 g8 马不算牵制`() {
        // KDoc 的例子：后面的马有车保护、和象等价 → 不算
        val f = facts("r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/8/PPPP1PPP/RNBQK1NR b KQkq - 2 2")
        assertFalse(f.of(FactKind.PIN, Color.WHITE).isNotEmpty(), f.toString())
    }

    // ---------------- SKEWER ----------------

    @Test
    fun `SKEWER 正例`() {
        // Bd4 打 f6 后，后面是 g7 车
        val f = facts("6k1/6r1/5q2/8/3B4/8/8/6K1 w - - 0 1")
        assertTrue(f.has(FactKind.SKEWER, Color.WHITE, "d4", "f6", "g7"), f.toString())
        // Re1 将军（A=王），后面是 e8 车
        val f2 = facts("4r3/4k3/8/8/8/8/8/4R1K1 b - - 0 1")
        assertTrue(f2.has(FactKind.SKEWER, Color.WHITE, "e1", "e7", "e8"), f2.toString())
    }

    @Test
    fun `SKEWER 反例 - 前后等值既不是牵制也不是串击`() {
        val f = facts("6k1/6r1/5r2/8/3B4/8/8/6K1 w - - 0 1")
        assertFalse(f.of(FactKind.SKEWER, Color.WHITE).isNotEmpty(), f.toString())
        assertFalse(f.of(FactKind.PIN, Color.WHITE).isNotEmpty(), f.toString())
    }

    // ---------------- TRAPPED ----------------

    @Test
    fun `TRAPPED 正例`() {
        // a8 马被 Bf3 打：Nb6 被 Pa5 吃，Nc7 被 Rc1 吃
        val f = facts("n5k1/8/8/P7/8/5B2/8/2R3K1 w - - 0 1")
        assertTrue(f.has(FactKind.TRAPPED, Color.WHITE, "a8"), f.toString())
        // a8 象被自己 b7 兵关死且被 Ra1 打：一步都没有
        val f2 = facts("b5k1/1p6/8/8/8/8/8/R5K1 w - - 0 1")
        assertTrue(f2.has(FactKind.TRAPPED, Color.WHITE, "a8"), f2.toString())
    }

    @Test
    fun `TRAPPED 反例 - 有安全逃生格不算`() {
        // 拿掉 a5 兵：Nb6 安全 → 不算被困
        val f = facts("n5k1/8/8/8/8/5B2/8/2R3K1 w - - 0 1")
        assertFalse(f.of(FactKind.TRAPPED, Color.WHITE).isNotEmpty(), f.toString())
    }

    // ---------------- MATERIAL ----------------

    @Test
    fun `MATERIAL`() {
        val f = facts("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/R1BQKBNR w KQkq - 0 1")
        val m = f.of(FactKind.MATERIAL, Color.BLACK).single()
        assertEquals(3, m.value)
        val e = facts(Position_START).of(FactKind.MATERIAL, Color.WHITE).single()
        assertEquals(0, e.value)
    }

    // ---------------- DEVELOPMENT ----------------

    @Test
    fun `DEVELOPMENT`() {
        val f = facts(Position_START)
        assertEquals(4, f.of(FactKind.DEVELOPMENT, Color.WHITE).single().value)
        assertEquals(4, f.of(FactKind.DEVELOPMENT, Color.BLACK).single().value)
        val f2 = facts("rnbqkbnr/pppppppp/8/8/8/5N2/PPPPPPPP/RNBQKB1R b KQkq - 1 1")
        assertEquals(3, f2.of(FactKind.DEVELOPMENT, Color.WHITE).single().value)
    }

    @Test
    fun `DEVELOPMENT 反例 - 15回合后不出`() {
        val f = facts("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 16")
        assertFalse(f.any { it.kind == FactKind.DEVELOPMENT }, f.toString())
    }

    // ---------------- KING_SAFETY ----------------

    @Test
    fun `KING_SAFETY`() {
        // 白已易位（g1 王 + f2g2h2 兵墙）；黑还有易位权
        val f = facts("r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQ1RK1 b kq - 5 5")
        assertTrue(f.of(FactKind.KING_SAFETY, Color.WHITE).any { it.detail == "castled" }, f.toString())
        assertTrue(f.of(FactKind.KING_SAFETY, Color.BLACK).any { it.detail == "can_castle" }, f.toString())
        // 王在 d/e 列且该线对己开放
        val f2 = facts("3k4/8/8/8/8/8/3P4/3K4 w - - 0 1")
        assertTrue(f2.of(FactKind.KING_SAFETY, Color.WHITE).any { it.detail == "center_open" }, f2.toString())
        assertTrue(f2.of(FactKind.KING_SAFETY, Color.BLACK).any { it.detail == "center_open" }, f2.toString())
    }

    @Test
    fun `KING_SAFETY 反例 - 王不在易位格也没易位权也不在d或e列`() {
        val f = facts("6k1/8/8/8/8/8/8/6K1 w - - 0 1")
        assertFalse(f.any { it.kind == FactKind.KING_SAFETY }, f.toString())
    }

    // ---------------- CENTER ----------------

    @Test
    fun `CENTER`() {
        val f = facts(Position_START)
        assertEquals(0, f.of(FactKind.CENTER, Color.WHITE).single().value)
        val f2 = facts("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1")
        assertEquals(1, f2.of(FactKind.CENTER, Color.WHITE).single().value)
        // e4 兵打 d5；Nf3 打 d4 和 e5 → 3
        val f3 = facts("rnbqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3")
        assertEquals(3, f3.of(FactKind.CENTER, Color.WHITE).single().value)
        assertEquals(2, f3.of(FactKind.CENTER, Color.BLACK).single().value)
    }

    // ---------------- PAWN_STRUCTURE ----------------

    @Test
    fun `PAWN_STRUCTURE`() {
        val f = facts("6k1/8/8/2p5/2p5/8/P7/6K1 w - - 0 1")
        val black = f.of(FactKind.PAWN_STRUCTURE, Color.BLACK)
        assertTrue(black.any { it.detail == "doubled:c" && it.squares == listOf("c4", "c5") }, f.toString())
        assertTrue(black.any { it.detail == "isolated:c" }, f.toString())
        assertTrue(black.any { it.detail == "passed:c4" && it.squares == listOf("c4") }, f.toString())
        val white = f.of(FactKind.PAWN_STRUCTURE, Color.WHITE)
        assertTrue(white.any { it.detail == "isolated:a" }, f.toString())
        assertTrue(white.any { it.detail == "passed:a2" }, f.toString())
    }

    @Test
    fun `PAWN_STRUCTURE 反例 - 相邻连兵不孤立`() {
        val f = facts("6k1/8/8/8/8/8/2PP4/6K1 w - - 0 1")
        assertFalse(f.of(FactKind.PAWN_STRUCTURE, Color.WHITE).any { it.detail.startsWith("isolated") }, f.toString())
        assertFalse(f.of(FactKind.PAWN_STRUCTURE, Color.WHITE).any { it.detail.startsWith("doubled") }, f.toString())
    }

    // ---------------- 排序 / 稳定性 / 非法输入 ----------------

    @Test
    fun `排序按kind再按side再按squares且可复现`() {
        val fen = "r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3"
        val a = Facts.of(fen)
        val c = Facts.of(fen)
        assertEquals(a, c)
        val kinds = a.map { it.kind.ordinal }
        assertEquals(kinds, kinds.sorted())
        // 同 kind 内 WHITE 在 BLACK 前
        val devIdx = a.indexOfFirst { it.kind == FactKind.DEVELOPMENT }
        if (devIdx >= 0 && a.count { it.kind == FactKind.DEVELOPMENT } > 1) {
            assertEquals(Color.WHITE, a[devIdx].side)
        }
    }

    @Test
    fun `非法FEN抛异常`() {
        assertFailsWith<IllegalArgumentException> { Facts.of("not a fen") }
        assertFailsWith<IllegalArgumentException> { Facts.of("8/8/8/8/8/8/8/8 w - - 0 1") }
    }

    // ---------------- newThreats ----------------

    @Test
    fun `newThreats - Bc4产生学者杀威胁`() {
        val f = Facts.newThreats("r1bqkbnr/pppp1ppp/2n5/4p2Q/4P3/8/PPPP1PPP/RNB1KBNR w KQkq - 3 3", "f1c4")
        assertTrue(f.has(FactKind.MATE_THREAT, Color.WHITE, "h5", "f7"), f.toString())
        assertTrue(f.has(FactKind.HANGING, Color.WHITE, "f7", "c4", "h5"), f.toString())
    }

    @Test
    fun `newThreats - 走马打出挂兵`() {
        val f = Facts.newThreats("6k1/8/8/4p3/8/8/1N6/6K1 w - - 0 1", "b2d3")
        assertTrue(f.has(FactKind.HANGING, Color.WHITE, "e5", "d3"), f.toString())
    }

    @Test
    fun `newThreats - 走之前已存在的威胁不算新的`() {
        // d3 马本来就瞄着 e5 兵，走 a3 后该事实不变 → 不出现在 newThreats
        val f = Facts.newThreats("6k1/8/8/4p3/8/3N4/P7/6K1 w - - 0 1", "a2a3")
        assertFalse(f.any { it.kind == FactKind.HANGING && it.squares[0] == "e5" }, f.toString())
    }

    @Test
    fun `newThreats - 闪将`() {
        // Ne5 挡住 a1 象对 h8 王的斜线，跳开后将军
        val f = Facts.newThreats("7k/8/8/4N3/8/8/8/B5K1 w - - 0 1", "e5f3")
        assertTrue(f.has(FactKind.CHECK, Color.WHITE, "h8", "a1"), f.toString())
    }

    @Test
    fun `newThreats - 走出双击`() {
        val f = Facts.newThreats("3q2kr/8/6P1/4N3/8/8/8/6K1 w - - 0 1", "e5f7")
        assertTrue(f.has(FactKind.FORK, Color.WHITE, "f7", "d8", "h8"), f.toString())
    }

    @Test
    fun `newThreats - 走出牵制`() {
        val f = Facts.newThreats("4q1k1/8/8/4n3/8/8/8/3R2K1 w - - 0 1", "d1e1")
        assertTrue(f.has(FactKind.PIN, Color.WHITE, "e1", "e5", "e8"), f.toString())
    }

    // ---------------- MoveAnalyzer ----------------

    @Test
    fun `MoveAnalyzer 基本字段`() {
        val mf = MoveAnalyzer.analyze("6k1/8/8/4p3/8/8/1N6/6K1 w - - 0 1", "b2d3")
        assertEquals("b2d3", mf.uci)
        assertEquals("Nd3", mf.san)
        assertEquals(app.chessy.core.PieceType.KNIGHT, mf.piece)
        assertEquals(null, mf.captured)
        assertFalse(mf.isCheck); assertFalse(mf.isMate); assertFalse(mf.develops)
        assertTrue(mf.newThreats.any { it.kind == FactKind.HANGING && it.squares[0] == "e5" }, mf.newThreats.toString())
    }

    @Test
    fun `MoveAnalyzer develops`() {
        assertTrue(MoveAnalyzer.analyze(Position_START, "g1f3").develops)
        assertTrue(MoveAnalyzer.analyze("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 1", "f1c4").develops)
        assertFalse(MoveAnalyzer.analyze(Position_START, "e2e4").develops)
    }

    @Test
    fun `MoveAnalyzer leavesHanging`() {
        // Nh2 跳到被 g4 兵打的 f3
        val mf = MoveAnalyzer.analyze("6k1/8/8/8/6p1/8/7N/6K1 w - - 0 1", "h2f3")
        assertTrue(mf.leavesHanging.any { it.squares[0] == "f3" }, mf.leavesHanging.toString())
    }

    @Test
    fun `MoveAnalyzer rescues`() {
        // e5 马被 f6 兵打，跳 d3 逃生
        val mf = MoveAnalyzer.analyze("6k1/8/5p2/4N3/8/8/8/6K1 w - - 0 1", "e5d3")
        assertEquals(listOf("d3"), mf.rescues)
    }

    @Test
    fun `MoveAnalyzer 将杀与将军`() {
        val mf = MoveAnalyzer.analyze("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", "a1a8")
        assertTrue(mf.isCheck); assertTrue(mf.isMate)
        assertEquals("Ra8#", mf.san)
    }

    @Test
    fun `MoveAnalyzer 吃过路兵`() {
        val mf = MoveAnalyzer.analyze("6k1/8/8/2Pp4/8/8/8/6K1 w - d6 0 1", "c5d6")
        assertTrue(mf.isEnPassant)
        assertEquals(app.chessy.core.PieceType.PAWN, mf.captured)
    }

    @Test
    fun `MoveAnalyzer 非法着法抛异常`() {
        assertFailsWith<IllegalArgumentException> { MoveAnalyzer.analyze("6k1/8/8/8/8/8/8/6K1 w - - 0 1", "e2e4") }
    }

    companion object {
        private const val Position_START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    }
}
