package com.quillwise.app.data.diff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordDiffTest {
    @Test
    fun `highlights replaced word while keeping unchanged tokens`() {
        val segments = WordDiff.compute(
            original = "The quick brown fox",
            updated = "The fast brown fox",
        )
        assertEquals(
            listOf(
                DiffSegment("The ", isAdded = false),
                DiffSegment("fast", isAdded = true),
                DiffSegment(" brown fox", isAdded = false),
            ),
            segments,
        )
    }

    @Test
    fun `identical texts return single unchanged segment`() {
        val segments = WordDiff.compute("Same text", "Same text")
        assertEquals(listOf(DiffSegment("Same text", isAdded = false)), segments)
    }

    @Test
    fun `empty updated text returns empty list`() {
        assertTrue(WordDiff.compute("Hello", "").isEmpty())
    }

    @Test
    fun `exceeding maxProduct falls back to unhighlighted segment`() {
        val original = (1..20).joinToString(" ") { "word$it" }
        val updated = (1..20).joinToString(" ") { "alt$it" }
        val segments = WordDiff.compute(original, updated, maxProduct = 100)
        assertEquals(1, segments.size)
        assertEquals(updated, segments.first().text)
        assertFalse(segments.first().isAdded)
    }
}
