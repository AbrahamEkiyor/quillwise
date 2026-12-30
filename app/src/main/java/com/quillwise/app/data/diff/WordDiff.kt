package com.quillwise.app.data.diff

data class DiffSegment(
    val text: String,
    val isAdded: Boolean,
)

object WordDiff {
    private val TOKEN_REGEX = Regex("(\\s+)")

    /**
     * Computes token-level LCS diff highlighting tokens inserted/changed in [updated]
     * relative to [original]. Falls back to unhighlighted [updated] when token product
     * exceeds [maxProduct] to avoid excessive memory/CPU on huge passages.
     */
    fun compute(
        original: String,
        updated: String,
        maxProduct: Int = 250_000,
    ): List<DiffSegment> {
        if (updated.isEmpty()) return emptyList()
        if (original == updated) return listOf(DiffSegment(updated, isAdded = false))

        val origTokens = splitPreservingDelimiters(original)
        val newTokens = splitPreservingDelimiters(updated)
        val n = origTokens.size
        val m = newTokens.size

        if (n.toLong() * m.toLong() > maxProduct.toLong()) {
            return listOf(DiffSegment(updated, isAdded = false))
        }

        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                lcs[i][j] = if (origTokens[i] == newTokens[j]) {
                    lcs[i + 1][j + 1] + 1
                } else {
                    maxOf(lcs[i + 1][j], lcs[i][j + 1])
                }
            }
        }

        val segments = mutableListOf<DiffSegment>()
        val unchangedBuf = StringBuilder()
        val addedBuf = StringBuilder()

        fun flushUnchanged() {
            if (unchangedBuf.isNotEmpty()) {
                segments.add(DiffSegment(unchangedBuf.toString(), isAdded = false))
                unchangedBuf.setLength(0)
            }
        }

        fun flushAdded() {
            if (addedBuf.isNotEmpty()) {
                segments.add(DiffSegment(addedBuf.toString(), isAdded = true))
                addedBuf.setLength(0)
            }
        }

        var i = 0
        var j = 0
        while (j < m) {
            if (i < n && origTokens[i] == newTokens[j]) {
                flushAdded()
                unchangedBuf.append(newTokens[j])
                i++
                j++
            } else if (i < n && lcs[i + 1][j] >= lcs[i][j + 1]) {
                i++
            } else {
                flushUnchanged()
                addedBuf.append(newTokens[j])
                j++
            }
        }
        flushAdded()
        flushUnchanged()
        return segments
    }

    private fun splitPreservingDelimiters(input: String): List<String> {
        if (input.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var lastEnd = 0
        for (match in TOKEN_REGEX.findAll(input)) {
            if (match.range.first > lastEnd) {
                result.add(input.substring(lastEnd, match.range.first))
            }
            result.add(match.value)
            lastEnd = match.range.last + 1
        }
        if (lastEnd < input.length) {
            result.add(input.substring(lastEnd))
        }
        return result
    }
}
