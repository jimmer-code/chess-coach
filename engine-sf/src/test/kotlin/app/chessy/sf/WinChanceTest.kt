package app.chessy.sf

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WinChanceTest {

    private fun assertNear(expected: Double, actual: Double, tolerance: Double = 1e-4) {
        assertTrue(
            abs(expected - actual) <= tolerance,
            "期望 $expected，实际 $actual",
        )
    }

    @Test
    fun `均势是五成`() {
        assertNear(0.5, WinChance.fromCp(0))
    }

    @Test
    fun `Lichess 公式的已知点`() {
        // 50 + 50 * (2 / (1 + e^(-0.00368208 * cp)) - 1) 的百分比换算成 0..1
        assertNear(0.5910259, WinChance.fromCp(100), 1e-6)
        assertNear(0.4089741, WinChance.fromCp(-100), 1e-6)
        assertNear(0.7511255, WinChance.fromCp(300), 1e-6)
    }

    @Test
    fun `正负对称`() {
        listOf(1, 10, 50, 250, 800, 1500).forEach { cp ->
            assertNear(1.0, WinChance.fromCp(cp) + WinChance.fromCp(-cp), 1e-9)
        }
    }

    @Test
    fun `结果永远在 0 到 1 之间`() {
        listOf(-100000, -2000, -3, 0, 3, 2000, 100000).forEach { cp ->
            val p = WinChance.fromCp(cp)
            assertTrue(p in 0.0..1.0, "cp=$cp 得到了 $p")
        }
    }

    @Test
    fun `mate 分取两端`() {
        val mateForUs = SfLine(moves = listOf("h7h8"), scoreCp = null, mateIn = 1, depth = 20)
        val mateForThem = SfLine(moves = listOf("h7h8", "g6g7"), scoreCp = null, mateIn = -1, depth = 20)
        assertEquals(1.0, WinChance.fromLine(mateForUs))
        assertEquals(0.0, WinChance.fromLine(mateForThem))
        // 无论几步杀，都是一个方向上的确定结果
        assertEquals(1.0, WinChance.fromLine(mateForUs.copy(mateIn = 12, depth = 30)))
        assertEquals(0.0, WinChance.fromLine(mateForThem.copy(mateIn = -12, depth = 30)))
    }

    @Test
    fun `有 cp 时用 cp，没有分数时按均势`() {
        val cpLine = SfLine(moves = listOf("e2e4"), scoreCp = 100, mateIn = null, depth = 20)
        assertNear(0.5910259, WinChance.fromLine(cpLine), 1e-6)

        val noScore = SfLine(moves = listOf("e2e4"), scoreCp = null, mateIn = null, depth = 20)
        assertEquals(0.5, WinChance.fromLine(noScore))
    }

    @Test
    fun `mate 优先于 cp`() {
        val line = SfLine(moves = listOf("h7h8"), scoreCp = -900, mateIn = 2, depth = 20)
        assertEquals(1.0, WinChance.fromLine(line))
    }
}
