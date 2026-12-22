package app.opah.tv.ui

import app.opah.tv.data.model.MotionSearchPoint
import kotlin.math.abs

internal const val MAX_MOTION_VERTICES = 32

/** Validate the closed boundary, including its closing edge, in normalized camera coordinates. */
internal fun validMotionPolygon(points: List<MotionSearchPoint>): Boolean {
    if (points.size !in 3..MAX_MOTION_VERTICES || points.distinct().size != points.size) return false
    fun next(index: Int) = (index + 1) % points.size

    val twiceArea = points.indices.sumOf { index ->
        val a = points[index]
        val b = points[next(index)]
        a.x * b.y - b.x * a.y
    }
    if (abs(twiceArea) < 1e-8) return false

    for (i in points.indices) {
        for (j in i + 1 until points.size) {
            if (j == next(i) || next(j) == i) continue
            if (edgesIntersect(points[i], points[next(i)], points[j], points[next(j)])) return false
        }
    }
    return true
}

private fun edgesIntersect(a: MotionSearchPoint, b: MotionSearchPoint, c: MotionSearchPoint, d: MotionSearchPoint): Boolean {
    fun orientation(p: MotionSearchPoint, q: MotionSearchPoint, r: MotionSearchPoint): Double =
        (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)

    fun onEdge(p: MotionSearchPoint, q: MotionSearchPoint, r: MotionSearchPoint): Boolean =
        abs(orientation(p, q, r)) < 1e-9 &&
            r.x in minOf(p.x, q.x)..maxOf(p.x, q.x) &&
            r.y in minOf(p.y, q.y)..maxOf(p.y, q.y)

    val crossing = orientation(a, b, c) * orientation(a, b, d) < 0 &&
        orientation(c, d, a) * orientation(c, d, b) < 0
    return crossing || onEdge(a, b, c) || onEdge(a, b, d) || onEdge(c, d, a) || onEdge(c, d, b)
}
