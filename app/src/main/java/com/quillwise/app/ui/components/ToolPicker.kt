package com.quillwise.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.ShortText
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.quillwise.app.data.ai.WritingTool

@Composable
fun ToolPicker(
    selected: WritingTool?,
    enabled: Boolean,
    onSelect: (WritingTool) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WritingTool.entries.forEach { tool ->
            FilterChip(
                selected = selected == tool,
                enabled = enabled,
                onClick = { onSelect(tool) },
                label = { Text(tool.label) },
                leadingIcon = {
                    Icon(
                        imageVector = toolIcon(tool),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }
    }
}

internal fun toolIcon(tool: WritingTool): ImageVector = when (tool) {
    WritingTool.HUMANIZE -> Icons.Outlined.Psychology
    WritingTool.REPHRASE -> Icons.Outlined.AutoAwesome
    WritingTool.FIX -> Icons.Outlined.AutoFixHigh
    WritingTool.SYNONYMS -> Icons.Outlined.SwapHoriz
    WritingTool.ANTONYMS -> Icons.Outlined.CompareArrows
    WritingTool.SUMMARISE -> Icons.Outlined.ShortText
    WritingTool.EXPLAIN -> Icons.Outlined.Lightbulb
    WritingTool.DEFINE -> Icons.Outlined.MenuBook
}
