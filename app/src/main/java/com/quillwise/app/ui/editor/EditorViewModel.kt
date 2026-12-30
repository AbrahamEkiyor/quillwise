package com.quillwise.app.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.quillwise.app.data.ai.AiError
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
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

data class EditorUiState(
    val inputText: String = "",
    val previousText: String? = null,
    val selectedTool: WritingTool = WritingTool.HUMANIZE,
    val paraphraseMode: ParaphraseMode = ParaphraseMode.STANDARD,
    val humanizeIntensity: HumanizeIntensity = HumanizeIntensity.BALANCED,
    val humanizeStyle: HumanizeStyle = HumanizeStyle.NATURAL,
    val activeModel: GeminiModel = GeminiModel.HELIUM,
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
)

class EditorViewModel(
    private val aiProvider: AiProvider,
    private val apiKeyStore: ApiKeyStore,
    private val settingsRepository: SettingsRepository,
    private val historyDao: HistoryDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EditorUiState(hasApiKey = !apiKeyStore.getApiKey().isNullOrBlank()),
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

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
                            paraphraseMode = settings.defaultParaphraseMode,
                            humanizeIntensity = settings.defaultHumanizeIntensity,
                            humanizeStyle = settings.defaultHumanizeStyle,
                        )
                    } else {
                        current.copy(activeModel = settings.model)
                    }
                }
            }
        }
    }

    fun refreshApiKeyState() {
        val hasKey = !apiKeyStore.getApiKey().isNullOrBlank()
        _uiState.update { current ->
            current.copy(
                hasApiKey = hasKey,
                error = if (hasKey && current.error is AiError.MissingApiKey) null else current.error,
            )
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

        val apiKey = apiKeyStore.getApiKey()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            _uiState.update {
                it.copy(
                    hasApiKey = false,
                    isStreaming = false,
                    error = AiError.MissingApiKey,
                    validationMessage = null,
                )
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
        historyDao.insert(
            HistoryEntity(
                tool = request.tool.label,
                mode = modeLabel,
                inputText = request.text,
                outputText = output,
                model = request.model.id,
                createdAt = clock(),
            ),
        )
    }
}
