package app.chessy.ui.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.chessy.core.Position
import app.chessy.game.GameController
import app.chessy.game.GameEvent
import app.chessy.game.GameUiState
import app.chessy.game.NewGameConfig
import app.chessy.game.Phase
import app.chessy.ui.openings.OpeningTracker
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
 * 对局页状态：只从 GameController 的 StateFlow / SharedFlow 收集，界面本身不存对局状态。
 * 这里额外保存的全是纯界面状态（翻转、提和等待中、结束卡片是否关掉）。
 */
class GameViewModel(private val controller: GameController) : ViewModel() {

    val state: StateFlow<GameUiState?> = controller.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, controller.state.value)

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

    private val tracker = OpeningTracker()
    val opening = tracker.opening

    init {
        viewModelScope.launch {
            controller.events.collect { event ->
                if (event is GameEvent.DrawOfferAnswered) _drawPending.value = false
                _events.emit(event)
            }
        }
        // 开局识别：起始局面 + 每一步之后的 FEN，交给后台线程。
        viewModelScope.launch {
            state.collect { s ->
                if (s == null) return@collect
                val fens = ArrayList<String>(s.moves.size + 1)
                fens.add(Position.START.fen())
                s.moves.forEach { fens.add(it.fenAfter) }
                tracker.update(fens)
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

    override fun onCleared() {
        tracker.close()
        super.onCleared()
    }
}
