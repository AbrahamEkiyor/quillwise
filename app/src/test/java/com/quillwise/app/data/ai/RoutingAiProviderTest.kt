package com.quillwise.app.data.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RoutingAiProviderTest {

    private class RecordingProvider(val name: String) : AiProvider {
        val transformProviders = mutableListOf<AiProviderType>()
        val testProviders = mutableListOf<AiProviderType>()

        override fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent> {
            transformProviders.add(request.provider)
            return flowOf(TransformEvent.Delta(name), TransformEvent.Completed(1))
        }

        override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> {
            testProviders.add(AiProviderType.GEMINI)
            return Result.success(Unit)
        }

        override suspend fun testConnection(
            apiKey: String,
            provider: AiProviderType,
            modelId: String,
            customBaseUrl: String?,
        ): Result<Unit> {
            testProviders.add(provider)
            return Result.success(Unit)
        }
    }

    private class ScriptedFailureProvider(
        private val transformErrors: ArrayDeque<Throwable> = ArrayDeque(),
        private val testErrors: ArrayDeque<Throwable> = ArrayDeque(),
    ) : AiProvider {
        var transformAttempts = 0
        var testAttempts = 0

        override fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent> = flow {
            transformAttempts += 1
            val error = transformErrors.removeFirstOrNull()
            if (error != null) throw error
            emit(TransformEvent.Delta("ok"))
            emit(TransformEvent.Completed(1))
        }

        override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> {
            testAttempts += 1
            val error = testErrors.removeFirstOrNull()
            return if (error != null) Result.failure(error) else Result.success(Unit)
        }

        override suspend fun testConnection(
            apiKey: String,
            provider: AiProviderType,
            modelId: String,
            customBaseUrl: String?,
        ): Result<Unit> {
            testAttempts += 1
            val error = testErrors.removeFirstOrNull()
            return if (error != null) Result.failure(error) else Result.success(Unit)
        }
    }

    @Test
    fun `dispatches transform and testConnection to matching provider adapter`() = runBlocking {
        val gemini = RecordingProvider("gemini")
        val anthropic = RecordingProvider("claude")
        val openAiCompat = RecordingProvider("openai-compat")
        val router = RoutingAiProvider(gemini, anthropic, openAiCompat)

        val expectedTarget = mapOf(
            AiProviderType.GEMINI to "gemini",
            AiProviderType.CLAUDE to "claude",
            AiProviderType.GROQ to "openai-compat",
            AiProviderType.OPENAI to "openai-compat",
            AiProviderType.CUSTOM to "openai-compat",
        )

        expectedTarget.forEach { (providerType, expectedName) ->
            val events = router.transform(
                TransformRequest(
                    tool = WritingTool.FIX,
                    text = "Hello",
                    provider = providerType,
                    modelId = "test-model",
                ),
                apiKey = "key",
            ).toList()
            assertEquals(TransformEvent.Delta(expectedName), events.first())

            val result = router.testConnection(
                apiKey = "key",
                provider = providerType,
                modelId = "test-model",
                customBaseUrl = if (providerType == AiProviderType.CUSTOM) "https://example.com/v1" else null,
            )
            assertTrue(result.isSuccess)
        }

        assertEquals(listOf(AiProviderType.GEMINI), gemini.transformProviders)
        assertEquals(listOf(AiProviderType.GEMINI), gemini.testProviders)
        assertEquals(listOf(AiProviderType.CLAUDE), anthropic.transformProviders)
        assertEquals(listOf(AiProviderType.CLAUDE), anthropic.testProviders)
        assertEquals(
            listOf(AiProviderType.GROQ, AiProviderType.OPENAI, AiProviderType.CUSTOM),
            openAiCompat.transformProviders,
        )
        assertEquals(
            listOf(AiProviderType.GROQ, AiProviderType.OPENAI, AiProviderType.CUSTOM),
            openAiCompat.testProviders,
        )
    }

    @Test
    fun `retries transform and testConnection once on connect timeout and succeeds`() = runBlocking {
        val connectTimeout = AiError.Timeout(
            stage = RequestPhase.CONNECTING.label,
            elapsedMs = 6_000L,
            customMessage = "Timed out during connecting to server",
        )
        val gemini = ScriptedFailureProvider(
            transformErrors = ArrayDeque(listOf(connectTimeout)),
            testErrors = ArrayDeque(listOf(connectTimeout, connectTimeout)),
        )
        val unused = RecordingProvider("unused")
        val router = RoutingAiProvider(gemini, unused, unused)

        val events = router.transform(
            TransformRequest(
                tool = WritingTool.FIX,
                text = "Hello",
                provider = AiProviderType.GEMINI,
                modelId = GeminiModel.HELIUM.id,
            ),
            apiKey = "key",
        ).toList()
        assertEquals(2, gemini.transformAttempts)
        assertEquals(TransformEvent.Delta("ok"), events.first())

        // GeminiModel overload retries once and fails if the second attempt also fails.
        val firstTest = router.testConnection(apiKey = "key", model = GeminiModel.HELIUM)
        assertTrue(firstTest.isFailure)
        assertEquals(2, gemini.testAttempts)

        // Provider overload retries once and succeeds.
        gemini.testAttempts = 0
        val secondGemini = ScriptedFailureProvider(testErrors = ArrayDeque(listOf(connectTimeout)))
        val router2 = RoutingAiProvider(secondGemini, unused, unused)
        val secondTest = router2.testConnection(
            apiKey = "key",
            provider = AiProviderType.GEMINI,
            modelId = GeminiModel.HELIUM.id,
            customBaseUrl = null,
        )
        assertTrue(secondTest.isSuccess)
        assertEquals(2, secondGemini.testAttempts)
    }

    @Test
    fun `does not retry on non-connect timeouts or auth errors`() = runBlocking {
        val headersTimeout = AiError.Timeout(
            stage = RequestPhase.WAITING_FOR_HEADERS.label,
            elapsedMs = 20_000L,
            customMessage = "Timed out waiting for headers",
        )
        val authError = AiError.InvalidOrRestrictedKey

        val geminiHeaders = ScriptedFailureProvider(
            transformErrors = ArrayDeque(listOf(headersTimeout)),
            testErrors = ArrayDeque(listOf(headersTimeout)),
        )
        val unused = RecordingProvider("unused")
        val routerHeaders = RoutingAiProvider(geminiHeaders, unused, unused)

        try {
            routerHeaders.transform(
                TransformRequest(
                    tool = WritingTool.FIX,
                    text = "Hello",
                    provider = AiProviderType.GEMINI,
                    modelId = GeminiModel.HELIUM.id,
                ),
                apiKey = "key",
            ).toList()
            fail("Expected headersTimeout to propagate")
        } catch (e: AiError.Timeout) {
            assertEquals(RequestPhase.WAITING_FOR_HEADERS.label, e.stage)
        }
        assertEquals(1, geminiHeaders.transformAttempts)

        val headersTest = routerHeaders.testConnection(apiKey = "key", model = GeminiModel.HELIUM)
        assertTrue(headersTest.isFailure)
        assertEquals(1, geminiHeaders.testAttempts)

        val geminiAuth = ScriptedFailureProvider(
            transformErrors = ArrayDeque(listOf(authError)),
            testErrors = ArrayDeque(listOf(authError)),
        )
        val routerAuth = RoutingAiProvider(geminiAuth, unused, unused)
        try {
            routerAuth.transform(
                TransformRequest(
                    tool = WritingTool.FIX,
                    text = "Hello",
                    provider = AiProviderType.GEMINI,
                    modelId = GeminiModel.HELIUM.id,
                ),
                apiKey = "key",
            ).toList()
            fail("Expected authError to propagate")
        } catch (_: AiError.InvalidOrRestrictedKey) {
            // expected
        }
        assertEquals(1, geminiAuth.transformAttempts)

        val authTest = routerAuth.testConnection(
            apiKey = "key",
            provider = AiProviderType.GEMINI,
            modelId = GeminiModel.HELIUM.id,
            customBaseUrl = null,
        )
        assertTrue(authTest.isFailure)
        assertEquals(1, geminiAuth.testAttempts)
    }
}
