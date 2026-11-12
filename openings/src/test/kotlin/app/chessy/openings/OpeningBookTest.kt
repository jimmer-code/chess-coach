package app.chessy.openings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpeningBookTest {

    // 1.e4 e5 2.Nf3 Nc6 3.Bc4 Nf6 4.Ng5 d5 5.exd5 Nxd5 6.Nxf7 Kxf7 7.Qf3+
    // 第 0 项是初始局面，之后每走一步追加一个局面键（与 :core-chess 约定一致）。
    private val friedLiverLine = listOf(
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -",
        "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq -",
        "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -",
        "rnbqkbnr/pppp1ppp/8/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq -",
        "r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq -",
        "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -",
        "r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq -",
        "r1bqkb1r/pppp1ppp/2n2n2/4p1N1/2B1P3/8/PPPP1PPP/RNBQK2R b KQkq -",
        "r1bqkb1r/ppp2ppp/2n2n2/3pp1N1/2B1P3/8/PPPP1PPP/RNBQK2R w KQkq -",
        "r1bqkb1r/ppp2ppp/2n2n2/3Pp1N1/2B5/8/PPPP1PPP/RNBQK2R b KQkq -",
        "r1bqkb1r/ppp2ppp/2n5/3np1N1/2B5/8/PPPP1PPP/RNBQK2R w KQkq -",
        "r1bqkb1r/ppp2Npp/2n5/3np3/2B5/8/PPPP1PPP/RNBQK2R b KQkq -",
        "r1bq1b1r/ppp2kpp/2n5/3np3/2B5/8/PPPP1PPP/RNBQK2R w KQ -",
        "r1bq1b1r/ppp2kpp/2n5/3np3/2B5/5Q2/PPPP1PPP/RNB1K2R b KQ -",
    )

    // 1.e4 e5 2.Bc4 Nc6 3.Nf3，与上面前 6 个局面中的最后一个完全同一局面（移形换位）。
    private val transposedItalian = listOf(
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -",
        "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq -",
        "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -",
        "rnbqkbnr/pppp1ppp/8/4p3/2B1P3/8/PPPP1PPP/RNBQK1NR b KQkq -",
        "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/8/PPPP1PPP/RNBQK1NR w KQkq -",
        "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -",
    )

    // 西西里纳伊多夫走到英国式攻击后再 f3，没有专门的思路卡，只能退回大类的卡。
    private val sicilianEnglishAttack = "rnbqkb1r/1p3ppp/p2ppn2/8/3NP3/2N1BP2/PPP3PP/R2QKB1R b KQkq -"

    // 西西里防御大类本身，用来验证“回退到同大类的卡”。
    private val sicilianDefense = "rnbqkbnr/pp1ppppp/8/2p5/4P3/8/PPPP1PPP/RNBQKBNR w KQkq -"

    // 1.Nh3 之后的阿马尔开局，全库都没有它的思路卡。
    private val amarOpening = "rnbqkbnr/pppppppp/8/8/8/7N/PPPPPPPP/RNBQKB1R b KQkq -"

    @Test
    fun identifyReturnsDeepestNamedPosition() {
        val italian = OpeningBook.identify(friedLiverLine.subList(0, 6))
        assertNotNull(italian)
        assertEquals("Italian Game", italian.first.nameEn)
        assertEquals(5, italian.second)

        val twoKnights = OpeningBook.identify(friedLiverLine.subList(0, 7))
        assertNotNull(twoKnights)
        assertEquals("Italian Game: Two Knights Defense", twoKnights.first.nameEn)
        assertEquals(6, twoKnights.second)

        val friedLiver = OpeningBook.identify(friedLiverLine)
        assertNotNull(friedLiver)
        assertEquals("Italian Game: Two Knights Defense, Fried Liver Attack", friedLiver.first.nameEn)
        assertEquals(11, friedLiver.second)
    }

    @Test
    fun identifySupportsTransposition() {
        val first = OpeningBook.lookup(friedLiverLine[5])
        val second = OpeningBook.lookup(transposedItalian[5])
        assertNotNull(first)
        assertEquals(first, second)
        assertEquals("Italian Game", first.nameEn)

        val identified = OpeningBook.identify(transposedItalian)
        assertNotNull(identified)
        assertEquals("Italian Game", identified.first.nameEn)
        assertEquals(5, identified.second)
    }

    @Test
    fun identifyFindsNameFromNonShortestLine() {
        // 同一个名字有多条 PGN 线路时，非最短线路的终局面也必须识别成这个名字。
        // 这里是 Queen's Gambit Declined: Orthodox Defense, Rubinstein Variation 的最长一条（18 个半回合）。
        val key = "r1bqr1k1/1ppnbppp/p4n2/3p2B1/3P4/2NBPN2/PPQ2PPP/R3K2R w KQ -"
        val info = OpeningBook.lookup(key)
        assertNotNull(info)
        assertEquals(
            "Queen's Gambit Declined: Orthodox Defense, Rubinstein Variation",
            info.nameEn,
        )
        val identified = OpeningBook.identify(listOf(key))
        assertNotNull(identified)
        assertEquals(info, identified.first)
        assertEquals(0, identified.second)
    }

    @Test
    fun identifyKeepsLastNamedPositionAfterLeavingBook() {
        // 6...Kxf7 7.Qf3+ 都不在开局库里，应停在 6.Nxf7 的炸肝攻击。
        val identified = OpeningBook.identify(friedLiverLine)
        assertNotNull(identified)
        assertEquals(11, identified.second)
        assertEquals("Italian Game: Two Knights Defense, Fried Liver Attack", identified.first.nameEn)
    }

    @Test
    fun lookupReturnsNamesAndChineseFields() {
        val italian = OpeningBook.lookup(friedLiverLine[5])
        assertNotNull(italian)
        assertEquals("C50", italian.eco)
        assertEquals("意大利开局", italian.nameZh)
        assertEquals("意大利开局", italian.familyZh)
        assertNull(italian.variationZh)
        assertTrue(italian.hasIdeaCard)

        val friedLiver = OpeningBook.lookup(friedLiverLine[11])
        assertNotNull(friedLiver)
        assertEquals("意大利开局", friedLiver.familyZh)
        assertEquals("双马防御，炸肝攻击", friedLiver.variationZh)
        assertTrue(friedLiver.hasIdeaCard)

        assertNull(OpeningBook.lookup("not-a-position"))
    }

    @Test
    fun ideaCardFallsBackToFamilyCard() {
        val friedLiver = OpeningBook.lookup(friedLiverLine[11])!!
        val card = OpeningBook.ideaCard(friedLiver)
        assertNotNull(card)
        assertTrue(card.summary.isNotBlank())
        assertTrue(card.ideas.size in 2..3)
        assertTrue(card.sources.isNotEmpty())

        val englishAttack = OpeningBook.lookup(sicilianEnglishAttack)
        assertNotNull(englishAttack)
        assertFalse(englishAttack.hasIdeaCard)
        val fallback = OpeningBook.ideaCard(englishAttack)
        assertNotNull(fallback)
        val familyCard = OpeningBook.ideaCard(OpeningBook.lookup(sicilianDefense)!!)
        assertNotNull(familyCard)
        assertEquals(familyCard.summary, fallback.summary)

        val amar = OpeningBook.lookup(amarOpening)
        assertNotNull(amar)
        assertFalse(amar.hasIdeaCard)
        assertNull(OpeningBook.ideaCard(amar))
    }

    @Test
    fun loadIsLazyAndFast() {
        OpeningBook.resetForTests()
        val first = System.nanoTime()
        OpeningBook.load()
        val coldMillis = (System.nanoTime() - first) / 1_000_000.0
        println("OpeningBook 冷加载耗时 ${"%.1f".format(coldMillis)} ms")
        assertTrue(coldMillis < 200.0, "冷加载超过 200ms：$coldMillis ms")

        val second = System.nanoTime()
        OpeningBook.load()
        val warmMillis = (System.nanoTime() - second) / 1_000_000.0
        assertTrue(warmMillis < 5.0, "第二次 load() 不应重复解析：$warmMillis ms")
        assertNotNull(OpeningBook.lookup(friedLiverLine[5]))
    }
}
