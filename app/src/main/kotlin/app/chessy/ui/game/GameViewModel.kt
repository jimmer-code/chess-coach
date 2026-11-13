package app.chessy.ui.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.chessy.game.CoachController
import app.chessy.game.CoachUiState
import app.chessy.game.GameController
import app.chessy.game.GameEvent
import app.chessy.game.GameUiState
import app.chessy.game.NewGameConfig
import app.chessy.game.Phase
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 对局页状态：对局状态只从 GameController 的 StateFlow / SharedFlow 收集，教练状态只从 CoachController 收集，
 * 界面本身不存对局状态。这里额外保存的全是纯界面状态（翻转、提和等待中、结束卡片是否关掉）。
 */
class GameViewModel(
    private val controller: GameController,
    private val coach: CoachController,
) : ViewModel() {

    val state: StateFlow<GameUiState?> = controller.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, controller.state.value)

    /** 教练状态（开局条、局势条、气泡、提示、判语、规则卡）。 */
    val coachState: StateFlow<CoachUiState> = coach.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, coach.state.value)

    private val _events = MutableSharedFlow<GameEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<GameEvent> = _events.asSharedFlow()

    private val _flipped = MutableStateFlow(false)
    val flipped: StateFlow<Boolean> = _flipped.asStateFlow()

    private val _drawPending = MutableStateFlow(false)
    val drawPending: StateFlow<Boolean> = _drawPending.asStateFlow()

    private val dismissedGameId = MutableStateFlow<Long?>(null)

    val showEndCard: StateFlow<Boolean> =
        combine(controller.state, dismissedGameId) { s, dismissed ->
            s != null && s.phase == Phase.GAME_OVER && s.gameId != dismissed
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        viewModelScope.launch {
            controller.events.collect { event ->
                if (event is GameEvent.DrawOfferAnswered) _drawPending.value = false
                _events.emit(event)
            }
        }
    }

    fun play(uci: String) = controller.play(uci)
    fun undo() = controller.undo()
    fun resign() = controller.resign()

    fun offerDraw() {
        if (_drawPending.value) return
        _drawPending.value = true
        controller.offerDraw()
    }

    fun requestHint() = coach.requestHint()
    fun dismissHint() = coach.dismissHint()
    fun askWhy(ply: Int) = coach.askWhy(ply)
    fun askHintWhy() = coach.askHintWhy()
    fun dismissWalk() = coach.dismissWalk()
    fun dismissWhy() = coach.dismissWhy()
    fun dismissRuleCard() = coach.dismissRuleCard()

    fun exportPgn(): String = runCatching { controller.exportPgn() }.getOrDefault("")

    fun toggleFlip() {
        _flipped.value = !_flipped.value
    }

    fun dismissEndCard() {
        dismissedGameId.value = state.value?.gameId
    }

    /** 再来一局：同样的分数 / 执子 / 辅助配置。 */
    fun rematch() {
        dismissedGameId.value = null
        _drawPending.value = false
        _flipped.value = false
        controller.newGame(state.value?.config ?: NewGameConfig())
    }

    /** GameEvent.Error 的"重试"：约定允许的方式就是重新走前台流程。 */
    fun retry() = controller.onAppForeground()
}
