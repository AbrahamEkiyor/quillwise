package com.quillwise.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.quillwise.app.data.ai.AiError
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.AppSettings
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.local.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data object Success : ConnectionTestState
    data class Failure(val message: String) : ConnectionTestState
}

data class SettingsKeyState(
    val hasApiKey: Boolean = false,
    val maskedKey: String = "",
    val testState: ConnectionTestState = ConnectionTestState.Idle,
)

class SettingsViewModel(
    private val aiProvider: AiProvider,
    private val apiKeyStore: ApiKeyStore,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _keyState = MutableStateFlow(readKeyState())
    val keyState: StateFlow<SettingsKeyState> = _keyState.asStateFlow()

    fun saveApiKey(rawKey: String) {
        apiKeyStore.setApiKey(rawKey)
        _keyState.value = readKeyState()
    }

    fun clearApiKey() {
        apiKeyStore.clearApiKey()
        _keyState.value = readKeyState()
    }

    fun testConnection() {
        val apiKey = apiKeyStore.getApiKey()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            _keyState.update {
                it.copy(testState = ConnectionTestState.Failure(AiError.MissingApiKey.userMessage))
            }
            return
        }
        val model = settings.value.model
        _keyState.update { it.copy(testState = ConnectionTestState.Testing) }
        viewModelScope.launch {
            val result = aiProvider.testConnection(apiKey, model)
            _keyState.update {
                it.copy(
                    testState = result.fold(
                        onSuccess = { ConnectionTestState.Success },
                        onFailure = { err ->
                            val message = (err as? AiError)?.userMessage
                                ?: "Connection failed. Please verify your key and try again."
                            ConnectionTestState.Failure(message)
                        },
                    ),
                )
            }
        }
    }

    fun updateModel(model: GeminiModel) {
        viewModelScope.launch { settingsRepository.updateModel(model) }
    }

    fun updateParaphraseMode(mode: ParaphraseMode) {
        viewModelScope.launch { settingsRepository.updateParaphraseMode(mode) }
    }

    fun updateHumanizeIntensity(intensity: HumanizeIntensity) {
        viewModelScope.launch { settingsRepository.updateHumanizeIntensity(intensity) }
    }

    fun updateHumanizeStyle(style: HumanizeStyle) {
        viewModelScope.launch { settingsRepository.updateHumanizeStyle(style) }
    }

    fun updateThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch { settingsRepository.updateThemeMode(themeMode) }
    }

    fun updateSaveHistory(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateSaveHistory(enabled) }
    }

    private fun readKeyState(): SettingsKeyState {
        val key = apiKeyStore.getApiKey()?.trim().orEmpty()
        if (key.isEmpty()) {
            return SettingsKeyState(hasApiKey = false, maskedKey = "")
        }
        val suffix = if (key.length > 4) key.takeLast(4) else "••••"
        return SettingsKeyState(hasApiKey = true, maskedKey = "••••••••$suffix")
    }
}
