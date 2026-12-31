package com.quillwise.app.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.quillwise.app.data.ai.AiError
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.ai.TransformEvent
import com.quillwise.app.data.ai.TransformRequest
import com.quillwise.app.data.ai.UsageUiSnapshot
import com.quillwise.app.data.ai.WritingTool
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.HistoryDao
import com.quillwise.app.data.local.HistoryEntity
import com.quillwise.app.data.local.NoOpUsageRepository
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.local.UsageRepository
import com.quillwise.app.data.prompt.InputValidation
import com.quillwise.app.data.prompt.PromptEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val inputText: String = "",
    val previousText: String? = null,
    val selectedTool: WritingTool = WritingTool.HUMANIZE,
    val paraphraseMode: ParaphraseMode = ParaphraseMode.STANDARD,
    val humanizeIntensity: HumanizeIntensity = HumanizeIntensity.BALANCED,
    val humanizeStyle: HumanizeStyle = HumanizeStyle.NATURAL,
    val activeModel: GeminiModel = GeminiModel.HELIUM,
    val activeProvider: AiProviderType = AiProviderType.GEMINI,
    val activeModelId: String = GeminiModel.HELIUM.id,
    val customBaseUrl: String = "",
    val configuredProviders: Set<AiProviderType> = emptySet(),
    val rawOutput: String = "",
    val listItems: List<String> = emptyList(),
    val isStreaming: Boolean = false,
    val showDiff: Boolean = true,
    val error: AiError? = null,
    val validationMessage: String? = null,
    val hasApiKey: Boolean = false,
    val lastSourceInput: String = "",
    val totalTokens: Int? = null,
    val refinementTarget: String? = null,
) {
    val activeModelDisplayLabel: String
        get() = activeProvider.displayModelLabel(activeModelId)

    val activeProviderAndModelLabel: String
        get() = "${activeProvider.label} · $activeModelDisplayLabel"
}

class EditorViewModel(
    private val aiProvider: AiProvider,
    private val apiKeyStore: ApiKeyStore,
    private val settingsRepository: SettingsRepository,
    private val historyDao: HistoryDao,
    private val usageRepository: UsageRepository = NoOpUsageRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    val usage: StateFlow<UsageUiSnapshot> = usageRepository.usage
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UsageUiSnapshot())

    private val _uiState = MutableStateFlow(
        EditorUiState(
            hasApiKey = !apiKeyStore.getApiKey(AiProviderType.GEMINI).isNullOrBlank(),
            configuredProviders = apiKeyStore.configuredProviders(),
        ),
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var defaultsLoaded = false

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                val configured = apiKeyStore.configuredProviders()
                val hasKey = settings.activeProvider in configured
                _uiState.update { current ->
                    if (!defaultsLoaded) {
                        defaultsLoaded = true
                        current.copy(
                            activeModel = settings.model,
                            activeProvider = settings.activeProvider,
                            activeModelId = settings.activeModelId(),
                            customBaseUrl = settings.customBaseUrl,
                            configuredProviders = configured,
                            hasApiKey = hasKey,
                            paraphraseMode = settings.defaultParaphraseMode,
                            humanizeIntensity = settings.defaultHumanizeIntensity,
                            humanizeStyle = settings.defaultHumanizeStyle,
                        )
                    } else {
                        current.copy(
                            activeModel = settings.model,
                            activeProvider = settings.activeProvider,
                            activeModelId = settings.activeModelId(),
                            customBaseUrl = settings.customBaseUrl,
                            configuredProviders = configured,
                            hasApiKey = hasKey,
                        )
                    }
                }
            }
        }
    }

    fun refreshApiKeyState() {
        val configured = apiKeyStore.configuredProviders()
        _uiState.update { current ->
            val hasKey = current.activeProvider in configured
            val clearMissingError = hasKey &&
                (current.error is AiError.MissingApiKey || current.error is AiError.MissingProviderKey)
            current.copy(
                configuredProviders = configured,
                hasApiKey = hasKey,
                error = if (clearMissingError) null else current.error,
            )
        }
    }

    fun selectProvider(provider: AiProviderType) {
        viewModelScope.launch {
            settingsRepository.updateActiveProvider(provider)
            val configured = apiKeyStore.configuredProviders()
            _uiState.update { current ->
                current.copy(
                    activeProvider = provider,
                    configuredProviders = configured,
                    hasApiKey = provider in configured,
                    error = if (provider in configured && (current.error is AiError.MissingApiKey || current.error is AiError.MissingProviderKey)) {
                        null
                    } else {
                        current.error
                    },
                )
            }
        }
    }

    fun selectModel(provider: AiProviderType, modelId: String) {
        viewModelScope.launch {
            if (provider == AiProviderType.GEMINI) {
                settingsRepository.updateModel(GeminiModel.fromId(modelId))
            } else {
                settingsRepository.updateProviderModelId(provider, modelId)
            }
        }
    }

    fun setInput(text: String) {
        _uiState.update { it.copy(inputText = text, validationMessage = null) }
    }

    fun prefillFromExternal(text: String) {
        activeJob?.cancel()
        _uiState.update {
            it.copy(
                inputText = text,
                rawOutput = "",
                listItems = emptyList(),
                isStreaming = false,
                error = null,
                validationMessage = null,
            )
        }
    }

    fun selectTool(tool: WritingTool) {
        _uiState.update { it.copy(selectedTool = tool) }
    }

    fun selectParaphraseMode(mode: ParaphraseMode) {
        _uiState.update { it.copy(paraphraseMode = mode) }
    }

    fun selectHumanizeIntensity(intensity: HumanizeIntensity) {
        _uiState.update { it.copy(humanizeIntensity = intensity) }
    }

    fun selectHumanizeStyle(style: HumanizeStyle) {
        _uiState.update { it.copy(humanizeStyle = style) }
    }

    fun toggleDiff() {
        _uiState.update { it.copy(showDiff = !it.showDiff) }
    }

    fun openRefinementDialog(option: String) {
        _uiState.update { it.copy(refinementTarget = option) }
    }

    fun dismissRefinementDialog() {
        _uiState.update { it.copy(refinementTarget = null) }
    }

    fun applyResult(text: String) {
        _uiState.update { current ->
            current.copy(
                previousText = current.inputText,
                inputText = text,
                validationMessage = null,
            )
        }
    }

    fun undo() {
        _uiState.update { current ->
            val prev = current.previousText ?: return@update current
            current.copy(inputText = prev, previousText = null)
        }
    }

    fun clear() {
        activeJob?.cancel()
        _uiState.update { current ->
            current.copy(
                previousText = current.inputText.takeIf { it.isNotEmpty() } ?: current.previousText,
                inputText = "",
                rawOutput = "",
                listItems = emptyList(),
                isStreaming = false,
                error = null,
                validationMessage = null,
                totalTokens = null,
                lastSourceInput = "",
            )
        }
    }

    fun cancelTransform() {
        activeJob?.cancel()
        _uiState.update { it.copy(isStreaming = false) }
    }

    fun runTransform(likedOption: String? = null, note: String? = null) {
        activeJob?.cancel()
        val snapshot = _uiState.value

        when (val validation = PromptEngine.validateInput(snapshot.inputText)) {
            InputValidation.Empty -> {
                _uiState.update {
                    it.copy(
                        isStreaming = false,
                        error = null,
                        validationMessage = "Paste or type some text first.",
                    )
                }
                return
            }
            is InputValidation.TooLong -> {
                _uiState.update {
                    it.copy(
                        isStreaming = false,
                        error = null,
                        validationMessage = "Text is ${validation.length} characters (limit is ${validation.max}). Shorten it to continue.",
                    )
                }
                return
            }
            InputValidation.Valid -> Unit
        }

        val apiKey = apiKeyStore.getApiKey(snapshot.activeProvider)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            val missingError = if (snapshot.activeProvider == AiProviderType.GEMINI) {
                AiError.MissingApiKey
            } else {
                AiError.MissingProviderKey(snapshot.activeProvider.label)
            }
            _uiState.update {
                it.copy(
                    hasApiKey = false,
                    isStreaming = false,
                    error = missingError,
                    validationMessage = null,
                )
            }
            return
        }

        if (snapshot.activeProvider.supportsCustomBaseUrl &&
            !AiProviderType.isValidHttpsBaseUrl(snapshot.customBaseUrl)
        ) {
            _uiState.update {
                it.copy(isStreaming = false, error = AiError.InvalidBaseUrl, validationMessage = null)
            }
            return
        }

        val resolvedModelId = snapshot.activeModelId.ifBlank {
            if (snapshot.activeProvider == AiProviderType.GEMINI) snapshot.activeModel.id else snapshot.activeProvider.defaultModelId()
        }
        if (resolvedModelId.isBlank()) {
            _uiState.update {
                it.copy(isStreaming = false, error = AiError.MissingModelId, validationMessage = null)
            }
            return
        }

        val request = TransformRequest(
            tool = snapshot.selectedTool,
            text = snapshot.inputText,
            model = snapshot.activeModel,
            paraphraseMode = snapshot.paraphraseMode,
            likedOption = likedOption,
            refinementNote = note,
            humanizeIntensity = snapshot.humanizeIntensity,
            humanizeStyle = snapshot.humanizeStyle,
            provider = snapshot.activeProvider,
            modelId = resolvedModelId,
            customBaseUrl = snapshot.customBaseUrl.takeIf { snapshot.activeProvider.supportsCustomBaseUrl },
        )

        _uiState.update {
            it.copy(
                hasApiKey = true,
                isStreaming = true,
                rawOutput = "",
                listItems = emptyList(),
                error = null,
                validationMessage = null,
                lastSourceInput = snapshot.inputText,
                totalTokens = null,
                refinementTarget = null,
            )
        }

        activeJob = viewModelScope.launch {
            val buffer = StringBuilder()
            try {
                aiProvider.transform(request, apiKey).collect { event ->
                    when (event) {
                        is TransformEvent.Delta -> {
                            buffer.append(event.text)
                            val textSoFar = buffer.toString()
                            _uiState.update {
                                it.copy(
                                    rawOutput = textSoFar,
                                    listItems = if (request.tool.isListOutput) {
                                        PromptEngine.parseLineItems(textSoFar)
                                    } else {
                                        emptyList()
                                    },
                                )
                            }
                        }
                        is TransformEvent.Completed -> {
                            val finalText = buffer.toString().trim()
                            val finalItems = if (request.tool.isListOutput) {
                                PromptEngine.parseLineItems(finalText)
                            } else {
                                emptyList()
                            }
                            _uiState.update {
                                it.copy(
                                    isStreaming = false,
                                    rawOutput = finalText,
                                    listItems = finalItems,
                                    totalTokens = event.totalTokens,
                                )
                            }
                            persistHistoryIfEnabled(request, finalText)
                        }
                    }
                }
                _uiState.update { it.copy(isStreaming = false) }
            } catch (_: CancellationException) {
                // Superseded by a newer transform or cleared by user.
            } catch (aiError: AiError) {
                _uiState.update { it.copy(isStreaming = false, error = aiError) }
            } catch (_: Exception) {
                _uiState.update { it.copy(isStreaming = false, error = AiError.UpstreamError()) }
            }
        }
    }

    private suspend fun persistHistoryIfEnabled(request: TransformRequest, output: String) {
        if (output.isBlank()) return
        val saveEnabled = settingsRepository.settings.first().saveHistory
        if (!saveEnabled) return
        val modeLabel = when (request.tool) {
            WritingTool.REPHRASE -> request.paraphraseMode.label
            WritingTool.HUMANIZE -> "${request.humanizeIntensity.label} · ${request.humanizeStyle.label}"
            else -> null
        }
        val historyModel = if (request.provider == AiProviderType.GEMINI) {
            request.effectiveModelId
        } else {
            "${request.provider.name.lowercase()}:${request.effectiveModelId}"
        }
        historyDao.insert(
            HistoryEntity(
                tool = request.tool.label,
                mode = modeLabel,
                inputText = request.text,
                outputText = output,
                model = historyModel,
                createdAt = clock(),
            ),
        )
    }
}
