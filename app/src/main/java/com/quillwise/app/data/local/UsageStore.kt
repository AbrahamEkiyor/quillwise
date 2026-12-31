package com.quillwise.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.ProviderUsageStats
import com.quillwise.app.data.ai.RateLimitSnapshot
import com.quillwise.app.data.ai.RequestDiagnostic
import com.quillwise.app.data.ai.SessionUsageCounter
import com.quillwise.app.data.ai.UsageUiSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.LocalDate

interface UsageRepository {
    val usage: Flow<UsageUiSnapshot>
    fun recordRequestCompleted(provider: AiProviderType, tokens: Int?, latencyMs: Long?) {}
    fun recordRateLimit(provider: AiProviderType, snapshot: RateLimitSnapshot) {}
    fun recordDiagnostic(diagnostic: RequestDiagnostic) {}
    suspend fun resetAll() {}
}

object NoOpUsageRepository : UsageRepository {
    override val usage: Flow<UsageUiSnapshot> = emptyFlow()
}

@Serializable
private data class PersistedUsageState(
    val byProvider: Map<String, ProviderUsageStats> = emptyMap(),
    val lastDiagnostic: RequestDiagnostic? = null,
)

private val Context.usageDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quillwise_usage",
)

/**
 * Tracks per-provider token counts, request counts (session, today, all-time),
 * latest rate-limit header snapshots, and last request diagnostic locally on device.
 */
class UsageStore(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val dateKeyProvider: () -> String = { LocalDate.now().toString() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : UsageRepository {

    private object Keys {
        val USAGE_JSON = stringPreferencesKey("usage_state_json")
    }

    private val writeMutex = Mutex()
    private val sessionState = MutableStateFlow<Map<AiProviderType, SessionUsageCounter>>(emptyMap())

    private val persistedFlow: Flow<PersistedUsageState> = context.usageDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .combine(MutableStateFlow(Unit)) { prefs, _ ->
            val raw = prefs[Keys.USAGE_JSON]
            if (raw.isNullOrBlank()) {
                PersistedUsageState()
            } else {
                runCatching { json.decodeFromString<PersistedUsageState>(raw) }
                    .getOrDefault(PersistedUsageState())
            }
        }

    override val usage: Flow<UsageUiSnapshot> = combine(persistedFlow, sessionState) { persisted, session ->
        val today = dateKeyProvider()
        val typedMap = buildMap {
            persisted.byProvider.forEach { (key, stats) ->
                val provider = AiProviderType.fromName(key)
                put(provider, rolloverIfNeeded(stats, today))
            }
        }
        UsageUiSnapshot(
            statsByProvider = typedMap,
            sessionByProvider = session,
            lastDiagnostic = persisted.lastDiagnostic,
        )
    }

    override fun recordRequestCompleted(provider: AiProviderType, tokens: Int?, latencyMs: Long?) {
        val safeTokens = (tokens ?: 0).coerceAtLeast(0).toLong()
        sessionState.update { current ->
            val prev = current[provider] ?: SessionUsageCounter()
            current + (
                provider to prev.copy(
                    requests = prev.requests + 1,
                    tokens = prev.tokens + safeTokens,
                )
                )
        }
        scope.launch {
            mutatePersisted { state, today ->
                val prev = rolloverIfNeeded(state.byProvider[provider.name] ?: ProviderUsageStats(), today)
                val updated = prev.copy(
                    todayDateKey = today,
                    todayRequests = prev.todayRequests + 1,
                    todayTokens = prev.todayTokens + safeTokens,
                    allTimeRequests = prev.allTimeRequests + 1,
                    allTimeTokens = prev.allTimeTokens + safeTokens,
                    lastLatencyMs = latencyMs ?: prev.lastLatencyMs,
                )
                state.copy(byProvider = state.byProvider + (provider.name to updated))
            }
        }
    }

    override fun recordRateLimit(provider: AiProviderType, snapshot: RateLimitSnapshot) {
        scope.launch {
            mutatePersisted { state, today ->
                val prev = rolloverIfNeeded(state.byProvider[provider.name] ?: ProviderUsageStats(), today)
                val updated = prev.copy(
                    todayDateKey = today,
                    latestRateLimit = snapshot,
                )
                state.copy(byProvider = state.byProvider + (provider.name to updated))
            }
        }
    }

    override fun recordDiagnostic(diagnostic: RequestDiagnostic) {
        scope.launch {
            mutatePersisted { state, today ->
                val prev = rolloverIfNeeded(state.byProvider[diagnostic.providerName] ?: ProviderUsageStats(), today)
                val updatedStats = if (diagnostic.elapsedMs > 0L) {
                    prev.copy(todayDateKey = today, lastLatencyMs = diagnostic.elapsedMs)
                } else {
                    prev
                }
                state.copy(
                    byProvider = state.byProvider + (diagnostic.providerName to updatedStats),
                    lastDiagnostic = diagnostic,
                )
            }
        }
    }

    override suspend fun resetAll() {
        sessionState.value = emptyMap()
        writeMutex.withLock {
            context.usageDataStore.edit { prefs ->
                prefs.remove(Keys.USAGE_JSON)
            }
        }
    }

    private suspend fun mutatePersisted(
        transform: (PersistedUsageState, String) -> PersistedUsageState,
    ) {
        val today = dateKeyProvider()
        writeMutex.withLock {
            context.usageDataStore.edit { prefs ->
                val current = prefs[Keys.USAGE_JSON]
                    ?.let { raw -> runCatching { json.decodeFromString<PersistedUsageState>(raw) }.getOrNull() }
                    ?: PersistedUsageState()
                val next = transform(current, today)
                prefs[Keys.USAGE_JSON] = json.encodeToString(next)
            }
        }
    }

    companion object {
        fun rolloverIfNeeded(stats: ProviderUsageStats, todayDateKey: String): ProviderUsageStats =
            if (stats.todayDateKey == todayDateKey) {
                stats
            } else {
                stats.copy(
                    todayDateKey = todayDateKey,
                    todayRequests = 0,
                    todayTokens = 0L,
                )
            }
    }
}
