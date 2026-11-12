package app.chessy.ui.newgame

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.chessy.game.AssistLevel
import app.chessy.game.GameController
import app.chessy.game.NewGameConfig
import app.chessy.game.PlayerRating
import app.chessy.game.SideChoice
import app.chessy.ui.game.adaptiveElo
import app.chessy.ui.settings.NewGamePrefs
import app.chessy.ui.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 新对局页：分数 / 难度档位 / 执子 / 辅助，记住上次的选择（性格不可见，不参与）。 */
class NewGameViewModel(
    private val controller: GameController,
    private val settings: SettingsRepository,
) : ViewModel() {

    data class Ui(
        val elo: Int = 1000,
        val adaptive: Boolean = false,
        val side: SideChoice = SideChoice.WHITE,
        val assist: AssistLevel = AssistLevel.FULL,
        val rating: PlayerRating = PlayerRating(),
        val loaded: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val prefs = runCatching { settings.newGamePrefs.first() }.getOrDefault(NewGamePrefs())
            val rating = runCatching { controller.playerRating() }.getOrDefault(PlayerRating())
            _ui.value = Ui(
                elo = prefs.opponentElo,
                adaptive = prefs.adaptive,
                side = prefs.side,
                assist = prefs.assist,
                rating = rating,
                loaded = true,
            )
        }
    }

    /** 点难度档位或拖滑块：都吸附到 100 的整数倍（800～2200）。 */
    fun setElo(elo: Int) {
        val snapped = (elo / 100 * 100).coerceIn(800, 2200)
        _ui.value = _ui.value.copy(elo = snapped)
    }

    fun persistElo() = persist()

    fun setAdaptive(on: Boolean) {
        _ui.value = _ui.value.copy(adaptive = on)
        persist()
    }

    fun setSide(side: SideChoice) {
        _ui.value = _ui.value.copy(side = side)
        persist()
    }

    fun setAssist(level: AssistLevel) {
        _ui.value = _ui.value.copy(assist = level)
        persist()
    }

    /** 自适应的对手分：玩家分 + 100，四舍五入到 50，夹在 800～2200。 */
    fun adaptiveElo(): Int = adaptiveElo(_ui.value.rating.rating)

    fun config(): NewGameConfig = NewGameConfig(
        opponentElo = _ui.value.elo,
        adaptive = _ui.value.adaptive,
        side = _ui.value.side,
        assist = _ui.value.assist,
    )

    fun start(onStarted: () -> Unit) {
        val config = config()
        persist()
        controller.newGame(config)
        onStarted()
    }

    private fun persist() {
        val prefs = NewGamePrefs(
            opponentElo = _ui.value.elo,
            adaptive = _ui.value.adaptive,
            side = _ui.value.side,
            assist = _ui.value.assist,
        )
        viewModelScope.launch { runCatching { settings.setNewGamePrefs(prefs) } }
    }
}
