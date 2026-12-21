package com.abdo.racing.engine

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Immutable 2D vector in world units (meters). The whole engine is top-down 2D;
 *  ui/ may render it as 2D, pseudo-3D, or 3D — physics stays the same. */
data class Vec2(val x: Float, val y: Float) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(s: Float) = Vec2(x * s, y * s)
    operator fun div(s: Float) = Vec2(x / s, y / s)
    operator fun unaryMinus() = Vec2(-x, -y)

    fun dot(o: Vec2): Float = x * o.x + y * o.y
    fun cross(o: Vec2): Float = x * o.y - y * o.x
    fun length(): Float = hypot(x, y)
    fun lengthSq(): Float = x * x + y * y
    fun normalized(): Vec2 {
        val l = length()
        return if (l < 1e-6f) ZERO else this / l
    }

    /** Perpendicular (rotated +90°). */
    fun perp(): Vec2 = Vec2(-y, x)

    fun rotated(angleRad: Float): Vec2 {
        val c = cos(angleRad); val s = sin(angleRad)
        return Vec2(x * c - y * s, x * s + y * c)
    }

    fun angle(): Float = atan2(y, x)
    fun distanceTo(o: Vec2): Float = (this - o).length()

    companion object {
        val ZERO = Vec2(0f, 0f)
        fun fromAngle(angleRad: Float, length: Float = 1f) =
            Vec2(cos(angleRad) * length, sin(angleRad) * length)
    }
}

/** Wrap an angle to [-PI, PI]. */
fun wrapAngle(a: Float): Float {
    var r = a % (2f * Math.PI.toFloat())
    if (r > Math.PI) r -= 2f * Math.PI.toFloat()
    if (r < -Math.PI) r += 2f * Math.PI.toFloat()
    return r
}

fun clamp(v: Float, min: Float, max: Float): Float = v.coerceIn(min, max)
fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
