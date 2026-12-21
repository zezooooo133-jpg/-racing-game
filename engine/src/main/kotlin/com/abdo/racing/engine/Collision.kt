package com.abdo.racing.engine

import kotlin.math.abs

/** Wall (track edge) and car-car collision. Circle bodies, arcade response:
 *  push out, kill/slide the into-wall velocity, keep momentum along the road. */
object Collision {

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

    /** Pairwise circle collision with equal-mass impulse + positional split. */
    fun resolveCars(cars: List<CarBody>): List<CarHit> {
        val hits = mutableListOf<CarHit>()
        for (i in cars.indices) {
            for (j in i + 1 until cars.size) {
                val a = cars[i]; val b = cars[j]
                val delta = b.position - a.position
                val minDist = a.spec.radius + b.spec.radius
                val distSq = delta.lengthSq()
                if (distSq >= minDist * minDist || distSq < 1e-8f) continue
                val dist = kotlin.math.sqrt(distSq)
                val normal = delta / dist
                val overlap = minDist - dist
                a.position -= normal * (overlap / 2f)
                b.position += normal * (overlap / 2f)
                val relVel = (b.velocity - a.velocity).dot(normal)
                if (relVel < 0f) {
                    val restitution = 0.35f
                    val impulse = -(1f + restitution) * relVel / 2f
                    a.velocity -= normal * impulse
                    b.velocity += normal * impulse
                    if (-relVel > 3f) hits += CarHit(i, j, -relVel)
                }
            }
        }
        return hits
    }
}
