package com.abdo.racing.engine

import kotlin.math.floor

/**
 * Closed Catmull-Rom spline through the spec's control points, sampled into a
 * polyline centerline with cumulative arc length. Provides nearest-point
 * queries (for off-track / wall collision / progress) and checkpoint sectors
 * for lap validation.
 */
class Track(val spec: TrackSpec, samplesPerSegment: Int = 24) {

    /** Sampled centerline points, in driving direction, not repeating the first. */
    val centerline: List<Vec2>
    /** Cumulative arc length at each centerline point. */
    private val arc: FloatArray
    val length: Float
    val halfWidth: Float get() = spec.roadHalfWidth

    /** Number of checkpoint sectors per lap; a lap only counts in order. */
    val sectorCount = 8

    init {
        val pts = spec.controlPoints
        require(pts.size >= 4) { "Track needs at least 4 control points" }
        val out = ArrayList<Vec2>(pts.size * samplesPerSegment)
        for (i in pts.indices) {
            val p0 = pts[(i - 1 + pts.size) % pts.size]
            val p1 = pts[i]
            val p2 = pts[(i + 1) % pts.size]
            val p3 = pts[(i + 2) % pts.size]
            for (s in 0 until samplesPerSegment) {
                out += catmullRom(p0, p1, p2, p3, s.toFloat() / samplesPerSegment)
            }
        }
        centerline = out
        arc = FloatArray(out.size)
        var total = 0f
        for (i in out.indices) {
            arc[i] = total
            total += out[i].distanceTo(out[(i + 1) % out.size])
        }
        length = total
    }

    private fun catmullRom(p0: Vec2, p1: Vec2, p2: Vec2, p3: Vec2, t: Float): Vec2 {
        val t2 = t * t; val t3 = t2 * t
        fun axis(a: Float, b: Float, c: Float, d: Float): Float =
            0.5f * ((2f * b) + (-a + c) * t + (2f * a - 5f * b + 4f * c - d) * t2 +
                (-a + 3f * b - 3f * c + d) * t3)
        return Vec2(axis(p0.x, p1.x, p2.x, p3.x), axis(p0.y, p1.y, p2.y, p3.y))
    }

    data class Nearest(
        /** Index of the closest centerline segment start. */
        val segmentIndex: Int,
        /** Closest point on the centerline. */
        val point: Vec2,
        /** Signed lateral offset: positive = left of driving direction. */
        val lateral: Float,
        /** Arc-length position along the lap, meters from start line. */
        val progress: Float,
        /** Unit tangent in driving direction at [point]. */
        val tangent: Vec2,
    )

    /**
     * Nearest centerline point. [hintIndex] (last known segment) makes the
     * common case a small local search; falls back to a full scan when the
     * local result looks wrong (teleport / first frame).
     */
    fun nearest(pos: Vec2, hintIndex: Int = -1): Nearest {
        val n = centerline.size
        fun scan(from: Int, count: Int): Nearest {
            var best: Nearest? = null
            var bestDistSq = Float.MAX_VALUE
            for (k in 0 until count) {
                val i = ((from + k) % n + n) % n
                val a = centerline[i]
                val b = centerline[(i + 1) % n]
                val ab = b - a
                val segLenSq = ab.lengthSq().coerceAtLeast(1e-6f)
                val t = clamp((pos - a).dot(ab) / segLenSq, 0f, 1f)
                val p = a + ab * t
                val dSq = (pos - p).lengthSq()
                if (dSq < bestDistSq) {
                    bestDistSq = dSq
                    val tangent = ab.normalized()
                    val segLen = kotlin.math.sqrt(segLenSq)
                    var progress = arc[i] + segLen * t
                    if (progress >= length) progress -= length
                    best = Nearest(i, p, (pos - p).dot(tangent.perp()), progress, tangent)
                }
            }
            return best!!
        }
        if (hintIndex in 0 until n) {
            val local = scan(hintIndex - 12, 40)
            // Accept local result if plausibly near the road; else full scan.
            if (kotlin.math.abs(local.lateral) < halfWidth * 4f) return local
        }
        return scan(0, n)
    }

    /** Point + tangent at an arc-length position (wraps around the lap). */
    fun pointAt(progress: Float): Pair<Vec2, Vec2> {
        var p = progress % length
        if (p < 0f) p += length
        // Binary search the arc table.
        var lo = 0; var hi = centerline.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (arc[mid] <= p) lo = mid else hi = mid - 1
        }
        val a = centerline[lo]
        val b = centerline[(lo + 1) % centerline.size]
        val segLen = a.distanceTo(b).coerceAtLeast(1e-6f)
        val t = clamp((p - arc[lo]) / segLen, 0f, 1f)
        return (a + (b - a) * t) to (b - a).normalized()
    }

    /** Sector (0 until sectorCount) for an arc-length progress value. */
    fun sectorOf(progress: Float): Int {
        var p = progress % length
        if (p < 0f) p += length
        return floor(p / length * sectorCount).toInt().coerceIn(0, sectorCount - 1)
    }

    /** Grid slot behind the start line: two columns, staggered rows. */
    fun gridSlot(slot: Int): Pair<Vec2, Float> {
        val row = slot / 2
        val col = if (slot % 2 == 0) -1f else 1f
        val back = 14f + row * 11f
        val (point, tangent) = pointAt(-back)
        val pos = point + tangent.perp() * (col * halfWidth * 0.45f)
        return pos to tangent.angle()
    }
}
