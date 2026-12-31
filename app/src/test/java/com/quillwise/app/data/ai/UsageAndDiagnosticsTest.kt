package com.quillwise.app.data.ai

import com.quillwise.app.data.local.UsageRepository
import com.quillwise.app.data.local.UsageStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageAndDiagnosticsTest {

    private class RecordingUsageRepository : UsageRepository {
        override val usage: Flow<UsageUiSnapshot> = emptyFlow()
        val completed = mutableListOf<Triple<AiProviderType, Int?, Long?>>()
        val rateLimits = mutableListOf<Pair<AiProviderType, RateLimitSnapshot>>()
        val diagnostics = mutableListOf<RequestDiagnostic>()

        override fun recordRequestCompleted(provider: AiProviderType, tokens: Int?, latencyMs: Long?) {
            completed.add(Triple(provider, tokens, latencyMs))
        }

        override fun recordRateLimit(provider: AiProviderType, snapshot: RateLimitSnapshot) {
            rateLimits.add(provider to snapshot)
        }

        override fun recordDiagnostic(diagnostic: RequestDiagnostic) {
            diagnostics.add(diagnostic)
        }
    }

    @Test
    fun `parses OpenAI and Groq rate-limit headers with correct window labels`() {
        val openAi = RateLimitHeaderParser.parseMap(
            mapOf(
                "X-RateLimit-Limit-Requests" to "500",
                "X-RateLimit-Remaining-Requests" to "400",
                "X-RateLimit-Reset-Requests" to "12s",
                "X-RateLimit-Limit-Tokens" to "30000",
                "X-RateLimit-Remaining-Tokens" to "6000",
                "X-RateLimit-Reset-Tokens" to "4s",
            ),
            provider = AiProviderType.OPENAI,
            capturedAtEpochMs = 100L,
        )
        assertNotNull(openAi)
        assertEquals("RPM", openAi!!.requestsWindowLabel)
        assertEquals("TPM", openAi.tokensWindowLabel)
        assertEquals(0.20f, openAi.mostConstrainedFraction()!!, 0.001f)
        assertEquals(GaugeSeverity.CAUTION, openAi.severity())

        val groq = RateLimitHeaderParser.parseMap(
            mapOf(
                "x-ratelimit-limit-requests" to "14400",
                "x-ratelimit-remaining-requests" to "14390",
                "x-ratelimit-limit-tokens" to "6000",
                "x-ratelimit-remaining-tokens" to "5500",
            ),
            provider = AiProviderType.GROQ,
        )
        assertNotNull(groq)
        assertEquals("RPD", groq!!.requestsWindowLabel)
        assertEquals("TPM", groq.tokensWindowLabel)
        assertEquals(GaugeSeverity.HEALTHY, groq.severity())
    }

    @Test
    fun `parses Anthropic headers choosing tightest token bucket and retry-after`() {
        val claude = RateLimitHeaderParser.parseMap(
            mapOf(
                "anthropic-ratelimit-requests-limit" to "50",
                "anthropic-ratelimit-requests-remaining" to "45",
                "anthropic-ratelimit-input-tokens-limit" to "40000",
                "anthropic-ratelimit-input-tokens-remaining" to "36000",
                "anthropic-ratelimit-output-tokens-limit" to "8000",
                "anthropic-ratelimit-output-tokens-remaining" to "600",
                "anthropic-ratelimit-output-tokens-reset" to "2026-12-30T15:05:00Z",
                "retry-after" to "15",
            ),
            provider = AiProviderType.CLAUDE,
        )
        assertNotNull(claude)
        assertEquals("OTPM", claude!!.tokensWindowLabel)
        assertEquals(600, claude.tokensRemaining)
        assertEquals(15, claude.retryAfterSeconds)
        assertEquals(GaugeSeverity.CRITICAL, claude.severity())
    }

    @Test
    fun `returns null when Gemini sends no rate-limit headers`() {
        val gemini = RateLimitHeaderParser.parseMap(
            mapOf("content-type" to "text/event-stream"),
            provider = AiProviderType.GEMINI,
        )
        assertNull(gemini)
    }

    @Test
    fun `daily rollover resets today totals while preserving all-time and rate limits`() {
        val rate = RateLimitSnapshot(requestsLimit = 100, requestsRemaining = 80)
        val prev = ProviderUsageStats(
            todayDateKey = "2026-12-29",
            todayRequests = 12,
            todayTokens = 4500L,
            allTimeRequests = 40,
            allTimeTokens = 18000L,
            latestRateLimit = rate,
            lastLatencyMs = 850L,
        )
        val sameDay = UsageStore.rolloverIfNeeded(prev, "2026-12-29")
        assertEquals(12, sameDay.todayRequests)
        assertEquals(4500L, sameDay.todayTokens)

        val nextDay = UsageStore.rolloverIfNeeded(prev, "2026-12-30")
        assertEquals("2026-12-30", nextDay.todayDateKey)
        assertEquals(0, nextDay.todayRequests)
        assertEquals(0L, nextDay.todayTokens)
        assertEquals(40, nextDay.allTimeRequests)
        assertEquals(18000L, nextDay.allTimeTokens)
        assertEquals(rate, nextDay.latestRateLimit)
    }

    @Test
    fun `phase tracker produces actionable timeout message without sensitive data`() {
        var nowNanos = 1_000_000_000L
        val tracker = PhaseTracker(nanoClock = { nowNanos })
        tracker.phase = RequestPhase.WAITING_FOR_HEADERS
        nowNanos += 15_200_000_000L

        val error = tracker.timeoutError(AiProviderType.GEMINI)
        assertEquals(RequestPhase.WAITING_FOR_HEADERS.label, error.stage)
        assertTrue(error.userMessage.contains("waiting for response headers"))
        assertTrue(error.userMessage.contains("15.2s"))
        assertTrue(error.userMessage.contains("Gemini"))
        assertFalse(error.userMessage.contains("AIza"))
    }

    @Test
    fun `formatCompactCount handles edge cases cleanly`() {
        assertEquals("0", formatCompactCount(0L))
        assertEquals("842", formatCompactCount(842L))
        assertEquals("1k", formatCompactCount(1_000L))
        assertEquals("1.4k", formatCompactCount(1_420L))
        assertEquals("12k", formatCompactCount(12_500L))
        assertEquals("1M", formatCompactCount(1_000_000L))
        assertEquals("2.1M", formatCompactCount(2_050_000L))
    }

    @Test
    fun `Gemini provider records tokens, headers, and diagnostics on HTTP 1_1`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val usage = RecordingUsageRepository()
            val sseBody = buildString {
                appendLine("""data: {"event_type":"step.delta","delta":{"type":"text","text":"Hi"}}""")
                appendLine("""data: {"event_type":"interaction.completed","interaction":{"status":"completed","usage":{"total_tokens":33}}}""")
            }
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader("x-ratelimit-limit-requests", "60")
                    .setHeader("x-ratelimit-remaining-requests", "58")
                    .setBody(sseBody),
            )
            val provider = GeminiInteractionsProvider(
                client = OkHttpClient.Builder().protocols(listOf(Protocol.HTTP_1_1)).build(),
                baseUrl = server.url("/").toString(),
                usageRepository = usage,
            )

            val events = provider.transform(
                request = TransformRequest(WritingTool.FIX, "Hi", GeminiModel.HELIUM),
                apiKey = "key-123",
            ).toList()

            assertEquals(2, events.size)
            assertEquals(1, usage.completed.size)
            assertEquals(AiProviderType.GEMINI, usage.completed.first().first)
            assertEquals(33, usage.completed.first().second)
            assertEquals(1, usage.rateLimits.size)
            assertEquals(58, usage.rateLimits.first().second.requestsRemaining)
            assertEquals(DiagnosticOutcome.SUCCESS, usage.diagnostics.last().outcome)
        } finally {
            server.shutdown()
        }
    }
}
