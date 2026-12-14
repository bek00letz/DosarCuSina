package com.ar.dosarcusina.core.capture

import kotlin.math.abs
import kotlin.math.max

/**
 * Documents whose fields are numbered in a fixed order (an EU driving licence: 1, 2, 3, 4a, 4b, 4c,
 * 4d, 5, …) print each value beside its number, so where a number wasn't read, the order still says
 * where its value stands: between the rows of the numbers before and after it, to the right of the
 * numbers' column. Read from the template itself (its numbered labels, the ones whose values aren't
 * read included), for every template that numbers its labels; iOS `LabelledLayout.placedByOrder`.
 *
 * - Its neighbours are the nearest numbers before and after it in the order that were read in one
 *   column (numbers printed one under the other; a licence's 4c and 8 stand in a second column).
 *   Each column of read numbers is tried, the one with the most numbers first, until one places a
 *   value.
 * - The numbers lost between them are those of the order that weren't read anywhere: the asked one,
 *   and each one the template always prints a value for (a number that may print nothing, such as a
 *   licence's 6 for the photo, isn't counted).
 * - Its lines are those between the two neighbours' rows (not on either row, never a label's line),
 *   starting where the numbers' column ends, within [LabelledLayout.MAXIMUM_BESIDE_GAP] line heights
 *   of it and before the next column of numbers read to its right; a word on such a line that stands
 *   over the numbers' column (a misread number) is left out. When the first numbers are lost the band
 *   reaches up from the next one read, and when the last are lost down from the one before, by as
 *   many rows as numbers were lost and half a row more, a row being the smallest step between two
 *   rows of the column's numbers. Without positions (pasted text) the lines are counted instead: the
 *   lines between, or as many lines as numbers were lost.
 * - With one number lost, every row of the band is its value, top to bottom. With several, each takes
 *   its row in order only when the band holds exactly one row for each; otherwise which is which
 *   can't be told and nothing is placed.
 */
internal class NumberedOrder private constructor(
    private val text: CaptureText,
    private val order: List<String>,
    private val printed: Set<String>,
) {
    /** A value placed by the numbers' order: the lines it was read from, its text and theirs. */
    data class Placed(val lines: List<Int>, val value: String, val source: String)

    private data class Read(val index: Int, val position: LabelledLayout.Position<String>)

    private val numbers = LabelledLayout(text, order.map { it to listOf<LabelWording>(LabelWording.Numbered(it)) })

    /** Where each number of the order was read, the first place it was. */
    private val read: List<Read> = order.indices.mapNotNull { index ->
        numbers.positions.firstOrNull { it.key == order[index] }?.let { Read(index, it) }
    }

    /**
     * The value of the field numbered [asked], whose own number wasn't read; null when it was, when
     * fewer than two numbers were read in a column, or when nothing stands where its value would.
     * [isLabel] says which lines hold a label of the template's, never a value.
     */
    fun placed(asked: String, isLabel: (Int) -> Boolean): Placed? {
        val at = order.indexOf(asked)
        val lost = order.indices.toSet() - read.map { it.index }.toSet()
        return if (at in lost) {
            columns().firstNotNullOfOrNull { place(at, it, lost, isLabel) }
        } else {
            null
        }
    }

    /**
     * The numbers read, grouped into columns: on one page, their labels starting within a line's
     * height of each other (every number one column without positions). The column with the most
     * numbers first, then the leftmost.
     */
    private fun columns(): List<List<Read>> {
        val columns = mutableListOf<MutableList<Read>>()
        for (entry in read) {
            val joins = columns.firstOrNull { column -> sameColumn(column.first(), entry) }
            if (joins != null) joins.add(entry) else columns.add(mutableListOf(entry))
        }
        val leftmost = compareByDescending<List<Read>> { it.size }
            .thenBy { numbers.span(it.first().position)?.minX ?: 0.0 }
        return columns.filter { it.size >= 2 }.sortedWith(leftmost)
    }

    private fun sameColumn(first: Read, entry: Read): Boolean {
        val label = numbers.span(entry.position)
        val other = numbers.span(first.position)
        val samePage = text.pages[first.position.line] == text.pages[entry.position.line]
        return samePage && if (label == null || other == null) {
            label == null && other == null
        } else {
            abs(label.minX - other.minX) <= max(label.height, other.height)
        }
    }

    /** The value of the order's [asked] number placed in one [column] of numbers read, or null. */
    private fun place(asked: Int, column: List<Read>, lost: Set<Int>, isLabel: (Int) -> Boolean): Placed? {
        val before = column.lastOrNull { it.index < asked }
        val after = column.firstOrNull { it.index > asked }
        val gap = ((before?.index ?: -1) + 1) until (after?.index ?: order.size)
        val lostHere = gap.filter { it in lost && (it == asked || order[it] in printed) }
        val rows = if (before != null || after != null) {
            band(before?.position, after?.position, column, lostHere.size, isLabel)
        } else {
            emptyList()
        }
        val chosen = when {
            lostHere.size == 1 -> rows
            rows.size == lostHere.size -> listOf(rows[lostHere.indexOf(asked)])
            else -> emptyList()
        }
        val pieces = chosen.flatten()
        return pieces.takeIf { it.isNotEmpty() }?.let { found ->
            Placed(
                lines = found.map { it.first },
                value = found.joinToString(" ") { it.second },
                source = found.joinToString(" ") { text.original[it.first] },
            )
        }
    }

    /**
     * The rows between two numbers' rows, top to bottom, each row's lines left to right with the part
     * of each that stands right of the numbers' column.
     */
    private fun band(
        before: LabelledLayout.Position<String>?,
        after: LabelledLayout.Position<String>?,
        column: List<Read>,
        rowsLost: Int,
        isLabel: (Int) -> Boolean,
    ): List<List<Pair<Int, String>>> {
        val anchor = requireNotNull(after ?: before)
        return if (text.boxes[anchor.line] == null) {
            counted(before, after, anchor, rowsLost, isLabel)
        } else {
            placedRows(before, after, column, rowsLost, isLabel)
        }
    }

    /** Without positions: the lines between, or as many as were lost next to the one read. */
    private fun counted(
        before: LabelledLayout.Position<String>?,
        after: LabelledLayout.Position<String>?,
        anchor: LabelledLayout.Position<String>,
        rowsLost: Int,
        isLabel: (Int) -> Boolean,
    ): List<List<Pair<Int, String>>> {
        val from = before?.let { it.line + 1 } ?: max(0, anchor.line - rowsLost)
        val to = after?.line ?: minOf(text.original.size, anchor.line + 1 + rowsLost)
        return (from until to)
            .filter { !isLabel(it) && text.boxes[it] == null }
            .map { listOf(it to text.original[it]) }
    }

    /** A column's frame: where its numbers start and end across, its tallest row, and the next column. */
    private fun frame(column: List<Read>, anchor: LabelledLayout.Position<String>): Frame? {
        val spans = column.mapNotNull { numbers.span(it.position) }
        val left = spans.minOfOrNull { it.minX }
        val right = spans.maxOfOrNull { it.maxX }
        val height = column.mapNotNull { text.boxes[it.position.line]?.height }.maxOrNull()
        val page = text.pages[anchor.line]
        return if (left != null && right != null && height != null) {
            // The next column of numbers to the right, where this column's values end.
            val next = read
                .filter { entry -> text.pages[entry.position.line] == page && column.none { it.index == entry.index } }
                .mapNotNull { numbers.span(it.position)?.minX }
                .filter { it > right }
                .minOrNull() ?: Double.POSITIVE_INFINITY
            Frame(left, right, height, page, next)
        } else {
            null
        }
    }

    private fun placedRows(
        before: LabelledLayout.Position<String>?,
        after: LabelledLayout.Position<String>?,
        column: List<Read>,
        rowsLost: Int,
        isLabel: (Int) -> Boolean,
    ): List<List<Pair<Int, String>>> {
        val frame = frame(column, requireNotNull(after ?: before)) ?: return emptyList()
        val beforeBox = before?.let { text.boxes[it.line] }
        val afterBox = after?.let { text.boxes[it.line] }
        val (top, bottom) = reach(column, frame, beforeBox, afterBox, rowsLost) ?: return emptyList()
        val lines = text.boxes.indices.filter { index ->
            val box = text.boxes[index]
            box != null && text.pages[index] == frame.page && !isLabel(index) &&
                standsInBand(box, frame, top to bottom, listOfNotNull(beforeBox, afterBox))
        }
        return rows(lines)
            .map { row ->
                row.sortedBy { text.boxes[it]?.minX ?: 0.0 }
                    .mapNotNull { line -> rightOf(frame.right, line)?.let { line to it } }
            }
            .filter { it.isNotEmpty() }
    }

    /**
     * How far up and down the lost values stand: between the rows of the numbers read before and after them, or,
     * with one of those missing, as many of the column's rows as were lost (the smallest step between two of its
     * numbers' rows), and half a row more. Null when the band is empty.
     */
    private fun reach(
        column: List<Read>,
        frame: Frame,
        beforeBox: TextBox?,
        afterBox: TextBox?,
        rowsLost: Int,
    ): Pair<Double, Double>? {
        val middles = column.mapNotNull { text.boxes[it.position.line]?.midY }.sorted()
        val step = middles.zipWithNext { a, b -> b - a }.filter { it > frame.height / 2 }.minOrNull() ?: 0.0
        val reachLost = (rowsLost + HALF) * step
        val top = beforeBox?.midY ?: afterBox?.let { it.midY - reachLost }
        val bottom = afterBox?.midY ?: beforeBox?.let { it.midY + reachLost }
        return if (top != null && bottom != null && top < bottom) top to bottom else null
    }

    /** [lines] grouped into rows, top to bottom. */
    private fun rows(lines: List<Int>): List<List<Int>> {
        val rows = mutableListOf<MutableList<Int>>()
        for (line in lines.sortedBy { text.boxes[it]?.midY ?: 0.0 }) {
            val box = text.boxes[line] ?: continue
            val last = rows.lastOrNull()
            val firstBox = last?.first()?.let { text.boxes[it] }
            if (last != null && firstBox != null && box.isOnSameRow(firstBox)) {
                last.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }
        return rows
    }

    /** The words of [line] that stand right of [x], by where each falls in the line's box. */
    private fun rightOf(x: Double, line: Int): String? {
        val original = text.original[line]
        val box = text.boxes[line]
        if (box == null || box.minX >= x) return original
        var offset = 0
        val kept = mutableListOf<String>()
        for (word in original.split(" ")) {
            val start = offset
            offset += word.length + 1
            if (word.isNotEmpty() && box.slice(start, start + word.length, original.length).midX >= x) kept += word
        }
        return kept.joinToString(" ").takeIf { joined -> joined.any { it.isLetterOrDigit() } }
    }

    companion object {
        private const val HALF = 0.5

        /**
         * The numbers [template] prints, its fields' and its other labels', in their printed order (by
         * number, then letter), found on [text]; null when it prints none. A field's number counts as
         * lost only when the field is always printed.
         */
        fun of(template: IdentityTemplate, text: CaptureText): NumberedOrder? {
            val order = (template.fields.flatMap { it.labels } + template.otherLabels)
                .mapNotNull { (it as? LabelWording.Numbered)?.number }
                .distinct()
                .sortedWith(compareBy({ it.takeWhile(Char::isDigit).toInt() }, { it.dropWhile(Char::isDigit) }))
            val printed = template.fields.filter { it.alwaysPrinted }.mapNotNull(::numberOf).toSet()
            return if (order.isEmpty()) null else NumberedOrder(text, order, printed)
        }

        /** The number [field] is printed under, or null when its labels are words. */
        fun numberOf(field: IdentityTemplateField): String? =
            field.labels.firstNotNullOfOrNull { (it as? LabelWording.Numbered)?.number }
    }
}

/** Where a column's numbers stand on their page, and where the next column starts. */
private data class Frame(val left: Double, val right: Double, val height: Double, val page: Int, val next: Double)

/**
 * Whether [box] stands in a lost value's band: between [band]'s top and bottom, off the rows of the numbers read
 * around it ([numbers]), and among the column's values.
 */
private fun standsInBand(box: TextBox, frame: Frame, band: Pair<Double, Double>, numbers: List<TextBox>): Boolean =
    box.midY > band.first && box.midY < band.second && numbers.none { it.isOnSameRow(box) } &&
        standsInValues(box, frame)

/** Whether [box] starts among the column's values: past its numbers, near them, before the next column. */
private fun standsInValues(box: TextBox, frame: Frame): Boolean =
    box.maxX > frame.right && box.minX >= frame.left - frame.height &&
        box.minX - frame.right <= LabelledLayout.MAXIMUM_BESIDE_GAP * frame.height && box.minX < frame.next
