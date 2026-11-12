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

/** 对局存档（纯 Kotlin，和 Room 实体解耦，方便测试用内存实现）。 */
data class StoredGame(
    val id: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val config: NewGameConfig,
    val humanColor: Color,
    val opponent: OpponentProfile,
    /** 这局电脑的性格（隐藏字段，不进界面）。 */
    val personality: Personality,
    val moves: List<MoveRecord>,
    val result: GameResult,
    val endReason: EndReason,
    val rated: Boolean,
    val ratingDelta: Int,
    val ratingBefore: Int,
    val undoCount: Int,
    /** 上次提和时的半回合下标，-1 表示本局还没提过。 */
    val lastDrawOfferPly: Int,
    val abandoned: Boolean,
)

/**
 * 存档与战绩存取。实现：RoomGameStore（生产）、内存假实现（测试）。
 * 所有方法都是 suspend，由调用方决定调度（控制器在 IO 线程调）。
 */
interface GameStore {
    /** 当前等级分；没有记录时返回初始值。 */
    suspend fun rating(): PlayerRating

    /** 一局计分结束：rating = max(400, rating + delta)，games += 1。返回更新后的值。 */
    suspend fun applyGameResult(delta: Int): PlayerRating

    /** 结束后悔棋退分：rating 还原成 [ratingBefore]，games -= 1。返回更新后的值。 */
    suspend fun revertGameResult(ratingBefore: Int): PlayerRating

    suspend fun saveGame(game: StoredGame)

    /** 最近一局未结束且未放弃的对局。 */
    suspend fun latestActiveGame(): StoredGame?

    /** 最近碰过的一局的对手名字（新局取名不重名用），没有记录时为 null。 */
    suspend fun lastOpponentName(): String?

    /** 把除 [exceptId] 外未结束的旧局标成放弃。 */
    suspend fun abandonOtherActiveGames(exceptId: Long)

    /** 最近几局电脑开局记录（局面键 → 着法），按写入顺序。 */
    suspend fun openingRecords(): List<Pair<String, String>>

    /** 追加开局记录并只保留最近 20 条（5 局 × 4 步）。 */
    suspend fun appendOpeningRecords(records: List<Pair<String, String>>)
}
