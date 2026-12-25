package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.random.Random

/**
 * Driving personality (roadmap: clean / aggressive / reckless). Shapes
 * overtaking, corner bravery, nitro eagerness and how often a human-like
 * mistake (late braking + steering wander for ~1s) happens. Exposed on
 * [CarSnapshot.aiPersonality] so ui/ can name/badge opponents.
 */
enum class AiPersonality(
    val aggression: Float,
    /** Multiplier on cornering lateral-accel budget (>1 = brakes later). */
    val cornerBravery: Float,
    /** Expected mistakes per second of racing. */
    val mistakeRate: Float,
    /** Progress gap (m) behind the player that triggers nitro use. */
    val nitroGapMeters: Float,
    /** Blue-flag yield: target-speed multiplier while a lapping car
     *  comes through (clean drivers lift most, reckless least). */
    val yieldSpeedFactor: Float,
    /** Blue-flag yield: fraction of the requested edge offset the
     *  driver actually takes (reckless drivers hug the line more). */
    val yieldOffsetScale: Float,
    /** Yellow-flag caution: target-speed multiplier while a hazard
     *  car sits ahead (clean drivers lift most, reckless least). */
    val cautionSpeedFactor: Float,
) {
    CLEAN(aggression = 0.35f, cornerBravery = 0.95f, mistakeRate = 0.004f, nitroGapMeters = 120f,
        yieldSpeedFactor = 0.78f, yieldOffsetScale = 1f,
        cautionSpeedFactor = 0.62f),
    AGGRESSIVE(aggression = 0.9f, cornerBravery = 1.08f, mistakeRate = 0.012f, nitroGapMeters = 60f,
        yieldSpeedFactor = 0.86f, yieldOffsetScale = 0.85f,
        cautionSpeedFactor = 0.72f),
    RECKLESS(aggression = 1f, cornerBravery = 1.18f, mistakeRate = 0.03f, nitroGapMeters = 35f,
        yieldSpeedFactor = 0.93f, yieldOffsetScale = 0.65f,
        cautionSpeedFactor = 0.82f),
}

/**
 * AI opponent: follows a racing line (centerline with a personal lateral
 * offset), brakes for curvature ahead, avoids cars directly in front, and
 * rubber-bands gently toward the player so races stay close but fair.
 * [personality] drives aggression/mistakes; all randomness comes from the
 * seeded [random], so a race stays deterministic for a given seed.
 */
class AiDriver(
    val skill: Float,                  // 0..1 (launch revs read it)
    private val laneOffset: Float,     // meters left/right of centerline
    val personality: AiPersonality = AiPersonality.CLEAN,
    random: Random,
    /** 0..1 rubber-band strength (Difficulty preset; 1 = legacy full). */
    private val rubberBandStrength: Float = 1f,
    /** Multiplier on the personality mistake rate (preset-driven). */
    private val mistakeScale: Float = 1f,
) {
    private val aggression = personality.aggression
    private val rng = random
    private val reactionJitter = 0.9f + random.nextFloat() * 0.2f
    private var steerSmooth = 0f
    private var mistakeLeft = 0f       // seconds of current mistake remaining
    private var mistakeSteer = 0f      // wander direction during a mistake

    fun drive(
        car: CarBody,
        nearest: Track.Nearest,
        track: Track,
        others: List<CarBody>,
        playerProgressTotal: Float,
        myProgressTotal: Float,
        dt: Float,
        gripMultiplier: Float = 1f,
        /** Blue flag: signed lateral offset (m from centerline) to
         *  move to while a lapping car comes through, or null. The
         *  simulation picks the edge away from the lapping car; the
         *  personality decides how fully/slowly this driver yields. */
        yieldOffset: Float? = null,
        /** Yellow flag: a hazard car is stopped/spinning ahead.
         *  The driver lifts to the personality caution factor,
         *  stays off nitro and starts avoiding cars earlier. */
        caution: Boolean = false,
    ): PlayerInput {
        // Human-like mistake: rare, seeded, ~1s of late braking + wander.
        // Skilled drivers err less; reckless ones err most (personality rate).
        if (mistakeLeft > 0f) {
            mistakeLeft -= dt
        } else if (rng.nextFloat() < personality.mistakeRate *
            mistakeScale.coerceAtLeast(0f) * (1.2f - skill) * dt) {
            mistakeLeft = 0.7f + rng.nextFloat() * 0.6f
            mistakeSteer = (if (rng.nextBoolean()) 1f else -1f) * (0.25f + rng.nextFloat() * 0.35f)
        }
        val speed = abs(car.forwardSpeed)
        // Look ahead further the faster we go.
        val lookAhead = 14f + speed * 1.1f
        var targetOffset = laneOffset

        // Avoid a slower car right ahead: swing to the emptier side.
        // Under a yellow flag the swing starts earlier, so the field
        // is already offset before it reaches the hazard.
        val avoidRange = if (caution) 26f else 16f
        for (other in others) {
            if (other === car) continue
            val toOther = other.position - car.position
            val ahead = toOther.dot(car.forward)
            val side = toOther.dot(car.forward.perp())
            if (ahead in 2f..avoidRange && abs(side) < 3.2f) {
                targetOffset += (if (side > 0f) -1f else 1f) * (3.5f + aggression * 2f)
            }
        }
        if (yieldOffset != null) {
            // Blue flag overrides the racing line and car avoidance:
            // get to the requested edge and stay there until it clears.
            targetOffset = yieldOffset * personality.yieldOffsetScale
        }
        targetOffset = clamp(targetOffset, -track.halfWidth * 0.75f, track.halfWidth * 0.75f)

        val (linePoint, lineTangent) = track.pointAt(nearest.progress + lookAhead)
        val target = linePoint + lineTangent.perp() * targetOffset
        val desiredHeading = (target - car.position).angle()
        val headingError = wrapAngle(desiredHeading - car.heading)
        val rawSteer = clamp(headingError * 1.9f +
            if (mistakeLeft > 0f) mistakeSteer else 0f, -1f, 1f)
        // Smooth steering so AI doesn't twitch.
        steerSmooth += (rawSteer - steerSmooth) * clamp(dt * 7f, 0f, 1f)

        // Target speed from curvature ahead: heading change over a known
        // distance gives turn radius; v = sqrt(lateralAccel * radius).
        val sampleDist = lookAhead * 2.2f
        val (_, tangentFar) = track.pointAt(nearest.progress + sampleDist)
        val curvature = abs(wrapAngle(tangentFar.angle() - nearest.tangent.angle()))
        val radius = if (curvature < 0.02f) Float.MAX_VALUE else sampleDist / curvature
        // Personality bravery + mistake late-braking raise the corner target.
        val bravery = personality.cornerBravery * if (mistakeLeft > 0f) 1.15f else 1f
        val cornerSpeed = kotlin.math.sqrt(20f * bravery * clamp(gripMultiplier, 0.3f, 1.2f) * radius) // rain/dirt: brake earlier
        val cornerFactor = clamp(cornerSpeed / car.spec.maxSpeed, 0.35f, 1f)

        // Rubber-banding: behind the player -> slightly faster, ahead
        // -> ease off. Strength scales slope and caps together, so a
        // PRO field barely bends (earned gaps stay earned) while an
        // EASY field stays close; strength 1 is the legacy curve.
        val gap = playerProgressTotal - myProgressTotal // + = AI behind
        val strength = rubberBandStrength.coerceIn(0f, 1f)
        val rubber = clamp(1f + gap * 0.00045f * strength,
            1f - 0.06f * strength, 1f + 0.07f * strength)

        val skillFactor = (0.72f + skill * 0.3f) * reactionJitter
        // Yielding lifts off too, so the lapping car clears quickly
        // instead of sitting in this car's slipstream.
        val yieldFactor = if (yieldOffset != null)
            personality.yieldSpeedFactor else 1f
        // Yellow flag lifts harder than a blue-flag yield: the road
        // ahead may be blocked, not just occupied.
        val cautionFactor = if (caution)
            personality.cautionSpeedFactor else 1f
        val targetSpeed = car.spec.maxSpeed * cornerFactor *
            skillFactor * rubber * yieldFactor * cautionFactor

        val throttle: Float
        val brake: Float
        when {
            speed < targetSpeed - 1f -> { throttle = 1f; brake = 0f }
            speed > targetSpeed + 3f -> { throttle = 0f; brake = clamp((speed - targetSpeed) / 12f, 0.25f, 1f) }
            else -> { throttle = 0.55f; brake = 0f }
        }
        val nitro = yieldOffset == null && !caution &&
            gap > personality.nitroGapMeters &&
            curvature < 0.12f && car.nitroTank > 0.4f
        return PlayerInput(steer = steerSmooth, throttle = throttle, brake = brake, nitro = nitro)
    }
}
