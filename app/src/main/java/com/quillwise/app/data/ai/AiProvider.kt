package com.quillwise.app.data.ai

import kotlinx.coroutines.flow.Flow

sealed class AiError(val userMessage: String) : Exception(userMessage) {
    data object MissingApiKey : AiError(
        "Add your Gemini API key in Settings to use Quillwise.",
    )

    data class MissingProviderKey(val providerLabel: String) : AiError(
        "Add your $providerLabel API key in Settings to use Quillwise.",
    )

    data object InvalidBaseUrl : AiError(
        "Enter a valid HTTPS base URL in Settings (for example, https://openrouter.ai/api/v1).",
    )

    data object MissingModelId : AiError(
        "Enter a Model ID in Settings before running a transform.",
    )

    data object InvalidOrRestrictedKey : AiError(
        "Your API key was rejected. Verify it is active, correctly pasted, and has access to this model.",
    )

    data object RateLimited : AiError(
        "Rate limit or quota reached. Wait a moment or switch to a faster model/provider in Settings.",
    )

    data object Refused : AiError(
        "The model declined to transform this text. Try rephrasing or shortening it.",
    )

    data class NetworkError(
        val stage: String? = null,
        val customMessage: String? = null,
    ) : AiError(
        customMessage ?: "Unable to reach the AI provider. Check your internet connection and try again.",
    )

    data class Timeout(
        val stage: String? = null,
        val elapsedMs: Long? = null,
        val customMessage: String? = null,
    ) : AiError(
        customMessage ?: "The request timed out. Please try again.",
    )

    data class UpstreamError(val statusCode: Int? = null) : AiError(
        if (statusCode != null) {
            "The provider returned an unexpected error (HTTP $statusCode). Please try again."
        } else {
            "The provider returned an unexpected response. Please try again."
        },
    )
}

sealed interface TransformEvent {
    data class Delta(val text: String) : TransformEvent
    data class Completed(val totalTokens: Int?) : TransformEvent
}

interface AiProvider {
    fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent>
    suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit>

    suspend fun testConnection(
        apiKey: String,
        provider: AiProviderType,
        modelId: String,
        customBaseUrl: String? = null,
    ): Result<Unit> = testConnection(apiKey, GeminiModel.fromId(modelId))
}
