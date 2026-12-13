package com.ar.dosarcusina.app.capture

import kotlin.math.max
import kotlin.math.min

/**
 * What a second look at a page adds to the first: the boxes the detector found at the second size
 * that the first look's boxes don't already cover.
 *
 * The detector is unsteady on short marks standing alone (a licence's „1.”): whether it finds one
 * changes with the size the page is shown at, so a mark lost at one size is often found at another.
 * A box mostly covered by the first look's is the same text found again, perhaps joined with a
 * neighbour, and is left out, so nothing is read twice.
 */
internal object SecondLook {
    /** The share of a box the first look's boxes may cover and the box still count as new. */
    const val MOST_COVERED_WHEN_NEW = 0.5

    /** The [candidates] that [first] covers less than [MOST_COVERED_WHEN_NEW] of, both in the same units. */
    fun added(
        candidates: List<DbNetPostProcessor.BoxCandidate>,
        first: List<DocumentQuad>,
    ): List<DbNetPostProcessor.BoxCandidate> {
        val firstBounds = first.map(Bounds::of)
        return candidates.filter { candidate ->
            val bounds = Bounds.of(candidate.quad)
            bounds.area > 0.0 && firstBounds.sumOf(bounds::overlap) / bounds.area < MOST_COVERED_WHEN_NEW
        }
    }

    private data class Bounds(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        val area: Double get() = (right - left) * (bottom - top)

        fun overlap(other: Bounds): Double =
            max(0.0, min(right, other.right) - max(left, other.left)) *
                max(0.0, min(bottom, other.bottom) - max(top, other.top))

        companion object {
            fun of(quad: DocumentQuad): Bounds = Bounds(
                left = quad.corners.minOf { it.x },
                top = quad.corners.minOf { it.y },
                right = quad.corners.maxOf { it.x },
                bottom = quad.corners.maxOf { it.y },
            )
        }
    }
}
