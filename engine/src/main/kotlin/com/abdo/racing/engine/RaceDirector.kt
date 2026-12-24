package com.abdo.racing.engine

import kotlin.math.abs

/**
 * Race-director scoring: clean overtakes and near misses earn the
 * player style points (HUD popups now, capped bonus coins at
 * settlement). Pure functions so the boundaries are unit-testable;
 * RaceSimulation owns the crossing detection and anti-farm cooldown.
 */
object RaceDirector {
    /** Below this forward speed a pass is traffic shuffling, not style. */
    const val MIN_OVERTAKE_SPEED = 12f
    /** Near misses only count at real pace. */
    const val MIN_NEAR_MISS_SPEED = 18f
    /** Center-to-center lateral window for a close pass: inside the
     *  lower bound the bodies would have touched, beyond the upper
     *  bound it was just a normal pass on a wide road. */
    const val NEAR_MISS_MIN_LATERAL = 1.8f
    const val NEAR_MISS_MAX_LATERAL = 3.4f
    const val OVERTAKE_POINTS = 100
    const val NEAR_MISS_BONUS = 150
    /** One award per opponent per this window (anti yo-yo farming). */
    const val AWARD_COOLDOWN_MS = 10_000L
    /** Position must hold this long before it banners (pack flicker). */
    const val POSITION_SETTLE_MS = 600L

    fun isNearMiss(lateralMeters: Float, forwardSpeed: Float): Boolean =
        forwardSpeed >= MIN_NEAR_MISS_SPEED &&
            abs(lateralMeters) in NEAR_MISS_MIN_LATERAL..NEAR_MISS_MAX_LATERAL

    /** Points for one awarded pass, or 0 when it earns nothing. */
    fun overtakePoints(lateralMeters: Float, forwardSpeed: Float): Int {
        if (forwardSpeed < MIN_OVERTAKE_SPEED) return 0
        return OVERTAKE_POINTS +
            if (isNearMiss(lateralMeters, forwardSpeed)) NEAR_MISS_BONUS else 0
    }

    /** Settlement coins for style points: generous early, hard cap so
     *  style can sweeten a race but never outpay winning it. */
    fun styleCoins(styleScore: Long): Int =
        (styleScore.coerceAtLeast(0L) / 10L).toInt().coerceAtMost(400)

    /** Flat settlement bonus for holding the race's fastest lap. */
    const val FASTEST_LAP_COINS = 250
}
