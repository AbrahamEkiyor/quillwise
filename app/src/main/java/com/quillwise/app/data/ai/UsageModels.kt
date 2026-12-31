package com.quillwise.app.data.ai

import kotlinx.serialization.Serializable
import okhttp3.Headers
import kotlin.math.ceil

enum class GaugeSeverity {
    HEALTHY,
    CAUTION,
    CRITICAL,
    UNKNOWN,
}

@Serializable
data class RateLimitSnapshot(
    val requestsLimit: Int? = null,
    val requestsRemaining: Int? = null,
    val requestsReset: String? = null,
    val requestsWindowLabel: String? = null,
    val tokensLimit: Int? = null,
    val tokensRemaining: Int? = null,
    val tokensReset: String? = null,
    val tokensWindowLabel: String? = null,
    val retryAfterSeconds: Int? = null,
    val capturedAtEpochMs: Long = 0L,
) {
    fun requestsRemainingFraction(): Float? {
        val limit = requestsLimit ?: return null
        val remaining = requestsRemaining ?: return null
        if (limit <= 0) return null
        return (remaining.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
    }

    fun tokensRemainingFraction(): Float? {
        val limit = tokensLimit ?: return null
        val remaining = tokensRemaining ?: return null
        if (limit <= 0) return null
        return (remaining.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
    }

    fun mostConstrainedFraction(): Float? {
        val reqFrac = requestsRemainingFraction()
        val tokFrac = tokensRemainingFraction()
        return when {
            reqFrac != null && tokFrac != null -> minOf(reqFrac, tokFrac)
            reqFrac != null -> reqFrac
            tokFrac != null -> tokFrac
            else -> null
        }
    }

    fun severity(): GaugeSeverity {
        if (retryAfterSeconds != null && retryAfterSeconds > 0) return GaugeSeverity.CRITICAL
        val frac = mostConstrainedFraction() ?: return GaugeSeverity.UNKNOWN
        return when {
            frac <= 0.10f -> GaugeSeverity.CRITICAL
            frac <= 0.25f -> GaugeSeverity.CAUTION
            else -> GaugeSeverity.HEALTHY
        }
    }

    fun hasLimits(): Boolean =
        requestsRemainingFraction() != null ||
            tokensRemainingFraction() != null ||
            (retryAfterSeconds != null && retryAfterSeconds > 0)
}

@Serializable
enum class DiagnosticOutcome(val label: String) {
    SUCCESS("OK"),
    TIMEOUT("Timeout"),
    HTTP_ERROR("HTTP error"),
    NETWORK_ERROR("Network error"),
}

@Serializable
data class RequestDiagnostic(
    val providerName: String,
    val outcome: DiagnosticOutcome,
    val stage: String? = null,
    val elapsedMs: Long = 0L,
    val statusCode: Int? = null,
    val recordedAtEpochMs: Long = 0L,
) {
    val provider: AiProviderType
        get() = AiProviderType.fromName(providerName)

    fun summaryLabel(): String {
        val elapsedSec = formatElapsedSeconds(elapsedMs)
        return when (outcome) {
            DiagnosticOutcome.SUCCESS -> "${provider.label} · Connected in $elapsedSec"
            DiagnosticOutcome.TIMEOUT -> if (!stage.isNullOrBlank()) {
                "${provider.label} · Timed out ($stage) after $elapsedSec"
            } else {
                "${provider.label} · Timed out after $elapsedSec"
            }
            DiagnosticOutcome.HTTP_ERROR -> if (statusCode != null) {
                "${provider.label} · HTTP $statusCode ($elapsedSec)"
            } else {
                "${provider.label} · Server error ($elapsedSec)"
            }
            DiagnosticOutcome.NETWORK_ERROR -> if (!stage.isNullOrBlank()) {
                "${provider.label} · Network error ($stage) after $elapsedSec"
            } else {
                "${provider.label} · Network error after $elapsedSec"
            }
        }
    }
}

@Serializable
data class ProviderUsageStats(
    val todayDateKey: String = "",
    val todayRequests: Int = 0,
    val todayTokens: Long = 0L,
    val allTimeRequests: Int = 0,
    val allTimeTokens: Long = 0L,
    val latestRateLimit: RateLimitSnapshot? = null,
    val lastLatencyMs: Long? = null,
)

data class SessionUsageCounter(
    val requests: Int = 0,
    val tokens: Long = 0L,
)

data class UsageUiSnapshot(
    val statsByProvider: Map<AiProviderType, ProviderUsageStats> = emptyMap(),
    val sessionByProvider: Map<AiProviderType, SessionUsageCounter> = emptyMap(),
    val lastDiagnostic: RequestDiagnostic? = null,
) {
    fun statsFor(provider: AiProviderType): ProviderUsageStats =
        statsByProvider[provider] ?: ProviderUsageStats()

    fun sessionFor(provider: AiProviderType): SessionUsageCounter =
        sessionByProvider[provider] ?: SessionUsageCounter()

    fun totalRequestsAllProviders(): Int =
        statsByProvider.values.sumOf { it.allTimeRequests }
}

/**
 * Extracts rate-limit headers from OpenAI, Groq, Anthropic, and compatible gateways.
 * Returns null when no quota or retry-after headers are present (never fabricates limits).
 */
object RateLimitHeaderParser {

    fun parse(
        headers: Headers,
        provider: AiProviderType,
        capturedAtEpochMs: Long = System.currentTimeMillis(),
    ): RateLimitSnapshot? {
        val map = buildMap {
            for (i in 0 until headers.size) {
                put(headers.name(i).lowercase(), headers.value(i).trim())
            }
        }
        return parseMap(map, provider, capturedAtEpochMs)
    }

    fun parseMap(
        rawHeaders: Map<String, String>,
        provider: AiProviderType,
        capturedAtEpochMs: Long = System.currentTimeMillis(),
    ): RateLimitSnapshot? {
        val headers = rawHeaders.entries.associate { it.key.lowercase() to it.value.trim() }

        val retryAfterSeconds = parseRetryAfterSeconds(headers)

        val snapshot = if (provider == AiProviderType.CLAUDE) {
            val reqLimit = headers["anthropic-ratelimit-requests-limit"]?.toIntOrNull()
            val reqRem = headers["anthropic-ratelimit-requests-remaining"]?.toIntOrNull()
            val reqReset = headers["anthropic-ratelimit-requests-reset"]?.takeIf { it.isNotBlank() }

            val combinedTokLimit = headers["anthropic-ratelimit-tokens-limit"]?.toIntOrNull()
            val combinedTokRem = headers["anthropic-ratelimit-tokens-remaining"]?.toIntOrNull()
            val combinedTokReset = headers["anthropic-ratelimit-tokens-reset"]?.takeIf { it.isNotBlank() }

            val inputLim = headers["anthropic-ratelimit-input-tokens-limit"]?.toIntOrNull()
            val inputRem = headers["anthropic-ratelimit-input-tokens-remaining"]?.toIntOrNull()
            val inputReset = headers["anthropic-ratelimit-input-tokens-reset"]?.takeIf { it.isNotBlank() }

            val outputLim = headers["anthropic-ratelimit-output-tokens-limit"]?.toIntOrNull()
            val outputRem = headers["anthropic-ratelimit-output-tokens-remaining"]?.toIntOrNull()
            val outputReset = headers["anthropic-ratelimit-output-tokens-reset"]?.takeIf { it.isNotBlank() }

            val (tokLimit, tokRem, tokReset, tokWindow) = pickMostConstrainedTokenPair(
                combinedLimit = combinedTokLimit,
                combinedRemaining = combinedTokRem,
                combinedReset = combinedTokReset,
                inputLimit = inputLim,
                inputRemaining = inputRem,
                inputReset = inputReset,
                outputLimit = outputLim,
                outputRemaining = outputRem,
                outputReset = outputReset,
            )

            RateLimitSnapshot(
                requestsLimit = reqLimit,
                requestsRemaining = reqRem,
                requestsReset = reqReset,
                requestsWindowLabel = if (reqLimit != null) "RPM" else null,
                tokensLimit = tokLimit,
                tokensRemaining = tokRem,
                tokensReset = tokReset,
                tokensWindowLabel = tokWindow,
                retryAfterSeconds = retryAfterSeconds,
                capturedAtEpochMs = capturedAtEpochMs,
            )
        } else {
            val reqLimit = headers["x-ratelimit-limit-requests"]?.toIntOrNull()
            val reqRem = headers["x-ratelimit-remaining-requests"]?.toIntOrNull()
            val reqReset = headers["x-ratelimit-reset-requests"]?.takeIf { it.isNotBlank() }
            val tokLimit = headers["x-ratelimit-limit-tokens"]?.toIntOrNull()
            val tokRem = headers["x-ratelimit-remaining-tokens"]?.toIntOrNull()
            val tokReset = headers["x-ratelimit-reset-tokens"]?.takeIf { it.isNotBlank() }

            val reqWindow = when {
                reqLimit == null -> null
                provider == AiProviderType.GROQ -> "RPD"
                provider == AiProviderType.OPENAI -> "RPM"
                else -> "REQ"
            }
            val tokWindow = when {
                tokLimit == null -> null
                provider == AiProviderType.GROQ || provider == AiProviderType.OPENAI -> "TPM"
                else -> "TOK"
            }

            RateLimitSnapshot(
                requestsLimit = reqLimit,
                requestsRemaining = reqRem,
                requestsReset = reqReset,
                requestsWindowLabel = reqWindow,
                tokensLimit = tokLimit,
                tokensRemaining = tokRem,
                tokensReset = tokReset,
                tokensWindowLabel = tokWindow,
                retryAfterSeconds = retryAfterSeconds,
                capturedAtEpochMs = capturedAtEpochMs,
            )
        }

        return snapshot.takeIf { it.hasLimits() }
    }

    private data class TokenQuad(
        val limit: Int?,
        val remaining: Int?,
        val reset: String?,
        val windowLabel: String?,
    )

    private fun pickMostConstrainedTokenPair(
        combinedLimit: Int?,
        combinedRemaining: Int?,
        combinedReset: String?,
        inputLimit: Int?,
        inputRemaining: Int?,
        inputReset: String?,
        outputLimit: Int?,
        outputRemaining: Int?,
        outputReset: String?,
    ): TokenQuad {
        val candidates = buildList {
            if (combinedLimit != null && combinedRemaining != null && combinedLimit > 0) {
                add(TokenQuad(combinedLimit, combinedRemaining, combinedReset, "TPM"))
            }
            if (inputLimit != null && inputRemaining != null && inputLimit > 0) {
                add(TokenQuad(inputLimit, inputRemaining, inputReset, "ITPM"))
            }
            if (outputLimit != null && outputRemaining != null && outputLimit > 0) {
                add(TokenQuad(outputLimit, outputRemaining, outputReset, "OTPM"))
            }
        }
        return candidates.minByOrNull { (it.remaining ?: 0).toFloat() / (it.limit ?: 1).toFloat() }
            ?: TokenQuad(null, null, null, null)
    }

    private fun parseRetryAfterSeconds(headers: Map<String, String>): Int? {
        headers["retry-after-ms"]?.toDoubleOrNull()?.let { ms ->
            if (ms > 0) return ceil(ms / 1000.0).toInt()
        }
        headers["retry-after"]?.toDoubleOrNull()?.let { sec ->
            if (sec > 0) return ceil(sec).toInt()
        }
        return null
    }
}

fun formatCompactCount(value: Long): String = when {
    value >= 1_000_000L -> {
        val rounded = String.format(java.util.Locale.US, "%.1f", value / 1_000_000.0)
        if (rounded.endsWith(".0")) "${rounded.dropLast(2)}M" else "${rounded}M"
    }
    value >= 10_000L -> "${value / 1_000L}k"
    value >= 1_000L -> {
        val rounded = String.format(java.util.Locale.US, "%.1f", value / 1_000.0)
        if (rounded.endsWith(".0")) "${rounded.dropLast(2)}k" else "${rounded}k"
    }
    else -> value.toString()
}

fun formatCompactCount(value: Int): String = formatCompactCount(value.toLong())

fun formatElapsedSeconds(elapsedMs: Long): String =
    if (elapsedMs < 1_000L) "${elapsedMs.coerceAtLeast(0L)}ms"
    else String.format(java.util.Locale.US, "%.1fs", elapsedMs / 1000.0)
