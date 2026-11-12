package app.chessy.data

import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.GameResult
import app.chessy.engine.Personality
import app.chessy.game.AssistLevel
import app.chessy.game.MoveRecord
import app.chessy.game.NewGameConfig
import app.chessy.game.OpponentProfile
import app.chessy.game.PlayerRating
import app.chessy.game.SideChoice
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** movesJson 里每步的元素。 */
@Serializable
private data class StoredMove(
    val uci: String,
    val san: String,
    val fenAfter: String,
    val byHuman: Boolean,
    val thinkMs: Long = 0,
)

/** [GameStore] 的 Room 实现。 */
class RoomGameStore(private val db: ChessyDatabase) : GameStore {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun rating(): PlayerRating =
        db.ratingDao().get()?.let { PlayerRating(it.rating, it.games) } ?: PlayerRating()

    override suspend fun applyGameResult(delta: Int): PlayerRating {
        val cur = rating()
        val next = PlayerRating(maxOf(RATING_FLOOR, cur.rating + delta), cur.games + 1)
        db.ratingDao().put(RatingEntity(rating = next.rating, games = next.games))
        return next
    }

    override suspend fun revertGameResult(ratingBefore: Int): PlayerRating {
        val cur = rating()
        val next = PlayerRating(ratingBefore, maxOf(0, cur.games - 1))
        db.ratingDao().put(RatingEntity(rating = next.rating, games = next.games))
        return next
    }

    override suspend fun saveGame(game: StoredGame) = db.gameDao().upsert(game.toEntity())

    override suspend fun latestActiveGame(): StoredGame? = db.gameDao().latestActive()?.toStored()

    override suspend fun lastOpponentName(): String? = db.gameDao().lastOpponentName()

    override suspend fun abandonOtherActiveGames(exceptId: Long) = db.gameDao().abandonOtherActive(exceptId)

    override suspend fun openingRecords(): List<Pair<String, String>> =
        db.openingDao().all().map { it.positionKey to it.uci }

    override suspend fun appendOpeningRecords(records: List<Pair<String, String>>) {
        if (records.isEmpty()) return
        val now = System.currentTimeMillis()
        db.openingDao().insertAll(records.map { (k, u) -> OpeningRecordEntity(positionKey = k, uci = u, createdAt = now) })
        db.openingDao().prune()
    }

    // ---------- 映射 ----------

    private fun StoredGame.toEntity() = GameEntity(
        id = id,
        createdAt = createdAt,
        updatedAt = updatedAt,
        opponentElo = config.opponentElo,
        adaptive = config.adaptive,
        sideChoice = config.side.name,
        assist = config.assist.name,
        personality = personality.name,
        oppName = opponent.name,
        oppEloShown = opponent.elo,
        oppSubtitle = opponent.subtitle,
        oppAvatar = opponent.avatar,
        humanColor = humanColor.name,
        movesJson = json.encodeToString(
            moves.map { StoredMove(it.uci, it.san, it.fenAfter, it.byHuman, it.thinkMs) },
        ),
        result = result.name,
        endReason = endReason.name,
        rated = rated,
        ratingDelta = ratingDelta,
        ratingBefore = ratingBefore,
        undoCount = undoCount,
        lastDrawOfferPly = lastDrawOfferPly,
        abandoned = abandoned,
    )

    private fun GameEntity.toStored() = StoredGame(
        id = id,
        createdAt = createdAt,
        updatedAt = updatedAt,
        config = NewGameConfig(
            opponentElo = opponentElo,
            adaptive = adaptive,
            side = SideChoice.valueOf(sideChoice),
            assist = AssistLevel.valueOf(assist),
        ),
        humanColor = Color.valueOf(humanColor),
        opponent = OpponentProfile(
            name = oppName,
            elo = oppEloShown,
            subtitle = oppSubtitle,
            avatar = oppAvatar,
        ),
        personality = Personality.valueOf(personality),
        moves = json.decodeFromString<List<StoredMove>>(movesJson).map {
            MoveRecord(it.uci, it.san, it.fenAfter, it.byHuman, it.thinkMs)
        },
        result = GameResult.valueOf(result),
        endReason = EndReason.valueOf(endReason),
        rated = rated,
        ratingDelta = ratingDelta,
        ratingBefore = ratingBefore,
        undoCount = undoCount,
        lastDrawOfferPly = lastDrawOfferPly,
        abandoned = abandoned,
    )

    companion object {
        const val RATING_FLOOR = 400
    }
}
