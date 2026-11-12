package app.chessy.ui.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.chessy.game.AssistLevel
import app.chessy.game.NewGameConfig
import app.chessy.game.SideChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** 皮肤：跟随系统 / 固定木质 / 固定暗色。 */
enum class SkinMode { SYSTEM, WOOD, DARK }

/** 棋盘样式：立体（3D 渲染棋子、斜着看）/ 平面（俯视、2D 棋子，和 chess.com 的 2D 棋盘一样）。 */
enum class BoardStyle { THREE_D, FLAT }

data class AppSettings(
    val sound: Boolean = true,
    val haptics: Boolean = true,
    val skin: SkinMode = SkinMode.SYSTEM,
    val showCoordinates: Boolean = true,
    /** 局势条旁边显示 "+1.3" 这类数字（新手默认关）。 */
    val showEvalNumbers: Boolean = false,
    /** 允许"为什么？"联网讲解（DeepSeek）；关掉后只用离线模板。 */
    val allowOnlineExplain: Boolean = true,
    /** 对局页的棋盘模式：收起开局条、局势条、教练气泡和着法列表，棋盘尽量大（对局页顶栏切换）。 */
    val boardFocus: Boolean = false,
    val boardStyle: BoardStyle = BoardStyle.THREE_D,
)

/** 新对局页上次的选择（性格每局随机、对玩家不可见，所以不存）。 */
data class NewGamePrefs(
    val opponentElo: Int = 1000,
    val adaptive: Boolean = false,
    val side: SideChoice = SideChoice.WHITE,
    val assist: AssistLevel = AssistLevel.FULL,
) {
    fun toConfig() = NewGameConfig(
        opponentElo = opponentElo,
        adaptive = adaptive,
        side = side,
        assist = assist,
    )
}

private val Context.chessyDataStore by preferencesDataStore(name = "chessy_settings")

/**
 * 设置存储（DataStore Preferences）。只存界面设置，对局本身归 GameController / Room 管。
 * 全局单例由 MainActivity 创建后向下传，避免每页各开一份 DataStore。
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val sound = booleanPreferencesKey("sound")
        val haptics = booleanPreferencesKey("haptics")
        val skin = stringPreferencesKey("skin")
        val coordinates = booleanPreferencesKey("coordinates")
        val elo = intPreferencesKey("new_game_elo")
        val adaptive = booleanPreferencesKey("new_game_adaptive")
        val side = stringPreferencesKey("new_game_side")
        val assist = stringPreferencesKey("new_game_assist")
        val showEvalNumbers = booleanPreferencesKey("coach_show_numbers")
        val allowOnlineExplain = booleanPreferencesKey("coach_allow_online")
        val boardFocus = booleanPreferencesKey("game_board_focus")
        val boardStyle = stringPreferencesKey("board_style")
    }

    private val preferences = context.applicationContext.chessyDataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    val settings: Flow<AppSettings> = preferences.map { p ->
        AppSettings(
            sound = p[Keys.sound] ?: true,
            haptics = p[Keys.haptics] ?: true,
            skin = p[Keys.skin]?.let { runCatching { SkinMode.valueOf(it) }.getOrNull() } ?: SkinMode.SYSTEM,
            showCoordinates = p[Keys.coordinates] ?: true,
            // 旧版本没有这两个键，读到默认值（数字关、联网开）。
            showEvalNumbers = p[Keys.showEvalNumbers] ?: false,
            allowOnlineExplain = p[Keys.allowOnlineExplain] ?: true,
            boardFocus = p[Keys.boardFocus] ?: false,
            boardStyle = p[Keys.boardStyle]?.let { runCatching { BoardStyle.valueOf(it) }.getOrNull() }
                ?: BoardStyle.THREE_D,
        )
    }

    val newGamePrefs: Flow<NewGamePrefs> = preferences.map { p ->
        NewGamePrefs(
            opponentElo = (p[Keys.elo] ?: 1000).coerceIn(800, 2200),
            adaptive = p[Keys.adaptive] ?: false,
            side = p[Keys.side]?.let { runCatching { SideChoice.valueOf(it) }.getOrNull() } ?: SideChoice.WHITE,
            assist = p[Keys.assist]?.let { runCatching { AssistLevel.valueOf(it) }.getOrNull() } ?: AssistLevel.FULL,
        )
    }

    suspend fun setSound(on: Boolean) = update { it[Keys.sound] = on }
    suspend fun setHaptics(on: Boolean) = update { it[Keys.haptics] = on }
    suspend fun setSkin(mode: SkinMode) = update { it[Keys.skin] = mode.name }
    suspend fun setShowCoordinates(on: Boolean) = update { it[Keys.coordinates] = on }
    suspend fun setShowEvalNumbers(on: Boolean) = update { it[Keys.showEvalNumbers] = on }
    suspend fun setAllowOnlineExplain(on: Boolean) = update { it[Keys.allowOnlineExplain] = on }
    suspend fun setBoardFocus(on: Boolean) = update { it[Keys.boardFocus] = on }
    suspend fun setBoardStyle(style: BoardStyle) = update { it[Keys.boardStyle] = style.name }

    suspend fun setNewGamePrefs(prefs: NewGamePrefs) = update {
        it[Keys.elo] = prefs.opponentElo
        it[Keys.adaptive] = prefs.adaptive
        it[Keys.side] = prefs.side.name
        it[Keys.assist] = prefs.assist.name
    }

    private suspend fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.applicationContext.chessyDataStore.edit(block)
    }
}
