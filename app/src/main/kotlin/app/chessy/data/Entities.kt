package app.chessy.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 对局表。着法列表序列化成 JSON 存 movesJson（元素见 [StoredMove]），
 * 配置和对手资料拍平成列，避免给契约类加序列化注解。
 */
@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey val id: Long,
    val createdAt: Long,
    val updatedAt: Long,
    // NewGameConfig 拍平
    val opponentElo: Int,
    val adaptive: Boolean,
    val sideChoice: String,         // SideChoice.name
    val assist: String,             // AssistLevel.name
    /** 这局电脑的性格（每局随机，只对局逻辑用，恢复时沿用；不给界面）。 */
    val personality: String,        // engine.Personality.name
    // OpponentProfile 拍平
    val oppName: String,
    val oppEloShown: Int,
    val oppSubtitle: String,
    val oppAvatar: String?,
    val humanColor: String,         // Color.name
    /** List<StoredMove> 的 JSON。 */
    val movesJson: String,
    val result: String,             // GameResult.name
    val endReason: String,          // EndReason.name
    /** 本局是否已计分。 */
    val rated: Boolean,
    /** 本局给玩家带来的分数变化（计分后退分用），未计分为 0。 */
    val ratingDelta: Int,
    /** 计分前的玩家分数（退分精确还原用），未计分为 -1。 */
    val ratingBefore: Int,
    val undoCount: Int,
    /** 上次提和时的半回合下标（提和冷却跨存档恢复用），没有过为 -1。 */
    val lastDrawOfferPly: Int,
    /** 未结束就开新局时被标成放弃（不计分）。 */
    val abandoned: Boolean,
)

/** 玩家等级分，单行（id 固定 1）。 */
@Entity(tableName = "player_rating")
data class RatingEntity(
    @PrimaryKey val id: Int = 1,
    val rating: Int,
    val games: Int,
)

/**
 * 电脑开局记录（防重复用）：每局结束时把电脑前 4 步的（局面键 → 着法）追加进来，
 * 只保留最近 5 局（每局最多 4 条，共 20 条）。
 */
@Entity(tableName = "opening_records")
data class OpeningRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val positionKey: String,
    val uci: String,
    val createdAt: Long,
)
