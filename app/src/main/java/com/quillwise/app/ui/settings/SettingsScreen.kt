package com.quillwise.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.ai.formatElapsedSeconds
import com.quillwise.app.data.local.ThemeMode
import com.quillwise.app.ui.components.UsageBreakdownCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val keyState by viewModel.keyState.collectAsState()
    val usage by viewModel.usage.collectAsState()
    val networkCheckState by viewModel.networkCheckState.collectAsState()
    val selectedProvider = keyState.selectedProvider
    val activeModelId = settings.modelIdFor(selectedProvider)

    var keyDraft by remember(selectedProvider) { mutableStateOf("") }
    var showKey by remember(selectedProvider) { mutableStateOf(false) }
    var baseUrlDraft by remember(selectedProvider, settings.customBaseUrl) {
        mutableStateOf(settings.customBaseUrl)
    }
    var modelIdDraft by remember(selectedProvider, activeModelId) {
        mutableStateOf(activeModelId)
    }

    val isCustomUrlDirty = baseUrlDraft.trim() != settings.customBaseUrl.trim()
    val isCustomUrlValid = baseUrlDraft.isBlank() || AiProviderType.isValidHttpsBaseUrl(baseUrlDraft)
    val isModelIdDirty = modelIdDraft.trim() != activeModelId.trim()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = "${selectedProvider.label} API Key") {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AiProviderType.entries.forEach { provider ->
                        val isConfigured = provider in keyState.configuredProviders
                        FilterChip(
                            selected = selectedProvider == provider,
                            onClick = { viewModel.selectProvider(provider) },
                            label = { Text(provider.label) },
                            leadingIcon = if (isConfigured) {
                                {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "${provider.label} key saved",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.testTag("settings_provider_${provider.name.lowercase()}"),
                        )
                    }
                }
                Text(
                    text = selectedProvider.keySetupNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AnimatedVisibility(
                    visible = selectedProvider.supportsCustomBaseUrl,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = baseUrlDraft,
                            onValueChange = { baseUrlDraft = it },
                            label = { Text("HTTPS base URL") },
                            placeholder = { Text("https://api.example.com/v1") },
                            singleLine = true,
                            isError = !isCustomUrlValid,
                            supportingText = if (!isCustomUrlValid) {
                                { Text("Enter a valid https:// URL (cleartext HTTP is blocked).") }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_base_url_input"),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                enabled = isCustomUrlDirty && AiProviderType.isValidHttpsBaseUrl(baseUrlDraft),
                                onClick = { viewModel.updateCustomBaseUrl(baseUrlDraft.trim()) },
                                modifier = Modifier.testTag("save_base_url_button"),
                            ) {
                                Text("Save URL")
                            }
                            if (!isCustomUrlDirty && settings.customBaseUrl.isNotBlank()) {
                                Text(
                                    text = "URL saved",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
                if (keyState.hasApiKey) {
                    Text(
                        text = "Saved key: ${keyState.maskedKey}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    label = {
                        Text(
                            if (keyState.hasApiKey) {
                                "Replace ${selectedProvider.label} API key"
                            } else {
                                "Enter ${selectedProvider.label} API key"
                            },
                        )
                    },
                    placeholder = { Text(selectedProvider.keyHint) },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showKey) "Hide key" else "Show key",
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("api_key_input"),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        enabled = keyDraft.isNotBlank(),
                        onClick = {
                            viewModel.saveApiKey(keyDraft)
                            keyDraft = ""
                        },
                        modifier = Modifier.testTag("save_key_button"),
                    ) {
                        Text("Save key")
                    }
                    OutlinedButton(
                        enabled = keyState.hasApiKey && keyState.testState !is ConnectionTestState.Testing,
                        onClick = viewModel::testConnection,
                        modifier = Modifier.testTag("test_connection_button"),
                    ) {
                        Text("Test connection")
                    }
                    if (keyState.hasApiKey) {
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = viewModel::clearApiKey,
                            modifier = Modifier.testTag("clear_key_button"),
                        ) {
                            Text("Clear")
                        }
                    }
                }
                ConnectionStatusRow(
                    state = keyState.testState,
                    lastLatencyMs = usage.statsFor(selectedProvider).lastLatencyMs,
                    onCancel = viewModel::cancelConnectionTest,
                )
            }

            SectionCard(title = "${selectedProvider.label} Model") {
                selectedProvider.presets.forEach { preset ->
                    val isSelected = activeModelId == preset.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { viewModel.updateProviderModelId(selectedProvider, preset.id) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { viewModel.updateProviderModelId(selectedProvider, preset.id) },
                        )
                        Column(modifier = Modifier.padding(start = 6.dp)) {
                            Text(preset.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                preset.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = selectedProvider.allowsCustomModelId,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = modelIdDraft,
                            onValueChange = { modelIdDraft = it },
                            label = {
                                Text(
                                    if (selectedProvider.presets.isEmpty()) {
                                        "Model ID"
                                    } else {
                                        "Custom Model ID override"
                                    },
                                )
                            },
                            placeholder = {
                                Text(
                                    selectedProvider.defaultModelId()
                                        .ifBlank { "e.g. openai/gpt-4o-mini" },
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("model_id_input"),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                enabled = isModelIdDirty && modelIdDraft.isNotBlank(),
                                onClick = {
                                    viewModel.updateProviderModelId(
                                        selectedProvider,
                                        modelIdDraft.trim(),
                                    )
                                },
                                modifier = Modifier.testTag("save_model_id_button"),
                            ) {
                                Text("Save model")
                            }
                            if (!isModelIdDirty && activeModelId.isNotBlank() &&
                                selectedProvider.presets.none { it.id == activeModelId }
                            ) {
                                Text(
                                    text = "Using custom model",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            UsageBreakdownCard(
                selectedProvider = selectedProvider,
                usage = usage,
                onResetStats = viewModel::resetUsageStats,
                isCheckingNetwork = networkCheckState is NetworkCheckState.Checking,
                networkReport = (networkCheckState as? NetworkCheckState.Done)?.report,
                onRunNetworkCheck = viewModel::runNetworkCheck,
            )

            SectionCard(title = "Defaults") {
                Text("Paraphrase mode", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ParaphraseMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.defaultParaphraseMode == mode,
                            onClick = { viewModel.updateParaphraseMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Text("Humanize intensity", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HumanizeIntensity.entries.forEach { level ->
                        FilterChip(
                            selected = settings.defaultHumanizeIntensity == level,
                            onClick = { viewModel.updateHumanizeIntensity(level) },
                            label = { Text(level.label) },
                        )
                    }
                }
                Text("Humanize style", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HumanizeStyle.entries.forEach { style ->
                        FilterChip(
                            selected = settings.defaultHumanizeStyle == style,
                            onClick = { viewModel.updateHumanizeStyle(style) },
                            label = { Text(style.label) },
                        )
                    }
                }
            }

            SectionCard(title = "Appearance & Privacy") {
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.updateThemeMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Save history locally", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Keep recent transforms in on-device storage only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.saveHistory,
                        onCheckedChange = viewModel::updateSaveHistory,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ConnectionStatusRow(
    state: ConnectionTestState,
    lastLatencyMs: Long?,
    onCancel: () -> Unit,
) {
    when (state) {
        ConnectionTestState.Idle -> Unit
        ConnectionTestState.Testing -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                text = "Testing connection…",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_connection_test_button"),
            ) {
                Text("Cancel")
            }
        }
        ConnectionTestState.Success -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = lastLatencyMs?.let { "Connection succeeded (${formatElapsedSeconds(it)})." }
                    ?: "Connection succeeded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        is ConnectionTestState.Failure -> Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Text(
                state.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
