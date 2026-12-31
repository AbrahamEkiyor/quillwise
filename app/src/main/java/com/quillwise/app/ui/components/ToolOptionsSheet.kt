package com.quillwise.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode
import com.quillwise.app.data.ai.WritingTool

/**
 * Single compact row at the bottom of the editor card showing the active tool
 * selector pill (which opens [ToolOptionsSheet]) alongside the Run / Stop action.
 */
@Composable
fun CompactToolSelectorBar(
    selectedTool: WritingTool,
    paraphraseMode: ParaphraseMode,
    humanizeIntensity: HumanizeIntensity,
    isStreaming: Boolean,
    onOpenSheet: () -> Unit,
    onRun: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val summaryLabel = when (selectedTool) {
        WritingTool.REPHRASE -> "${selectedTool.label} · ${paraphraseMode.label}"
        WritingTool.HUMANIZE -> "${selectedTool.label} · ${humanizeIntensity.label}"
        else -> selectedTool.label
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            Surface(
                onClick = onOpenSheet,
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("tool_selector_button"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = toolIcon(selectedTool),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = summaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Choose writing tool",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (isStreaming) {
            Button(
                onClick = onCancel,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("stop_transform_button"),
            ) {
                Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Stop")
            }
        } else {
            Button(
                onClick = onRun,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("run_transform_button"),
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Run")
            }
        }
    }
}

/**
 * Unified modal bottom sheet containing all writing tools plus inline sub-options
 * for Rephrase (paraphrase modes) and Humanize (intensity and style).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ToolOptionsSheet(
    selectedTool: WritingTool,
    paraphraseMode: ParaphraseMode,
    humanizeIntensity: HumanizeIntensity,
    humanizeStyle: HumanizeStyle,
    activeProvider: AiProviderType,
    activeModelId: String,
    configuredProviders: Set<AiProviderType>,
    onSelectProvider: (AiProviderType) -> Unit,
    onSelectModel: (AiProviderType, String) -> Unit,
    onSelectTool: (WritingTool) -> Unit,
    onSelectParaphraseMode: (ParaphraseMode) -> Unit,
    onSelectHumanizeIntensity: (HumanizeIntensity) -> Unit,
    onSelectHumanizeStyle: (HumanizeStyle) -> Unit,
    onRun: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val toolRows = WritingTool.entries.chunked(2)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Writing tools",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = activeProvider.displayModelLabel(activeModelId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    toolRows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { tool ->
                                val isSelected = tool == selectedTool
                                Surface(
                                    onClick = {
                                        onSelectTool(tool)
                                        if (tool != WritingTool.REPHRASE && tool != WritingTool.HUMANIZE) {
                                            onDismiss()
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLowest
                                    },
                                    contentColor = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                        },
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 52.dp)
                                        .testTag("tool_option_${tool.name.lowercase()}"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = toolIcon(tool),
                                            contentDescription = null,
                                            tint = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            text = tool.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = selectedTool == WritingTool.REPHRASE,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Text(
                            text = "Paraphrase mode",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ParaphraseMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = paraphraseMode == mode,
                                    onClick = { onSelectParaphraseMode(mode) },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                                    modifier = Modifier.testTag("paraphrase_mode_${mode.name.lowercase()}"),
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = selectedTool == WritingTool.HUMANIZE,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Intensity",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                HumanizeIntensity.entries.forEach { level ->
                                    FilterChip(
                                        selected = humanizeIntensity == level,
                                        onClick = { onSelectHumanizeIntensity(level) },
                                        label = { Text(level.label, style = MaterialTheme.typography.labelMedium) },
                                        modifier = Modifier.testTag("humanize_intensity_${level.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Style",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                HumanizeStyle.entries.forEach { style ->
                                    FilterChip(
                                        selected = humanizeStyle == style,
                                        onClick = { onSelectHumanizeStyle(style) },
                                        label = { Text(style.label, style = MaterialTheme.typography.labelMedium) },
                                        modifier = Modifier.testTag("humanize_style_${style.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "AI provider & model",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AiProviderType.entries.forEach { provider ->
                            val isConfigured = provider in configuredProviders
                            FilterChip(
                                selected = activeProvider == provider,
                                onClick = { onSelectProvider(provider) },
                                label = { Text(provider.label, style = MaterialTheme.typography.labelMedium) },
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
                                modifier = Modifier.testTag("sheet_provider_${provider.name.lowercase()}"),
                            )
                        }
                    }
                    if (activeProvider.presets.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            activeProvider.presets.forEach { preset ->
                                FilterChip(
                                    selected = activeModelId == preset.id,
                                    onClick = { onSelectModel(activeProvider, preset.id) },
                                    label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
                                    modifier = Modifier.testTag("sheet_model_${preset.id.lowercase().replace('.', '_').replace('-', '_')}"),
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (activeModelId.isNotBlank()) {
                                "Custom model: $activeModelId"
                            } else {
                                "Configure your custom HTTPS endpoint and model ID in Settings."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("tool_sheet_done_button"),
                ) {
                    Text("Done")
                }
                Button(
                    onClick = {
                        onDismiss()
                        onRun()
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .testTag("tool_sheet_run_button"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Run ${selectedTool.label}")
                }
            }
        }
    }
}
