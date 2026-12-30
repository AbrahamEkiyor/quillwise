package com.quillwise.app.data.ai

const val MAX_INPUT_CHARS = 24_000
const val MAX_PROCESS_TEXT_CHARS = 8_000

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
    val model: GeminiModel,
    val paraphraseMode: ParaphraseMode = ParaphraseMode.STANDARD,
    val likedOption: String? = null,
    val refinementNote: String? = null,
    val humanizeIntensity: HumanizeIntensity = HumanizeIntensity.BALANCED,
    val humanizeStyle: HumanizeStyle = HumanizeStyle.NATURAL,
)
