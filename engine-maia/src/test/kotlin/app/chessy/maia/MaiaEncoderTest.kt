package app.chessy.maia

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MaiaEncoderTest {

    private fun loadCases() = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader!!.getResource("maia_encoder_cases.json")) {
            "缺少 maia_encoder_cases.json，先运行 tools/gen_golden.py"
        }.readText(),
    ).jsonObject["cases"]!!.jsonArray

    @Test
    fun `history tensor element-wise matches Python encoder`() {
        for (case in loadCases()) {
            val obj = case.jsonObject
            val id = obj["id"]!!.jsonPrimitive.content
            val history = obj["history"]!!.jsonArray.map { it.jsonPrimitive.content }
            val expected96 = obj["tensor96"]!!.jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
            val expected12 = obj["tokens12"]!!.jsonArray.map { it.jsonPrimitive.float }.toFloatArray()

            assertContentEquals(expected12, MaiaEncoder.tokenize(history.last()),
                "tokens12 不一致: $id")
            assertContentEquals(expected96, MaiaEncoder.encodeHistory(history),
                "tensor96 不一致: $id")
        }
    }

    @Test
    fun `startpos tokenization places pieces on expected channels`() {
        val t = MaiaEncoder.tokenize("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        assertEquals(1f, t[4 * 12 + 5])          // e1 白王 → 通道 5
        assertEquals(1f, t[60 * 12 + 11])        // e8 黑王 → 通道 11
        assertEquals(1f, t[8 * 12 + 0])          // a2 白兵 → 通道 0
        assertEquals(1f, t[48 * 12 + 6])         // a7 黑兵 → 通道 6
        assertEquals(1f, t[1 * 12 + 1])          // b1 白马 → 通道 1
        assertEquals(1f, t[62 * 12 + 7])         // g8 黑马 → 通道 7
        assertEquals(32f, t.sum())               // 32 个棋子
    }

    @Test
    fun `black to move tokenizes mirrored so stm pieces are channels 0-5`() {
        // 黑方轮走：e8 黑王在模型视角落在 e1（通道 5 = 轮走方的王）
        val t = MaiaEncoder.tokenize("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR b KQkq - 0 1")
        assertEquals(1f, t[4 * 12 + 5])          // 黑王（轮走方）→ 模型 e1 通道 5
        assertEquals(1f, t[60 * 12 + 11])        // 白王（对方）→ 模型 e8 通道 11
        assertEquals(1f, t[8 * 12 + 0])          // 黑兵（翻转后在第 2 排）→ 通道 0
        assertEquals(1f, t[48 * 12 + 6])         // 白兵 → 通道 6
        assertEquals(32f, t.sum())
    }

    @Test
    fun `history shorter than 8 pads with oldest frame in front`() {
        val h = MaiaEncoder.encodeHistory(listOf(STARTPOS, AFTER_E4))
        val f0 = MaiaEncoder.tokenize(STARTPOS)
        val f1 = MaiaEncoder.tokenize(AFTER_E4)
        // 前 6 帧 = f0（最旧帧重复），第 7 帧 = f0，第 8 帧 = f1
        for (frame in 0 until 8) {
            val expected = if (frame < 7) f0 else f1
            for (sq in 0 until 64) {
                for (c in 0 until 12) {
                    assertEquals(expected[sq * 12 + c], h[sq * 96 + frame * 12 + c],
                        "frame=$frame sq=$sq c=$c")
                }
            }
        }
    }

    @Test
    fun `history longer than 8 keeps the newest 8 frames`() {
        val fens = listOf(STARTPOS, AFTER_E4, AFTER_E4E5, STARTPOS, AFTER_E4,
            AFTER_E4E5, STARTPOS, AFTER_E4, AFTER_E4E5)
        val h = MaiaEncoder.encodeHistory(fens)
        val last = MaiaEncoder.tokenize(AFTER_E4E5)
        for (sq in 0 until 64) {
            for (c in 0 until 12) {
                assertEquals(last[sq * 12 + c], h[sq * 96 + 7 * 12 + c], "最后一帧应是当前局面")
            }
        }
    }

    @Test
    fun `mirrorMove flips ranks keeps file and promotion`() {
        assertEquals("e7e5", MaiaEncoder.mirrorMove("e2e4"))
        assertEquals("e2e4", MaiaEncoder.mirrorMove("e7e5"))
        assertEquals("a2a1q", MaiaEncoder.mirrorMove("a7a8q"))
        assertEquals("h7h8n", MaiaEncoder.mirrorMove("h2h1n"))
        assertEquals("e8g8", MaiaEncoder.mirrorMove("e1g1"))
    }

    @Test
    fun `model vocabulary index round-trips for all 4352 moves`() {
        for (i in 0 until MaiaEncoder.MOVE_VOCAB) {
            assertEquals(i, MaiaEncoder.modelIndex(MaiaEncoder.modelMove(i)), "i=$i")
        }
        assertEquals(12 * 64 + 28, MaiaEncoder.modelIndex("e2e4"))
        assertEquals(4096 + 4 * 32 + 4 * 4 + 0, MaiaEncoder.modelIndex("e7e8q"))
        assertEquals(4096 + 4 * 32 + 4 * 4 + 3, MaiaEncoder.modelIndex("e7e8n"))
        assertEquals(4096, MaiaEncoder.modelIndex("a7a8q"))
        assertEquals(4351, MaiaEncoder.modelIndex("h7h8n"))
    }

    @Test
    fun `black legal promotion maps to model promo slot`() {
        // 黑方升变 a2a1q → 镜像成 a7a8q → 升变词表
        assertEquals(4096, MaiaEncoder.moveIndex("a2a1q", whiteToMove = false))
        assertEquals(4096 + 7 * 32 + 7 * 4 + 0, MaiaEncoder.moveIndex("h2h1q", whiteToMove = false))
        assertEquals("h2h1q", MaiaEncoder.indexToMove(4096 + 7 * 32 + 7 * 4, whiteToMove = false))
        assertFailsWith<IllegalArgumentException> { MaiaEncoder.modelIndex("a7a8x") }
    }

    @Test
    fun `policy decode normalizes over legal moves only`() {
        // 词表上只给 e2e4 一个正分、其余负分：合法集只含 e2e4/d2d4 时 e2e4 概率 ≈1
        val logits = FloatArray(MaiaEncoder.MOVE_VOCAB) { -30f }
        logits[MaiaEncoder.moveIndex("e2e4", true)] = 5f
        logits[MaiaEncoder.moveIndex("d2d4", true)] = 4f
        logits[MaiaEncoder.moveIndex("a7a8q", true)] = 100f  // 非法着法的高分必须被排除
        val moves = MaiaDecoder.decodePolicy(logits, listOf("e2e4", "d2d4"), whiteToMove = true)
        assertEquals("e2e4", moves[0].uci)
        assertEquals(2, moves.size)
        assertEquals(1f, moves.sumOf { it.prob.toDouble() }.toFloat(), 1e-6f)
        assertTrue(moves[0].prob > 0.7f)
    }

    @Test
    fun `wdl decode reorders loss draw win`() {
        // logits [L,D,W] = [10,0,0] → 全押 loss
        val (win, draw, loss) = MaiaDecoder.decodeWdl(floatArrayOf(10f, 0f, 0f))
        assertTrue(loss > 0.99f && win < 0.01f && draw < 0.01f)
        val (w2, d2, l2) = MaiaDecoder.decodeWdl(floatArrayOf(0f, 0f, 10f))
        assertTrue(w2 > 0.99f && l2 < 0.01f)
    }

    private companion object {
        const val STARTPOS = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        const val AFTER_E4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"
        const val AFTER_E4E5 = "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2"
    }
}
