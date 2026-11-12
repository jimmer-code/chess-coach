package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.Position
import app.chessy.core.Square
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** SEE / 攻击者 / 牵制 等内部工具的测试。 */
class SeeTest {

    private fun board(fen: String) = Board.of(Position.fromFen(fen))
    private fun sq(name: String) = Square.parse(name).index
    private fun see(fen: String, target: String, side: Color) = see(board(fen), sq(target), side)

    @Test
    fun `简单白吃 - 无保护的兵`() {
        // 白马 d3 吃 e5 兵，无人吃回
        assertEquals(1, see("6k1/8/8/4p3/8/3N4/8/6K1 w - - 0 1", "e5", Color.WHITE))
    }

    @Test
    fun `互相兑换 - 有保护的兵不亏不吃`() {
        // Nxe5? dxe5：白亏马，SEE 应为 0（白方选择不动手）
        assertEquals(0, see("6k1/8/3p4/4p3/8/3N4/8/6K1 w - - 0 1", "e5", Color.WHITE))
    }

    @Test
    fun `X光叠子 - 双车炮架`() {
        // 白双车 e1/e2 对黑车 e5（e8 保护）：连吃净赚一车
        assertEquals(5, see("4r1k1/8/8/4r3/8/8/4R3/4R1K1 w - - 0 1", "e5", Color.WHITE))
        // 拿掉底下车，单车换单车不赚
        assertEquals(0, see("4r1k1/8/8/4r3/8/8/8/4R1K1 w - - 0 1", "e5", Color.WHITE))
    }

    @Test
    fun `X光斜线 - 象后面的后`() {
        // 白象 e5 打 g7 车（g8 车保护），后 a1 在 X 光里：车不敢吃回 → SEE = 5
        assertEquals(5, see("4k1r1/6r1/8/4B3/8/8/8/Q5K1 w - - 0 1", "g7", Color.WHITE))
        // 没有后的 X 光：象换车，净赚 2
        assertEquals(2, see("4k1r1/6r1/8/4B3/8/8/8/6K1 w - - 0 1", "g7", Color.WHITE))
    }

    @Test
    fun `王假保护 - Ng5后f7的兵`() {
        // 炸肝局面：f7 兵只有王保护，但白马象都瞄着，王吃完那格仍被攻击 → SEE = 1
        assertEquals(1, see("r1bqkb1r/pppp1ppp/2n2n2/4p1N1/2B1P3/8/PPPP1PPP/RNBQK2R b KQkq - 4 4", "f7", Color.WHITE))
        // 对照：只有 Ng5（象不在），Kxf7 合法，吃子就亏 → SEE = 0
        assertEquals(0, see("r1bqkb1r/pppp1ppp/2n2n2/4p1N1/4P3/8/PPPP1PPP/RNBQK2R b KQkq - 4 4", "f7", Color.WHITE))
    }

    @Test
    fun `被牵制的保护者不算`() {
        // Bb5 绝对牵制 c6 马（d7 空着），c6 对 e5 兵的"保护"失效，dxe5 白赚一兵
        assertEquals(1, see("r1bqkbnr/pp2pppp/2n5/1B2p3/3P4/8/PPP1PPPP/RNBQK1NR b KQkq - 0 3", "e5", Color.WHITE))
    }

    @Test
    fun `attackersTo 含X光`() {
        val b = board("4r1k1/8/8/4r3/8/8/4R3/4R1K1 w - - 0 1")
        // 直接攻击者只有 e2（e1 被自己车挡住）
        assertEquals(listOf(sq("e2")), attackersTo(b, 0L, sq("e5"), Color.WHITE))
        // 移除 e2 后 e1 出现
        assertEquals(listOf(sq("e1")), attackersTo(b, 1L shl sq("e2"), sq("e5"), Color.WHITE))
    }

    @Test
    fun `isPinned 判定`() {
        val b = board("r1bqkbnr/pp2pppp/2n5/1B2p3/3P4/8/PPP1PPPP/RNBQK1NR b KQkq - 0 3")
        assertTrue(isPinned(b, 0L, sq("c6"), Color.BLACK))
        assertFalse(isPinned(b, 0L, sq("c6"), Color.WHITE))
        assertFalse(isPinned(b, 0L, sq("e5"), Color.BLACK))
        // 王永远不会"被牵制"
        assertFalse(isPinned(b, 0L, sq("e8"), Color.BLACK))
    }

    @Test
    fun `空着 - 轮走方被将军时不能空着`() {
        assertTrue(passPosition(Position.fromFen("4r3/4k3/8/8/8/8/8/4R1K1 b - - 0 1")) == null)
        val p = passPosition(Position.fromFen("6k1/8/8/8/8/8/8/6K1 w - - 0 1"))
        assertTrue(p != null && p.sideToMove == Color.BLACK)
    }
}
