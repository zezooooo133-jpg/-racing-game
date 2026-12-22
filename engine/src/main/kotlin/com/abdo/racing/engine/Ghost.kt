package com.abdo.racing.engine

/**
 * Best-lap ghost for TIME_TRIAL: record the player's pose at a fixed cadence
 * during a lap, then play it back interpolated next attempt. Pure Kotlin and
 * allocation-light (flat FloatArray), so ui/ can persist [GhostLap.encode]
 * as-is and render/ draws the ghost pose like any other car.
 *
 * Recording is pose-based, not input-based: playback stays exact even if
 * physics tuning changes between app versions.
 */
data class GhostPose(val position: Vec2, val heading: Float)

/** One recorded lap. [samples] = x,y,heading triples every [intervalMs]. */
class GhostLap(
    val trackId: String,
    val carId: String,
    val lapMs: Long,
    val intervalMs: Long = DEFAULT_INTERVAL_MS,
    val samples: FloatArray,
) {
    val sampleCount: Int get() = samples.size / 3

    /** Interpolated pose at [timeMs] into the lap; clamps at both ends. */
    fun poseAt(timeMs: Long): GhostPose? {
        if (sampleCount == 0) return null
        if (timeMs <= 0L || sampleCount == 1) return pose(0)
        val exact = timeMs.toFloat() / intervalMs.toFloat()
        val index = exact.toInt()
        if (index >= sampleCount - 1) return pose(sampleCount - 1)
        val t = exact - index
        val a = pose(index)
        val b = pose(index + 1)
        return GhostPose(
            position = Vec2(lerp(a.position.x, b.position.x, t),
                lerp(a.position.y, b.position.y, t)),
            // Shortest-arc heading blend so the ghost never spins the long way.
            heading = a.heading + wrapAngle(b.heading - a.heading) * t,
        )
    }

    private fun pose(index: Int): GhostPose {
        val o = index * 3
        return GhostPose(Vec2(samples[o], samples[o + 1]), samples[o + 2])
    }

    /** Flat encoding for ui/ saving: header ints are the caller's to store. */
    fun encode(): FloatArray = samples.copyOf()

    companion object {
        const val DEFAULT_INTERVAL_MS = 100L

        fun decode(
            trackId: String, carId: String, lapMs: Long,
            intervalMs: Long, samples: FloatArray,
        ): GhostLap = GhostLap(trackId, carId, lapMs, intervalMs, samples.copyOf())
    }
}

/**
 * Feed it the player snapshot every frame; it keeps one sample per
 * [intervalMs] of race time. Call [finish] at lap end with the lap time —
 * ui/ keeps the result only if it beats the stored best.
 */
class GhostRecorder(
    private val trackId: String,
    private val carId: String,
    private val intervalMs: Long = GhostLap.DEFAULT_INTERVAL_MS,
) {
    private val samples = ArrayList<Float>(1024)
    private var lapStartMs: Long? = null
    private var nextSampleMs = 0L

    /** Start (or restart) recording at race-clock [nowMs]. */
    fun beginLap(nowMs: Long) {
        samples.clear()
        lapStartMs = nowMs
        nextSampleMs = 0L
    }

    fun onSnapshot(snapshot: RaceSnapshot) {
        val start = lapStartMs ?: return
        if (snapshot.phase != RacePhase.RACING) return
        val elapsed = snapshot.raceTimeMs - start
        if (elapsed < nextSampleMs) return
        val player = snapshot.player
        samples.add(player.position.x)
        samples.add(player.position.y)
        samples.add(player.heading)
        // Skip missed slots instead of bursting catch-up samples.
        nextSampleMs = elapsed + intervalMs
    }

    /** The recorded lap, or null if nothing usable was captured. */
    fun finish(lapMs: Long): GhostLap? {
        if (samples.size < 6 || lapMs <= 0L) return null
        return GhostLap(trackId, carId, lapMs, intervalMs,
            FloatArray(samples.size) { samples[it] })
    }
}
