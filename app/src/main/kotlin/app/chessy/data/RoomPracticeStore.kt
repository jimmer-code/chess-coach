package app.chessy.data

import app.chessy.puzzles.Puzzle
import app.chessy.puzzles.PuzzlePhase

/** [PracticeStore] 的 Room 实现。 */
class RoomPracticeStore(private val db: ChessyDatabase) : PracticeStore {

    override suspend fun skill(): PuzzleStats {
        db.practiceDao().skill()?.let { return PuzzleStats(it.rating, it.ratedCount) }
        // 首次读：用当前对局等级分初始化，没有对局分就 800（PLAN ⑧）
        val initial = db.ratingDao().get()?.rating ?: 800
        return PuzzleStats(initial, 0).also {
            db.practiceDao().putSkill(PuzzleRatingEntity(rating = it.rating, ratedCount = 0))
        }
    }

    override suspend fun saveSkill(s: PuzzleStats) =
        db.practiceDao().putSkill(PuzzleRatingEntity(rating = s.rating, ratedCount = s.ratedCount))

    override suspend fun attempts(): List<PuzzleAttempt> = db.practiceDao().attempts().map {
        PuzzleAttempt(
            puzzleId = it.puzzleId,
            phase = PuzzlePhase.entries[it.phase],
            themes = it.themes.split(' ').filter { s -> s.isNotEmpty() }.toSet(),
            family = it.family,
            solved = it.solved,
            rated = it.rated,
            at = it.at,
            day = it.day,
        )
    }

    override suspend fun recordAttempt(a: PuzzleAttempt) {
        db.practiceDao().insertAttempt(
            PuzzleAttemptEntity(
                puzzleId = a.puzzleId,
                phase = a.phase.ordinal,
                themes = a.themes.joinToString(" "),
                family = a.family,
                solved = a.solved,
                rated = a.rated,
                at = a.at,
                day = a.day,
            )
        )
    }

    override suspend fun reviews(): List<ReviewItem> = db.practiceDao().reviews().map {
        ReviewItem(
            puzzle = Puzzle(
                id = it.puzzleId,
                fen = it.fen,
                moves = it.moves.split(' ').filter { s -> s.isNotEmpty() },
                rating = it.rating,
                phase = PuzzlePhase.entries[it.phase],
                themes = it.themes.split(' ').filter { s -> s.isNotEmpty() }.toSet(),
                openingTags = it.opening?.split(' ')?.filter { s -> s.isNotEmpty() } ?: emptyList(),
            ),
            stage = it.stage,
            dueAt = it.dueAt,
        )
    }

    override suspend fun upsertReview(item: ReviewItem) {
        db.practiceDao().upsertReview(
            ReviewItemEntity(
                puzzleId = item.puzzle.id,
                stage = item.stage,
                dueAt = item.dueAt,
                fen = item.puzzle.fen,
                moves = item.puzzle.moves.joinToString(" "),
                rating = item.puzzle.rating,
                phase = item.puzzle.phase.ordinal,
                themes = item.puzzle.themes.joinToString(" "),
                opening = item.puzzle.openingTags.takeIf { it.isNotEmpty() }?.joinToString(" "),
            )
        )
    }

    override suspend fun deleteReview(puzzleId: String) = db.practiceDao().deleteReview(puzzleId)

    override suspend fun dailySet(date: String): DailySet? = db.practiceDao().dailySet(date)?.let {
        DailySet(it.date, it.ids.split(' ').filter { s -> s.isNotEmpty() }, it.doneCount)
    }

    override suspend fun saveDailySet(set: DailySet) {
        db.practiceDao().putDailySet(
            DailySetEntity(date = set.date, ids = set.ids.joinToString(" "), doneCount = set.doneCount)
        )
    }
}
