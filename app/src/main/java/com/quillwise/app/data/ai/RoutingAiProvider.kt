package com.quillwise.app.data.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen

/**
 * Dispatches transform and connection-test calls to the adapter matching
 * the requested [AiProviderType], and retries once if a dual-stack TCP
 * connect times out (so the flipped IP family in [SmartDualStackDns] is tried).
 */
class RoutingAiProvider(
    private val geminiProvider: AiProvider,
    private val anthropicProvider: AiProvider,
    private val openAiCompatibleProvider: AiProvider,
) : AiProvider {

    override fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent> =
        adapterFor(request.provider)
            .transform(request, apiKey)
            .retryWhen { cause, attempt ->
                attempt == 0L && isConnectTimeout(cause)
            }

    override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> {
        val first = geminiProvider.testConnection(apiKey, model)
        return if (isConnectTimeout(first.exceptionOrNull())) {
            geminiProvider.testConnection(apiKey, model)
        } else {
            first
        }
    }

    override suspend fun testConnection(
        apiKey: String,
        provider: AiProviderType,
        modelId: String,
        customBaseUrl: String?,
    ): Result<Unit> {
        val first = dispatchTestConnection(apiKey, provider, modelId, customBaseUrl)
        return if (isConnectTimeout(first.exceptionOrNull())) {
            dispatchTestConnection(apiKey, provider, modelId, customBaseUrl)
        } else {
            first
        }
    }

    private suspend fun dispatchTestConnection(
        apiKey: String,
        provider: AiProviderType,
        modelId: String,
        customBaseUrl: String?,
    ): Result<Unit> = when (provider) {
        AiProviderType.GEMINI -> geminiProvider.testConnection(apiKey, GeminiModel.fromId(modelId))
        AiProviderType.CLAUDE -> anthropicProvider.testConnection(apiKey, provider, modelId, customBaseUrl)
        AiProviderType.GROQ, AiProviderType.OPENAI, AiProviderType.CUSTOM ->
            openAiCompatibleProvider.testConnection(apiKey, provider, modelId, customBaseUrl)
    }

    private fun isConnectTimeout(error: Throwable?): Boolean =
        error is AiError.Timeout && error.stage == RequestPhase.CONNECTING.label

    private fun adapterFor(provider: AiProviderType): AiProvider = when (provider) {
        AiProviderType.GEMINI -> geminiProvider
        AiProviderType.CLAUDE -> anthropicProvider
        AiProviderType.GROQ, AiProviderType.OPENAI, AiProviderType.CUSTOM -> openAiCompatibleProvider
    }
}
