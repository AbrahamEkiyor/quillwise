package com.quillwise.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SseParserTest {
    private val parser = SseParser()

    @Test
    fun `parses text step delta`() {
        val line = """data: {"event_type":"step.delta","delta":{"type":"text","text":"Hello "}}"""
        assertEquals(TransformEvent.Delta("Hello "), parser.parseLine(line))
    }

    @Test
    fun `parses interaction completed with total tokens`() {
        val line = """data: {"event_type":"interaction.completed","interaction":{"status":"completed","usage":{"total_tokens":42}}}"""
        assertEquals(TransformEvent.Completed(totalTokens = 42), parser.parseLine(line))
    }

    @Test
    fun `ignores comments, blank lines, event headers, and non-text deltas`() {
        assertNull(parser.parseLine(""))
        assertNull(parser.parseLine(": keep-alive"))
        assertNull(parser.parseLine("event: step.delta"))
        assertNull(parser.parseLine("data: [DONE]"))
        assertNull(parser.parseLine("""data: {"event_type":"step.delta","delta":{"type":"thought_summary","text":"thinking"}}"""))
        assertNull(parser.parseLine("""data: {"event_type":"interaction.created"}"""))
        assertNull(parser.parseLine("data: {not valid json"))
    }

    @Test(expected = AiError.Refused::class)
    fun `throws Refused when completed interaction status is refused`() {
        parser.parseLine("""data: {"event_type":"interaction.completed","interaction":{"status":"refused"}}""")
    }
}
