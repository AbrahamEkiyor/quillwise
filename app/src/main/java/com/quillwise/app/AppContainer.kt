package com.quillwise.app

import android.content.Context
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.AnthropicProvider
import com.quillwise.app.data.ai.GeminiInteractionsProvider
import com.quillwise.app.data.ai.NetworkReachabilityChecker
import com.quillwise.app.data.ai.OpenAiCompatibleProvider
import com.quillwise.app.data.ai.RoutingAiProvider
import com.quillwise.app.data.ai.SmartDualStackDns
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.HistoryDao
import com.quillwise.app.data.local.HistoryDatabase
import com.quillwise.app.data.local.SecureKeyStore
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.local.SettingsStore
import com.quillwise.app.data.local.UsageRepository
import com.quillwise.app.data.local.UsageStore
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val dualStackDns: SmartDualStackDns by lazy { SmartDualStackDns() }
    val networkChecker: NetworkReachabilityChecker by lazy { NetworkReachabilityChecker(appContext) }

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(dualStackDns)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val usageStore: UsageRepository by lazy { UsageStore(appContext) }

    val aiProvider: AiProvider by lazy {
        RoutingAiProvider(
            geminiProvider = GeminiInteractionsProvider(
                client = okHttpClient,
                usageRepository = usageStore,
                dualStackDns = dualStackDns,
            ),
            anthropicProvider = AnthropicProvider(
                client = okHttpClient,
                usageRepository = usageStore,
                dualStackDns = dualStackDns,
            ),
            openAiCompatibleProvider = OpenAiCompatibleProvider(
                client = okHttpClient,
                usageRepository = usageStore,
                dualStackDns = dualStackDns,
            ),
        )
    }
    val apiKeyStore: ApiKeyStore by lazy { SecureKeyStore(appContext) }
    val settingsStore: SettingsRepository by lazy { SettingsStore(appContext) }
    val historyDao: HistoryDao by lazy { HistoryDatabase.getInstance(appContext).historyDao() }
}
