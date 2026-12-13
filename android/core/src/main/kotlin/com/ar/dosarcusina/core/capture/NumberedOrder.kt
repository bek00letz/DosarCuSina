package com.ar.dosarcusina.core.capture

/**
 * The field numbers a template prints its values under („1.”, „4a.”), in their printed order, as
 * found on a page: a driving licence's 1 to 9, a green card's.
 *
 * The text finder can lose a short number standing alone (a licence's small „1.”) while it reads the
 * value beside it. Such a field is read from its place in the order: among the rows between the
 * nearest numbers found before and after it, in the column their values start in, the first one
 * after the number before it, or, when the number before it is lost too, the last one before the
 * number after it. A lost number with lost numbers on both sides is left unread: rows a number
 * doesn't print (a photo's, a signature's) or a value on two lines would shift it. Only with
 * positions.
 */
internal class NumberedOrder private constructor(
    private val text: CaptureText,
    private val order: List<String>,
) {
    private val numbers = LabelledLayout(text, order.map { it to listOf<LabelWording>(LabelWording.Numbered(it)) })
    private val found: Map<String, LabelledLayout.Position<String>> =
        order.mapNotNull { key -> numbers.positions.firstOrNull { it.key == key }?.let { key to it } }.toMap()

    /** How far apart two numbered rows printed one after the other stand, down the page. */
    private val pitch: Double? = order.zipWithNext()
        .mapNotNull { (a, b) -> step(rowOf(a), rowOf(b)) }
        .sorted()
        .let { steps -> steps.getOrNull(steps.size / 2) }

    private fun rowOf(number: String): TextBox? = found[number]?.let { text.boxes[it.line] }

    private fun step(upper: TextBox?, lower: TextBox?): Double? {
        if (upper == null || lower == null || upper.isOnSameRow(lower)) return null
        return (lower.minY - upper.minY).takeIf { it > 0.0 }
    }

    /** The numbers found nearest [at] in the order: after it, and before it on a row above that one. */
    private data class Neighbours(val before: Int?, val after: Int?)

    private fun neighbours(at: Int): Neighbours {
        val after = (at + 1 until order.size).firstOrNull { order[it] in found }
        val below = after?.let { rowOf(order[it]) }
        val before = (at - 1 downTo 0).firstOrNull { index ->
            val box = rowOf(order[index])
            box != null && (below == null || step(box, below) != null)
        }
        return Neighbours(before, after)
    }

    /**
     * The line holding the value of the field numbered [lost], whose own number went unread; null when
     * its number was read, neither number next to it in the order was, or no row stands in its place.
     * [isLabel] says which lines hold a label of the template's, never a value.
     */
    fun lineOf(lost: String, isLabel: (Int) -> Boolean): Int? {
        val at = order.indexOf(lost)
        val spot = if (at >= 0 && lost !in found && text.hasPositions) spot(at) else null
        val rows = spot?.let { rowsIn(it.place, it.column, it.height, it.page, isLabel) }.orEmpty()
        return if (spot?.followsFound == true) rows.firstOrNull() else rows.lastOrNull()
    }

    /**
     * Where the value of the lost number at [at] stands: down the page between the numbers found next
     * to it, across from where their values start; and whether it follows a found number (so its
     * value is the first row there) or only precedes one (the last). Null when neither is found.
     */
    private data class Spot(
        val place: ClosedFloatingPointRange<Double>,
        val column: Double,
        val height: Double,
        val page: Int,
        val followsFound: Boolean,
    )

    private fun spot(at: Int): Spot? {
        val (before, after) = neighbours(at)
        val followsFound = before == at - 1
        val beside = followsFound || after == at + 1
        val anchor = (after ?: before)?.takeIf { beside }?.let { found[order[it]] }
        val anchorBox = anchor?.let { text.boxes[it.line] } ?: return null
        val column = numbers.span(anchor)?.maxX
        val lostAround = (((before ?: -1) + 1) until (after ?: order.size)).count { order[it] !in found }
        val above = before?.let { rowOf(order[it]) }
        val below = after?.let { rowOf(order[it]) }
        val place = place(above, below, lostAround, anchorBox.height)
        return if (column != null && place != null) {
            Spot(place, column, anchorBox.height, text.pages[anchor.line], followsFound)
        } else {
            null
        }
    }

    /** The first line of each row of values standing in [place], in the numbers' value [column], top first. */
    private fun rowsIn(
        place: ClosedFloatingPointRange<Double>,
        column: Double,
        height: Double,
        page: Int,
        isLabel: (Int) -> Boolean,
    ): List<Int> {
        val lines = text.boxes.indices.filter { idx ->
            val box = text.boxes[idx]
            val holdsValue = text.pages[idx] == page && !isLabel(idx) && numbers.positions.none { it.line == idx }
            box != null && holdsValue && box.midY in place && standsInColumn(box, column, height)
        }
        return TextLayout.rows(lines.map { RecognizedLine(it.toString(), text.boxes[it]) })
            .map { row -> row.first().text.toInt() }
    }

    /**
     * Down the page, where the rows of [count] lost numbers stand: between the rows of the numbers
     * found before ([above]) and after ([below]) them, or, with one side missing, as many rows'
     * [pitch] past the other.
     */
    private fun place(
        above: TextBox?,
        below: TextBox?,
        count: Int,
        height: Double,
    ): ClosedFloatingPointRange<Double>? {
        val step = pitch ?: (PITCH_IN_HEIGHTS * height)
        val reach = step * (count + HALF)
        val top = above?.maxY ?: below?.let { it.minY - reach } ?: return null
        val bottom = below?.minY ?: above?.let { it.maxY + reach } ?: return null
        return if (top < bottom) top..bottom else null
    }

    /** Whether [box] starts where the numbered rows' values start, just past their numbers' [column]. */
    private fun standsInColumn(box: TextBox, column: Double, height: Double): Boolean =
        box.minX >= column - QUARTER * height && box.minX - column <= VALUE_REACH * height &&
            box.height <= HEIGHT_RATIO * height && height <= HEIGHT_RATIO * box.height

    companion object {
        /** How far past the numbers a value may start, in line heights. */
        private const val VALUE_REACH = 2.0
        private const val QUARTER = 0.25
        private const val HALF = 0.5
        private const val HEIGHT_RATIO = 1.5

        /** Two numbered rows' distance when no two found numbers tell it, in line heights. */
        private const val PITCH_IN_HEIGHTS = 1.5

        /**
         * The numbers [template] prints, its fields' and its other labels', in their printed order
         * (by number, then letter), found on [text]; null when it prints none.
         */
        fun of(template: IdentityTemplate, text: CaptureText): NumberedOrder? {
            val order = (template.fields.flatMap { it.labels } + template.otherLabels)
                .mapNotNull { (it as? LabelWording.Numbered)?.number }
                .distinct()
                .sortedWith(compareBy({ it.takeWhile(Char::isDigit).toInt() }, { it.dropWhile(Char::isDigit) }))
            return if (order.isEmpty()) null else NumberedOrder(text, order)
        }

        /** The number [field] is printed under, or null when its labels are words. */
        fun numberOf(field: IdentityTemplateField): String? =
            field.labels.firstNotNullOfOrNull { (it as? LabelWording.Numbered)?.number }
    }
}
