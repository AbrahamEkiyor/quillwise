package com.quillwise.app.ui.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quillwise.app.data.ai.MAX_INPUT_CHARS
import com.quillwise.app.data.ai.WritingTool
import com.quillwise.app.ui.components.ChipsGrid
import com.quillwise.app.ui.components.CompactToolSelectorBar
import com.quillwise.app.ui.components.DiffText
import com.quillwise.app.ui.components.ErrorBanner
import com.quillwise.app.ui.components.OptionCardsList
import com.quillwise.app.ui.components.ToolOptionsSheet
import com.quillwise.app.ui.components.UsageGaugePill
import com.quillwise.app.ui.components.UsageQuickSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainEditorScreen(
    viewModel: EditorViewModel,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val usage by viewModel.usage.collectAsState()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showToolSheet by rememberSaveable { mutableStateOf(false) }
    var showUsageSheet by rememberSaveable { mutableStateOf(false) }
    var preferEditorExpanded by rememberSaveable { mutableStateOf(true) }

    val hasResultOrActive = state.isStreaming || state.rawOutput.isNotEmpty() || state.error != null
    val targetEditorWeight = if (preferEditorExpanded || !hasResultOrActive) 0.68f else 0.40f
    val animatedEditorWeight by animateFloatAsState(
        targetValue = targetEditorWeight,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "editor_weight",
    )
    val animatedOutputWeight = (1f - animatedEditorWeight).coerceAtLeast(0.28f)

    LaunchedEffect(Unit) {
        viewModel.refreshApiKeyState()
    }

    fun runTransformFromUi(likedOption: String? = null, note: String? = null) {
        focusManager.clearFocus()
        preferEditorExpanded = false
        viewModel.runTransform(likedOption = likedOption, note = note)
    }

    fun copyToClipboard(text: String, label: String = "Copied") {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Quillwise", text))
        scope.launch { snackbarHostState.showSnackbar(label) }
    }

    fun pasteFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!pasted.isNullOrEmpty()) {
            viewModel.setInput(pasted)
        } else {
            scope.launch { snackbarHostState.showSnackbar("Clipboard is empty") }
        }
    }

    if (showToolSheet) {
        ToolOptionsSheet(
            selectedTool = state.selectedTool,
            paraphraseMode = state.paraphraseMode,
            humanizeIntensity = state.humanizeIntensity,
            humanizeStyle = state.humanizeStyle,
            activeProvider = state.activeProvider,
            activeModelId = state.activeModelId,
            configuredProviders = state.configuredProviders,
            onSelectProvider = viewModel::selectProvider,
            onSelectModel = viewModel::selectModel,
            onSelectTool = viewModel::selectTool,
            onSelectParaphraseMode = viewModel::selectParaphraseMode,
            onSelectHumanizeIntensity = viewModel::selectHumanizeIntensity,
            onSelectHumanizeStyle = viewModel::selectHumanizeStyle,
            onRun = { runTransformFromUi() },
            onDismiss = { showToolSheet = false },
        )
    }

    state.refinementTarget?.let { target ->
        RefinementDialog(
            likedOption = target,
            onDismiss = viewModel::dismissRefinementDialog,
            onSubmit = { note -> runTransformFromUi(likedOption = target, note = note) },
        )
    }

    if (showUsageSheet) {
        UsageQuickSheet(
            activeProvider = state.activeProvider,
            usage = usage,
            onOpenSettings = onOpenSettings,
            onDismiss = { showUsageSheet = false },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Quillwise", fontWeight = FontWeight.SemiBold) },
                actions = {
                    UsageGaugePill(
                        provider = state.activeProvider,
                        stats = usage.statsFor(state.activeProvider),
                        onClick = { showUsageSheet = true },
                    )
                    IconButton(onClick = onOpenHistory, modifier = Modifier.testTag("history_button")) {
                        Icon(Icons.Outlined.History, contentDescription = "History")
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("settings_button")) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (!state.hasApiKey) {
                ApiKeyBanner(
                    providerLabel = state.activeProvider.label,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val isWide = maxWidth >= 600.dp
                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        InputCard(
                            state = state,
                            onInputChange = viewModel::setInput,
                            onEditorFocused = { if (!state.isStreaming) preferEditorExpanded = true },
                            onPaste = ::pasteFromClipboard,
                            onUndo = viewModel::undo,
                            onCopy = { copyToClipboard(state.inputText, "Input copied") },
                            onClear = {
                                viewModel.clear()
                                preferEditorExpanded = true
                            },
                            onOpenToolSheet = { showToolSheet = true },
                            onRun = { runTransformFromUi() },
                            onCancel = viewModel::cancelTransform,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        OutputCard(
                            state = state,
                            onToggleDiff = viewModel::toggleDiff,
                            onApply = {
                                viewModel.applyResult(it)
                                preferEditorExpanded = true
                                scope.launch { snackbarHostState.showSnackbar("Applied to editor") }
                            },
                            onCopy = { copyToClipboard(it) },
                            onRetry = { runTransformFromUi() },
                            onMoreLikeThis = { viewModel.openRefinementDialog(it) },
                            onOpenSettings = onOpenSettings,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        InputCard(
                            state = state,
                            onInputChange = viewModel::setInput,
                            onEditorFocused = { if (!state.isStreaming) preferEditorExpanded = true },
                            onPaste = ::pasteFromClipboard,
                            onUndo = viewModel::undo,
                            onCopy = { copyToClipboard(state.inputText, "Input copied") },
                            onClear = {
                                viewModel.clear()
                                preferEditorExpanded = true
                            },
                            onOpenToolSheet = { showToolSheet = true },
                            onRun = { runTransformFromUi() },
                            onCancel = viewModel::cancelTransform,
                            modifier = Modifier
                                .weight(animatedEditorWeight)
                                .fillMaxWidth(),
                        )
                        OutputCard(
                            state = state,
                            onToggleDiff = viewModel::toggleDiff,
                            onApply = {
                                viewModel.applyResult(it)
                                preferEditorExpanded = true
                                scope.launch { snackbarHostState.showSnackbar("Applied to editor") }
                            },
                            onCopy = { copyToClipboard(it) },
                            onRetry = { runTransformFromUi() },
                            onMoreLikeThis = { viewModel.openRefinementDialog(it) },
                            onOpenSettings = onOpenSettings,
                            modifier = Modifier
                                .weight(animatedOutputWeight)
                                .fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApiKeyBanner(
    providerLabel: String,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = "Add your $providerLabel API key to start transforming text.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenSettings) {
                Text("Set up")
            }
        }
    }
}

@Composable
private fun InputCard(
    state: EditorUiState,
    onInputChange: (String) -> Unit,
    onEditorFocused: () -> Unit,
    onPaste: () -> Unit,
    onUndo: () -> Unit,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onOpenToolSheet: () -> Unit,
    onRun: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val overLimit = state.inputText.length > MAX_INPUT_CHARS

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onUndo,
                    enabled = state.previousText != null,
                    modifier = Modifier.testTag("undo_input_button"),
                ) {
                    Icon(Icons.Outlined.Undo, contentDescription = "Undo")
                }
                IconButton(
                    onClick = onPaste,
                    modifier = Modifier.testTag("paste_input_button"),
                ) {
                    Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste")
                }
                IconButton(
                    onClick = onCopy,
                    enabled = state.inputText.isNotEmpty(),
                    modifier = Modifier.testTag("copy_input_button"),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy input")
                }
                IconButton(
                    onClick = onClear,
                    enabled = state.inputText.isNotEmpty(),
                    modifier = Modifier.testTag("clear_input_button"),
                ) {
                    Icon(Icons.Outlined.Clear, contentDescription = "Clear")
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "%,d / %,d".format(state.inputText.length, MAX_INPUT_CHARS),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (overLimit) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            TextField(
                value = state.inputText,
                onValueChange = onInputChange,
                placeholder = { Text("Paste or type your text here…") },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) onEditorFocused() }
                    .testTag("editor_text_field"),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                textStyle = MaterialTheme.typography.bodyLarge,
            )

            state.validationMessage?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            CompactToolSelectorBar(
                selectedTool = state.selectedTool,
                paraphraseMode = state.paraphraseMode,
                humanizeIntensity = state.humanizeIntensity,
                isStreaming = state.isStreaming,
                onOpenSheet = onOpenToolSheet,
                onRun = onRun,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun OutputCard(
    state: EditorUiState,
    onToggleDiff: () -> Unit,
    onApply: (String) -> Unit,
    onCopy: (String) -> Unit,
    onRetry: () -> Unit,
    onMoreLikeThis: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canDiff = state.selectedTool == WritingTool.FIX ||
        state.selectedTool == WritingTool.HUMANIZE ||
        state.selectedTool == WritingTool.REPHRASE

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        state.selectedTool == WritingTool.REPHRASE -> "Rephrase · ${state.paraphraseMode.label}"
                        state.selectedTool == WritingTool.HUMANIZE -> "Humanize · ${state.humanizeIntensity.label}"
                        else -> state.selectedTool.label
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                if (canDiff && state.rawOutput.isNotEmpty()) {
                    FilledTonalIconToggleButton(
                        checked = state.showDiff,
                        onCheckedChange = { onToggleDiff() },
                    ) {
                        Icon(
                            Icons.Outlined.Difference,
                            contentDescription = "Toggle diff highlight",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (state.isStreaming) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.error?.let { err ->
                    ErrorBanner(
                        error = err,
                        onRetry = onRetry,
                        onOpenSettings = onOpenSettings,
                    )
                }

                if (state.rawOutput.isEmpty() && !state.isStreaming && state.error == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Choose a tool and tap Run to see results here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (state.selectedTool.isListOutput && state.listItems.isNotEmpty()) {
                    when (state.selectedTool) {
                        WritingTool.REPHRASE -> OptionCardsList(
                            items = state.listItems,
                            showDiff = state.showDiff,
                            original = state.lastSourceInput,
                            onApply = onApply,
                            onCopy = onCopy,
                            onMoreLikeThis = onMoreLikeThis,
                        )
                        WritingTool.SYNONYMS, WritingTool.ANTONYMS -> ChipsGrid(
                            items = state.listItems,
                            onApply = onApply,
                            onCopy = onCopy,
                        )
                        else -> Unit
                    }
                } else if (state.rawOutput.isNotEmpty()) {
                    DiffText(
                        original = state.lastSourceInput,
                        updated = state.rawOutput,
                        showDiff = canDiff && state.showDiff,
                    )
                    if (!state.isStreaming) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.selectedTool != WritingTool.EXPLAIN && state.selectedTool != WritingTool.DEFINE) {
                                Button(onClick = { onApply(state.rawOutput) }) {
                                    Text("Apply")
                                }
                            }
                            TextButton(onClick = { onCopy(state.rawOutput) }) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Copy")
                            }
                            if (state.selectedTool == WritingTool.HUMANIZE || state.selectedTool == WritingTool.FIX) {
                                TextButton(onClick = onRetry) {
                                    Text("Try another")
                                }
                            }
                        }
                    }
                }

                if (state.selectedTool == WritingTool.HUMANIZE && state.rawOutput.isNotEmpty() && !state.isStreaming) {
                    Text(
                        text = "Tip: Humanize improves natural flow and readability — always review facts before publishing.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RefinementDialog(
    likedOption: String,
    onDismiss: () -> Unit,
    onSubmit: (String?) -> Unit,
) {
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("More like this") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = likedOption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Optional tweak (e.g. shorter, warmer)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSubmit(note.trim().takeIf { it.isNotEmpty() }) }) {
                Text("Generate")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
