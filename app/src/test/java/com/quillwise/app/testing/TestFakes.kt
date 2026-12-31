package com.quillwise.app.testing

import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.ai.TransformEvent
import com.quillwise.app.data.ai.TransformRequest
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.AppSettings
import com.quillwise.app.data.local.HistoryDao
import com.quillwise.app.data.local.HistoryEntity
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.local.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

class FakeAiProvider(
    private val handler: (TransformRequest, String) -> Flow<TransformEvent>,
) : AiProvider {
    val calls = mutableListOf<TransformRequest>()
    override fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent> {
        calls.add(request)
        return handler(request, apiKey)
    }

    override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> =
        Result.success(Unit)
}

class FakeApiKeyStore(initialGeminiKey: String? = "test-key") : ApiKeyStore {
    private val keys = mutableMapOf<AiProviderType, String>()

    init {
        if (!initialGeminiKey.isNullOrBlank()) {
            keys[AiProviderType.GEMINI] = initialGeminiKey
        }
    }

    override fun getApiKey(): String? = keys[AiProviderType.GEMINI]

    override fun setApiKey(key: String) {
        setApiKey(AiProviderType.GEMINI, key)
    }

    override fun clearApiKey() {
        clearApiKey(AiProviderType.GEMINI)
    }

    override fun getApiKey(provider: AiProviderType): String? = keys[provider]

    override fun setApiKey(provider: AiProviderType, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) keys.remove(provider) else keys[provider] = trimmed
    }

    override fun clearApiKey(provider: AiProviderType) {
        keys.remove(provider)
    }

    override fun configuredProviders(): Set<AiProviderType> =
        keys.filterValues { it.isNotBlank() }.keys.toSet()
}

class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppSettings> = state

    override suspend fun updateModel(model: GeminiModel) = state.update { it.copy(model = model) }
    override suspend fun updateParaphraseMode(mode: ParaphraseMode) =
        state.update { it.copy(defaultParaphraseMode = mode) }

    override suspend fun updateHumanizeIntensity(intensity: HumanizeIntensity) =
        state.update { it.copy(defaultHumanizeIntensity = intensity) }

    override suspend fun updateHumanizeStyle(style: HumanizeStyle) =
        state.update { it.copy(defaultHumanizeStyle = style) }

    override suspend fun updateThemeMode(themeMode: ThemeMode) =
        state.update { it.copy(themeMode = themeMode) }

    override suspend fun updateSaveHistory(enabled: Boolean) =
        state.update { it.copy(saveHistory = enabled) }

    override suspend fun updateActiveProvider(provider: AiProviderType) =
        state.update { it.copy(activeProvider = provider) }

    override suspend fun updateProviderModelId(provider: AiProviderType, modelId: String) =
        state.update { current ->
            current.copy(providerModelIds = current.providerModelIds + (provider to modelId.trim()))
        }

    override suspend fun updateCustomBaseUrl(baseUrl: String) =
        state.update { it.copy(customBaseUrl = baseUrl.trim()) }
}

class FakeHistoryDao : HistoryDao {
    private val rows = MutableStateFlow<List<HistoryEntity>>(emptyList())
    private var nextId = 1L

    val currentRows: List<HistoryEntity> get() = rows.value

    override fun observeAll(): Flow<List<HistoryEntity>> = rows
    override fun search(query: String): Flow<List<HistoryEntity>> = rows.map { list ->
        list.filter {
            it.inputText.contains(query, ignoreCase = true) ||
                it.outputText.contains(query, ignoreCase = true) ||
                it.tool.contains(query, ignoreCase = true)
        }
    }

    override suspend fun insert(entity: HistoryEntity) {
        rows.update { listOf(entity.copy(id = nextId++)) + it }
    }

    override suspend fun deleteById(id: Long) {
        rows.update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun clearAll() {
        rows.value = emptyList()
    }
}
