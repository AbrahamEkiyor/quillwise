package com.quillwise.app.data.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OpenAiCompatibleProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: OpenAiCompatibleProvider
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = OpenAiCompatibleProvider(
            client = OkHttpClient(),
            json = json,
            baseUrlOverride = server.url("/v1").toString(),
            allowLoopbackForTests = true,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `transform sends Bearer header to chat completions and streams deltas`() = runBlocking {
        val sseBody = buildString {
            appendLine("""data: {"choices":[{"delta":{"content":"Clear "}}]}""")
            appendLine("""data: {"choices":[{"delta":{"content":"text."}}]}""")
            appendLine("""data: {"usage":{"total_tokens":42}}""")
            appendLine("data: [DONE]")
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
                text = "Cler text.",
                provider = AiProviderType.GROQ,
                modelId = "llama-3.3-70b-versatile",
            ),
            apiKey = "gsk_test_123",
        ).toList()

        assertEquals(
            listOf(
                TransformEvent.Delta("Clear "),
                TransformEvent.Delta("text."),
                TransformEvent.Completed(42),
            ),
            events,
        )

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer gsk_test_123", recorded.getHeader("Authorization"))
        assertEquals("text/event-stream", recorded.getHeader("Accept"))
        val body = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("llama-3.3-70b-versatile", body["model"]?.jsonPrimitive?.content)
        assertEquals(true, body["stream"]?.jsonPrimitive?.boolean)
        assertEquals(2, body["messages"]?.jsonArray?.size)
    }

    @Test
    fun `rejects non-HTTPS custom base URL when strict validation is enabled`() = runBlocking {
        val strictProvider = OpenAiCompatibleProvider(
            client = OkHttpClient(),
            json = json,
            allowLoopbackForTests = false,
        )
        try {
            strictProvider.transform(
                request = TransformRequest(
                    tool = WritingTool.FIX,
                    text = "Hello",
                    provider = AiProviderType.CUSTOM,
                    modelId = "custom-model",
                    customBaseUrl = "http://insecure.example.com/v1",
                ),
                apiKey = "sk-custom",
            ).toList()
            fail("Expected InvalidBaseUrl")
        } catch (_: AiError.InvalidBaseUrl) {
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `testConnection handles success, 401 auth error, and SSE error payload`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"choices":[{"delta":{"content":"OK"}}]}""" + "\n"),
        )
        val ok = provider.testConnection(
            apiKey = "sk-test",
            provider = AiProviderType.OPENAI,
            modelId = "gpt-6-luna",
            customBaseUrl = null,
        )
        assertTrue(ok.isSuccess)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer sk-test", req.getHeader("Authorization"))

        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        val unauth = provider.testConnection(
            apiKey = "sk-bad",
            provider = AiProviderType.OPENAI,
            modelId = "gpt-6-luna",
            customBaseUrl = null,
        )
        assertTrue(unauth.exceptionOrNull() is AiError.InvalidOrRestrictedKey)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"error":{"type":"rate_limit_error","code":"rate_limit_exceeded"}}""" + "\n"),
        )
        val sseErr = provider.testConnection(
            apiKey = "sk-test",
            provider = AiProviderType.GROQ,
            modelId = "llama-3.1-8b-instant",
            customBaseUrl = null,
        )
        assertTrue(sseErr.exceptionOrNull() is AiError.RateLimited)
    }
}
