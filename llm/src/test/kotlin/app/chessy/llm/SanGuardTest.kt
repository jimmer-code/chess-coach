package app.chessy.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SanGuardTest {

    private val startSquares = setOf(
        "a1", "b1", "c1", "d1", "e1", "f1", "g1", "h1",
        "a2", "b2", "c2", "d2", "e2", "f2", "g2", "h2",
        "a7", "b7", "c7", "d7", "e7", "f7", "g7", "h7",
        "a8", "b8", "c8", "d8", "e8", "f8", "g8", "h8",
    )

    @Test
    fun pieceMoves() {
        assertEquals(listOf("Nf3"), SanGuard.sanTokens("先走 Nf3，把马放出来。"))
        assertEquals(listOf("Nbd7"), SanGuard.sanTokens("它走 Nbd7 保护兵。"))
        assertEquals(listOf("R1e2"), SanGuard.sanTokens("车走到 R1e2。"))
        assertEquals(listOf("Qh4xe1"), SanGuard.sanTokens("后走 Qh4xe1 吃车。"))
    }

    @Test
    fun captures() {
        assertEquals(listOf("exd5"), SanGuard.sanTokens("用兵 exd5。"))
        assertEquals(listOf("Bxf7+"), SanGuard.sanTokens("这步 Bxf7+ 将军。"))
    }

    @Test
    fun castling() {
        assertEquals(listOf("O-O"), SanGuard.sanTokens("短易位 O-O 之后王更安全。"))
        assertEquals(listOf("O-O-O"), SanGuard.sanTokens("长易位 O-O-O 也行。"))
        assertEquals(listOf("0-0"), SanGuard.sanTokens("写成数字的 0-0 也算易位。"))
        assertTrue(SanGuard.isClean("走 0-0。", setOf("O-O"), emptySet()))
        assertTrue(SanGuard.isClean("走 O-O+。", setOf("O-O"), emptySet()))
        assertTrue(SanGuard.isClean("走 0-0-0。", setOf("O-O-O"), emptySet()))
    }

    @Test
    fun promotions() {
        assertEquals(listOf("e8=Q"), SanGuard.sanTokens("升变成 e8=Q。"))
        assertEquals(listOf("exd8=N+"), SanGuard.sanTokens("exd8=N+ 顺便将军。"))
        assertTrue(SanGuard.isClean("走 e8=Q。", setOf("e8=Q"), emptySet()))
    }

    @Test
    fun checksAndAnnotations() {
        assertEquals(listOf("Qxf7#"), SanGuard.sanTokens("Qxf7# 是将杀。"))
        assertTrue(SanGuard.isClean("Qxf7# 是将杀。", setOf("Qxf7"), emptySet()))

        assertEquals(listOf("Nf3!?"), SanGuard.sanTokens("Nf3!? 是好棋。"))
        assertTrue(SanGuard.isClean("Nf3!? 是好棋。", setOf("Nf3"), emptySet()))

        assertEquals(listOf("d5+"), SanGuard.sanTokens("d5+ 会将军。"))
        assertTrue(SanGuard.squareTokens("d5+ 会将军。").isEmpty())
    }

    @Test
    fun asciiNeighboursRejectTheToken() {
        assertTrue(SanGuard.sanTokens("ANf3x").isEmpty())
        assertTrue(SanGuard.sanTokens("xNf3").isEmpty())
        assertTrue(SanGuard.sanTokens("Nf3a").isEmpty())
        assertTrue(SanGuard.sanTokens("e4e5").isEmpty())
    }

    @Test
    fun chineseNeighbourIsNotAdjacency() {
        assertEquals(listOf("Nf3"), SanGuard.sanTokens("白方的Nf3不错"))
        assertEquals(listOf("Nf3"), SanGuard.sanTokens("（Nf3）"))
        assertEquals(listOf("Nf3"), SanGuard.sanTokens("先走Nf3，然后出象。"))
    }

    @Test
    fun bareSquaresAreNotMoves() {
        assertTrue(SanGuard.sanTokens("e4 是个好格子。").isEmpty())
        assertEquals(listOf("e4"), SanGuard.squareTokens("e4 是个好格子。"))
        assertEquals(listOf("f7"), SanGuard.squareTokens("f7 是弱点。"))
        assertTrue(SanGuard.sanTokens("f7").isEmpty())
    }

    @Test
    fun squaresInsideSanAreNotCountedSeparately() {
        assertTrue(SanGuard.squareTokens("Nf3 控制 e5。").let { it == listOf("e5") }, "只应有 e5")
        assertTrue(SanGuard.squareTokens("走 e8=Q。").isEmpty())
        assertTrue(SanGuard.squareTokens("走 Qh4xe1。").isEmpty())
        assertTrue(SanGuard.squareTokens("走 exd5。").isEmpty())
        assertTrue(SanGuard.squareTokens("走 Bb5。").isEmpty())
    }

    @Test
    fun multipleTokens() {
        assertEquals(listOf("Nf3", "Nc6", "Bb5"), SanGuard.sanTokens("主要变化是 Nf3 Nc6 Bb5。"))
    }

    @Test
    fun cleanTextPasses() {
        assertTrue(
            SanGuard.isClean(
                "Nf3 能控制中心，你的马到了 f3。",
                setOf("Nf3", "Nc6", "Bb5"),
                startSquares + setOf("f3", "e5", "d4"),
            ),
        )
    }

    @Test
    fun unknownMoveIsRejected() {
        assertFalse(SanGuard.isClean("你该走 Qh5。", setOf("Nf3"), startSquares))
    }

    @Test
    fun unknownSquareIsRejected() {
        assertFalse(SanGuard.isClean("把兵推到 c5。", setOf("Nf3"), startSquares))
        assertTrue(SanGuard.isClean("把兵推到 d4。", setOf("Nf3"), startSquares + "d4"))
    }

    @Test
    fun emptyTextIsClean() {
        assertTrue(SanGuard.isClean("", emptySet(), emptySet()))
    }
}
