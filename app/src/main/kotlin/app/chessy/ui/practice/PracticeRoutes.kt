package app.chessy.ui.practice

import android.net.Uri
import app.chessy.practice.PracticeMode

/**
 * 练习模式的两条路由和 [PracticeMode] 的字符串编码。
 * 导航只传字符串（`practice` / `puzzle/{mode}`），做题页在参数里带上要练的那一组。
 */
object PracticeRoutes {
    const val PRACTICE = "practice"
    const val OPENING_LIST = "opening_routes"
    const val OPENING_DRILL = "opening_drill/{route}"
    const val OPENING_ARG = "route"

    /** 做题页路由里的参数名：`puzzle/{mode}`，值由 [puzzle] 生成。 */
    const val MODE_ARG = "mode"

    /** 做题页的路由模式，参数 [MODE_ARG]。 */
    const val PUZZLE = "puzzle/{$MODE_ARG}"

    private const val PUZZLE_PREFIX = "puzzle"
    private const val DAILY = "daily"
    private const val REVIEW = "review"
    private const val CATEGORY = "cat"
    private const val OPENING = "open"

    /** 做题页的具体路由，例如 `puzzle/daily`、`puzzle/cat:mid-fork`。 */
    fun puzzle(mode: PracticeMode): String = "$PUZZLE_PREFIX/${encode(mode)}"

    fun openingDrill(routeId: String): String = "opening_drill/${Uri.encode(routeId)}"

    fun encode(mode: PracticeMode): String = when (mode) {
        PracticeMode.Daily -> DAILY
        PracticeMode.Review -> REVIEW
        is PracticeMode.Category -> "$CATEGORY:${Uri.encode(mode.key)}"
        is PracticeMode.Opening -> "$OPENING:${Uri.encode(mode.family)}"
    }

    /** 路由参数解不出来时返回 null（界面显示空状态，不崩）。 */
    fun decode(value: String?): PracticeMode? {
        if (value.isNullOrBlank()) return null
        val head = value.substringBefore(':')
        val tail = value.substringAfter(':', "")
        return when (head) {
            DAILY -> PracticeMode.Daily
            REVIEW -> PracticeMode.Review
            CATEGORY -> PracticeMode.Category(Uri.decode(tail))
            OPENING -> PracticeMode.Opening(Uri.decode(tail))
            else -> null
        }
    }
}
