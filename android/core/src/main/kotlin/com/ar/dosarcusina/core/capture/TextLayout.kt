package com.ar.dosarcusina.core.capture

import kotlin.math.max
import kotlin.math.min

/**
 * Where a recognized line sits on its page: normalized 0..1, origin at the top-left,
 * y growing downwards, matching iOS `TextBox`.
 */
data class TextBox(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
) {
    val minX: Double get() = x
    val maxX: Double get() = x + width
    val minY: Double get() = y
    val maxY: Double get() = y + height
    val midX: Double get() = x + width / 2.0
    val midY: Double get() = y + height / 2.0

    fun union(other: TextBox): TextBox {
        val left = min(minX, other.minX)
        val top = min(minY, other.minY)
        return TextBox(x = left, y = top, width = max(maxX, other.maxX) - left, height = max(maxY, other.maxY) - top)
    }

    fun horizontalOverlap(other: TextBox): Double =
        max(0.0, min(maxX, other.maxX) - max(minX, other.minX))

    fun verticalOverlap(other: TextBox): Double =
        max(0.0, min(maxY, other.maxY) - max(minY, other.minY))

    fun isOnSameRow(other: TextBox): Boolean =
        verticalOverlap(other) >= HALF * min(height, other.height)

    operator fun contains(other: TextBox): Boolean =
        other.midX in minX..maxX && other.midY in minY..maxY

    fun slice(from: Int, to: Int, ofCount: Int): TextBox {
        if (ofCount <= 0) return this
        val fromRatio = from.coerceIn(0, ofCount).toDouble() / ofCount.toDouble()
        val toRatio = to.coerceIn(0, ofCount).toDouble() / ofCount.toDouble()
        return TextBox(
            x = x + width * fromRatio,
            y = y,
            width = max(width * (toRatio - fromRatio), 0.0),
            height = height,
        )
    }

    private companion object {
        const val HALF = 0.5
    }
}

/** One recognized line, with where it sits on its page when recognition knows. */
data class RecognizedLine(val text: String, val box: TextBox? = null)

/** Puts recognized fragments in reading order and joins the ones that belong together. */
object TextLayout {
    const val MERGE_GAP_RATIO = 1.0
    private const val OVERLAP_GAP_FACTOR = -0.5

    fun arrange(lines: List<RecognizedLine>): List<RecognizedLine> {
        val positioned = lines.filter { it.box != null }
        val loose = lines.filter { it.box == null }
        return rows(positioned).flatMap(::merged) + loose
    }

    fun rows(lines: List<RecognizedLine>): List<List<RecognizedLine>> {
        val sorted = lines.sortedWith(
            compareBy<RecognizedLine> { it.box?.minY ?: Double.POSITIVE_INFINITY }
                .thenBy { it.box?.minX ?: Double.POSITIVE_INFINITY },
        )
        val groups = mutableListOf<Pair<TextBox, MutableList<RecognizedLine>>>()
        for (line in sorted) {
            val box = line.box ?: continue
            val best = groups.indices
                .filter { groups[it].first.isOnSameRow(box) }
                .maxByOrNull { groups[it].first.verticalOverlap(box) }
            if (best != null) {
                groups[best].second.add(line)
            } else {
                groups.add(box to mutableListOf(line))
            }
        }
        return groups
            .sortedBy { it.first.minY }
            .map { (_, rowLines) -> rowLines.sortedBy { it.box?.minX ?: 0.0 } }
    }

    fun merged(row: List<RecognizedLine>): List<RecognizedLine> {
        val result = mutableListOf<RecognizedLine>()
        for (line in row) {
            val box = line.box
            val last = result.lastOrNull()
            val lastBox = last?.box
            if (box == null || last == null || lastBox == null) {
                result.add(line)
                continue
            }
            val gap = box.minX - lastBox.maxX
            val height = min(box.height, lastBox.height)
            if (gap <= MERGE_GAP_RATIO * height && gap >= OVERLAP_GAP_FACTOR * height) {
                result[result.lastIndex] = RecognizedLine("${last.text} ${line.text}", lastBox.union(box))
            } else {
                result.add(line)
            }
        }
        return result
    }
}
