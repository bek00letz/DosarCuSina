package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.RomanianText
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Reads documents laid out as printed labels with values beside or under them, mirroring iOS `LabelledLayout`.
 */
@Suppress("TooManyFunctions")
class LabelledLayout<Key>(
    val text: CaptureText,
    labels: List<Pair<Key, List<LabelWording>>>,
    val reach: Double = MAXIMUM_BESIDE_GAP,
) {
    data class Position<Key>(val key: Key, val line: Int, val start: Int, val end: Int)

    data class Found<Key>(
        val label: Position<Key>,
        val lines: List<Int>,
        val labelLines: List<Int>,
        val value: String,
        val folded: String,
        val source: String,
    )

    val positions: List<Position<Key>>
    private val positionsByLine: Map<Int, List<Position<Key>>>

    init {
        val wordings = labels
            .flatMap { (key, words) -> words.map { key to it } }
            .sortedByDescending { it.second.length }
        val found = mutableListOf<Position<Key>>()
        text.folded.forEachIndexed { index, line ->
            val taken = mutableListOf<IntRange>()
            for ((key, wording) in wordings) {
                for (match in TextPattern.matches(wording.pattern, line)) {
                    if (taken.any { overlaps(it, match.range) }) continue
                    taken.add(match.range)
                    found.add(Position(key, index, match.range.first, match.range.last + 1))
                }
            }
            if (taken.isEmpty()) {
                misreadCaption(text.original[index], wordings)?.let { key ->
                    found.add(Position(key, index, 0, line.length))
                }
            }
        }
        positions = found.sortedWith(compareBy({ it.line }, { it.start }))
        positionsByLine = positions.groupBy { it.line }
    }

    fun isLabelLine(line: Int): Boolean = positionsByLine[line] != null

    fun value(forKey: Key): Pair<String, String>? = found(forKey)?.let { it.value to it.source }

    fun found(forKey: Key): Found<Key>? =
        positions.asSequence().filter { it.key == forKey }.mapNotNull(::valueAt).firstOrNull()

    fun allFound(forKey: Key): List<Found<Key>> =
        positions.filter { it.key == forKey }.mapNotNull(::valueAt)

    fun allCandidates(forKey: Key): List<Found<Key>> =
        positions.filter { it.key == forKey }.flatMap(::candidatesAt)

    fun day(forKey: Key, window: DateWindow = DateWindow.aroundToday): Pair<CalendarDay, String>? =
        positions.asSequence().filter { it.key == forKey }.firstNotNullOfOrNull { pos ->
            dayAt(pos, window)
        }

    private fun dayAt(pos: Position<Key>, window: DateWindow): Pair<CalendarDay, String>? {
        val line = text.folded[pos.line]
        val nextLabel = positionsByLine[pos.line].orEmpty()
            .filter { it.start > pos.start }
            .minOfOrNull { it.start } ?: line.length
        val segment = if (pos.end < nextLabel) line.substring(pos.end, nextLabel) else ""
        val inline = RomanianFieldExtractor.dates(segment, pos.line, window).firstOrNull()
        val inlinePair = inline?.let { it.day to text.original[pos.line] }
        val f = if (inlinePair == null) valueAt(pos) else null
        val belowPair = if (f != null && f.lines != listOf(pos.line)) {
            RomanianFieldExtractor.dates(f.folded, pos.line, window).firstOrNull()?.let { it.day to f.source }
        } else {
            null
        }
        return inlinePair ?: belowPair
    }

    fun composite(shape: CompositeValue, forKey: Key): CompositeValue.Found? {
        val readings = positions.filter { it.key == forKey }.mapNotNull { pos ->
            compositeReadingAt(shape, pos)
        }
        return shape.choose(readings)
    }

    private fun compositeReadingAt(shape: CompositeValue, pos: Position<Key>): Pair<CompositeValue.Parts, String>? {
        val found = valueAt(pos) ?: return null
        val parts = shape.parts(found.value) ?: return null
        var source = found.source
        if (parts.series != null && parts.number == null) {
            val next = continuation(found.lines.lastOrNull() ?: pos.line)
            val number = next?.let { shape.numberAlone(it, anchored = true) }
            if (next != null && number != null) {
                parts.number = number
                source = "$source $next"
            }
        }
        return parts to source
    }

    private fun continuation(line: Int): String? {
        val box = text.boxes[line] ?: return nextLine(line)?.let { text.original[it] }
        val page = text.pages[line]
        val right = text.boxes.indices
            .filter { idx ->
                val other = if (idx != line && text.pages[idx] == page) text.boxes[idx] else null
                other != null && other.isOnSameRow(box) &&
                    other.minX >= box.maxX - QUARTER * box.height &&
                    other.minX - box.maxX <= reach * box.height
            }
            .sortedBy { text.boxes[it]?.minX ?: 0.0 }
        val beside = right.takeWhile { !isLabelLine(it) }
        if (beside.isNotEmpty()) return beside.joinToString(" ") { text.original[it] }
        val below = nextInColumn(line, box, box.maxY + MAXIMUM_DROP * box.height)
        return if (below != null && !isLabelLine(below)) text.original[below] else null
    }

    fun readableLines(): List<String> {
        val emitted = mutableSetOf<Int>()
        val result = mutableListOf<String>()
        fun emit(idx: Int) {
            if (emitted.add(idx)) result.add(text.original[idx])
        }
        for (line in text.original.indices) {
            if (line in emitted) continue
            emit(line)
            for (pos in positionsByLine[line].orEmpty()) {
                val f = valueAt(pos)
                if (f == null) {
                    labelBlock(pos).forEach(::emit)
                } else {
                    f.labelLines.forEach(::emit)
                    f.lines.forEach(::emit)
                }
            }
        }
        return result
    }

    private fun valueAt(position: Position<Key>): Found<Key>? = candidatesAt(position).firstOrNull()

    private fun candidatesAt(position: Position<Key>): List<Found<Key>> {
        val found = mutableListOf<Found<Key>>()
        restOfLine(position)?.let { rest ->
            found.add(
                Found(
                    position,
                    listOf(position.line),
                    emptyList(),
                    rest,
                    RomanianText.fold(rest),
                    text.original[position.line],
                ),
            )
        }
        val labelLines = labelBlock(position)
        val anchorLine = labelLines.lastOrNull() ?: position.line
        val placed: List<List<Int>> = if (text.boxes[position.line] != null) {
            listOfNotNull(beside(position)?.let(::listOf), column(position, anchorLine).takeIf { it.isNotEmpty() })
        } else {
            listOfNotNull(nextLine(anchorLine)?.let(::listOf))
        }
        for (lines in placed) {
            if (lines.isEmpty()) continue
            val v = lines.joinToString(" ") { text.original[it] }
            val src = (listOf(position.line) + labelLines + lines).joinToString(" ") { text.original[it] }
            found.add(Found(position, lines, labelLines, v, RomanianText.fold(v), src))
        }
        return found
    }

    private fun restOfLine(position: Position<Key>): String? {
        val folded = text.folded[position.line]
        val original = text.original[position.line]
        val from = position.end
        val nextLabel = positionsByLine[position.line].orEmpty()
            .filter { it.start > position.start }
            .minOfOrNull { it.start }
        val to = min(nextLabel ?: original.length, original.length)
        if (from >= to) return null
        val rest = droppingTranslations(original.substring(from, to)).trim { it in LINE_TRIM_CHARS }
        return rest.takeIf { it.any { c -> c.isLetterOrDigit() } }
    }

    fun restOfRow(forKey: Key): Pair<String, String>? =
        positions.asSequence().filter { it.key == forKey }.firstNotNullOfOrNull(::restOfRowAt)

    private fun restOfRowAt(pos: Position<Key>): Pair<String, String>? {
        val parts = mutableListOf<String>()
        restOfLine(pos)?.let { parts.add(it) }
        val sources = mutableListOf(text.original[pos.line])
        val hasNextLabel = positionsByLine[pos.line].orEmpty().any { it.start > pos.start }
        val lineBox = text.boxes[pos.line]
        if (!hasNextLabel && lineBox != null) {
            val right = rowLinesRightOf(pos.line, lineBox).takeWhile { !isLabelLine(it) }
            for (idx in right) {
                parts.add(text.original[idx])
                sources.add(text.original[idx])
            }
        }
        return if (parts.isNotEmpty()) parts.joinToString(" ") to sources.joinToString(" ") else null
    }

    private fun rowLinesRightOf(line: Int, lineBox: TextBox): List<Int> {
        val page = text.pages[line]
        return text.boxes.indices
            .filter { idx ->
                val box = if (idx != line && text.pages[idx] == page) text.boxes[idx] else null
                box != null && box.isOnSameRow(lineBox) && box.minX >= lineBox.maxX - QUARTER * lineBox.height
            }
            .sortedBy { text.boxes[it]?.minX ?: 0.0 }
    }

    private fun isTranslation(line: Int, key: Key): Boolean {
        val labels = positionsByLine[line] ?: return false
        return labels.all { it.key == key } && restOfLine(labels.last()) == null
    }

    private fun labelBlock(position: Position<Key>): List<Int> {
        val block = mutableListOf<Int>()
        var current = position.line
        val labelSpan = span(position)
        while (true) {
            val next = if (labelSpan != null) {
                nextInColumn(current, labelSpan, null)
            } else if (current + 1 < text.original.size) {
                current + 1
            } else {
                null
            }
            if (next == null || !isTranslation(next, position.key)) break
            block.add(next)
            current = next
        }
        return block
    }

    private fun nextLine(afterLine: Int): Int? {
        val next = afterLine + 1
        return if (next < text.original.size && !isLabelLine(next)) next else null
    }

    /** Where [position]'s label stands on its line's box, or null without positions. */
    internal fun span(position: Position<Key>): TextBox? {
        val box = text.boxes[position.line] ?: return null
        val folded = text.folded[position.line]
        return box.slice(position.start, position.end, folded.length)
    }

    private fun beside(position: Position<Key>): Int? {
        val lineBox = text.boxes[position.line] ?: return null
        val page = text.pages[position.line]
        val right = text.boxes.indices
            .filter { idx ->
                val box = if (idx != position.line && text.pages[idx] == page) text.boxes[idx] else null
                box != null && isBeside(box, lineBox, reach)
            }
            .minByOrNull { text.boxes[it]?.minX ?: Double.POSITIVE_INFINITY } ?: return null
        return if (isLabelLine(right)) null else right
    }

    private fun column(position: Position<Key>, afterLine: Int): List<Int> {
        val labelSpan = span(position) ?: return emptyList()
        val top = text.boxes[afterLine] ?: return emptyList()
        val first = nextInColumn(afterLine, labelSpan, top.maxY + MAXIMUM_DROP * top.height) ?: return emptyList()
        val firstBox = if (!isLabelLine(first)) text.boxes[first] else null
        if (firstBox == null) return emptyList()
        val lines = mutableListOf(first)
        var last: TextBox = firstBox
        var finished = false
        while (!finished) {
            val next = nextInColumn(lines.last(), last, last.maxY + STACKED_GAP_RATIO * last.height)
            val box = if (next != null && !isLabelLine(next)) text.boxes[next] else null
            if (next != null && box != null && sameColumnStyle(box, last)) {
                lines.add(next)
                last = box
            } else {
                finished = true
            }
        }
        return lines
    }

    private fun sameColumnStyle(box: TextBox, last: TextBox): Boolean {
        val aligned = abs(box.minX - last.minX) <= 2.0 * min(box.height, last.height)
        val compatibleHeight = box.height <= COLUMN_HEIGHT_RATIO * last.height &&
            last.height <= COLUMN_HEIGHT_RATIO * box.height
        return aligned && compatibleHeight
    }

    private fun nextInColumn(belowLine: Int, span: TextBox, limit: Double?): Int? {
        val anchor = text.boxes[belowLine] ?: return null
        val page = text.pages[belowLine]
        val candidates = text.boxes.indices.filter { idx ->
            val box = if (idx != belowLine && text.pages[idx] == page) text.boxes[idx] else null
            box != null && isUnder(box, anchor, span) && (limit == null || box.minY <= limit)
        }
        val nearest = candidates.minByOrNull { text.boxes[it]?.minY ?: Double.POSITIVE_INFINITY } ?: return null
        val nearestBox = text.boxes[nearest] ?: return null
        return candidates
            .filter { text.boxes[it]?.isOnSameRow(nearestBox) == true }
            .maxByOrNull { text.boxes[it]?.horizontalOverlap(span) ?: 0.0 }
    }

    companion object {
        const val STACKED_GAP_RATIO = 0.6
        const val MAXIMUM_DROP = 3.5
        const val MAXIMUM_BESIDE_GAP = 8.0
        private const val QUARTER = 0.25
        private const val COLUMN_HEIGHT_RATIO = 1.5
        private val LINE_TRIM_CHARS = setOf(' ', '\t', ':', '/', '-', '.')

        /** How much of a caption's letters a line may get wrong and still be it: values miss by twice that. */
        private const val MOST_MISREAD = 1.0 / 3
        /** The fewest letters a caption has for a misreading of it to be told from a value. */
        private const val FEWEST_CAPTION_LETTERS = 12

        /**
         * The key of the caption [line] is, read with a few of its letters wrong: a small photo's
         * reader can garble a caption printed in several languages („Emisd de/Dalveo perilssued by”)
         * past every wording. A line that is nothing but such a caption, within [MOST_MISREAD] of its
         * letters, still reads as that caption, for every template, so it is never taken as a value.
         * Only a caption printed in several languages counts: it is long enough that no value comes
         * near it. Null when no caption is that close; the closest wins.
         */
        private fun <Key> misreadCaption(line: String, wordings: List<Pair<Key, LabelWording>>): Key? {
            val letters = RomanianText.compact(line)
            return wordings.asSequence()
                .mapNotNull { (key, wording) ->
                    val caption = (wording as? LabelWording.Words)?.words
                        ?.takeIf { '/' in it }
                        ?.let(RomanianText::compact)
                        ?.takeIf { it.length >= FEWEST_CAPTION_LETTERS }
                    caption?.let { key to editDistance(letters, it).toDouble() / it.length }
                }
                .filter { it.second <= MOST_MISREAD }
                .minByOrNull { it.second }
                ?.first
        }

        /** The fewest letters to add, drop or change to turn [a] into [b]. */
        internal fun editDistance(a: String, b: String): Int {
            var previous = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val current = IntArray(b.length + 1)
                current[0] = i + 1
                for (j in b.indices) {
                    val changed = previous[j] + if (a[i] == b[j]) 0 else 1
                    current[j + 1] = minOf(previous[j + 1] + 1, current[j] + 1, changed)
                }
                previous = current
            }
            return previous[b.length]
        }

        fun words(text: CaptureText, words: List<Pair<*, List<String>>>, reach: Double = MAXIMUM_BESIDE_GAP):
            LabelledLayout<Any?> {
            val typed = words.map { (k, v) ->
                k to v.map { LabelWording.Words(it) }
            }
            return LabelledLayout(text, typed, reach)
        }

        fun <K> ofWords(
            text: CaptureText,
            words: List<Pair<K, List<String>>>,
            reach: Double = MAXIMUM_BESIDE_GAP,
        ): LabelledLayout<K> = LabelledLayout(
            text,
            words.map { (k, v) -> k to v.map { LabelWording.Words(it) } },
            reach,
        )

        private fun overlaps(a: IntRange, b: IntRange): Boolean =
            a.first <= b.last && b.first <= a.last

        fun droppingTranslations(rest: String): String {
            var rem = rest.trimStart { it == ' ' }
            while (rem.startsWith('/')) {
                rem = rem.drop(1).trimStart { it == ' ' }
                while (rem.isNotEmpty()) {
                    val word = rem.substringBefore(' ').substringBefore('/')
                    if (word.isEmpty() || isValueWord(word)) break
                    rem = rem.drop(word.length).trimStart { it == ' ' }
                }
            }
            return rem
        }

        private fun isValueWord(word: String): Boolean {
            if (word.any { it.isDigit() }) return true
            val letters = word.filter { it.isLetter() }
            return letters.length >= 2 && letters.all { it.isUpperCase() }
        }

        fun isBeside(box: TextBox, afterLabel: TextBox, reach: Double): Boolean =
            box.isOnSameRow(afterLabel) &&
                box.minX >= afterLabel.maxX - QUARTER * afterLabel.height &&
                box.minX - afterLabel.maxX <= reach * afterLabel.height

        fun isUnder(box: TextBox, anchor: TextBox, span: TextBox): Boolean {
            val overlap = box.horizontalOverlap(span)
            return box.minY >= anchor.midY &&
                !box.isOnSameRow(anchor) &&
                overlap > 0.0 &&
                overlap >= QUARTER * min(box.width, span.width)
        }

        fun lineBefore(line: Int, text: CaptureText, reach: Double): Int? {
            val box = text.boxes[line] ?: return null
            val page = text.pages[line]
            return text.boxes.indices
                .filter { idx ->
                    val other = if (idx != line && text.pages[idx] == page) text.boxes[idx] else null
                    other != null && isBeside(box, other, reach)
                }
                .maxByOrNull { text.boxes[it]?.maxX ?: Double.NEGATIVE_INFINITY }
        }

        fun lineAbove(line: Int, text: CaptureText): Int? {
            val box = text.boxes[line] ?: return null
            val page = text.pages[line]
            val candidates = text.boxes.indices.filter { idx ->
                val other = if (idx != line && text.pages[idx] == page) text.boxes[idx] else null
                other != null && isUnder(box, other, other) && box.minY <= other.maxY + MAXIMUM_DROP * other.height
            }
            val nearest = candidates.maxByOrNull { text.boxes[it]?.maxY ?: Double.NEGATIVE_INFINITY } ?: return null
            val nearestBox = text.boxes[nearest] ?: return null
            return candidates
                .filter { text.boxes[it]?.isOnSameRow(nearestBox) == true }
                .maxByOrNull { text.boxes[it]?.horizontalOverlap(box) ?: 0.0 }
        }
    }
}
