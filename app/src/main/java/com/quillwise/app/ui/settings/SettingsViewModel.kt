package com.quillwise.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.quillwise.app.data.ai.AiError
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.NetworkCheckReport
import com.quillwise.app.data.ai.NetworkReachabilityChecker
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.ai.UsageUiSnapshot
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.AppSettings
import com.quillwise.app.data.local.NoOpUsageRepository
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.local.ThemeMode
import com.quillwise.app.data.local.UsageRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    val selectedProvider: AiProviderType = AiProviderType.GEMINI,
    val hasApiKey: Boolean = false,
    val maskedKey: String = "",
    val configuredProviders: Set<AiProviderType> = emptySet(),
    val testState: ConnectionTestState = ConnectionTestState.Idle,
)

sealed interface NetworkCheckState {
    data object Idle : NetworkCheckState
    data object Checking : NetworkCheckState
    data class Done(val report: NetworkCheckReport) : NetworkCheckState
}

class SettingsViewModel(
    private val aiProvider: AiProvider,
    private val apiKeyStore: ApiKeyStore,
    private val settingsRepository: SettingsRepository,
    private val usageRepository: UsageRepository = NoOpUsageRepository,
    private val networkChecker: NetworkReachabilityChecker? = null,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val usage: StateFlow<UsageUiSnapshot> = usageRepository.usage
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UsageUiSnapshot())

    private val _keyState = MutableStateFlow(readKeyState(AiProviderType.GEMINI))
    val keyState: StateFlow<SettingsKeyState> = _keyState.asStateFlow()

    private val _networkCheckState = MutableStateFlow<NetworkCheckState>(NetworkCheckState.Idle)
    val networkCheckState: StateFlow<NetworkCheckState> = _networkCheckState.asStateFlow()

    private var testJob: Job? = null
    private var networkCheckJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { current ->
                _keyState.update { state ->
                    if (state.selectedProvider != current.activeProvider) {
                        readKeyState(current.activeProvider)
                    } else {
                        state.copy(configuredProviders = apiKeyStore.configuredProviders())
                    }
                }
            }
        }
    }

    fun selectProvider(provider: AiProviderType) {
        testJob?.cancel()
        testJob = null
        networkCheckJob?.cancel()
        networkCheckJob = null
        _networkCheckState.value = NetworkCheckState.Idle
        _keyState.value = readKeyState(provider)
        viewModelScope.launch { settingsRepository.updateActiveProvider(provider) }
    }

    fun saveApiKey(rawKey: String) {
        testJob?.cancel()
        testJob = null
        val provider = _keyState.value.selectedProvider
        apiKeyStore.setApiKey(provider, rawKey)
        _keyState.value = readKeyState(provider)
    }

    fun clearApiKey() {
        testJob?.cancel()
        testJob = null
        val provider = _keyState.value.selectedProvider
        apiKeyStore.clearApiKey(provider)
        _keyState.value = readKeyState(provider)
    }

    fun cancelConnectionTest() {
        testJob?.cancel()
        testJob = null
        _keyState.update { it.copy(testState = ConnectionTestState.Idle) }
    }

    fun testConnection() {
        testJob?.cancel()
        val provider = _keyState.value.selectedProvider
        val apiKey = apiKeyStore.getApiKey(provider)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            val missingMsg = if (provider == AiProviderType.GEMINI) {
                AiError.MissingApiKey.userMessage
            } else {
                AiError.MissingProviderKey(provider.label).userMessage
            }
            _keyState.update { it.copy(testState = ConnectionTestState.Failure(missingMsg)) }
            return
        }

        val currentSettings = settings.value
        val modelId = currentSettings.modelIdFor(provider)
        val customBaseUrl = currentSettings.customBaseUrl.takeIf { provider.supportsCustomBaseUrl }

        if (provider.supportsCustomBaseUrl && !AiProviderType.isValidHttpsBaseUrl(customBaseUrl.orEmpty())) {
            _keyState.update {
                it.copy(testState = ConnectionTestState.Failure(AiError.InvalidBaseUrl.userMessage))
            }
            return
        }
        if (modelId.isBlank()) {
            _keyState.update {
                it.copy(testState = ConnectionTestState.Failure(AiError.MissingModelId.userMessage))
            }
            return
        }

        _keyState.update { it.copy(testState = ConnectionTestState.Testing) }
        testJob = viewModelScope.launch {
            try {
                val result = aiProvider.testConnection(
                    apiKey = apiKey,
                    provider = provider,
                    modelId = modelId,
                    customBaseUrl = customBaseUrl,
                )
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
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _keyState.update {
                    it.copy(
                        testState = ConnectionTestState.Failure(
                            "Connection failed. Please verify your key and try again.",
                        ),
                    )
                }
            } finally {
                testJob = null
            }
        }
    }

    fun updateModel(model: GeminiModel) {
        testJob?.cancel()
        testJob = null
        _keyState.update { it.copy(testState = ConnectionTestState.Idle) }
        viewModelScope.launch { settingsRepository.updateModel(model) }
    }

    fun updateProviderModelId(provider: AiProviderType, modelId: String) {
        testJob?.cancel()
        testJob = null
        _keyState.update { it.copy(testState = ConnectionTestState.Idle) }
        viewModelScope.launch {
            if (provider == AiProviderType.GEMINI) {
                settingsRepository.updateModel(GeminiModel.fromId(modelId))
            } else {
                settingsRepository.updateProviderModelId(provider, modelId)
            }
        }
    }

    fun updateCustomBaseUrl(baseUrl: String) {
        testJob?.cancel()
        testJob = null
        _keyState.update { it.copy(testState = ConnectionTestState.Idle) }
        viewModelScope.launch { settingsRepository.updateCustomBaseUrl(baseUrl) }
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

    fun resetUsageStats() {
        viewModelScope.launch { usageRepository.resetAll() }
    }

    fun runNetworkCheck() {
        val checker = networkChecker ?: return
        networkCheckJob?.cancel()
        val provider = _keyState.value.selectedProvider
        val baseUrl = if (provider.supportsCustomBaseUrl) {
            settings.value.customBaseUrl.ifBlank { AiProviderType.GEMINI.defaultBaseUrl }
        } else {
            provider.defaultBaseUrl
        }
        _networkCheckState.value = NetworkCheckState.Checking
        networkCheckJob = viewModelScope.launch {
            try {
                val report = checker.check(baseUrl)
                _networkCheckState.value = NetworkCheckState.Done(report)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _networkCheckState.value = NetworkCheckState.Idle
            } finally {
                networkCheckJob = null
            }
        }
    }

    private fun readKeyState(provider: AiProviderType): SettingsKeyState {
        val configured = apiKeyStore.configuredProviders()
        val key = apiKeyStore.getApiKey(provider)?.trim().orEmpty()
        if (key.isEmpty()) {
            return SettingsKeyState(
                selectedProvider = provider,
                hasApiKey = false,
                maskedKey = "",
                configuredProviders = configured,
            )
        }
        val suffix = if (key.length > 4) key.takeLast(4) else "••••"
        return SettingsKeyState(
            selectedProvider = provider,
            hasApiKey = true,
            maskedKey = "••••••••$suffix",
            configuredProviders = configured,
        )
    }
}
