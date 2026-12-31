package com.quillwise.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quillwise.app.data.ai.AiProviderType
import com.quillwise.app.data.ai.DiagnosticOutcome
import com.quillwise.app.data.ai.FamilyProbeResult
import com.quillwise.app.data.ai.GaugeSeverity
import com.quillwise.app.data.ai.NetworkCheckReport
import com.quillwise.app.data.ai.ProviderUsageStats
import com.quillwise.app.data.ai.RateLimitSnapshot
import com.quillwise.app.data.ai.RequestDiagnostic
import com.quillwise.app.data.ai.SessionUsageCounter
import com.quillwise.app.data.ai.UsageUiSnapshot
import com.quillwise.app.data.ai.formatCompactCount
import com.quillwise.app.data.ai.formatElapsedSeconds
import kotlin.math.roundToInt

@Composable
private fun gaugeColor(severity: GaugeSeverity): Color = when (severity) {
    GaugeSeverity.HEALTHY -> MaterialTheme.colorScheme.primary
    GaugeSeverity.CAUTION -> MaterialTheme.colorScheme.tertiary
    GaugeSeverity.CRITICAL -> MaterialTheme.colorScheme.error
    GaugeSeverity.UNKNOWN -> MaterialTheme.colorScheme.primary
}

/**
 * Compact pill placed in the Editor top bar showing either live server quota
 * remaining (%) when rate-limit headers exist or today's token/request tally.
 */
@Composable
fun UsageGaugePill(
    provider: AiProviderType,
    stats: ProviderUsageStats,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rateLimit = stats.latestRateLimit
    val remainingFraction = rateLimit?.mostConstrainedFraction()
    val severity = rateLimit?.severity() ?: GaugeSeverity.UNKNOWN
    val accent = gaugeColor(severity)

    val labelText = when {
        rateLimit?.retryAfterSeconds != null && rateLimit.retryAfterSeconds > 0 -> "Limit"
        remainingFraction != null -> "${(remainingFraction * 100f).roundToInt()}%"
        stats.todayTokens > 0L -> "${formatCompactCount(stats.todayTokens)} tok"
        stats.todayRequests > 0 -> "${stats.todayRequests} req"
        else -> "Usage"
    }

    val a11yDescription = when {
        remainingFraction != null ->
            "${provider.label} usage gauge, ${(remainingFraction * 100f).roundToInt()} percent remaining. Tap for details."
        stats.todayTokens > 0L || stats.todayRequests > 0 ->
            "${provider.label} usage today: ${stats.todayTokens} tokens, ${stats.todayRequests} requests. Tap for details."
        else -> "View ${provider.label} API usage and rate limits."
    }

    Box(
        modifier = modifier.heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(16.dp),
            color = when (severity) {
                GaugeSeverity.CRITICAL -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = when (severity) {
                GaugeSeverity.CRITICAL -> MaterialTheme.colorScheme.onErrorContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            border = BorderStroke(
                width = 1.dp,
                color = when (severity) {
                    GaugeSeverity.CRITICAL -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                    GaugeSeverity.CAUTION -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)
                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                },
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("usage_gauge_pill"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (remainingFraction != null) {
                    MiniGaugeArc(
                        fraction = remainingFraction,
                        color = accent,
                        trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = a11yDescription,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MiniGaugeArc(
    fraction: Float,
    color: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "mini_gauge_arc",
    )
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = trackColor,
            startAngle = 140f,
            sweepAngle = 260f,
            useCenter = false,
            style = stroke,
        )
        if (animated > 0f) {
            drawArc(
                color = color,
                startAngle = 140f,
                sweepAngle = 260f * animated,
                useCenter = false,
                style = stroke,
            )
        }
    }
}

/**
 * Quick-view modal sheet opened when tapping [UsageGaugePill] from the Editor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageQuickSheet(
    activeProvider: AiProviderType,
    usage: UsageUiSnapshot,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val stats = usage.statsFor(activeProvider)
    val session = usage.sessionFor(activeProvider)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DataUsage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "${activeProvider.label} usage",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                stats.lastLatencyMs?.let { ms ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = "Last ${formatElapsedSeconds(ms)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            RateLimitSection(
                providerLabel = activeProvider.label,
                rateLimit = stats.latestRateLimit,
            )

            UsageMetricTilesRow(
                session = session,
                stats = stats,
            )

            usage.lastDiagnostic?.takeIf { it.provider == activeProvider }?.let { diag ->
                DiagnosticSummaryRow(diag)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("usage_sheet_close_button"),
                ) {
                    Text("Close")
                }
                Button(
                    onClick = {
                        onDismiss()
                        onOpenSettings()
                    },
                    modifier = Modifier
                        .weight(1.3f)
                        .heightIn(min = 48.dp)
                        .testTag("usage_sheet_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Breakdown")
                }
            }
        }
    }
}

/**
 * Full per-provider API usage & rate-limit breakdown card for SettingsScreen.
 */
@Composable
fun UsageBreakdownCard(
    selectedProvider: AiProviderType,
    usage: UsageUiSnapshot,
    onResetStats: () -> Unit,
    isCheckingNetwork: Boolean = false,
    networkReport: NetworkCheckReport? = null,
    onRunNetworkCheck: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var showResetConfirm by remember { mutableStateOf(false) }
    val stats = usage.statsFor(selectedProvider)
    val session = usage.sessionFor(selectedProvider)
    val providersWithUsage = AiProviderType.entries.filter {
        val s = usage.statsFor(it)
        s.allTimeRequests > 0 || s.allTimeTokens > 0L || s.latestRateLimit != null
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset usage stats?") },
            text = {
                Text("This clears locally recorded token counts, request totals, cached rate-limit readings, and the last diagnostic entry.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetStats()
                    },
                    modifier = Modifier.testTag("confirm_reset_usage_button"),
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("usage_breakdown_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Usage & Quotas (${selectedProvider.label})",
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    onClick = { showResetConfirm = true },
                    enabled = providersWithUsage.isNotEmpty() || usage.lastDiagnostic != null,
                    modifier = Modifier.testTag("reset_usage_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Reset")
                }
            }

            RateLimitSection(
                providerLabel = selectedProvider.label,
                rateLimit = stats.latestRateLimit,
            )

            UsageMetricTilesRow(
                session = session,
                stats = stats,
            )

            AnimatedVisibility(
                visible = providersWithUsage.size > 1,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Text(
                        text = "All providers (all-time)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    providersWithUsage.forEach { provider ->
                        val pStats = usage.statsFor(provider)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = provider.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (provider == selectedProvider) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text(
                                text = "${formatCompactCount(pStats.allTimeTokens)} tok · ${pStats.allTimeRequests} req",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            usage.lastDiagnostic?.let { diag ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DiagnosticSummaryRow(diag)
            }

            if (onRunNetworkCheck != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Connectivity check",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        enabled = !isCheckingNetwork,
                        onClick = onRunNetworkCheck,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("run_network_check_button"),
                    ) {
                        if (isCheckingNetwork) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Checking…")
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.NetworkCheck,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Network check")
                        }
                    }
                }
                networkReport?.let { report ->
                    NetworkReportPanel(report)
                }
            }
        }
    }
}

@Composable
private fun NetworkReportPanel(report: NetworkCheckReport) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("network_check_report"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = report.hostLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            NetworkReportLine(
                label = "Network",
                value = "${report.transportLabel} · ${if (report.isValidated) "Validated" else "Unvalidated"}",
                isAlert = !report.isValidated,
            )
            NetworkReportLine(
                label = "Data Saver",
                value = if (report.isDataSaverOn) "On (may block background data)" else "Off",
                isAlert = report.isDataSaverOn,
            )
            NetworkReportProbeLine("IPv4 (port 443)", report.ipv4Result)
            NetworkReportProbeLine("IPv6 (port 443)", report.ipv6Result)
        }
    }
}

@Composable
private fun NetworkReportLine(label: String, value: String, isAlert: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = if (isAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun NetworkReportProbeLine(label: String, result: FamilyProbeResult) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = result.status,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFeatureSettings = "tnum",
                fontWeight = if (result.reachable) FontWeight.Medium else FontWeight.Normal,
            ),
            color = if (result.reachable) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
        )
    }
}

@Composable
private fun RateLimitSection(
    providerLabel: String,
    rateLimit: RateLimitSnapshot?,
) {
    if (rateLimit == null || !rateLimit.hasLimits()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "$providerLabel didn't return quota headers yet — showing local token & request counts. Live remaining-limit bars appear automatically when returned.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rateLimit.retryAfterSeconds?.takeIf { it > 0 }?.let { seconds ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Rate limit active · retry in ${seconds}s",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        rateLimit.requestsRemainingFraction()?.let { frac ->
            val windowSuffix = rateLimit.requestsWindowLabel?.let { " ($it)" }.orEmpty()
            QuotaProgressRow(
                title = "Requests remaining$windowSuffix",
                remainingText = "${formatCompactCount(rateLimit.requestsRemaining ?: 0)} / ${formatCompactCount(rateLimit.requestsLimit ?: 0)}",
                resetText = rateLimit.requestsReset,
                fraction = frac,
                severity = rateLimit.severity(),
            )
        }
        rateLimit.tokensRemainingFraction()?.let { frac ->
            val windowSuffix = rateLimit.tokensWindowLabel?.let { " ($it)" }.orEmpty()
            QuotaProgressRow(
                title = "Tokens remaining$windowSuffix",
                remainingText = "${formatCompactCount(rateLimit.tokensRemaining ?: 0)} / ${formatCompactCount(rateLimit.tokensLimit ?: 0)}",
                resetText = rateLimit.tokensReset,
                fraction = frac,
                severity = rateLimit.severity(),
            )
        }
    }
}

@Composable
private fun QuotaProgressRow(
    title: String,
    remainingText: String,
    resetText: String?,
    fraction: Float,
    severity: GaugeSeverity,
) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "quota_bar",
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = remainingText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Medium,
                ),
                color = gaugeColor(severity),
            )
        }
        LinearProgressIndicator(
            progress = { animated },
            color = gaugeColor(severity),
            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
        )
        if (!resetText.isNullOrBlank()) {
            Text(
                text = "Resets: $resetText",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UsageMetricTilesRow(
    session: SessionUsageCounter,
    stats: ProviderUsageStats,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UsageMetricTile(
            label = "Session",
            tokens = session.tokens,
            requests = session.requests,
            modifier = Modifier.weight(1f),
        )
        UsageMetricTile(
            label = "Today",
            tokens = stats.todayTokens,
            requests = stats.todayRequests,
            modifier = Modifier.weight(1f),
        )
        UsageMetricTile(
            label = "All-time",
            tokens = stats.allTimeTokens,
            requests = stats.allTimeRequests,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun UsageMetricTile(
    label: String,
    tokens: Long,
    requests: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatCompactCount(tokens),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
            )
            Text(
                text = "$requests req",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DiagnosticSummaryRow(diagnostic: RequestDiagnostic) {
    val isError = diagnostic.outcome != DiagnosticOutcome.SUCCESS
    Text(
        text = "Last request: ${diagnostic.summaryLabel()}",
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
