package com.quillwise.app.data.ai

import kotlinx.coroutines.flow.Flow

sealed class AiError(val userMessage: String) : Exception(userMessage) {
    data object MissingApiKey : AiError(
        "Add your Gemini API key in Settings to use Quillwise.",
    )

    data object InvalidOrRestrictedKey : AiError(
        "Your Gemini API key was rejected. Make sure you are using an active auth key (or API-restricted key) from Google AI Studio.",
    )

    data object RateLimited : AiError(
        "Gemini rate limit or quota reached. Wait a moment or switch to Gemini 3.5 Flash-Lite in Settings.",
    )

    data object Refused : AiError(
        "Gemini declined to transform this text. Try rephrasing or shortening it.",
    )

    data object NetworkError : AiError(
        "Unable to reach Gemini. Check your internet connection and try again.",
    )

    data object Timeout : AiError(
        "The request to Gemini timed out. Please try again.",
    )

    data class UpstreamError(val statusCode: Int? = null) : AiError(
        if (statusCode != null) {
            "Gemini returned an unexpected error (HTTP $statusCode). Please try again."
        } else {
            "Gemini returned an unexpected response. Please try again."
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
}
