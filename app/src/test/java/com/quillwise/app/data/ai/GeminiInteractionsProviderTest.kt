package com.quillwise.app.data.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class GeminiInteractionsProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: GeminiInteractionsProvider
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = GeminiInteractionsProvider(
            client = OkHttpClient(),
            baseUrl = server.url("/").toString(),
            json = json,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `transform sends required headers, store false, and streams deltas`() = runBlocking {
        val sseBody = buildString {
            appendLine(": stream start")
            appendLine("""data: {"event_type":"interaction.created"}""")
            appendLine("""data: {"event_type":"step.delta","delta":{"type":"text","text":"Hello "}}""")
            appendLine("""data: {"event_type":"step.delta","delta":{"type":"text","text":"world."}}""")
            appendLine("""data: {"event_type":"interaction.completed","interaction":{"status":"completed","usage":{"total_tokens":18}}}""")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody),
        )

        val events = provider.transform(
            request = TransformRequest(
                tool = WritingTool.FIX,
                text = "Helo world.",
                model = GeminiModel.HELIUM,
            ),
            apiKey = "test-auth-key",
        ).toList()

        assertEquals(
            listOf(
                TransformEvent.Delta("Hello "),
                TransformEvent.Delta("world."),
                TransformEvent.Completed(18),
            ),
            events,
        )

        val recorded = server.takeRequest()
        assertEquals("/v1/interactions", recorded.path)
        assertEquals("test-auth-key", recorded.getHeader("x-goog-api-key"))
        assertEquals("text/event-stream", recorded.getHeader("Accept"))
        val body = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("gemini-helium", body["model"]?.jsonPrimitive?.content)
        assertEquals(false, body["store"]?.jsonPrimitive?.boolean)
        assertEquals(true, body["stream"]?.jsonPrimitive?.boolean)
        assertTrue(body["input"]?.jsonPrimitive?.content?.contains("<user_text>") == true)
    }

    @Test
    fun `blank api key fails immediately with MissingApiKey`() = runBlocking {
        try {
            provider.transform(
                request = TransformRequest(WritingTool.FIX, "Hi", GeminiModel.HELIUM),
                apiKey = "   ",
            ).toList()
            fail("Expected MissingApiKey")
        } catch (_: AiError.MissingApiKey) {
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `maps 401 and 403 to InvalidOrRestrictedKey without leaking body or key`() = runBlocking {
        for (code in listOf(401, 403)) {
            server.enqueue(
                MockResponse()
                    .setResponseCode(code)
                    .setBody("""{"error":{"message":"sensitive-internal-detail secret-key-123"}}"""),
            )
            try {
                provider.transform(
                    request = TransformRequest(WritingTool.FIX, "Hi", GeminiModel.HELIUM),
                    apiKey = "secret-key-123",
                ).toList()
                fail("Expected InvalidOrRestrictedKey for HTTP $code")
            } catch (e: AiError.InvalidOrRestrictedKey) {
                assertFalse(e.userMessage.contains("sensitive-internal-detail"))
                assertFalse(e.userMessage.contains("secret-key-123"))
            }
        }
    }

    @Test
    fun `maps 429 to RateLimited and 500 to UpstreamError without leaking body`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("quota exceeded details"))
        try {
            provider.transform(
                TransformRequest(WritingTool.FIX, "Hi", GeminiModel.HELIUM),
                apiKey = "valid-key",
            ).toList()
            fail("Expected RateLimited")
        } catch (_: AiError.RateLimited) {
            // expected
        }

        server.enqueue(MockResponse().setResponseCode(500).setBody("stacktrace user-text-leak"))
        try {
            provider.transform(
                TransformRequest(WritingTool.FIX, "Hi", GeminiModel.HELIUM),
                apiKey = "valid-key",
            ).toList()
            fail("Expected UpstreamError")
        } catch (e: AiError.UpstreamError) {
            assertEquals(500, e.statusCode)
            assertFalse(e.userMessage.contains("stacktrace"))
            assertFalse(e.userMessage.contains("user-text-leak"))
        }
    }

    @Test
    fun `testConnection sends streaming Reply OK ping with store false`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"event_type":"interaction.created"}""" + "\n"),
        )
        val ok = provider.testConnection("my-key", GeminiModel.FLASH_LITE)
        assertTrue(ok.isSuccess)

        val recorded = server.takeRequest()
        assertEquals("/v1/interactions", recorded.path)
        assertEquals("my-key", recorded.getHeader("x-goog-api-key"))
        assertEquals("text/event-stream", recorded.getHeader("Accept"))
        val body = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("gemini-3.5-flash-lite", body["model"]?.jsonPrimitive?.content)
        assertEquals("Reply OK", body["input"]?.jsonPrimitive?.content)
        assertEquals(true, body["stream"]?.jsonPrimitive?.boolean)
        assertEquals(false, body["store"]?.jsonPrimitive?.boolean)
    }

    @Test
    fun `testConnection surfaces auth, SSE error, and invalid header characters cleanly`() = runBlocking {
        val badHeader = provider.testConnection("bad\nkey", GeminiModel.HELIUM)
        assertTrue(badHeader.exceptionOrNull() is AiError.InvalidOrRestrictedKey)
        assertEquals(0, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        val unauthorized = provider.testConnection("my-key", GeminiModel.HELIUM)
        assertTrue(unauthorized.exceptionOrNull() is AiError.InvalidOrRestrictedKey)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"event_type":"error","error":{"code":"quota_exceeded"}}""" + "\n"),
        )
        val sseError = provider.testConnection("my-key", GeminiModel.HELIUM)
        assertTrue(sseError.exceptionOrNull() is AiError.RateLimited)
    }
}
