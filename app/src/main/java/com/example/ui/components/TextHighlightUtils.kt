package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

object TextHighlighter {

    /**
     * Finds case-insensitive, Persian/Arabic character-normalized match intervals [start, endExclusive)
     * for both the full phrase and individual search tokens.
     */
    fun findMatchRanges(text: String, query: String): List<IntRange> {
        val cleanQuery = query.trim()
        if (text.isEmpty() || cleanQuery.isEmpty()) return emptyList()

        val normalizedText = normalizeLengthPreserving(text)
        val normalizedQuery = normalizeLengthPreserving(cleanQuery)

        val terms = buildList {
            if (normalizedQuery.isNotEmpty()) add(normalizedQuery)
            normalizedQuery.split(Regex("""\s+"""))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { add(it) }
        }.distinct()

        if (terms.isEmpty()) return emptyList()

        val rawRanges = mutableListOf<IntRange>()
        for (term in terms) {
            var idx = normalizedText.indexOf(term)
            while (idx >= 0) {
                rawRanges.add(idx until (idx + term.length))
                idx = normalizedText.indexOf(term, idx + term.length.coerceAtLeast(1))
            }
        }

        if (rawRanges.isEmpty()) return emptyList()

        val sorted = rawRanges.sortedWith(compareBy({ it.first }, { it.last }))
        val merged = mutableListOf<IntRange>()
        var current = sorted.first()
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.first <= current.last + 1) {
                current = current.first..maxOf(current.last, next.last)
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    fun buildHighlightedText(
        text: String,
        query: String,
        highlightBg: Color,
        highlightFg: Color
    ): AnnotatedString {
        val ranges = findMatchRanges(text, query)
        if (ranges.isEmpty()) return AnnotatedString(text)
        return buildAnnotatedString {
            append(text)
            for (range in ranges) {
                addStyle(
                    style = SpanStyle(
                        background = highlightBg,
                        color = highlightFg,
                        fontWeight = FontWeight.Bold
                    ),
                    start = range.first,
                    end = range.last + 1
                )
            }
        }
    }

    private fun normalizeLengthPreserving(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val mapped = when (ch) {
                'ي', 'ى', 'ئ' -> 'ی'
                'ك' -> 'ک'
                'ة' -> 'ه'
                'أ', 'إ', 'آ' -> 'ا'
                in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                else -> ch.lowercaseChar()
            }
            sb.append(mapped)
        }
        return sb.toString()
    }
}
