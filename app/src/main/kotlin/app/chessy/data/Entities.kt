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

/** 题目分（练习模式，和对局分分开），单行（id 固定 1）。首次读时用 player_rating 初始化。 */
@Entity(tableName = "puzzle_rating")
data class PuzzleRatingEntity(
    @PrimaryKey val id: Int = 1,
    val rating: Int,
    /** 已计分的题数（< 20 时 K=40 定级中）。 */
    val ratedCount: Int,
)

/**
 * 做题记录：每道题**第一次做**的结果（puzzleId 主键，重复做不覆盖）。
 * 用来排除做过的题、统计"做对过几道"和"今天做了几道"。
 */
@Entity(tableName = "puzzle_attempts")
data class PuzzleAttemptEntity(
    @PrimaryKey val puzzleId: String,
    val phase: Int,                 // PuzzlePhase.ordinal
    /** 这道题自己的主题键（空格分隔），分类统计"做对过几道"用。 */
    val themes: String,
    /** 开局大类（opening 的第一个 tag）；非开局题为 null。 */
    val family: String?,
    val solved: Boolean,
    /** 这次做题是否计了题目分。 */
    val rated: Boolean,
    val at: Long,
    /** 本地日期 yyyy-MM-dd，"今天做了几道"按它统计。 */
    val day: String,
)

/**
 * 错题本一项：带整道题的数据（fen/moves/rating/phase/themes），
 * 这样⑥复盘题（不在题库里）以后也能放进来复习。
 */
@Entity(tableName = "review_items")
data class ReviewItemEntity(
    @PrimaryKey val puzzleId: String,
    /** ReviewSchedule.INTERVAL_DAYS 的下标，0..3。 */
    val stage: Int,
    /** 到期时间（epoch 毫秒）。 */
    val dueAt: Long,
    val fen: String,
    /** UCI，空格分隔；第一步是对方的。 */
    val moves: String,
    val rating: Int,
    val phase: Int,
    /** 主题键，空格分隔。 */
    val themes: String,
    /** OpeningTags，空格分隔；没有时为 null。 */
    val opening: String?,
)

/** 每日 10 题：按本地日期固定当天的题目 id 和完成数。 */
@Entity(tableName = "daily_sets")
data class DailySetEntity(
    /** 本地日期 yyyy-MM-dd。 */
    @PrimaryKey val date: String,
    /** 当天的题目 id，空格分隔（开局 2、中局 5、残局 3）。 */
    val ids: String,
    /** 已完成数（0..ids 数量）；做完一道 +1。 */
    val doneCount: Int,
)

/** 开局路线训练进度，一条路线一个主键。 */
@Entity(tableName = "opening_drills")
data class OpeningDrillEntity(
    @PrimaryKey val routeId: String,
    val stage: Int,
    val dueAt: Long,
    val runs: Int,
    val cleanRuns: Int,
    val lastAt: Long,
    val mastered: Boolean,
)
