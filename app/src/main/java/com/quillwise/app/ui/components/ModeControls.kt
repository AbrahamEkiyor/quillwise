package com.quillwise.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.quillwise.app.data.ai.HumanizeIntensity
import com.quillwise.app.data.ai.HumanizeStyle
import com.quillwise.app.data.ai.ParaphraseMode

@Composable
fun ParaphraseModeRow(
    selected: ParaphraseMode,
    onSelect: (ParaphraseMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ParaphraseMode.entries.forEach { mode ->
                FilterChip(
                    selected = selected == mode,
                    onClick = { onSelect(mode) },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}

@Composable
fun HumanizeControls(
    intensity: HumanizeIntensity,
    style: HumanizeStyle,
    onIntensity: (HumanizeIntensity) -> Unit,
    onStyle: (HumanizeStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HumanizeIntensity.entries.forEach { level ->
                FilterChip(
                    selected = intensity == level,
                    onClick = { onIntensity(level) },
                    label = { Text(level.label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HumanizeStyle.entries.forEach { tone ->
                FilterChip(
                    selected = style == tone,
                    onClick = { onStyle(tone) },
                    label = { Text(tone.label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}
