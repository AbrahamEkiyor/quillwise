package com.quillwise.app.ui.processtext

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.quillwise.app.data.ai.AiError
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.MAX_PROCESS_TEXT_CHARS
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.ai.TransformEvent
import com.quillwise.app.data.ai.TransformRequest
import com.quillwise.app.data.ai.WritingTool
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.HistoryDao
import com.quillwise.app.data.local.HistoryEntity
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.prompt.InputValidation
import com.quillwise.app.data.prompt.PromptEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProcessTextUiState(
    val sourceText: String = "",
    val isReadOnly: Boolean = false,
    val selectedTool: WritingTool? = null,
    val paraphraseMode: ParaphraseMode = ParaphraseMode.STANDARD,
    val humanizeIntensity: HumanizeIntensity = HumanizeIntensity.BALANCED,
    val humanizeStyle: HumanizeStyle = HumanizeStyle.NATURAL,
    val activeModel: GeminiModel = GeminiModel.HELIUM,
    val activeProvider: AiProviderType = AiProviderType.GEMINI,
    val activeModelId: String = GeminiModel.HELIUM.id,
    val customBaseUrl: String = "",
    val rawOutput: String = "",
    val listItems: List<String> = emptyList(),
    val isStreaming: Boolean = false,
    val showDiff: Boolean = true,
    val error: AiError? = null,
    val validationMessage: String? = null,
)

class ProcessTextViewModel(
    private val aiProvider: AiProvider,
    private val apiKeyStore: ApiKeyStore,
    private val settingsRepository: SettingsRepository,
    private val historyDao: HistoryDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProcessTextUiState())
    val uiState: StateFlow<ProcessTextUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var defaultsLoaded = false

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { current ->
                    if (!defaultsLoaded) {
                        defaultsLoaded = true
                        current.copy(
                            activeModel = settings.model,
                            activeProvider = settings.activeProvider,
                            activeModelId = settings.activeModelId(),
                            customBaseUrl = settings.customBaseUrl,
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
                        )
                    }
                }
            }
        }
    }

    /**
     * Initializes the bottom sheet in an idle state. No text is transmitted
     * to Gemini until the user explicitly taps a tool chip.
     */
    fun initText(text: String, readOnly: Boolean) {
        activeJob?.cancel()
        val validationMessage = when (val v = PromptEngine.validateInput(text, MAX_PROCESS_TEXT_CHARS)) {
            InputValidation.Empty -> "No text was selected."
            is InputValidation.TooLong -> "Selection is ${v.length} characters (limit is ${v.max})."
            InputValidation.Valid -> null
        }
        _uiState.update {
            it.copy(
                sourceText = text,
                isReadOnly = readOnly,
                selectedTool = null,
                rawOutput = "",
                listItems = emptyList(),
                isStreaming = false,
                error = null,
                validationMessage = validationMessage,
            )
        }
    }

    fun selectToolAndRun(tool: WritingTool) {
        _uiState.update { it.copy(selectedTool = tool) }
        runSelectedTool()
    }

    fun selectParaphraseMode(mode: ParaphraseMode) {
        _uiState.update { it.copy(paraphraseMode = mode) }
        if (_uiState.value.selectedTool == WritingTool.REPHRASE) {
            runSelectedTool()
        }
    }

    fun selectHumanizeIntensity(intensity: HumanizeIntensity) {
        _uiState.update { it.copy(humanizeIntensity = intensity) }
        if (_uiState.value.selectedTool == WritingTool.HUMANIZE) {
            runSelectedTool()
        }
    }

    fun selectHumanizeStyle(style: HumanizeStyle) {
        _uiState.update { it.copy(humanizeStyle = style) }
        if (_uiState.value.selectedTool == WritingTool.HUMANIZE) {
            runSelectedTool()
        }
    }

    fun toggleDiff() {
        _uiState.update { it.copy(showDiff = !it.showDiff) }
    }

    fun retry() {
        runSelectedTool()
    }

    fun dismissResult() {
        activeJob?.cancel()
        _uiState.update {
            it.copy(
                selectedTool = null,
                rawOutput = "",
                listItems = emptyList(),
                isStreaming = false,
                error = null,
            )
        }
    }

    private fun runSelectedTool() {
        activeJob?.cancel()
        val snapshot = _uiState.value
        val tool = snapshot.selectedTool ?: return

        when (val validation = PromptEngine.validateInput(snapshot.sourceText, MAX_PROCESS_TEXT_CHARS)) {
            InputValidation.Empty -> {
                _uiState.update {
                    it.copy(isStreaming = false, validationMessage = "No text was selected.")
                }
                return
            }
            is InputValidation.TooLong -> {
                _uiState.update {
                    it.copy(
                        isStreaming = false,
                        validationMessage = "Selection is ${validation.length} characters (limit is ${validation.max}).",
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
                    isStreaming = false,
                    error = missingError,
                    rawOutput = "",
                    listItems = emptyList(),
                )
            }
            return
        }

        if (snapshot.activeProvider.supportsCustomBaseUrl &&
            !AiProviderType.isValidHttpsBaseUrl(snapshot.customBaseUrl)
        ) {
            _uiState.update {
                it.copy(isStreaming = false, error = AiError.InvalidBaseUrl, rawOutput = "", listItems = emptyList())
            }
            return
        }

        val resolvedModelId = snapshot.activeModelId.ifBlank {
            if (snapshot.activeProvider == AiProviderType.GEMINI) snapshot.activeModel.id else snapshot.activeProvider.defaultModelId()
        }
        if (resolvedModelId.isBlank()) {
            _uiState.update {
                it.copy(isStreaming = false, error = AiError.MissingModelId, rawOutput = "", listItems = emptyList())
            }
            return
        }

        val request = TransformRequest(
            tool = tool,
            text = snapshot.sourceText,
            model = snapshot.activeModel,
            paraphraseMode = snapshot.paraphraseMode,
            humanizeIntensity = snapshot.humanizeIntensity,
            humanizeStyle = snapshot.humanizeStyle,
            provider = snapshot.activeProvider,
            modelId = resolvedModelId,
            customBaseUrl = snapshot.customBaseUrl.takeIf { snapshot.activeProvider.supportsCustomBaseUrl },
        )

        _uiState.update {
            it.copy(
                isStreaming = true,
                rawOutput = "",
                listItems = emptyList(),
                error = null,
                validationMessage = null,
            )
        }

        activeJob = viewModelScope.launch {
            val buffer = StringBuilder()
            try {
                aiProvider.transform(request, apiKey).collect { event ->
                    when (event) {
                        is TransformEvent.Delta -> {
                            buffer.append(event.text)
                            val partial = buffer.toString()
                            _uiState.update {
                                it.copy(
                                    rawOutput = partial,
                                    listItems = if (request.tool.isListOutput) {
                                        PromptEngine.parseLineItems(partial)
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
                                )
                            }
                            persistHistoryIfEnabled(request, finalText)
                        }
                    }
                }
                _uiState.update { it.copy(isStreaming = false) }
            } catch (_: CancellationException) {
                // Superseded by a newer chip selection or dismissed sheet.
            } catch (aiError: AiError) {
                _uiState.update { it.copy(isStreaming = false, error = aiError) }
            } catch (_: Exception) {
                _uiState.update { it.copy(isStreaming = false, error = AiError.UpstreamError()) }
            }
        }
    }

    private suspend fun persistHistoryIfEnabled(request: TransformRequest, output: String) {
        if (output.isBlank()) return
        if (!settingsRepository.settings.first().saveHistory) return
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
