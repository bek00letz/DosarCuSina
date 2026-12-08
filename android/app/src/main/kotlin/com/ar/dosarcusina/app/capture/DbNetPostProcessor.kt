package com.ar.dosarcusina.app.capture

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * DBNet probability map post-processor: connected components, minimum-area oriented bounding
 * rectangles (rotating calipers on the convex hull), Vatti-equivalent rectangle unclipping, and
 * coordinate scaling back to source image space.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object DbNetPostProcessor {
    const val DEFAULT_BIN_THRESH = 0.3f
    const val DEFAULT_BOX_THRESH = 0.55f
    const val DEFAULT_UNCLIP_RATIO = 1.5f
    const val DEFAULT_MAX_CANDIDATES = 1000
    private const val MIN_COMPONENT_PIXELS = 6
    private const val MIN_MAP_SIDE = 3

    data class BoxCandidate(
        val quad: DocumentQuad,
        val score: Float,
    )

    fun extractBoxes(
        probMap: FloatArray,
        mapWidth: Int,
        mapHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        binThresh: Float = DEFAULT_BIN_THRESH,
        boxThresh: Float = DEFAULT_BOX_THRESH,
        unclipRatio: Float = DEFAULT_UNCLIP_RATIO,
        maxCandidates: Int = DEFAULT_MAX_CANDIDATES,
    ): List<BoxCandidate> {
        val size = mapWidth * mapHeight
        if (probMap.size < size || mapWidth < MIN_MAP_SIDE || mapHeight < MIN_MAP_SIDE) return emptyList()

        val visited = BooleanArray(size)
        val queue = IntArray(size)
        val results = mutableListOf<BoxCandidate>()
        for (start in 0 until size) {
            if (visited[start] || probMap[start] <= binThresh) continue
            val comp = collectComponent(probMap, visited, queue, start, mapWidth, mapHeight, binThresh)
            val candidate = toCandidate(comp, mapWidth, mapHeight, sourceWidth, sourceHeight, boxThresh, unclipRatio)
            if (candidate != null) {
                results.add(candidate)
                if (results.size >= maxCandidates) return results
            }
        }
        return results
    }

    private fun toCandidate(
        comp: Component,
        mapWidth: Int,
        mapHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        boxThresh: Float,
        unclipRatio: Float,
    ): BoxCandidate? {
        if (comp.count < MIN_COMPONENT_PIXELS) return null
        if (comp.maxX - comp.minX + 1 < MIN_MAP_SIDE || comp.maxY - comp.minY + 1 < MIN_MAP_SIDE) return null
        val meanScore = (comp.scoreSum / comp.count).toFloat()
        if (meanScore < boxThresh) return null
        val minRect = minAreaRect(comp.boundary) ?: return null
        val unclipped = unclipQuad(minRect, unclipRatio)
        val scaled = unclipped
            .scaled(sourceWidth.toDouble() / mapWidth, sourceHeight.toDouble() / mapHeight)
            .clamped(sourceWidth.toDouble(), sourceHeight.toDouble())
        return if (scaled.area() >= 16.0) BoxCandidate(scaled, meanScore) else null
    }

    private class Component(
        val count: Int,
        val scoreSum: Double,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val boundary: List<Point2D>,
    )

    private fun collectComponent(
        probMap: FloatArray,
        visited: BooleanArray,
        queue: IntArray,
        start: Int,
        w: Int,
        h: Int,
        thresh: Float,
    ): Component {
        var head = 0
        var tail = 0
        queue[tail++] = start
        visited[start] = true
        var sum = 0.0
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0
        val boundary = mutableListOf<Point2D>()

        while (head < tail) {
            val idx = queue[head++]
            sum += probMap[idx]
            val x = idx % w
            val y = idx / w
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            val edge = visitNeighbors(x, y, w, h, probMap, visited, queue, thresh, tail)
            tail = edge.first
            if (edge.second) boundary.add(Point2D(x.toDouble(), y.toDouble()))
        }
        return Component(tail, sum, minX, maxX, minY, maxY, boundary)
    }

    private fun visitNeighbors(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        probMap: FloatArray,
        visited: BooleanArray,
        queue: IntArray,
        thresh: Float,
        initialTail: Int,
    ): Pair<Int, Boolean> {
        var tail = initialTail
        var isBoundary = x == 0 || x == w - 1 || y == 0 || y == h - 1
        for (dy in -1..1) {
            val ny = y + dy
            if (ny !in 0 until h) continue
            val rowOff = ny * w
            for (dx in -1..1) {
                val nx = x + dx
                if ((dx != 0 || dy != 0) && nx in 0 until w) {
                    val nIdx = rowOff + nx
                    if (probMap[nIdx] <= thresh) {
                        isBoundary = true
                    } else if (!visited[nIdx]) {
                        visited[nIdx] = true
                        queue[tail++] = nIdx
                    }
                }
            }
        }
        return tail to isBoundary
    }

    private fun minAreaRect(points: List<Point2D>): DocumentQuad? {
        if (points.size < 3) return null
        val hull = convexHull(points)
        if (hull.size < 3) {
            val minX = points.minOf { it.x }
            val maxX = points.maxOf { it.x } + 1.0
            val minY = points.minOf { it.y }
            val maxY = points.maxOf { it.y } + 1.0
            return DocumentQuad(
                Point2D(minX, minY),
                Point2D(maxX, minY),
                Point2D(maxX, maxY),
                Point2D(minX, maxY),
            )
        }
        var bestArea = Double.POSITIVE_INFINITY
        var bestCorners: List<Point2D>? = null

        for (i in hull.indices) {
            val p0 = hull[i]
            val p1 = hull[(i + 1) % hull.size]
            val ex = p1.x - p0.x
            val ey = p1.y - p0.y
            val len = hypot(ex, ey)
            if (len < 1e-6) continue
            val ux = ex / len
            val uy = ey / len
            val vx = -uy
            val vy = ux

            var minU = Double.POSITIVE_INFINITY
            var maxU = Double.NEGATIVE_INFINITY
            var minV = Double.POSITIVE_INFINITY
            var maxV = Double.NEGATIVE_INFINITY
            for (p in hull) {
                val dx = p.x - p0.x
                val dy = p.y - p0.y
                val u = dx * ux + dy * uy
                val v = dx * vx + dy * vy
                if (u < minU) minU = u
                if (u > maxU) maxU = u
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
            val w = maxU - minU + 1.0
            val h = maxV - minV + 1.0
            val area = w * h
            if (area < bestArea) {
                bestArea = area
                bestCorners = listOf(
                    Point2D(p0.x + minU * ux + minV * vx, p0.y + minU * uy + minV * vy),
                    Point2D(p0.x + maxU * ux + minV * vx, p0.y + maxU * uy + minV * vy),
                    Point2D(p0.x + maxU * ux + maxV * vx, p0.y + maxU * uy + maxV * vy),
                    Point2D(p0.x + minU * ux + maxV * vx, p0.y + minU * uy + maxV * vy),
                )
            }
        }
        return bestCorners?.let(::orderReadingCorners)
    }

    private fun orderReadingCorners(pts: List<Point2D>): DocumentQuad {
        val sortedByX = pts.sortedBy { it.x }
        val left = sortedByX.take(2).sortedBy { it.y }
        val right = sortedByX.drop(2).sortedBy { it.y }
        return DocumentQuad(
            topLeft = left[0],
            topRight = right[0],
            bottomRight = right[1],
            bottomLeft = left[1],
        )
    }

    /**
     * Unclips a rectangle outward by `distance = area * unclipRatio / perimeter`, matching
     * PaddleOCR's `DBPostProcess.unclip`.
     */
    fun unclipQuad(quad: DocumentQuad, unclipRatio: Float): DocumentQuad {
        val topW = hypot(quad.topRight.x - quad.topLeft.x, quad.topRight.y - quad.topLeft.y)
        val botW = hypot(quad.bottomRight.x - quad.bottomLeft.x, quad.bottomRight.y - quad.bottomLeft.y)
        val leftH = hypot(quad.bottomLeft.x - quad.topLeft.x, quad.bottomLeft.y - quad.topLeft.y)
        val rightH = hypot(quad.bottomRight.x - quad.topRight.x, quad.bottomRight.y - quad.topRight.y)
        val perimeter = topW + botW + leftH + rightH
        if (perimeter <= 1e-6) return quad
        val distance = quad.area() * unclipRatio / perimeter

        val cx = quad.corners.sumOf { it.x } / 4.0
        val cy = quad.corners.sumOf { it.y } / 4.0
        val hx = max(1.0, (topW + botW) * 0.5)
        val hy = max(1.0, (leftH + rightH) * 0.5)
        val ux = (quad.topRight.x - quad.topLeft.x) / max(1e-6, topW)
        val uy = (quad.topRight.y - quad.topLeft.y) / max(1e-6, topW)
        val vx = (quad.bottomLeft.x - quad.topLeft.x) / max(1e-6, leftH)
        val vy = (quad.bottomLeft.y - quad.topLeft.y) / max(1e-6, leftH)

        val ex = hx * 0.5 + distance
        val ey = hy * 0.5 + distance
        return DocumentQuad(
            topLeft = Point2D(cx - ex * ux - ey * vx, cy - ex * uy - ey * vy),
            topRight = Point2D(cx + ex * ux - ey * vx, cy + ex * uy - ey * vy),
            bottomRight = Point2D(cx + ex * ux + ey * vx, cy + ex * uy + ey * vy),
            bottomLeft = Point2D(cx - ex * ux + ey * vx, cy - ex * uy + ey * vy),
        )
    }

    private fun DocumentQuad.clamped(maxW: Double, maxH: Double): DocumentQuad {
        fun clamp(p: Point2D) = Point2D(p.x.coerceIn(0.0, maxW), p.y.coerceIn(0.0, maxH))
        return DocumentQuad(clamp(topLeft), clamp(topRight), clamp(bottomRight), clamp(bottomLeft))
    }

    private fun convexHull(points: List<Point2D>): List<Point2D> {
        val sorted = points.sortedWith(compareBy<Point2D> { it.x }.thenBy { it.y })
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
}
