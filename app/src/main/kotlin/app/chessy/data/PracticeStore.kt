package app.chessy.data

import app.chessy.puzzles.Puzzle
import app.chessy.puzzles.PuzzlePhase

/** 题目分和已计分的题数（练习模式，和对局分分开）。 */
data class PuzzleStats(val rating: Int, val ratedCount: Int)

/** 一道题第一次做的结果（同 id 不重复记）。 */
data class PuzzleAttempt(
    val puzzleId: String,
    val phase: PuzzlePhase,
    /** 这道题自己的主题键，分类统计"做对过几道"用。 */
    val themes: Set<String>,
    /** 开局大类（opening 第一个 tag）；非开局题 null。 */
    val family: String?,
    val solved: Boolean,
    val rated: Boolean,
    val at: Long,
    /** 本地日期 yyyy-MM-dd。 */
    val day: String,
)

/** 错题本一项：[puzzle] 是完整题数据（复盘题不在题库里也能复习）。 */
data class ReviewItem(
    val puzzle: Puzzle,
    /** ReviewSchedule.INTERVAL_DAYS 的下标，0..3。 */
    val stage: Int,
    /** 到期时间（epoch 毫秒）。 */
    val dueAt: Long,
)

/** 每日 10 题（当天固定）。 */
data class DailySet(
    /** 本地日期 yyyy-MM-dd。 */
    val date: String,
    val ids: List<String>,
    val doneCount: Int,
)

/**
 * 练习模式的存档（纯 Kotlin，和 Room 实体解耦，方便测试用内存实现）。
 * 实现：RoomPracticeStore（生产）、内存假实现（测试）。方法都是 suspend，由调用方决定调度。
 */
interface PracticeStore {
    /** 当前题目分；没有记录时按 player_rating（没有对局分则 800）初始化并落库。 */
    suspend fun skill(): PuzzleStats

    suspend fun saveSkill(s: PuzzleStats)

    /** 全部做题记录（排除做过的题、首页统计用；量小，全量读）。 */
    suspend fun attempts(): List<PuzzleAttempt>

    /** 记一道题第一次做的结果；同 id 已有时不改写。 */
    suspend fun recordAttempt(a: PuzzleAttempt)

    /** 错题本全部项（量小，全量读；到期判断由调用方做）。 */
    suspend fun reviews(): List<ReviewItem>

    suspend fun upsertReview(item: ReviewItem)

    suspend fun deleteReview(puzzleId: String)

    suspend fun dailySet(date: String): DailySet?

    suspend fun saveDailySet(set: DailySet)
}
