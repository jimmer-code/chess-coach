package app.chessy.maia

import kotlin.math.abs
import kotlin.math.ln
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MaiaSamplingTest {

    private fun result(vararg probs: Pair<String, Double>) = MaiaResult(
        moves = probs.map { MaiaMove(it.first, it.second.toFloat()) }.sortedByDescending { it.prob },
        win = 0.5f, draw = 0.1f, loss = 0.4f,
    )

    @Test
    fun `temperature zero always returns argmax`() {
        val r = result("a" to 0.5, "b" to 0.3, "c" to 0.2)
        repeat(100) {
            assertEquals("a", MaiaSampling.sample(r, 0f, 1f, Random(it)))
        }
    }

    @Test
    fun `sampling frequencies match probabilities at temperature one`() {
        val r = result("a" to 0.5, "b" to 0.3, "c" to 0.2)
        val rng = Random(42)
        val counts = mutableMapOf("a" to 0, "b" to 0, "c" to 0)
        repeat(10_000) { val s = MaiaSampling.sample(r, 1f, 1f, rng); counts[s] = counts.getValue(s) + 1 }
        assertTrue(abs(counts.getValue("a") / 10_000.0 - 0.5) < 0.03, counts.toString())
        assertTrue(abs(counts.getValue("b") / 10_000.0 - 0.3) < 0.03, counts.toString())
        assertTrue(abs(counts.getValue("c") / 10_000.0 - 0.2) < 0.03, counts.toString())
    }

    @Test
    fun `lower temperature concentrates on top move`() {
        val r = result("a" to 0.5, "b" to 0.3, "c" to 0.2)
        val rng = Random(7)
        val counts = mutableMapOf("a" to 0, "b" to 0, "c" to 0)
        repeat(10_000) { val s = MaiaSampling.sample(r, 0.3f, 1f, rng); counts[s] = counts.getValue(s) + 1 }
        // T=0.3 时 p_a ∝ 0.5^(1/0.3) ≈ 0.84
        assertTrue(counts.getValue("a") / 10_000.0 > 0.75, counts.toString())
    }

    @Test
    fun `top-p truncates tail exactly like the reference`() {
        val r = result("a" to 0.5, "b" to 0.3, "c" to 0.2)
        val rng = Random(1)
        // 0.5 之后 +0.3 = 0.8 > 0.6 → 只剩 a
        repeat(200) {
            assertEquals("a", MaiaSampling.sample(r, 1f, 0.6f, rng))
        }
        // +0.3 → 0.8 ≤ 0.85 留 b；+0.2 → 1.0 > 0.85 不留 c
        repeat(200) {
            assertTrue(MaiaSampling.sample(r, 1f, 0.85f, rng) in setOf("a", "b"))
        }
        // top1 本身 > topP 也仍然保留
        val sharp = result("a" to 0.95, "b" to 0.05)
        repeat(200) {
            assertEquals("a", MaiaSampling.sample(sharp, 1f, 0.5f, rng))
        }
    }

    @Test
    fun `entropy matches minus sum p ln p`() {
        val r = result("a" to 0.5, "b" to 0.25, "c" to 0.25)
        val expected = -(0.5 * ln(0.5) + 2 * 0.25 * ln(0.25)).toFloat()
        assertEquals(expected, MaiaSampling.entropy(r), 1e-6f)
        val uniform2 = result("a" to 0.5, "b" to 0.5)
        assertEquals(ln(2.0).toFloat(), MaiaSampling.entropy(uniform2), 1e-6f)
    }
}
