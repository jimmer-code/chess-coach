package app.chessy.ui.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import app.chessy.core.Color
import app.chessy.core.GameResult
import app.chessy.game.GameEvent

/**
 * 音效：启动时把 assets/sfx 里**存在**的 ogg 装进 SoundPool，缺的文件直接跳过。
 * 素材由美术任务后补，现在目录不存在时完全不响，也不报错。
 */
class GameSounds(context: Context) {

    private val pool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
    }.getOrNull()

    private val ids = HashMap<String, Int>()

    init {
        pool?.let { soundPool ->
            for (name in NAMES) {
                val id = runCatching {
                    context.assets.openFd("sfx/$name.ogg").use { soundPool.load(it, 1) }
                }.getOrNull() ?: continue
                ids[name] = id
            }
        }
    }

    fun play(name: String, volume: Float = 0.55f) {
        val soundId = ids[name] ?: return
        runCatching { pool?.play(soundId, volume, volume, 1, 0, 1f) }
    }

    fun release() {
        runCatching { pool?.release() }
        ids.clear()
    }

    companion object {
        private val NAMES = listOf(
            "move", "capture", "castle", "check", "promote", "lift",
            "illegal", "game_start", "game_win", "game_lose", "game_draw", "notify",
        )

        /** 走子音效优先级：升变 > 将军 > 易位 > 吃子 > 普通。 */
        fun forMove(event: GameEvent.MovePlayed): String = when {
            event.promotion -> "promote"
            event.check -> "check"
            event.castle -> "castle"
            event.capture -> "capture"
            else -> "move"
        }

        /** 终局音效从人这一侧看输赢。 */
        fun forEnd(result: GameResult, humanColor: Color): String = when (result) {
            GameResult.DRAW -> "game_draw"
            GameResult.WHITE_WINS -> if (humanColor == Color.WHITE) "game_win" else "game_lose"
            GameResult.BLACK_WINS -> if (humanColor == Color.BLACK) "game_win" else "game_lose"
            GameResult.ONGOING -> "notify"
        }
    }
}

/** 触感：都很轻，拿起来是 tick，落子 confirm，非法 reject，将军 / 终局 long press。 */
object Haptics {
    const val LIFT = HapticFeedbackConstants.CLOCK_TICK
    const val MOVE = HapticFeedbackConstants.CONFIRM
    const val ILLEGAL = HapticFeedbackConstants.REJECT
    const val EMPHASIS = HapticFeedbackConstants.LONG_PRESS

    fun perform(view: View, constant: Int) {
        // API 30+ 才有 CONFIRM / REJECT；minSdk 33，但保留兜底以防将来下调。
        val c = if (Build.VERSION.SDK_INT >= 30) constant else HapticFeedbackConstants.KEYBOARD_TAP
        runCatching { view.performHapticFeedback(c) }
    }
}
