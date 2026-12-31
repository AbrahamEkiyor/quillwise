package com.quillwise.app.data.ai

import java.net.URI

const val MAX_INPUT_CHARS = 24_000
const val MAX_PROCESS_TEXT_CHARS = 8_000

data class ModelPreset(
    val id: String,
    val label: String,
    val subtitle: String,
)

enum class AiProviderType(
    val label: String,
    val defaultBaseUrl: String,
    val supportsCustomBaseUrl: Boolean,
    val allowsCustomModelId: Boolean,
    val presets: List<ModelPreset>,
    val keyHint: String,
    val keySetupNote: String,
) {
    GEMINI(
        label = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        supportsCustomBaseUrl = false,
        allowsCustomModelId = false,
        presets = listOf(
            ModelPreset("gemini-helium", "Gemini Helium", "Balanced quality & speed"),
            ModelPreset("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Fastest for quick edits"),
        ),
        keyHint = "AIza…",
        keySetupNote = "Stored encrypted on this device using Android Keystore. Requests send store=false so your text is not retained. Use an auth key (or API-restricted key) created in Google AI Studio.",
    ),
    GROQ(
        label = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        supportsCustomBaseUrl = false,
        allowsCustomModelId = true,
        presets = listOf(
            ModelPreset("llama-3.3-70b-versatile", "Llama 3.3 70B", "Strong writing & reasoning"),
            ModelPreset("llama-3.1-8b-instant", "Llama 3.1 8B", "Ultra-fast low latency"),
        ),
        keyHint = "gsk_…",
        keySetupNote = "Stored encrypted on this device using Android Keystore. Sends requests directly to Groq's OpenAI-compatible API. You can override the Model ID below if your account uses a different model.",
    ),
    CLAUDE(
        label = "Claude",
        defaultBaseUrl = "https://api.anthropic.com",
        supportsCustomBaseUrl = false,
        allowsCustomModelId = true,
        presets = listOf(
            ModelPreset("claude-sonnet-5-6", "Claude Sonnet 5.6", "Balanced writing & tone"),
            ModelPreset("claude-haiku-5-5", "Claude Haiku 5.5", "Fastest & lowest cost"),
        ),
        keyHint = "sk-ant-…",
        keySetupNote = "Stored encrypted on this device using Android Keystore. Sends requests directly to Anthropic's Messages API. You can override the Model ID below if needed.",
    ),
    OPENAI(
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        supportsCustomBaseUrl = false,
        allowsCustomModelId = true,
        presets = listOf(
            ModelPreset("gpt-6.1-sol", "GPT-6.1 Sol", "Balanced everyday writing"),
            ModelPreset("gpt-6-luna", "GPT-6 Luna", "Fastest & most affordable"),
        ),
        keyHint = "sk-…",
        keySetupNote = "Stored encrypted on this device using Android Keystore. Sends requests directly to OpenAI's Chat Completions API. You can override the Model ID below if needed.",
    ),
    CUSTOM(
        label = "Custom",
        defaultBaseUrl = "",
        supportsCustomBaseUrl = true,
        allowsCustomModelId = true,
        presets = emptyList(),
        keyHint = "API key / Bearer token",
        keySetupNote = "Connect any OpenAI-compatible HTTPS endpoint (such as OpenRouter, Together, or a private HTTPS gateway). Your key is stored encrypted on this device.",
    );

    fun defaultModelId(): String = presets.firstOrNull()?.id.orEmpty()

    fun displayModelLabel(modelId: String): String =
        presets.firstOrNull { it.id == modelId }?.label ?: modelId.ifBlank { label }

    companion object {
        fun fromName(name: String?): AiProviderType =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: GEMINI

        fun isValidHttpsBaseUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
            return runCatching {
                val uri = URI(trimmed)
                uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
            }.getOrDefault(false)
        }
    }
}

enum class WritingTool(
    val label: String,
    val isListOutput: Boolean,
) {
    HUMANIZE("Humanize", isListOutput = false),
    REPHRASE("Rephrase", isListOutput = true),
    FIX("Fix grammar", isListOutput = false),
    SYNONYMS("Synonyms", isListOutput = true),
    ANTONYMS("Antonyms", isListOutput = true),
    SUMMARISE("Summarise", isListOutput = false),
    EXPLAIN("Explain", isListOutput = false),
    DEFINE("Define", isListOutput = false),
}

enum class ParaphraseMode(
    val label: String,
    val description: String,
) {
    STANDARD("Standard", "Balanced variety across clarity, tone, and brevity"),
    FLUENCY("Fluency", "Smooth, natural flow and spotless grammar"),
    FORMAL("Formal", "Polished, professional register for official writing"),
    CASUAL("Casual", "Relaxed, friendly, everyday tone"),
    SHORTEN("Shorten", "Tighter phrasing with filler words trimmed"),
    EXPAND("Expand", "Fuller detail without fabricating facts"),
    CREATIVE("Creative", "Expressive, vivid, varied word choices"),
    SIMPLE("Simple", "Plain, easy-to-read language"),
    ACADEMIC("Academic", "Precise, objective, scholarly style"),
}

enum class HumanizeIntensity(
    val label: String,
    val description: String,
) {
    LIGHT("Light", "Trims obvious filler with minimal restructuring"),
    BALANCED("Balanced", "Varies rhythm, cuts robotic phrasing, keeps voice"),
    DEEP("Deep", "Substantial rewrite for organic cadence and flow"),
}

enum class HumanizeStyle(val label: String) {
    NATURAL("Natural"),
    CONVERSATIONAL("Conversational"),
    EDITORIAL("Editorial"),
}

enum class GeminiModel(
    val id: String,
    val label: String,
    val subtitle: String,
) {
    HELIUM("gemini-helium", "Gemini Helium", "Balanced quality & speed"),
    FLASH_LITE("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Fastest for quick edits");

    companion object {
        fun fromId(id: String?): GeminiModel = entries.firstOrNull { it.id == id } ?: HELIUM
    }
}

data class TransformRequest(
    val tool: WritingTool,
    val text: String,
    val model: GeminiModel = GeminiModel.HELIUM,
    val paraphraseMode: ParaphraseMode = ParaphraseMode.STANDARD,
    val likedOption: String? = null,
    val refinementNote: String? = null,
    val humanizeIntensity: HumanizeIntensity = HumanizeIntensity.BALANCED,
    val humanizeStyle: HumanizeStyle = HumanizeStyle.NATURAL,
    val provider: AiProviderType = AiProviderType.GEMINI,
    val modelId: String = model.id,
    val customBaseUrl: String? = null,
) {
    val effectiveModelId: String
        get() = modelId.ifBlank {
            if (provider == AiProviderType.GEMINI) model.id else provider.defaultModelId()
        }
}
