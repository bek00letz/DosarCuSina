package com.ar.dosarcusina.app.capture

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Which outline in a photo is the document, by the iPhone's rule (`DocumentImageNormalizer.prepare`):
 * the most card-like outline first, an ID-1 card (about 1.586 : 1) or a passport's data page
 * (about 1.42 : 1); the page when none is found, or when the card-shaped outline is only a box
 * printed on a larger page.
 *
 * A card lying on something larger (a phone's screen showing it, a sheet of paper under it) is
 * the card: the larger outline around it carries no print of its own. A box on an invoice is
 * printed among the page's other lines, so the page is the document.
 *
 * The outlines are the regions of the photo at several brightness levels, both lighter and
 * darker than their surroundings, and the outlines of its edges: a card brighter than the fingers
 * holding it separates from them at a level between the two. An outline is kept only when it is
 * a quadrilateral that its region fills (fingers sticking out of it are not) and its sides lie
 * on edges of the photo.
 */
internal object DocumentFinder {
    /** A card may be this small a part of the photo: a card on a table photographed from standing height. */
    const val CARD_MIN_SHARE = 0.03

    /** Card shapes, the short side over the long side, as the iPhone asks Vision for them. */
    private val CARD_ASPECTS = 0.55..0.80

    /** The ID-1 card (85.6 × 54 mm) and the passport data page (125 × 88 mm). */
    private val TARGET_ASPECTS = listOf(1.0 / 1.586, 1.0 / 1.42)
    private const val TARGET_TOLERANCE = 0.15

    /** A page this much larger than the card around it may be the document: the iPhone's 1.6. */
    private const val PAGE_LARGER = 1.6

    /** Print around a card-shaped box, compared with the print inside it, that makes it a box printed on the page. */
    private const val PRINTED_AROUND = 0.4

    /**
     * How far inside an outline's sides print counts, and how far outside the card: its own
     * border and shadow are no print.
     */
    private const val SIDE_MARGIN = 0.04

    /** How far around the card print is looked for, as a share of its size: what lies right beside it. */
    private const val AROUND_REACH = 0.25

    /**
     * The brightness levels the photo is cut at, besides Otsu's: every few steps, so two close
     * shades (a white card on white paper) part at one.
     */
    private const val LEVEL_STEP = 8

    /** The smallest region looked at, as a share of the photo. */
    private const val MIN_REGION_SHARE = 0.01

    /** How much of its outline's quadrilateral a region's convex hull must cover the other way round. */
    private const val MIN_HULL_FIT = 0.92
    private const val MAX_HULL_OVERHANG = 1.08

    /** Two outlines whose corners lie this close, as a share of the photo's long side, are one. */
    private const val SAME_OUTLINE = 0.02

    private const val HALF_WEIGHT = 0.5

    /** An outline found in the photo: its corners, share of the photo, shape and how well its sides lie on edges. */
    data class Outline(val quad: DocumentQuad, val share: Double, val aspect: Double, val support: Double) {
        val area: Double get() = quad.area()
        /** How card-like it is: shapes close to a card's, larger first (the iPhone's `bestCard`), sides on edges. */
        val cardScore: Double
            get() {
                val closeness = TARGET_ASPECTS.maxOf { 1.0 - min(1.0, abs(aspect - it) / TARGET_TOLERANCE) }
                return share * (HALF_WEIGHT + closeness) * PageQuadDetector.supportFactor(support)
            }

        /** How page-like it is: the earlier rule, which every page photo kept. */
        val pageScore: Double get() = PageQuadDetector.pageScore(share, aspect, support)

        val isCardShaped: Boolean get() = aspect in CARD_ASPECTS && share >= CARD_MIN_SHARE
        val isPageSized: Boolean get() = share >= PageQuadDetector.MIN_AREA_SHARE
    }

    fun choose(view: PageQuadDetector.DetectionView): DocumentQuad? {
        val outlines = outlines(view)
        val ink = PageQuadDetector.edgeMask(view.gradient)
        return choose(outlines) { card, page -> printedAround(card, page, ink, view.width, view.height) }?.quad
    }

    /**
     * The rule itself, pure. The best card-shaped outline; then, while a card-shaped outline lies
     * inside it, much smaller and with nothing printed around it ([printedOn] says no), that one:
     * a card on a phone's screen, itself card-shaped, is the card. The best page instead when it
     * is much larger than the card and the card is a box printed on it; the page when there is no card.
     */
    fun choose(outlines: List<Outline>, printedOn: (card: Outline, page: Outline) -> Boolean): Outline? {
        val cards = outlines.filter { it.isCardShaped }.sortedByDescending { it.cardScore }
        val page = outlines.filter { it.isPageSized }.maxByOrNull { it.pageScore }
        val best = cards.firstOrNull() ?: return page
        val card = generateSequence(best) { outer ->
            cards.firstOrNull { it.area * PAGE_LARGER < outer.area && it.liesIn(outer) && !printedOn(it, outer) }
        }.last()
        return if (page != null && page.area > PAGE_LARGER * card.area && printedOn(card, page)) page else card
    }

    private fun Outline.liesIn(outer: Outline): Boolean = quad.corners.all { signedDistance(outer.quad, it) >= 0.0 }

    /**
     * Every outline in the photo that is a document's shape: regions at every level, both ways,
     * and the edges' outline.
     */
    fun outlines(view: PageQuadDetector.DetectionView): List<Outline> {
        val minPixels = max(1, (view.area * MIN_REGION_SHARE).toInt())
        val regions = mutableListOf<List<Point2D>>()
        for (level in levels(view.luma)) {
            val lighter = BooleanArray(view.luma.size) { view.luma[it] >= level }
            val darker = BooleanArray(view.luma.size) { !lighter[it] }
            regions += PageQuadDetector.componentBoundaries(lighter, view.width, view.height, minPixels)
            regions += PageQuadDetector.componentBoundaries(darker, view.width, view.height, minPixels)
        }
        val edges = PageQuadDetector.dilate3x3(PageQuadDetector.edgeMask(view.gradient), view.width, view.height)
        regions += PageQuadDetector.componentBoundaries(edges, view.width, view.height, minPixels)
        return distinct(regions.mapNotNull { outline(it, view) }, SAME_OUTLINE * max(view.width, view.height))
    }

    /** The outlines once each: of several found at nearly the same corners, the one whose sides lie best on edges. */
    private fun distinct(outlines: List<Outline>, tolerance: Double): List<Outline> {
        val kept = mutableListOf<Outline>()
        for (outline in outlines.sortedByDescending { it.support }) {
            val same = kept.any { other ->
                outline.quad.corners.zip(other.quad.corners).all { (a, b) -> hypot(a.x - b.x, a.y - b.y) <= tolerance }
            }
            if (!same) kept.add(outline)
        }
        return kept
    }

    /** The cut levels: Otsu's, and every [LEVEL_STEP] steps of brightness between the photo's darkest and lightest. */
    private fun levels(luma: IntArray): List<Int> {
        val darkest = luma.min()
        val lightest = luma.max()
        val found = sortedSetOf(PageQuadDetector.otsuThreshold(luma))
        var level = darkest + LEVEL_STEP
        while (level <= lightest) {
            found.add(level)
            level += LEVEL_STEP
        }
        return found.filter { it in (darkest + 1)..lightest }
    }

    private fun outline(points: List<Point2D>, view: PageQuadDetector.DetectionView): Outline? {
        val quad = PageQuadDetector.fitQuadFromPoints(points) ?: return null
        val corners = quad.corners
        val share = quad.area() / view.area
        val fits = share in CARD_MIN_SHARE..PageQuadDetector.MAX_AREA_SHARE &&
            PageQuadDetector.isConvexAndValidAngles(corners) &&
            hullFits(points, quad)
        if (!fits) return null
        val support = PageQuadDetector.averageEdgeGradient(corners, view.gradient, view.width, view.height)
        if (support < PageQuadDetector.MIN_EDGE_SUPPORT) return null
        return Outline(quad, share, quad.aspectRatio(), support)
    }

    /** Whether the region is the quadrilateral: its hull neither reaches far past it (fingers) nor falls far short. */
    private fun hullFits(points: List<Point2D>, quad: DocumentQuad): Boolean {
        val hullArea = abs(polygonSignedArea(PageQuadDetector.convexHull(points)))
        if (hullArea <= 0.0) return false
        val ratio = quad.area() / hullArea
        return ratio in MIN_HULL_FIT..MAX_HULL_OVERHANG
    }

    /**
     * Whether [page] carries print of its own right around [card], as much as [PRINTED_AROUND] of
     * the card's: then the card-shaped outline is a box printed among the page's lines (or a part
     * of a larger card), not a card lying on the page.
     */
    fun printedAround(card: Outline, page: Outline, ink: BooleanArray, width: Int, height: Int): Boolean {
        val size = sqrt(card.area)
        val cardMargin = SIDE_MARGIN * size
        val reach = AROUND_REACH * size
        val pageMargin = SIDE_MARGIN * sqrt(page.area)
        val inside = IntArray(2)
        val around = IntArray(2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val p = Point2D(x + HALF_WEIGHT, y + HALF_WEIGHT)
                val fromCard = signedDistance(card.quad, p)
                val counts = when {
                    fromCard >= cardMargin -> inside
                    fromCard < -cardMargin && fromCard >= -reach && signedDistance(page.quad, p) >= pageMargin -> around
                    else -> null
                } ?: continue
                counts[0]++
                if (ink[y * width + x]) counts[1]++
            }
        }
        if (inside[1] == 0 || around[0] == 0) return false
        return around[1].toDouble() / around[0] >= PRINTED_AROUND * inside[1] / inside[0]
    }

    /** How far [p] lies inside the convex [quad]: its distance to the nearest side, negative outside. */
    private fun signedDistance(quad: DocumentQuad, p: Point2D): Double {
        val corners = quad.corners
        val orientation = if (polygonSignedArea(corners) >= 0.0) 1.0 else -1.0
        var nearest = Double.POSITIVE_INFINITY
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val length = hypot(b.x - a.x, b.y - a.y)
            if (length <= 0.0) continue
            val cross = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
            nearest = min(nearest, orientation * cross / length)
        }
        return nearest
    }

    private fun polygonSignedArea(points: List<Point2D>): Double {
        var sum = 0.0
        for (i in points.indices) {
            val next = points[(i + 1) % points.size]
            sum += points[i].x * next.y - next.x * points[i].y
        }
        return sum * HALF_WEIGHT
    }
}
