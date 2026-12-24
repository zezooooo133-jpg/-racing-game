package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.math.hypot

/** Wall (track edge) and car-car collision. Arcade response: push out,
 *  kill/slide the into-wall velocity, keep momentum along the road.
 *  Walls use the spec radius; car-car uses oriented boxes (OBB) of
 *  lengthMeters x widthMeters aligned to each heading, so long cars
 *  no longer overlap side-by-side or leave nose-to-tail gaps the way
 *  radius ~1.1m circles did, and a drifting car presents its real
 *  footprint. Off-center impacts also yaw the car (spinRate, capped):
 *  a rear-quarter tap turns the victim, a square hit does not. */
object Collision {

    /** rad/s of yaw per unit of impact torque (lever m x impulse m/s).
     *  Tuned so a hard rear-quarter tap (~10 m/s closing, ~2m lever)
     *  gives ~1.3 rad/s: a real unsettle, recoverable by counter-steer. */
    private const val SPIN_PER_TORQUE = 0.07f
    const val MAX_SPIN_RATE = 2.2f

    fun addSpin(car: CarBody, delta: Float) {
        car.spinRate = clamp(car.spinRate + delta, -MAX_SPIN_RATE, MAX_SPIN_RATE)
    }

    data class WallHit(val impactSpeed: Float)

    /**
     * Keep the car inside the road corridor. Returns a hit when the car
     * actually struck the edge with meaningful speed (for sound/haptics).
     */
    fun resolveWall(car: CarBody, nearest: Track.Nearest, halfWidth: Float): WallHit? {
        val limit = halfWidth - car.spec.radius * 0.6f
        val lateral = nearest.lateral
        if (abs(lateral) <= limit) return null

        val side = if (lateral > 0f) 1f else -1f
        val normal = nearest.tangent.perp() * side // pointing out of the road
        // Push back inside.
        car.position = nearest.point + nearest.tangent.perp() * (side * limit)
        val intoWall = car.velocity.dot(normal)
        var hit: WallHit? = null
        if (intoWall > 0f) {
            // Angled nose/tail into the wall yaws the car back toward
            // parallel; a parallel scrape (lever ~0) does not spin it.
            if (intoWall > 2.5f) {
                val along = car.forward.dot(nearest.tangent)
                val lever = car.forward * (car.spec.lengthMeters * 0.5f *
                    if (along >= 0f) 1f else -1f) +
                    normal * (car.spec.widthMeters * 0.5f)
                addSpin(car, lever.cross(normal * -intoWall) * SPIN_PER_TORQUE)
            }
            // Slide along the wall. Speed loss only on a real impact, not
            // every step while scraping (that would pin the car at 120Hz).
            car.velocity -= normal * intoWall
            if (intoWall > 8f) car.velocity *= 0.72f
            else if (intoWall > 2.5f) car.velocity *= 0.94f
            if (intoWall > 2.5f) hit = WallHit(intoWall)
        }
        return hit
    }

    data class CarHit(val aId: Int, val bId: Int, val impactSpeed: Float)

    /** Half-extent of [car]'s box projected onto unit [axis]. */
    private fun projectedRadius(car: CarBody, fwd: Vec2, axis: Vec2): Float {
        val halfLength = car.spec.lengthMeters * 0.5f
        val halfWidth = car.spec.widthMeters * 0.5f
        return halfLength * abs(axis.dot(fwd)) +
            halfWidth * abs(axis.dot(fwd.perp()))
    }

    /**
     * Pairwise oriented-box collision (separating-axis test over both
     * cars' forward/lateral axes) with equal-mass impulse + positional
     * split along the minimum translation axis. Deterministic: axes are
     * tried in a fixed order and the first minimum wins, so parallel
     * cars and coincident centers resolve the same way every run.
     */
    fun resolveCars(cars: List<CarBody>): List<CarHit> {
        val hits = mutableListOf<CarHit>()
        for (i in cars.indices) {
            for (j in i + 1 until cars.size) {
                val a = cars[i]; val b = cars[j]
                val delta = b.position - a.position
                // Broadphase: bounding circles of the two boxes.
                val reach = hypot(a.spec.lengthMeters, a.spec.widthMeters) * 0.5f +
                    hypot(b.spec.lengthMeters, b.spec.widthMeters) * 0.5f
                if (delta.lengthSq() >= reach * reach) continue

                val aFwd = a.forward; val bFwd = b.forward
                var minOverlap = Float.MAX_VALUE
                var normal = Vec2.ZERO
                var separated = false
                // Fixed axis order: a forward, a lateral, b forward, b lateral.
                for (axisIndex in 0 until 4) {
                    val axis = when (axisIndex) {
                        0 -> aFwd
                        1 -> aFwd.perp()
                        2 -> bFwd
                        else -> bFwd.perp()
                    }
                    val overlap = projectedRadius(a, aFwd, axis) +
                        projectedRadius(b, bFwd, axis) - abs(delta.dot(axis))
                    if (overlap <= 0f) { separated = true; break }
                    if (overlap < minOverlap) {
                        minOverlap = overlap
                        normal = axis
                    }
                }
                if (separated) continue

                // Orient the normal from a toward b. Coincident centers
                // (delta ~ 0) keep the axis as-is: a is pushed along
                // -normal, b along +normal, still fully separating.
                if (delta.dot(normal) < 0f) normal = -normal
                // Split the penetration, plus 1mm of slop so float
                // rounding cannot leave a micro-overlap re-colliding
                // (and re-reporting) every fixed step while touching.
                val push = minOverlap * 0.5f + 0.001f
                a.position -= normal * push
                b.position += normal * push
                val relVel = (b.velocity - a.velocity).dot(normal)
                if (relVel < 0f) {
                    val restitution = 0.35f
                    val impulse = -(1f + restitution) * relVel / 2f
                    a.velocity -= normal * impulse
                    b.velocity += normal * impulse
                    // Torque from the contact point (midpoint of the two
                    // centers): square hits pass through the center and
                    // do not spin; rear-quarter / door hits yaw both cars.
                    if (-relVel > 2f) {
                        val contact = (a.position + b.position) * 0.5f
                        addSpin(a, (contact - a.position)
                            .cross(normal * -impulse) * SPIN_PER_TORQUE)
                        addSpin(b, (contact - b.position)
                            .cross(normal * impulse) * SPIN_PER_TORQUE)
                    }
                    if (-relVel > 3f) hits += CarHit(i, j, -relVel)
                }
            }
        }
        return hits
    }
}
