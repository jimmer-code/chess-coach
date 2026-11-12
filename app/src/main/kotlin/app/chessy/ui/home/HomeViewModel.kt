package app.chessy.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.chessy.game.GameController
import app.chessy.game.SavedGameSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 首页状态：有没有未结束的存档。 */
class HomeViewModel(private val controller: GameController) : ViewModel() {

    data class Ui(
        val summary: SavedGameSummary? = null,
        val loading: Boolean = true,
        val resuming: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    init {
        refresh()
    }

    /** 每次回到首页都重查一次（刚下完一局 / 刚悔棋都可能改变存档）。 */
    fun refresh() {
        viewModelScope.launch {
            val summary = runCatching { controller.savedGameSummary() }.getOrNull()
            _ui.value = _ui.value.copy(summary = summary, loading = false)
        }
    }

    /** 点"继续对局"：控制器里已经是这局就直接进，否则先恢复。 */
    fun continueGame(summary: SavedGameSummary, onReady: () -> Unit) {
        if (_ui.value.resuming) return
        _ui.value = _ui.value.copy(resuming = true)
        viewModelScope.launch {
            val alreadyLoaded = controller.state.value?.gameId == summary.gameId
            val ready = alreadyLoaded || runCatching { controller.resumeLast() }.getOrDefault(false)
            _ui.value = _ui.value.copy(resuming = false)
            if (ready) onReady()
        }
    }

}
