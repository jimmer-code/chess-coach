package app.chessy.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val repository: SettingsRepository) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun setSound(on: Boolean) = viewModelScope.launch { repository.setSound(on) }
    fun setHaptics(on: Boolean) = viewModelScope.launch { repository.setHaptics(on) }
    fun setSkin(mode: SkinMode) = viewModelScope.launch { repository.setSkin(mode) }
    fun setBoardStyle(style: BoardStyle) = viewModelScope.launch { repository.setBoardStyle(style) }
    fun setShowCoordinates(on: Boolean) = viewModelScope.launch { repository.setShowCoordinates(on) }
    fun setShowEvalNumbers(on: Boolean) = viewModelScope.launch { repository.setShowEvalNumbers(on) }
    fun setAllowOnlineExplain(on: Boolean) = viewModelScope.launch { repository.setAllowOnlineExplain(on) }
}
