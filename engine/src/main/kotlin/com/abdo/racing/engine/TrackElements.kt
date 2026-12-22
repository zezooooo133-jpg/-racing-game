package com.abdo.racing.engine

/**
 * Interactive track elements from the roadmap: boost pads, nitro pickups
 * and explosive barrels. Placement is deterministic per track (fractions
 * of lap length, alternating lateral offsets) so every player and every
 * replay sees the same layout; [RaceConfig.trackElements] turns them off
 * for pure time-trial purity if ui/ wants that.
 */
enum class TrackElementKind { BOOST_PAD, NITRO_PICKUP, EXPLOSIVE_BARREL }

/** Immutable per-element view for rendering (constant position, live [active]). */
data class TrackElementSnapshot(
    val id: Int,
    val kind: TrackElementKind,
    val position: Vec2,
    /** Driving-direction heading at the element, radians. */
    val heading: Float,
    /** Trigger radius, meters. */
    val radius: Float,
    /** False while a pickup/barrel is respawning; pads are always active. */
    val active: Boolean,
)

/** Mutable simulation state for one element. Engine-internal. */
internal class TrackElement(
    val id: Int,
    val kind: TrackElementKind,
    val position: Vec2,
    val heading: Float,
    val radius: Float,
) {
    var active: Boolean = true
    var respawnAtMs: Long = 0L

    fun snapshot() = TrackElementSnapshot(id, kind, position, heading, radius, active)
}

internal object TrackElements {
    const val BOOST_IMPULSE = 9f          // m/s added along car heading
    const val BOOST_NITRO_GAIN = 0.15f
    const val BOOST_COOLDOWN_MS = 2_500L  // per car, so one pad fires once per pass
    const val BOOST_FLAME_MS = 900L       // snapshot boostPadActive window (render flame)
    const val PICKUP_NITRO_GAIN = 0.45f
    const val PICKUP_RESPAWN_MS = 8_000L
    const val BARREL_RESPAWN_MS = 12_000L
    const val BARREL_SPEED_KEEP = 0.45f   // velocity kept after the blast
    const val BARREL_PUSH = 7f            // m/s shove away from the barrel

    fun build(track: Track): List<TrackElement> {
        val out = mutableListOf<TrackElement>()
        var id = 0
        fun add(kind: TrackElementKind, fraction: Float, lateralFactor: Float, radius: Float) {
            val (point, tangent) = track.pointAt(track.length * fraction)
            val pos = point + tangent.perp() * (track.halfWidth * lateralFactor)
            out += TrackElement(id++, kind, pos, tangent.angle(), radius)
        }
        // Boost pads sit near the racing line, alternating sides so taking
        // one is a line choice, not a free gift on every lap.
        add(TrackElementKind.BOOST_PAD, 0.12f, -0.35f, 3.2f)
        add(TrackElementKind.BOOST_PAD, 0.37f, 0.35f, 3.2f)
        add(TrackElementKind.BOOST_PAD, 0.62f, -0.35f, 3.2f)
        add(TrackElementKind.BOOST_PAD, 0.87f, 0.35f, 3.2f)
        // Nitro pickups on the opposite side of each pad stretch.
        add(TrackElementKind.NITRO_PICKUP, 0.25f, 0.45f, 2.2f)
        add(TrackElementKind.NITRO_PICKUP, 0.50f, -0.45f, 2.2f)
        add(TrackElementKind.NITRO_PICKUP, 0.75f, 0.45f, 2.2f)
        add(TrackElementKind.NITRO_PICKUP, 0.97f, -0.45f, 2.2f)
        // Barrels hug the edges: shortcutting wide is a risk, not free.
        add(TrackElementKind.EXPLOSIVE_BARREL, 0.18f, 0.8f, 1.3f)
        add(TrackElementKind.EXPLOSIVE_BARREL, 0.44f, -0.8f, 1.3f)
        add(TrackElementKind.EXPLOSIVE_BARREL, 0.70f, 0.8f, 1.3f)
        add(TrackElementKind.EXPLOSIVE_BARREL, 0.93f, -0.8f, 1.3f)
        return out
    }
}
