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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AnthropicProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: AnthropicProvider
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = AnthropicProvider(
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
    fun `transform sends anthropic headers and streams text_delta plus usage`() = runBlocking {
        val sseBody = buildString {
            appendLine("event: content_block_delta")
            appendLine("""data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Polished "}}""")
            appendLine("event: content_block_delta")
            appendLine("""data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"sentence."}}""")
            appendLine("event: message_delta")
            appendLine("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":27}}""")
            appendLine("event: message_stop")
            appendLine("""data: {"type":"message_stop"}""")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody),
        )

        val events = provider.transform(
            request = TransformRequest(
                tool = WritingTool.HUMANIZE,
                text = "Rough text.",
                provider = AiProviderType.CLAUDE,
                modelId = "claude-sonnet-5-6",
            ),
            apiKey = "sk-ant-test",
        ).toList()

        assertEquals(
            listOf(
                TransformEvent.Delta("Polished "),
                TransformEvent.Delta("sentence."),
                TransformEvent.Completed(27),
            ),
            events,
        )

        val recorded = server.takeRequest()
        assertEquals("/v1/messages", recorded.path)
        assertEquals("sk-ant-test", recorded.getHeader("x-api-key"))
        assertEquals("2023-06-01", recorded.getHeader("anthropic-version"))
        val body = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("claude-sonnet-5-6", body["model"]?.jsonPrimitive?.content)
        assertEquals(true, body["stream"]?.jsonPrimitive?.boolean)
        assertTrue(body.containsKey("system"))
    }

    @Test
    fun `testConnection handles success, 401, and 529 overloaded errors`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"type":"message_start"}""" + "\n"),
        )
        val ok = provider.testConnection(
            apiKey = "sk-ant-ok",
            provider = AiProviderType.CLAUDE,
            modelId = "claude-haiku-5-5",
            customBaseUrl = null,
        )
        assertTrue(ok.isSuccess)
        val req = server.takeRequest()
        assertEquals("/v1/messages", req.path)
        assertEquals("sk-ant-ok", req.getHeader("x-api-key"))
        assertEquals("2023-06-01", req.getHeader("anthropic-version"))

        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        val unauth = provider.testConnection(
            apiKey = "sk-ant-bad",
            provider = AiProviderType.CLAUDE,
            modelId = "claude-haiku-5-5",
            customBaseUrl = null,
        )
        assertTrue(unauth.exceptionOrNull() is AiError.InvalidOrRestrictedKey)

        server.enqueue(MockResponse().setResponseCode(529).setBody("overloaded"))
        val overloaded = provider.testConnection(
            apiKey = "sk-ant-ok",
            provider = AiProviderType.CLAUDE,
            modelId = "claude-haiku-5-5",
            customBaseUrl = null,
        )
        assertTrue(overloaded.exceptionOrNull() is AiError.RateLimited)
    }
}
