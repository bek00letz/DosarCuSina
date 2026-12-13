package com.ar.dosarcusina.app.capture

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Edge and region-contour quadrilateral detector for photographed documents and cards.
 * Operates on [CapturePixelBuffer] so the exact same pipeline runs on Android and JVM tests.
 *
 * What it picks is the iPhone's rule ([DocumentFinder]): the most card-like outline first, a
 * card lying on a screen or a sheet of paper included, and the page only when there is no
 * card or the card-shaped outline is a box printed on that page.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object PageQuadDetector {
    /**
     * The earlier selection, the largest outline of two: it took a phone's screen around a
     * card, or a card with the fingers holding it. Switched off; kept as the way back.
     */
    internal const val PICKS_LARGEST_OUTLINE = false

    private const val DETECT_LONG_EDGE = 320
    private const val MIN_DIM = 32
    internal const val MIN_AREA_SHARE = 0.08
    internal const val MAX_AREA_SHARE = 0.96
    internal const val MIN_EDGE_SUPPORT = 18.0
    private const val MIN_ANGLE_COS = -0.65 // ~130 deg
    private const val MAX_ANGLE_COS = 0.65  // ~50 deg
    private const val EDGE_SAMPLE_STEPS = 24
    private const val CARD_ASPECT_ID1 = 1.0 / 1.586
    private const val PAPER_ASPECT_A4 = 1.0 / 1.414
    private const val ASPECT_TOLERANCE = 0.25

    /** The photo made small for finding outlines: its blurred brightness and its gradient. */
    internal class DetectionView(val width: Int, val height: Int, val luma: IntArray, val gradient: IntArray) {
        val area: Double get() = width.toDouble() * height
    }

    /**
     * Finds the document in [source], returning corners in pixel coordinates of [source]
     * ordered `(topLeft, topRight, bottomRight, bottomLeft)`, or `null` when no clear
     * document boundary is detected.
     */
    fun detect(source: CapturePixelBuffer): DocumentQuad? {
        if (source.width < MIN_DIM || source.height < MIN_DIM) return null
        val scale = min(1.0, DETECT_LONG_EDGE.toDouble() / source.longEdge)
        val dw = max(MIN_DIM, (source.width * scale).roundToInt())
        val dh = max(MIN_DIM, (source.height * scale).roundToInt())
        val small = source.resizeBilinear(dw, dh)
        val blurred = boxBlur3x3(toLuma(small), dw, dh)
        val view = DetectionView(dw, dh, blurred, sobelMagnitude(blurred, dw, dh))
        val best = (if (PICKS_LARGEST_OUTLINE) largestOutline(view) else DocumentFinder.choose(view)) ?: return null
        return best.scaled(source.width.toDouble() / dw, source.height.toDouble() / dh)
    }

    /**
     * The earlier selection ([PICKS_LARGEST_OUTLINE]): the better of the largest bright region
     * and the largest edge outline.
     */
    private fun largestOutline(view: DetectionView): DocumentQuad? {
        val dw = view.width
        val dh = view.height
        val candidates = mutableListOf<DocumentQuad>()
        otsuForegroundQuad(view.luma, dw, dh)?.let { candidates.add(it) }
        edgeComponentQuad(view.gradient, dw, dh)?.let { candidates.add(it) }
        return candidates
            .mapNotNull { quad -> scoreCandidate(quad, view.gradient, dw, dh)?.let { quad to it } }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun otsuForegroundQuad(luma: IntArray, w: Int, h: Int): DocumentQuad? {
        val threshold = otsuThreshold(luma)
        val mask = BooleanArray(w * h) { luma[it] >= threshold }
        val borderLight = borderMajorityLight(mask, w, h)
        // Documents are usually brighter than the desk; if border is mostly bright, try dark foreground.
        val fg = if (borderLight) BooleanArray(w * h) { !mask[it] } else mask
        val component = largestComponentBoundary(fg, w, h)
        if (component.size < 4) return null
        return fitQuadFromPoints(component)
    }

    private fun edgeComponentQuad(grad: IntArray, w: Int, h: Int): DocumentQuad? {
        val dilated = dilate3x3(edgeMask(grad), w, h)
        val pts = largestComponentBoundary(dilated, w, h)
        if (pts.size < 4) return null
        return fitQuadFromPoints(pts)
    }

    /** The pixels whose gradient stands out from the photo's own: the edges of what it shows, and its print. */
    internal fun edgeMask(grad: IntArray): BooleanArray {
        var sum = 0L
        var sumSq = 0L
        for (g in grad) {
            sum += g
            sumSq += g.toLong() * g
        }
        val n = grad.size.toDouble()
        val mean = sum / n
        val variance = max(0.0, sumSq / n - mean * mean)
        val thresh = max(35, (mean + 1.2 * sqrt(variance)).roundToInt())
        return BooleanArray(grad.size) { grad[it] >= thresh }
    }

    internal fun fitQuadFromPoints(points: List<Point2D>): DocumentQuad? {
        val hull = convexHull(points)
        if (hull.size < 4) return null
        val simplified = simplifyToQuad(hull) ?: extremeCorners(hull)
        return orderCorners(simplified)
    }

    private fun simplifyToQuad(hull: List<Point2D>): List<Point2D>? {
        if (hull.size == 4) return hull
        // Binary search Douglas-Peucker epsilon on the closed hull perimeter to reduce to 4 vertices.
        val peri = perimeter(hull)
        var lo = 0.005 * peri
        var hi = 0.25 * peri
        var best: List<Point2D>? = null
        repeat(18) {
            val mid = (lo + hi) * 0.5
            val poly = rdpClosed(hull, mid)
            when {
                poly.size == 4 -> {
                    best = poly
                    return@repeat
                }
                poly.size > 4 -> lo = mid
                else -> hi = mid
            }
        }
        return best
    }

    private fun extremeCorners(points: List<Point2D>): List<Point2D> {
        val tl = points.minBy { it.x + it.y }
        val tr = points.maxBy { it.x - it.y }
        val br = points.maxBy { it.x + it.y }
        val bl = points.minBy { it.x - it.y }
        return listOf(tl, tr, br, bl)
    }

    private fun orderCorners(pts: List<Point2D>): DocumentQuad? {
        if (pts.size != 4) return null
        val distinct = pts.distinctBy { "${it.x.roundToInt()},${it.y.roundToInt()}" }
        if (distinct.size < 4) return null
        val cx = pts.sumOf { it.x } / 4.0
        val cy = pts.sumOf { it.y } / 4.0
        val tl = pts.filter { it.x <= cx && it.y <= cy }.minByOrNull { it.x + it.y }
            ?: pts.minBy { it.x + it.y }
        val tr = pts.filter { it.x >= cx && it.y <= cy && it != tl }.maxByOrNull { it.x - it.y }
            ?: pts.filter { it != tl }.maxBy { it.x - it.y }
        val br = pts.filter { it != tl && it != tr }.maxBy { it.x + it.y }
        val bl = pts.first { it != tl && it != tr && it != br }
        return DocumentQuad(tl, tr, br, bl)
    }

    private fun scoreCandidate(quad: DocumentQuad, grad: IntArray, w: Int, h: Int): Double? {
        val pts = quad.corners
        if (pts.any { it.x !in -1.0..(w + 1).toDouble() || it.y !in -1.0..(h + 1).toDouble() }) return null
        if (!isConvexAndValidAngles(pts)) return null
        val share = quad.area() / (w.toDouble() * h)
        if (share < MIN_AREA_SHARE || share > MAX_AREA_SHARE) return null
        val edgeSupport = averageEdgeGradient(pts, grad, w, h)
        if (edgeSupport < MIN_EDGE_SUPPORT) return null
        return pageScore(share, quad.aspectRatio(), edgeSupport)
    }

    /** How page-like an outline is: larger, shaped like a card or an A4 sheet, its sides on edges. */
    internal fun pageScore(share: Double, ratio: Double, edgeSupport: Double): Double {
        val closeness = max(
            1.0 - min(1.0, abs(ratio - CARD_ASPECT_ID1) / ASPECT_TOLERANCE),
            1.0 - min(1.0, abs(ratio - PAPER_ASPECT_A4) / ASPECT_TOLERANCE),
        )
        return share * (0.5 + closeness) * supportFactor(edgeSupport)
    }

    /** How well an outline's sides lie on edges, as a weight: up to twice an ordinary edge's. */
    internal fun supportFactor(edgeSupport: Double): Double = min(2.0, edgeSupport / 40.0)

    internal fun isConvexAndValidAngles(pts: List<Point2D>): Boolean {
        val signs = (0 until 4).map { cornerAngleSign(pts, it) }
        val first = signs.firstOrNull() ?: return false
        return first != 0 && signs.all { it == first }
    }

    private fun cornerAngleSign(pts: List<Point2D>, i: Int): Int {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        val c = pts[(i + 2) % 4]
        val abx = b.x - a.x
        val aby = b.y - a.y
        val bcx = c.x - b.x
        val bcy = c.y - b.y
        val len1 = hypot(abx, aby)
        val len2 = hypot(bcx, bcy)
        if (len1 < 8.0 || len2 < 8.0) return 0
        val cosTheta = (-(abx * bcx + aby * bcy)) / (len1 * len2)
        if (cosTheta < MIN_ANGLE_COS || cosTheta > MAX_ANGLE_COS) return 0
        val cross = abx * bcy - aby * bcx
        return when {
            cross > 0 -> 1
            cross < 0 -> -1
            else -> 0
        }
    }

    internal fun averageEdgeGradient(pts: List<Point2D>, grad: IntArray, w: Int, h: Int): Double {
        var total = 0.0
        var count = 0
        for (edge in 0 until 4) {
            val a = pts[edge]
            val b = pts[(edge + 1) % 4]
            for (s in 1 until EDGE_SAMPLE_STEPS) {
                val t = s.toDouble() / EDGE_SAMPLE_STEPS
                val px = (a.x + t * (b.x - a.x)).roundToInt().coerceIn(1, w - 2)
                val py = (a.y + t * (b.y - a.y)).roundToInt().coerceIn(1, h - 2)
                total += localMaxGradient(grad, w, h, px, py)
                count++
            }
        }
        return if (count > 0) total / count else 0.0
    }

    private fun localMaxGradient(grad: IntArray, w: Int, h: Int, px: Int, py: Int): Int {
        var localMax = 0
        for (dy in -2..2) {
            val row = (py + dy).coerceIn(0, h - 1) * w
            for (dx in -2..2) {
                val col = (px + dx).coerceIn(0, w - 1)
                val v = grad[row + col]
                if (v > localMax) localMax = v
            }
        }
        return localMax
    }

    private fun toLuma(buf: CapturePixelBuffer): IntArray {
        val out = IntArray(buf.argb.size)
        for (i in buf.argb.indices) {
            val px = buf.argb[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            out[i] = (77 * r + 150 * g + 29 * b) shr 8
        }
        return out
    }

    private fun boxBlur3x3(src: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(src.size)
        for (y in 0 until h) {
            val y0 = max(0, y - 1)
            val y2 = min(h - 1, y + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - 1)
                val x2 = min(w - 1, x + 1)
                var sum = 0
                for (yy in y0..y2) {
                    val row = yy * w
                    for (xx in x0..x2) {
                        sum += src[row + xx]
                    }
                }
                out[y * w + x] = sum / ((y2 - y0 + 1) * (x2 - x0 + 1))
            }
        }
        return out
    }

    private fun sobelMagnitude(luma: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 1 until h - 1) {
            val up = (y - 1) * w
            val mid = y * w
            val dn = (y + 1) * w
            for (x in 1 until w - 1) {
                val gx = -luma[up + x - 1] + luma[up + x + 1] -
                    2 * luma[mid + x - 1] + 2 * luma[mid + x + 1] -
                    luma[dn + x - 1] + luma[dn + x + 1]
                val gy = -luma[up + x - 1] - 2 * luma[up + x] - luma[up + x + 1] +
                    luma[dn + x - 1] + 2 * luma[dn + x] + luma[dn + x + 1]
                out[mid + x] = min(255, (abs(gx) + abs(gy)) shr 2)
            }
        }
        return out
    }

    internal fun dilate3x3(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(mask.size)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                if (!mask[row + x]) continue
                for (dy in -1..1) {
                    val r = (y + dy) * w
                    out[r + x - 1] = true
                    out[r + x] = true
                    out[r + x + 1] = true
                }
            }
        }
        return out
    }

    internal fun otsuThreshold(luma: IntArray): Int {
        val hist = IntArray(256)
        for (v in luma) hist[v.coerceIn(0, 255)]++
        val total = luma.size.toDouble()
        var sumAll = 0.0
        for (i in 0..255) sumAll += i * hist[i]
        var sumBg = 0.0
        var wBg = 0.0
        var bestVar = -1.0
        var bestT = 128
        for (t in 0..255) {
            wBg += hist[t]
            val wFg = total - wBg
            if (wBg > 0.0 && wFg > 0.0) {
                sumBg += t * hist[t]
                val mBg = sumBg / wBg
                val mFg = (sumAll - sumBg) / wFg
                val diff = mBg - mFg
                val between = wBg * wFg * diff * diff
                if (between > bestVar) {
                    bestVar = between
                    bestT = t
                }
            }
        }
        return bestT
    }

    private fun borderMajorityLight(mask: BooleanArray, w: Int, h: Int): Boolean {
        var light = 0
        var total = 0
        for (x in 0 until w) {
            if (mask[x]) light++
            if (mask[(h - 1) * w + x]) light++
            total += 2
        }
        for (y in 0 until h) {
            if (mask[y * w]) light++
            if (mask[y * w + w - 1]) light++
            total += 2
        }
        return light > total / 2
    }

    private fun largestComponentBoundary(mask: BooleanArray, w: Int, h: Int): List<Point2D> {
        val visited = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var bestCount = 0
        var bestBoundary = emptyList<Point2D>()
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            val (count, boundary) = traceMaskComponent(mask, visited, queue, start, w, h)
            if (count > bestCount) {
                bestCount = count
                bestBoundary = boundary
            }
        }
        return bestBoundary
    }

    /** The outline points of every region of [mask] at least [minPixels] large, largest first. */
    internal fun componentBoundaries(mask: BooleanArray, w: Int, h: Int, minPixels: Int): List<List<Point2D>> {
        val visited = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        val found = mutableListOf<Pair<Int, List<Point2D>>>()
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            val component = traceMaskComponent(mask, visited, queue, start, w, h)
            if (component.first >= minPixels) found.add(component)
        }
        return found.sortedByDescending { it.first }.map { it.second }
    }

    internal fun traceMaskComponent(
        mask: BooleanArray,
        visited: BooleanArray,
        queue: IntArray,
        start: Int,
        w: Int,
        h: Int,
    ): Pair<Int, List<Point2D>> {
        var head = 0
        var tail = 0
        queue[tail++] = start
        visited[start] = true
        val boundary = mutableListOf<Point2D>()
        while (head < tail) {
            val idx = queue[head++]
            val x = idx % w
            val y = idx / w
            val step = visitMaskNeighbors(idx, x, y, w, h, mask, visited, queue, tail)
            tail = step.first
            if (step.second) boundary.add(Point2D(x.toDouble(), y.toDouble()))
        }
        return tail to boundary
    }

    @Suppress("LongParameterList")
    private fun visitMaskNeighbors(
        idx: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        mask: BooleanArray,
        visited: BooleanArray,
        queue: IntArray,
        initialTail: Int,
    ): Pair<Int, Boolean> {
        var tail = initialTail
        var isBoundary = x == 0 || x == w - 1 || y == 0 || y == h - 1
        val neighbors = intArrayOf(
            if (x > 0) idx - 1 else -1,
            if (x + 1 < w) idx + 1 else -1,
            if (y > 0) idx - w else -1,
            if (y + 1 < h) idx + w else -1,
        )
        for (n in neighbors) {
            if (n >= 0) {
                if (!mask[n]) {
                    isBoundary = true
                } else if (!visited[n]) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
        }
        return tail to isBoundary
    }

    internal fun convexHull(points: List<Point2D>): List<Point2D> {
        val sorted = points.sortedWith(compareBy<Point2D> { it.x }.thenBy { it.y })
        if (sorted.size < 3) return sorted
        val lower = mutableListOf<Point2D>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0.0) {
                lower.removeAt(lower.lastIndex)
            }
            lower.add(p)
        }
        val upper = mutableListOf<Point2D>()
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0.0) {
                upper.removeAt(upper.lastIndex)
            }
            upper.add(p)
        }
        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        return lower + upper
    }

    private fun cross(o: Point2D, a: Point2D, b: Point2D): Double =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun perimeter(poly: List<Point2D>): Double {
        var p = 0.0
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            p += hypot(b.x - a.x, b.y - a.y)
        }
        return p
    }

    private fun rdpClosed(poly: List<Point2D>, epsilon: Double): List<Point2D> {
        if (poly.size <= 3) return poly
        var maxDist = 0.0
        var split = 0
        val n = poly.size
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + n / 2) % n]
            val d = hypot(b.x - a.x, b.y - a.y)
            if (d > maxDist) {
                maxDist = d
                split = i
            }
        }
        val shifted = (0 until n).map { poly[(split + it) % n] }
        val mid = n / 2
        val left = rdpOpen(shifted.subList(0, mid + 1), epsilon)
        val right = rdpOpen(shifted.subList(mid, n) + shifted[0], epsilon)
        return (left.dropLast(1) + right.dropLast(1)).distinct()
    }

    private fun rdpOpen(pts: List<Point2D>, epsilon: Double): List<Point2D> {
        if (pts.size < 3) return pts
        val start = pts.first()
        val end = pts.last()
        var maxDist = 0.0
        var index = 0
        for (i in 1 until pts.lastIndex) {
            val d = pointToSegmentDist(pts[i], start, end)
            if (d > maxDist) {
                maxDist = d
                index = i
            }
        }
        return if (maxDist > epsilon) {
            val left = rdpOpen(pts.subList(0, index + 1), epsilon)
            val right = rdpOpen(pts.subList(index, pts.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(start, end)
        }
    }

    private fun pointToSegmentDist(p: Point2D, a: Point2D, b: Point2D): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = hypot(dx, dy)
        if (len == 0.0) return hypot(p.x - a.x, p.y - a.y)
        return abs(dy * p.x - dx * p.y + b.x * a.y - b.y * a.x) / len
    }
}
