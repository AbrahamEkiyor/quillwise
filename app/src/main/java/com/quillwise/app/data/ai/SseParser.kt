package com.quillwise.app.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Pure line-based parser for Gemini Interactions API Server-Sent Events (SSE).
 * Safely ignores comments, blank lines, event headers, and non-text deltas.
 */
class SseParser(
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun parseLine(line: String): TransformEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) {
            return null
        }
        if (!trimmed.startsWith("data:")) {
            return null
        }
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") {
            return null
        }

        val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull()
            ?: return null
        val eventType = (root["event_type"] as? JsonPrimitive)?.contentOrNull

        return when (eventType) {
            "step.delta" -> parseStepDelta(root)
            "interaction.completed" -> parseCompleted(root)
            "interaction.failed", "error" -> throw parseFailure(root)
            else -> null
        }
    }

    private fun parseStepDelta(root: JsonObject): TransformEvent.Delta? {
        val delta = root["delta"] as? JsonObject ?: return null
        val deltaType = (delta["type"] as? JsonPrimitive)?.contentOrNull
        if (deltaType != "text") return null
        val text = (delta["text"] as? JsonPrimitive)?.contentOrNull ?: return null
        return if (text.isNotEmpty()) TransformEvent.Delta(text) else null
    }

    private fun parseCompleted(root: JsonObject): TransformEvent.Completed {
        val interaction = root["interaction"] as? JsonObject
        val status = (interaction?.get("status") as? JsonPrimitive)?.contentOrNull
        if (status == "refused" || status == "cancelled") {
            throw AiError.Refused
        }
        val usage = interaction?.get("usage") as? JsonObject
        val totalTokens = (usage?.get("total_tokens") as? JsonPrimitive)?.intOrNull
        return TransformEvent.Completed(totalTokens = totalTokens)
    }

    private fun parseFailure(root: JsonObject): AiError {
        val errorObj = root["error"] as? JsonObject
        val code = (errorObj?.get("code") as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
        return when {
            "rate" in code || "quota" in code -> AiError.RateLimited
            "refused" in code || "safety" in code || "blocked" in code -> AiError.Refused
            "auth" in code || "permission" in code || "unauthenticated" in code -> AiError.InvalidOrRestrictedKey
            else -> AiError.UpstreamError()
        }
    }
}
