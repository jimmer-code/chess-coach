package app.chessy.puzzles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun j(win: Double, mateIn: Int? = null) =
    MoveJudgement(win = win, bestReply = "a1a2", mateIn = mateIn)

class JudgingTest {

    @Test
    fun toleranceBoundary() {
        val ans = j(0.60)
        // 差正好 0.03 → 同样好
        assertTrue(Judging.alternativeOk(ans, j(0.57)))
        // 差超过 0.03 → 不行
        assertFalse(Judging.alternativeOk(ans, j(0.5699)))
        // 你这步比答案好 → 同样好
        assertTrue(Judging.alternativeOk(ans, j(0.70)))
    }

    @Test
    fun bothDecisive() {
        // 两边都 ≥0.90，差超过 0.03 也算同样好
        assertTrue(Judging.alternativeOk(j(0.95), j(0.90)))
        assertTrue(Judging.alternativeOk(j(0.90), j(0.90)))
        // 一个 0.90 一个不到 → 回到胜率差判断
        assertTrue(Judging.alternativeOk(j(0.90), j(0.87)))
        assertFalse(Judging.alternativeOk(j(0.90), j(0.80)))
    }

    @Test
    fun mateJudging() {
        val ans = j(1.0, mateIn = 2)
        // 答案有杀而你没杀 → 不行
        assertFalse(Judging.alternativeOk(ans, j(0.99)))
        // 你杀得更慢 → 不行
        assertFalse(Judging.alternativeOk(ans, j(1.0, mateIn = 3)))
        // 同样快或更快 → 行
        assertTrue(Judging.alternativeOk(ans, j(1.0, mateIn = 2)))
        assertTrue(Judging.alternativeOk(ans, j(1.0, mateIn = 1)))
        // 答案没杀、你有杀：按胜率判断（你这步更好 → 行）
        assertTrue(Judging.alternativeOk(j(0.70), j(0.99, mateIn = 1)))
    }
}

class PuzzleRatingTest {

    @Test
    fun expectedScore() {
        assertEquals(0.5, PuzzleRating.expectedScore(1200, 1200), 1e-9)
        assertEquals(1.0 / 11.0, PuzzleRating.expectedScore(1000, 1400), 1e-9)
        assertTrue(PuzzleRating.expectedScore(2000, 1000) > 0.9)
    }

    @Test
    fun kFactorChangesAtTwenty() {
        // 同分题，前 20 题 K=40
        assertEquals(1020, PuzzleRating.apply(1000, 1000, solved = true, ratedCount = 19))
        assertEquals(1008, PuzzleRating.apply(1000, 1000, solved = true, ratedCount = 20))
        // 非对称分值验证四舍五入：E(1000,1400)=1/11，K=40 → +36.36 → 1036；K=16 → +14.55 → 1015
        assertEquals(1036, PuzzleRating.apply(1000, 1400, solved = true, ratedCount = 19))
        assertEquals(1015, PuzzleRating.apply(1000, 1400, solved = true, ratedCount = 20))
        // 做错扣分
        assertEquals(992, PuzzleRating.apply(1000, 1000, solved = false, ratedCount = 20))
    }

    @Test
    fun ratingFloor() {
        // 惨败也不低于 400
        assertEquals(400, PuzzleRating.apply(400, 2400, solved = false, ratedCount = 25))
        assertEquals(400, PuzzleRating.apply(300, 2000, solved = false, ratedCount = 25))
    }

    @Test
    fun ratingWindow() {
        assertEquals(850..1150, PuzzleRating.window(1000))
        assertEquals(250..550, PuzzleRating.window(400))
    }
}

class ReviewScheduleTest {

    private val day = 86_400_000L

    @Test
    fun firstFailIsStageZeroDueInOneDay() {
        assertEquals(ReviewStep(0, 1000L + day), ReviewSchedule.firstFail(1000L))
    }

    @Test
    fun ladderGraduatesAfterStageThree() {
        var step = ReviewSchedule.firstFail(0L)
        // 0 → 1（3 天）→ 2（7 天）→ 3（21 天）→ 毕业
        step = ReviewSchedule.afterReview(step, solved = true, nowMs = day)!!
        assertEquals(ReviewStep(1, day + 3 * day), step)
        step = ReviewSchedule.afterReview(step, solved = true, nowMs = 2 * day)!!
        assertEquals(ReviewStep(2, 2 * day + 7 * day), step)
        step = ReviewSchedule.afterReview(step, solved = true, nowMs = 3 * day)!!
        assertEquals(ReviewStep(3, 3 * day + 21 * day), step)
        assertNull(ReviewSchedule.afterReview(step, solved = true, nowMs = 4 * day))
    }

    @Test
    fun failAtAnyStageReturnsToZero() {
        for (stage in 0..3) {
            val cur = ReviewStep(stage, 0L)
            assertEquals(
                ReviewStep(0, 10 * day + day),
                ReviewSchedule.afterReview(cur, solved = false, nowMs = 10 * day),
                "stage $stage 做错应回 0 档",
            )
        }
    }
}
