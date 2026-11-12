package app.chessy.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.GameResult
import app.chessy.engine.Personality
import app.chessy.game.MoveRecord
import app.chessy.game.NewGameConfig
import app.chessy.game.OpponentProfile
import app.chessy.game.SideChoice
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Room DAO 增改查 + "继续对局"查询。 */
@RunWith(AndroidJUnit4::class)
class ChessyDatabaseTest {

    private lateinit var db: ChessyDatabase
    private lateinit var store: RoomGameStore

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, ChessyDatabase::class.java).build()
        store = RoomGameStore(db)
    }

    @After
    fun tearDown() = db.close()

    private fun game(id: Long, result: GameResult = GameResult.ONGOING, abandoned: Boolean = false,
                     updatedAt: Long = id): StoredGame = StoredGame(
        id = id, createdAt = id, updatedAt = updatedAt,
        config = NewGameConfig(opponentElo = 1200, side = SideChoice.BLACK),
        humanColor = Color.BLACK,
        opponent = OpponentProfile("老周", 1200, "1200 分 · 初级"),
        personality = Personality.SOLID,
        moves = listOf(
            MoveRecord("e2e4", "e4", "fen1", byHuman = false, thinkMs = 900),
            MoveRecord("e7e5", "e5", "fen2", byHuman = true),
        ),
        result = result, endReason = EndReason.NONE,
        rated = false, ratingDelta = 0, ratingBefore = -1,
        undoCount = 2, lastDrawOfferPly = 3, abandoned = abandoned,
    )

    @Test(timeout = 120_000)
    fun saveAndReadBackRoundTrip() = runBlocking {
        val g = game(1)
        store.saveGame(g)
        val back = store.latestActiveGame()!!
        assertEquals(g, back)
        assertEquals("老周", back.opponent.name)
        assertEquals(Personality.SOLID, back.personality)   // 性格存进记录但不进界面
        assertEquals(2, back.undoCount)
        assertEquals(3, back.lastDrawOfferPly)
        assertEquals(SideChoice.BLACK, back.config.side)
    }

    @Test(timeout = 120_000)
    fun latestActiveSkipsFinishedAndAbandoned() = runBlocking {
        store.saveGame(game(1, result = GameResult.DRAW, updatedAt = 10))
        store.saveGame(game(2, abandoned = true, updatedAt = 20))
        assertNull(store.latestActiveGame())
        store.saveGame(game(3, updatedAt = 5))
        val back = store.latestActiveGame()!!
        assertEquals(3L, back.id)
    }

    @Test(timeout = 120_000)
    fun abandonOthersMarksOnlyOngoing() = runBlocking {
        store.saveGame(game(1))
        store.saveGame(game(2, result = GameResult.WHITE_WINS))
        store.saveGame(game(3))
        store.abandonOtherActiveGames(exceptId = 3)
        assertTrue(db.gameDao().byId(1)!!.abandoned)
        assertTrue(!db.gameDao().byId(2)!!.abandoned)
        assertTrue(!db.gameDao().byId(3)!!.abandoned)
        assertEquals(3L, store.latestActiveGame()!!.id)
    }

    @Test(timeout = 120_000)
    fun lastOpponentNameTracksLatest() = runBlocking {
        assertNull(store.lastOpponentName())
        store.saveGame(game(1, updatedAt = 5))
        store.saveGame(game(2, updatedAt = 9).copy(
            opponent = OpponentProfile("小林", 800, "800 分 · 入门")))
        assertEquals("小林", store.lastOpponentName())
    }

    @Test(timeout = 120_000)
    fun ratingApplyAndRevert() = runBlocking {
        assertEquals(800, store.rating().rating)
        assertEquals(0, store.rating().games)
        assertEquals(826, store.applyGameResult(26).rating)
        assertEquals(1, store.rating().games)
        assertEquals(800, store.revertGameResult(800).rating)
        assertEquals(0, store.rating().games)
        // 下限
        store.applyGameResult(-50)
        assertEquals(750, store.rating().rating)
        store.revertGameResult(400)
        store.applyGameResult(-10)
        assertEquals(400, store.rating().rating)   // 400 下限
    }

    @Test(timeout = 120_000)
    fun openingRecordsAppendedAndPruned() = runBlocking {
        store.appendOpeningRecords(List(22) { "key$it" to "uci$it" })
        val all = store.openingRecords()
        assertEquals(20, all.size)                   // 只留最近 20 条
        assertEquals("key2", all.first().first)
        assertEquals("key21", all.last().first)
    }
}
