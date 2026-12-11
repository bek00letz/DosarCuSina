package com.ar.dosarcusina.ui.search

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.ar.dosarcusina.core.search.SearchText
import java.text.BreakIterator
import java.util.Locale

/**
 * Finds the character ranges of a text that match a query the way `SearchIndex` matches: each query
 * token as the start of a word, ignoring case and diacritics, so "polita" highlights "Poliță".
 * Mirrors iOS `SearchHighlighter`.
 */
object SearchHighlighter {
    /** Non-overlapping inclusive-exclusive index spans `[start, end)` in [text] matching [query]. */
    fun ranges(text: String, query: String): List<IntRange> {
        val tokens = SearchText.tokens(query)
        if (tokens.isEmpty() || text.isEmpty()) return emptyList()

        val clusters = clustersOf(text)
        val result = mutableListOf<IntRange>()
        var index = 0
        while (index < clusters.size) {
            if (!clusters[index].isWordChar) {
                index++
            } else {
                val startCluster = index
                while (index < clusters.size && clusters[index].isWordChar) {
                    index++
                }
                matchRange(text, clusters, startCluster, index, tokens)?.let(result::add)
            }
        }
        return result
    }

    private fun matchRange(
        text: String,
        clusters: List<Cluster>,
        startCluster: Int,
        endClusterExclusive: Int,
        tokens: List<String>,
    ): IntRange? {
        val wordStart = clusters[startCluster].start
        val wordEnd = clusters[endClusterExclusive - 1].end
        val normalized = SearchText.normalize(text.substring(wordStart, wordEnd))
        val matched = tokens
            .filter { normalized.startsWith(it) }
            .maxByOrNull { it.length }
            ?: return null
        val matchedClusterCount = clusterCount(matched)
        val endCluster = (startCluster + matchedClusterCount - 1).coerceAtMost(endClusterExclusive - 1)
        return wordStart until clusters[endCluster].end
    }

    /** [text] with matching word prefixes emphasized in bold and [highlightColor]. */
    fun attributed(text: String, query: String, highlightColor: Color): AnnotatedString {
        val spans = ranges(text, query)
        if (spans.isEmpty()) return AnnotatedString(text)
        return buildAnnotatedString {
            append(text)
            for (span in spans) {
                addStyle(
                    style = SpanStyle(fontWeight = FontWeight.Bold, color = highlightColor),
                    start = span.first,
                    end = span.last + 1,
                )
            }
        }
    }

    private data class Cluster(val start: Int, val end: Int, val isWordChar: Boolean)

    private fun clustersOf(text: String): List<Cluster> {
        val breaks = BreakIterator.getCharacterInstance(Locale.ROOT)
        breaks.setText(text)
        val result = ArrayList<Cluster>(text.length)
        var start = breaks.first()
        var end = breaks.next()
        while (end != BreakIterator.DONE) {
            val codePoint = text.codePointAt(start)
            val wordChar = Character.isLetterOrDigit(codePoint)
            result.add(Cluster(start, end, wordChar))
            start = end
            end = breaks.next()
        }
        return result
    }

    private fun clusterCount(text: String): Int {
        val breaks = BreakIterator.getCharacterInstance(Locale.ROOT)
        breaks.setText(text)
        var count = 0
        breaks.first()
        while (breaks.next() != BreakIterator.DONE) count++
        return count
    }
}
