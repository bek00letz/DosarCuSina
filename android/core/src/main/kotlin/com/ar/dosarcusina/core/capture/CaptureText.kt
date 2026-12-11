package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules

/**
 * Recognized text prepared for pattern matching, mirroring iOS `CaptureText`.
 */
class CaptureText private constructor(
    val original: List<String>,
    val folded: List<String>,
    val boxes: List<TextBox?>,
    val pages: List<Int>,
) {
    val hasPositions: Boolean get() = boxes.any { it != null }
    val joinedFolded: String get() = folded.joinToString("\n")
    val joinedOriginal: String get() = original.joinToString("\n")

    fun joiningRows(): CaptureText {
        if (!hasPositions) return this
        val pagesOut = mutableListOf<MutableList<RecognizedLine>>()
        var current: RecognizedLine? = null
        var anchor: TextBox? = null
        var page = -1
        fun flush() {
            current?.let { pagesOut.last().add(it) }
            current = null
            anchor = null
        }
        for (index in original.indices) {
            if (pages[index] != page) {
                flush()
                while (pagesOut.size <= pages[index]) pagesOut.add(mutableListOf())
                page = pages[index]
            }
            val line = RecognizedLine(original[index], boxes[index])
            val box = line.box
            val rowAnchor = anchor
            val joined = current
            if (canJoinRow(joined, rowAnchor, box)) {
                val j = joined!!
                val b = box!!
                current = RecognizedLine("${j.text} ${line.text}", j.box?.union(b) ?: b)
            } else {
                flush()
                current = line
                anchor = line.box
            }
        }
        flush()
        return CaptureText(pagesOut)
    }

    private fun canJoinRow(joined: RecognizedLine?, rowAnchor: TextBox?, box: TextBox?): Boolean =
        joined != null && rowAnchor != null && (box != null && rowAnchor.isOnSameRow(box))

    fun containsWord(phrase: String, match: RomanianText.WordMatch? = null): Boolean =
        containsWord(phrase, inFolded = joinedFolded, match = match)

    fun lines(containing: List<String>): List<Int> {
        val keywords = containing.map { RomanianText.Keyword(it) }
        return folded.indices.filter { index -> keywords.any { it.isFound(folded[index]) } }
    }

    fun containsAny(labels: List<String>): Boolean {
        val haystack = joinedFolded
        return labels.any { containsWord(it, inFolded = haystack) }
    }

    companion object {
        val lookAlikes: List<List<Char>> = listOf(
            listOf('O', '0', 'Q'),
            listOf('I', '1', 'L'),
            listOf('B', '8'),
            listOf('S', '5'),
            listOf('Z', '2'),
            listOf('G', '6'),
        )

        operator fun invoke(text: String): CaptureText {
            val lines = text.replace("\r\n", "\n")
                .split('\n', '\r', '\u0085', '\u2028', '\u2029')
                .map { RecognizedLine(it) }
            return CaptureText(listOf(lines))
        }

        operator fun invoke(pages: List<List<RecognizedLine>>): CaptureText {
            val original = mutableListOf<String>()
            val boxes = mutableListOf<TextBox?>()
            val numbers = mutableListOf<Int>()
            pages.forEachIndexed { number, pageLines ->
                for (line in pageLines) {
                    val trimmed = TextRules.trimming(line.text, TextRules::isWhitespace)
                    if (trimmed.isEmpty()) continue
                    original.add(trimmed)
                    boxes.add(line.box)
                    numbers.add(number)
                }
            }
            return CaptureText(
                original = original,
                folded = original.map(RomanianText::fold),
                boxes = boxes,
                pages = numbers,
            )
        }

        fun containsWord(
            phrase: String,
            inFolded: String,
            match: RomanianText.WordMatch? = null,
        ): Boolean = RomanianText.Keyword(phrase, match).isFound(inFolded)

        fun readAlike(lhs: String, rhs: String): Boolean {
            fun settled(text: String): String =
                RomanianText.compact(text).map { ch ->
                    lookAlikes.firstOrNull { ch in it }?.lastOrNull { it.isDigit() } ?: ch
                }.joinToString("")
            return settled(lhs) == settled(rhs)
        }
    }
}
