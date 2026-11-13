package app.chessy.openings

import app.chessy.core.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpeningTreeTest {
    @Test
    fun italianLineAndSubtree() {
        val tree = OpeningTree.load()
        val target = "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -"
        val line = tree.line(target)
        requireNotNull(line)
        assertEquals(listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"), line.moves)
        assertEquals(Color.WHITE, line.side)
        assertEquals("C50", line.eco)
        val subtree = tree.subtree(line)
        assertTrue(target in subtree.keys)
        assertTrue(subtree.children[target].orEmpty().isNotEmpty())
        val sicilian = "rnbqkbnr/pp1ppppp/8/2p5/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"
        assertTrue(sicilian !in subtree.keys)
    }

    @Test
    fun treeHasMergedPrefixNodes() {
        val tree = OpeningTree.load()
        val italian = tree.line("r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -")
        requireNotNull(italian)
        assertEquals(italian.id, tree.child(
            tree.child(
                tree.child(tree.child(tree.rootKey, "e2e4")!!, "e7e5")!!,
                "g1f3",
            )!!,
            "b8c6",
        )?.let { tree.child(it, "f1c4") })
    }

    @Test
    fun catalogPutsCommonBeginnerOpeningsFirst() {
        val lines = OpeningTree.load().lines()
        assertEquals(80, lines.size)
        // 每条路线都归到某一组（新加思路卡时要同步 OpeningCatalog.GROUPS）
        assertTrue(lines.all { OpeningCatalog.groupOf(it) != null }, lines.filter { OpeningCatalog.groupOf(it) == null }.joinToString { it.familyId })
        assertEquals("Italian Game", lines.first().nameEn)
        assertEquals("主线", lines.first().shortZh)
        assertEquals("London System", lines.first { it.familyId != "italian-game" }.nameEn)
        // 新手推荐都能找到
        val names = lines.map { it.nameEn }.toSet()
        assertTrue(OpeningCatalog.BEGINNER_PICKS.all { it in names }, OpeningCatalog.BEGINNER_PICKS.filterNot { it in names }.joinToString())
        // 组内短的在前：西西里第一条是 1.e4 c5
        assertEquals(2, lines.first { it.familyId == "sicilian-defense" }.moves.size)
        assertEquals("双马防御，炸肝攻击", lines.first { it.nameEn.endsWith("Fried Liver Attack") }.shortZh)
    }
}
