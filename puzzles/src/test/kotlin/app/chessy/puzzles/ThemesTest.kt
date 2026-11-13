package app.chessy.puzzles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun puzzle(
    fen: String = PuzzleSessionTest.FOUR_MOVES.fen,
    moves: List<String> = PuzzleSessionTest.FOUR_MOVES.moves,
    themes: Set<String> = emptySet(),
) = Puzzle("t", fen, moves, 1000, PuzzlePhase.MIDDLEGAME, themes)

class ThemesTest {

    @Test
    fun allKeysHaveChineseNames() {
        val text = checkNotNull(javaClass.getResource("/puzzles/themes.tsv")).readText()
        val keys = text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .drop(1) // 表头
            .map { it.substringBefore('\t') }
            .toList()
        assertEquals(73, keys.size)
        for (k in keys) {
            val info = Themes.info(k)
            assertNotNull(info, "主题 $k 缺中文名")
            assertTrue(info.zh.isNotBlank(), "主题 $k 中文名为空")
            assertTrue(info.en.isNotBlank(), "主题 $k 英文为空")
        }
        assertNull(Themes.info("noSuchTheme"))
    }

    @Test
    fun shownDropsMetaTagsKeepsOrder() {
        val p = puzzle(
            themes = linkedSetOf("mateIn2", "short", "fork", "crushing", "master", "oneMove"),
        )
        assertEquals(listOf("mateIn2", "fork"), Themes.shown(p).map { it.key })
        // 全是元标签 → 空表
        assertEquals(emptyList(), Themes.shown(puzzle(themes = setOf("long", "endgame"))))
        // 未知键也跳过
        assertEquals(listOf("fork"), Themes.shown(puzzle(themes = setOf("weird", "fork"))).map { it.key })
    }

    @Test
    fun goalBranches() {
        // FOUR_MOVES：黑先走 g8f6 → 解题方是白
        assertEquals("白先 · 找出一步杀", Themes.goal(puzzle(themes = setOf("mateIn1"))))
        assertEquals("白先 · 找出两步杀", Themes.goal(puzzle(themes = setOf("mateIn2"))))
        assertEquals("白先 · 找出三步杀", Themes.goal(puzzle(themes = setOf("mateIn3"))))
        assertEquals("白先 · 找出将杀", Themes.goal(puzzle(themes = setOf("mate"))))
        assertEquals("白先 · 找出将杀", Themes.goal(puzzle(themes = setOf("mateIn4"))))
        assertEquals("白先 · 找出将杀", Themes.goal(puzzle(themes = setOf("mateIn5"))))
        assertEquals("白先 · 找出赢的走法", Themes.goal(puzzle(themes = setOf("crushing"))))
        assertEquals("白先 · 找出赢的走法", Themes.goal(puzzle(themes = setOf("advantage"))))
        assertEquals("白先 · 找出保住局面的走法", Themes.goal(puzzle(themes = setOf("equality"))))
        assertEquals("白先 · 找出最好的一步", Themes.goal(puzzle(themes = setOf("fork"))))
        assertEquals("白先 · 找出最好的一步", Themes.goal(puzzle()))
        // mateIn2 比 crushing 优先（杀主题优先）
        assertEquals("白先 · 找出两步杀", Themes.goal(puzzle(themes = setOf("mateIn2", "crushing"))))
        // BLACK_SOLVER：白先走 a4a5 → 解题方是黑
        val black = PuzzleSessionTest.BLACK_SOLVER
        assertEquals(
            "黑先 · 找出一步杀",
            Themes.goal(puzzle(fen = black.fen, moves = black.moves, themes = setOf("mateIn1"))),
        )
    }

    @Test
    fun categoriesFixedTable() {
        for (phase in PuzzlePhase.entries) {
            val cats = Themes.categories(phase)
            assertTrue(cats.isNotEmpty(), "$phase 应至少有一个分类")
            assertEquals("混合", cats[0].zh)
            assertEquals("mix", cats[0].en)
            assertTrue(cats[0].themes.isEmpty(), "$phase 第一个分类应是混合")
        }
        assertEquals(listOf("open-mix"), Themes.categories(PuzzlePhase.OPENING).map { it.key })
        assertEquals(14, Themes.categories(PuzzlePhase.MIDDLEGAME).size)
        assertEquals(8, Themes.categories(PuzzlePhase.ENDGAME).size)
        // key 唯一
        val keys = PuzzlePhase.entries.flatMap { Themes.categories(it) }.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals("双击", Themes.category("mid-fork")!!.zh)
        assertEquals(PuzzlePhase.ENDGAME, Themes.category("end-rook")!!.phase)
        assertEquals(setOf("bishopEndgame", "knightEndgame"), Themes.category("end-minor")!!.themes)
        assertNull(Themes.category("no-such"))
    }

    @Test
    fun openingFamilyZh() {
        assertEquals("意大利开局", Themes.openingFamilyZh("Italian_Game"))
        assertEquals("西西里防御", Themes.openingFamilyZh("Sicilian_Defense"))
        // 局面表里没有"大类本身"条目的大类，走 families 表回退
        assertEquals("科勒体系", Themes.openingFamilyZh("Colle_System"))
        // 查不到的把下划线换成空格返回英文
        assertEquals("No Such", Themes.openingFamilyZh("No_Such"))
    }

    @Test
    fun openingFamilyZh_lichessTagsWithoutApostrophes() {
        assertEquals("后兵开局", Themes.openingFamilyZh("Queens_Pawn_Game"))
        assertEquals("王翼弃兵接受", Themes.openingFamilyZh("Kings_Gambit_Accepted"))
        assertEquals("俄罗斯防御（彼得罗夫防御）", Themes.openingFamilyZh("Russian_Game"))
    }
}
