package com.quillwise.app

import android.content.Context
import com.quillwise.app.data.ai.AiProvider
import com.quillwise.app.data.ai.GeminiInteractionsProvider
import com.quillwise.app.data.local.ApiKeyStore
import com.quillwise.app.data.local.HistoryDao
import com.quillwise.app.data.local.HistoryDatabase
import com.quillwise.app.data.local.SecureKeyStore
import com.quillwise.app.data.local.SettingsRepository
import com.quillwise.app.data.local.SettingsStore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    val aiProvider: AiProvider by lazy { GeminiInteractionsProvider(okHttpClient) }
    val apiKeyStore: ApiKeyStore by lazy { SecureKeyStore(appContext) }
    val settingsStore: SettingsRepository by lazy { SettingsStore(appContext) }
    val historyDao: HistoryDao by lazy { HistoryDatabase.getInstance(appContext).historyDao() }
}
