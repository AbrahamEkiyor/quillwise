package com.quillwise.app.ui.processtext

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quillwise.app.MainActivity
import com.quillwise.app.QuillwiseApp
import com.quillwise.app.data.ai.WritingTool
import com.quillwise.app.data.local.AppSettings
import com.quillwise.app.ui.components.ChipsGrid
import com.quillwise.app.ui.components.DiffText
import com.quillwise.app.ui.components.ErrorBanner
import com.quillwise.app.ui.components.HumanizeControls
import com.quillwise.app.ui.components.OptionCardsList
import com.quillwise.app.ui.components.ParaphraseModeRow
import com.quillwise.app.ui.components.ToolPicker
import com.quillwise.app.ui.theme.QuillwiseTheme

class ProcessTextActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as QuillwiseApp).container
        val selectedText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        val isReadOnly = intent?.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false) ?: false

        setContent {
            val settings by container.settingsStore.settings.collectAsState(initial = AppSettings())
            QuillwiseTheme(themeMode = settings.themeMode) {
                val vm: ProcessTextViewModel = viewModel(
                    factory = object : ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : ViewModel> create(modelClass: Class<T>): T =
                            ProcessTextViewModel(
                                aiProvider = container.aiProvider,
                                apiKeyStore = container.apiKeyStore,
                                settingsRepository = container.settingsStore,
                                historyDao = container.historyDao,
                            ) as T
                    },
                )
                LaunchedEffect(Unit) {
                    if (savedInstanceState == null) {
                        vm.initText(selectedText, isReadOnly)
                    }
                }

                val state by vm.uiState.collectAsState()
                val primaryLabel = if (state.isReadOnly) "Copy" else "Replace"
                val canDiff = state.selectedTool == WritingTool.FIX ||
                    state.selectedTool == WritingTool.HUMANIZE ||
                    state.selectedTool == WritingTool.REPHRASE

                fun copyText(text: String) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Quillwise", text))
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
                }

                fun acceptText(text: String) {
                    if (state.isReadOnly) {
                        copyText(text)
                        finish()
                    } else {
                        val resultIntent = Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                        setResult(Activity.RESULT_OK, resultIntent)
                        finish()
                    }
                }

                fun openInEditor() {
                    val editorIntent = Intent(this, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_PREFILL_TEXT, state.sourceText)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(editorIntent)
                    finish()
                }

                fun openSettings() {
                    val settingsIntent = Intent(this, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_PREFILL_TEXT, state.sourceText)
                        putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(settingsIntent)
                    finish()
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) {
                            setResult(Activity.RESULT_CANCELED)
                            finish()
                        },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 560.dp)
                            .navigationBarsPadding()
                            .imePadding()
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() },
                            ) { /* consume touches inside sheet */ },
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp,
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Quillwise",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.weight(1f))
                                if (canDiff && state.rawOutput.isNotEmpty()) {
                                    FilledTonalIconToggleButton(
                                        checked = state.showDiff,
                                        onCheckedChange = { vm.toggleDiff() },
                                    ) {
                                        Icon(
                                            Icons.Outlined.Difference,
                                            contentDescription = "Toggle diff",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                IconButton(onClick = ::openInEditor) {
                                    Icon(
                                        Icons.Outlined.OpenInNew,
                                        contentDescription = "Open in editor",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(onClick = {
                                    setResult(Activity.RESULT_CANCELED)
                                    finish()
                                }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                                }
                            }

                            if (state.sourceText.isNotBlank()) {
                                Text(
                                    text = state.sourceText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
                                )
                            }

                            state.validationMessage?.let { msg ->
                                Text(
                                    text = msg,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                                )
                            }

                            ToolPicker(
                                selected = state.selectedTool,
                                enabled = state.validationMessage == null,
                                onSelect = vm::selectToolAndRun,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )

                            when (state.selectedTool) {
                                WritingTool.REPHRASE -> ParaphraseModeRow(
                                    selected = state.paraphraseMode,
                                    onSelect = vm::selectParaphraseMode,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                                WritingTool.HUMANIZE -> HumanizeControls(
                                    intensity = state.humanizeIntensity,
                                    style = state.humanizeStyle,
                                    onIntensity = vm::selectHumanizeIntensity,
                                    onStyle = vm::selectHumanizeStyle,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                                else -> Unit
                            }

                            if (state.isStreaming) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                state.error?.let { err ->
                                    ErrorBanner(
                                        error = err,
                                        onRetry = vm::retry,
                                        onOpenSettings = ::openSettings,
                                    )
                                }

                                if (state.selectedTool == null && state.error == null) {
                                    Text(
                                        text = "Pick a tool above. Your text stays on this device until you tap one.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else if (state.selectedTool?.isListOutput == true && state.listItems.isNotEmpty()) {
                                    when (state.selectedTool) {
                                        WritingTool.REPHRASE -> OptionCardsList(
                                            items = state.listItems,
                                            showDiff = state.showDiff,
                                            original = state.sourceText,
                                            primaryLabel = primaryLabel,
                                            onApply = ::acceptText,
                                            onCopy = ::copyText,
                                        )
                                        WritingTool.SYNONYMS, WritingTool.ANTONYMS -> ChipsGrid(
                                            items = state.listItems,
                                            onApply = ::acceptText,
                                            onCopy = ::copyText,
                                        )
                                        else -> Unit
                                    }
                                } else if (state.rawOutput.isNotEmpty()) {
                                    DiffText(
                                        original = state.sourceText,
                                        updated = state.rawOutput,
                                        showDiff = canDiff && state.showDiff,
                                    )
                                    if (!state.isStreaming) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (state.selectedTool != WritingTool.EXPLAIN &&
                                                state.selectedTool != WritingTool.DEFINE
                                            ) {
                                                Button(onClick = { acceptText(state.rawOutput) }) {
                                                    Text(primaryLabel)
                                                }
                                            }
                                            TextButton(onClick = { copyText(state.rawOutput) }) {
                                                Icon(
                                                    Icons.Outlined.ContentCopy,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                                Text(" Copy")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
