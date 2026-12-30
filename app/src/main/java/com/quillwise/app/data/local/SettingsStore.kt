package com.quillwise.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.quillwise.app.data.ai.GeminiModel
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

data class AppSettings(
    val model: GeminiModel = GeminiModel.HELIUM,
    val defaultParaphraseMode: ParaphraseMode = ParaphraseMode.STANDARD,
    val defaultHumanizeIntensity: HumanizeIntensity = HumanizeIntensity.BALANCED,
    val defaultHumanizeStyle: HumanizeStyle = HumanizeStyle.NATURAL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val saveHistory: Boolean = true,
)

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun updateModel(model: GeminiModel)
    suspend fun updateParaphraseMode(mode: ParaphraseMode)
    suspend fun updateHumanizeIntensity(intensity: HumanizeIntensity)
    suspend fun updateHumanizeStyle(style: HumanizeStyle)
    suspend fun updateThemeMode(themeMode: ThemeMode)
    suspend fun updateSaveHistory(enabled: Boolean)
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quillwise_settings",
)

class SettingsStore(private val context: Context) : SettingsRepository {
    private object Keys {
        val MODEL = stringPreferencesKey("model")
        val PARAPHRASE_MODE = stringPreferencesKey("default_paraphrase_mode")
        val HUMANIZE_INTENSITY = stringPreferencesKey("default_humanize_intensity")
        val HUMANIZE_STYLE = stringPreferencesKey("default_humanize_style")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SAVE_HISTORY = booleanPreferencesKey("save_history")
    }

    override val settings: Flow<AppSettings> = context.settingsDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
            AppSettings(
                model = GeminiModel.fromId(prefs[Keys.MODEL]),
                defaultParaphraseMode = enumOrDefault(prefs[Keys.PARAPHRASE_MODE], ParaphraseMode.STANDARD),
                defaultHumanizeIntensity = enumOrDefault(prefs[Keys.HUMANIZE_INTENSITY], HumanizeIntensity.BALANCED),
                defaultHumanizeStyle = enumOrDefault(prefs[Keys.HUMANIZE_STYLE], HumanizeStyle.NATURAL),
                themeMode = enumOrDefault(prefs[Keys.THEME_MODE], ThemeMode.SYSTEM),
                saveHistory = prefs[Keys.SAVE_HISTORY] ?: true,
            )
        }

    override suspend fun updateModel(model: GeminiModel) {
        context.settingsDataStore.edit { it[Keys.MODEL] = model.id }
    }

    override suspend fun updateParaphraseMode(mode: ParaphraseMode) {
        context.settingsDataStore.edit { it[Keys.PARAPHRASE_MODE] = mode.name }
    }

    override suspend fun updateHumanizeIntensity(intensity: HumanizeIntensity) {
        context.settingsDataStore.edit { it[Keys.HUMANIZE_INTENSITY] = intensity.name }
    }

    override suspend fun updateHumanizeStyle(style: HumanizeStyle) {
        context.settingsDataStore.edit { it[Keys.HUMANIZE_STYLE] = style.name }
    }

    override suspend fun updateThemeMode(themeMode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = themeMode.name }
    }

    override suspend fun updateSaveHistory(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SAVE_HISTORY] = enabled }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T =
        raw?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: fallback
}
