package com.quillwise.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.quillwise.app.data.local.AppSettings
import com.quillwise.app.ui.editor.EditorViewModel
import com.quillwise.app.ui.editor.MainEditorScreen
import com.quillwise.app.ui.history.HistoryScreen
import com.quillwise.app.ui.history.HistoryViewModel
import com.quillwise.app.ui.settings.SettingsScreen
import com.quillwise.app.ui.settings.SettingsViewModel
import com.quillwise.app.ui.theme.QuillwiseTheme

class MainActivity : ComponentActivity() {
    private var editorViewModelRef: EditorViewModel? = null
    private var navControllerRef: NavHostController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as QuillwiseApp).container
        val initialPrefill = intent?.getStringExtra(EXTRA_PREFILL_TEXT)
        val openSettings = intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) ?: false

        setContent {
            val settings by container.settingsStore.settings.collectAsState(initial = AppSettings())
            QuillwiseTheme(themeMode = settings.themeMode) {
                val navController = rememberNavController()
                navControllerRef = navController
                val editorVm: EditorViewModel = viewModel(
                    factory = simpleFactory {
                        EditorViewModel(
                            aiProvider = container.aiProvider,
                            apiKeyStore = container.apiKeyStore,
                            settingsRepository = container.settingsStore,
                            historyDao = container.historyDao,
                            usageRepository = container.usageStore,
                        )
                    },
                )
                editorViewModelRef = editorVm

                LaunchedEffect(savedInstanceState == null, initialPrefill, openSettings) {
                    if (savedInstanceState == null) {
                        if (!initialPrefill.isNullOrEmpty()) {
                            editorVm.prefillFromExternal(initialPrefill)
                        }
                        if (openSettings) {
                            navController.navigate(ROUTE_SETTINGS)
                        }
                    }
                }

                NavHost(navController = navController, startDestination = ROUTE_EDITOR) {
                    composable(ROUTE_EDITOR) {
                        MainEditorScreen(
                            viewModel = editorVm,
                            onOpenHistory = { navController.navigate(ROUTE_HISTORY) },
                            onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                        )
                    }
                    composable(ROUTE_HISTORY) {
                        val historyVm: HistoryViewModel = viewModel(
                            factory = simpleFactory { HistoryViewModel(container.historyDao) },
                        )
                        HistoryScreen(
                            viewModel = historyVm,
                            onBack = { navController.popBackStack() },
                            onRestore = { entry ->
                                editorVm.prefillFromExternal(entry.inputText)
                                navController.popBackStack()
                            },
                        )
                    }
                    composable(ROUTE_SETTINGS) {
                        val settingsVm: SettingsViewModel = viewModel(
                            factory = simpleFactory {
                                SettingsViewModel(
                                    aiProvider = container.aiProvider,
                                    apiKeyStore = container.apiKeyStore,
                                    settingsRepository = container.settingsStore,
                                    usageRepository = container.usageStore,
                                    networkChecker = container.networkChecker,
                                )
                            },
                        )
                        SettingsScreen(
                            viewModel = settingsVm,
                            onBack = {
                                editorVm.refreshApiKeyState()
                                navController.popBackStack()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val prefill = intent.getStringExtra(EXTRA_PREFILL_TEXT)
        if (!prefill.isNullOrEmpty()) {
            editorViewModelRef?.prefillFromExternal(prefill)
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            navControllerRef?.navigate(ROUTE_SETTINGS) {
                launchSingleTop = true
            }
        }
    }

    private fun <T : ViewModel> simpleFactory(creator: () -> T): ViewModelProvider.Factory =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = creator() as VM
        }

    companion object {
        const val EXTRA_PREFILL_TEXT = "com.quillwise.app.EXTRA_PREFILL_TEXT"
        const val EXTRA_OPEN_SETTINGS = "com.quillwise.app.EXTRA_OPEN_SETTINGS"
        private const val ROUTE_EDITOR = "editor"
        private const val ROUTE_HISTORY = "history"
        private const val ROUTE_SETTINGS = "settings"
    }
}
