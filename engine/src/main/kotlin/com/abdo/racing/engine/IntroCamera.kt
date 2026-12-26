package com.abdo.racing.engine

import kotlin.math.PI
import kotlin.math.sin

/**
 * Cinematic race-start camera (docs/GRAPHICS.md: "حركة بداية سباق
 * استعراضية"), pure math so it is unit-testable without a device.
 *
 * During the countdown the eye orbits the player's car from a low
 * front-quarter hero shot around its left side and settles exactly
 * into the normal chase framing, so at the green light there is no
 * cut or jump: [pose] returns null the moment the countdown ends
 * and the renderer falls back to the ordinary camera untouched.
 * The look target blends from the car itself to the chase look-ahead
 * over the same eased progress, and the eye arcs slightly upward
 * mid-orbit before descending to chase height.
 *
 * Everything is a deterministic function of the snapshot fields the
 * renderer already has (countdown left, player position/heading,
 * chase eye/look) — no wall clock, no state, no contract change.
 * A countdown longer than [INTRO_SECONDS] simply holds the opening
 * hero framing until the last [INTRO_SECONDS]; a shorter one starts
 * part-way through the sweep, still landing exactly on chase.
 */
object IntroCamera {

    /** Seconds of countdown the sweep occupies (the standard grid). */
    const val INTRO_SECONDS = 3f

    /** Opening azimuth from the car's nose, radians toward its left. */
    private const val START_AZIMUTH = 0.65f

    /** Opening eye distance from the car, meters. */
    private const val START_DISTANCE = 11f

    /** Opening eye height, meters (low hero shot). */
    private const val START_HEIGHT = 1.7f

    /** Extra eye lift at mid-orbit, meters. */
    private const val ARC_LIFT = 1.2f

    /** One frame of intro framing, in engine world coordinates. */
    data class Pose(
        /** Eye position (world meters, top-down plane). */
        val eye: Vec2,
        /** Eye height above ground, meters. */
        val eyeHeight: Float,
        /** Look target (world meters, top-down plane). */
        val lookAt: Vec2,
        /** Look target height above ground, meters. */
        val lookHeight: Float,
        /** Eased sweep progress 0..1 (0 = hero shot, 1 = chase). */
        val progress: Float,
    )

    /**
     * Intro framing for this countdown instant, or null when the
     * countdown is over (or the input is unusable) and the normal
     * camera should be used exactly as-is.
     *
     * [chaseEye]/[chaseHeight]/[chaseLook]/[chaseLookHeight] are the
     * renderer's ordinary framing for the same frame; the sweep
     * lands on them, which is what makes the green-light handover
     * seamless in every camera mode (including HOOD, where the
     * player car is shown during the intro and hidden after).
     */
    fun pose(
        countdownLeft: Float,
        playerPosition: Vec2,
        playerHeading: Float,
        chaseEye: Vec2,
        chaseHeight: Float,
        chaseLook: Vec2,
        chaseLookHeight: Float,
    ): Pose? {
        if (!countdownLeft.isFinite() || countdownLeft <= 0f) return null
        if (!playerHeading.isFinite()) return null
        val raw = clamp(1f - countdownLeft / INTRO_SECONDS, 0f, 1f)
        // Smoothstep: gentle departure from the hero shot and a
        // gentle arrival on chase, fastest mid-sweep.
        val p = raw * raw * (3f - 2f * raw)

        // Orbit eye: azimuth sweeps from front-left around the left
        // side to directly behind the car; distance and height ease
        // to the chase values, with a small arc lift in between.
        val azimuth = lerp(START_AZIMUTH, PI.toFloat(), p)
        val chaseDistance = clamp(
            chaseEye.distanceTo(playerPosition), 4f, 24f)
        val distance = lerp(START_DISTANCE, chaseDistance, p)
        val orbitEye = playerPosition +
            Vec2.fromAngle(playerHeading + azimuth, distance)
        val orbitHeight = lerp(START_HEIGHT, chaseHeight, p) +
            sin(p * PI.toFloat()) * ARC_LIFT

        // Blend the orbit into the exact chase framing so any mode
        // (CHASE_FAR pull-back, HOOD on-car eye, shake offsets the
        // renderer already folded into chaseEye) is landed on
        // precisely instead of approximated.
        val eye = orbitEye + (chaseEye - orbitEye) * p
        val eyeHeight = lerp(orbitHeight, chaseHeight, p)
        val lookAt = playerPosition + (chaseLook - playerPosition) * p
        val lookHeight = lerp(0.7f, chaseLookHeight, p)
        return Pose(eye, eyeHeight, lookAt, lookHeight, p)
    }
}
