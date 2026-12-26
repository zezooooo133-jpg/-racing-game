package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.random.Random

/**
 * Driving personality (roadmap: clean / aggressive / reckless). Shapes
 * overtaking, corner bravery, nitro eagerness and how often a human-like
 * mistake (late braking + steering wander for ~1s) happens. Exposed on
 * [CarSnapshot.aiPersonality] so ui/ can name/badge opponents.
 *
 * Racecraft fields shape how the driver fights for position: how early
 * it commits to a pass, how much room it demands beside the car ahead,
 * how hard it covers the inside against a car behind, and how much
 * room it still leaves that car. Clean drivers need a real gap and
 * leave a real gap; reckless drivers lunge into half a gap and squeeze
 * the car behind toward the edge — but every personality makes ONE
 * defensive move and holds it (no weaving, no chopping across a car
 * that is already alongside).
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
    /** Gap (m) to a slower car ahead at which a pass is planned. */
    val attackRangeMeters: Float,
    /** Speed advantage (m/s) over the car ahead needed to attack it
     *  from range; on its bumper even a clean driver must act. */
    val attackClosingMin: Float,
    /** Centre-to-centre lateral clearance (m) wanted beside the car
     *  being passed. Car width is ~1.9m, so 2.15m is a squeeze. */
    val attackRoomMeters: Float,
    /** Gap (m) to a closing car behind at which the driver defends. */
    val defendRangeMeters: Float,
    /** Room (m) left between the defender's centre and the usable
     *  road edge on the attacker's side: the gap the attacker is
     *  still offered. Clean leaves a car and a half, reckless
     *  barely a car. */
    val defendRoomMeters: Float,
    /** Seconds a chosen attack/defend side is held before it may be
     *  abandoned for a blocked corridor (commitment, anti-weave). */
    val commitmentSeconds: Float,
    /** Seconds after a fight ends before the opposite side may be
     *  committed to (one move per fight, no flip-flopping). */
    val switchCooldownSeconds: Float,
) {
    CLEAN(aggression = 0.35f, cornerBravery = 0.95f, mistakeRate = 0.004f, nitroGapMeters = 120f,
        yieldSpeedFactor = 0.78f, yieldOffsetScale = 1f,
        cautionSpeedFactor = 0.62f,
        attackRangeMeters = 24f, attackClosingMin = 2.2f, attackRoomMeters = 3.3f,
        defendRangeMeters = 15f, defendRoomMeters = 3.6f,
        commitmentSeconds = 1.6f, switchCooldownSeconds = 2.6f),
    AGGRESSIVE(aggression = 0.9f, cornerBravery = 1.08f, mistakeRate = 0.012f, nitroGapMeters = 60f,
        yieldSpeedFactor = 0.86f, yieldOffsetScale = 0.85f,
        cautionSpeedFactor = 0.72f,
        attackRangeMeters = 32f, attackClosingMin = 1.1f, attackRoomMeters = 2.7f,
        defendRangeMeters = 19f, defendRoomMeters = 2.6f,
        commitmentSeconds = 1.4f, switchCooldownSeconds = 1.9f),
    RECKLESS(aggression = 1f, cornerBravery = 1.18f, mistakeRate = 0.03f, nitroGapMeters = 35f,
        yieldSpeedFactor = 0.93f, yieldOffsetScale = 0.65f,
        cautionSpeedFactor = 0.82f,
        attackRangeMeters = 40f, attackClosingMin = 0.4f, attackRoomMeters = 2.15f,
        defendRangeMeters = 23f, defendRoomMeters = 1.8f,
        commitmentSeconds = 1.0f, switchCooldownSeconds = 1.3f),
}

/** One other car in this driver's track frame: [ahead] meters along
 *  the road (negative = behind), [lateral] its offset from the
 *  centreline, [lateralDelta] relative to this car (+ = to its left). */
private data class Rival(
    val body: CarBody,
    val ahead: Float,
    val lateral: Float,
    val lateralDelta: Float,
    val speed: Float,
    /** Facing along the road (dot of heading with track tangent);
     *  low/negative = spinning or wrong-way, i.e. a hazard. */
    val facing: Float,
    /** Lateral velocity in the track frame (+ = drifting left);
     *  reads whether the car ahead is closing a door. */
    val lateralVelocity: Float,
)

/**
 * AI opponent: follows a racing line (centerline with a personal lateral
 * offset), brakes for curvature ahead, and races the cars around it
 * instead of just avoiding them:
 *
 *  - Attack: closing on a slower car, it scores both sides (room to
 *    the edge, third cars blocking the corridor, inside of the next
 *    corner, whether the target is drifting across to close the door,
 *    travel cost from its current line), commits to the better side
 *    and holds that side until the pass is done or the corridor truly
 *    closes. With no feasible side it follows in the tow and lifts
 *    instead of rear-ending the car ahead.
 *  - Defence: a closing car behind triggers ONE early move toward
 *    the attacker's side, fixed at commitment (never mirroring the
 *    attacker's later feints, so no weaving), leaving the room its
 *    personality leaves. A car already alongside is always left
 *    room — nobody chops across a nose that is already there.
 *  - Afterwards the target line eases back to the personal racing
 *    line; a switch cooldown stops immediate opposite-side moves.
 *
 * Blue-flag yielding overrides all of it, yellow-flag caution turns
 * attacks off and avoidance earlier/gentler, and the rubber-band,
 * difficulty and mistake models are untouched. Racecraft reads only
 * simulation state and draws no randomness, so a race stays
 * deterministic for a given seed.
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

    // ---- Racecraft state (see class doc) ----
    /** Smoothed lateral line (m from centreline) currently targeted;
     *  moves toward the desired line at a personality rate so line
     *  changes are decisive moves, not twitches. */
    private var currentOffset = laneOffset
    private var attackTarget: CarBody? = null
    private var attackSideState = 0    // -1 right, +1 left, 0 none
    private var attackHoldLeft = 0f    // commitment timer
    private var defendThreat: CarBody? = null
    private var defendSideState = 0
    private var defendOffsetState = 0f // fixed at commitment: one move
    private var defendHoldLeft = 0f
    /** Hazard-avoidance side lock (yellow flag / emergency), so the
     *  swing around a stopped car cannot flip halfway past it. */
    private var avoidTarget: CarBody? = null
    private var avoidSideState = 0
    private var lastCommittedSide = 0
    private var switchCooldownLeft = 0f

    /** Side of the pass currently committed to (-1 right, +1 left,
     *  0 = not attacking). Read-only racecraft state for tests/debug. */
    val committedAttackSide: Int get() = attackSideState
    /** Side currently being defended (-1/+1, 0 = not defending). */
    val committedDefendSide: Int get() = defendSideState
    /** Lateral line (m from centreline) currently being targeted. */
    val targetLateralOffset: Float get() = currentOffset

    private fun clearAttack() {
        attackTarget = null
        attackSideState = 0
        attackHoldLeft = 0f
    }

    private fun clearDefend() {
        defendThreat = null
        defendSideState = 0
        defendHoldLeft = 0f
    }

    private fun startCooldown(side: Int) {
        if (side != 0) {
            lastCommittedSide = side
            switchCooldownLeft = personality.switchCooldownSeconds
        }
    }

    /** True while [side] is the opposite of the last fight's side and
     *  the one-move cooldown is still running. */
    private fun sideOnCooldown(side: Int): Boolean =
        switchCooldownLeft > 0f && lastCommittedSide != 0 &&
            side == -lastCommittedSide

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

        // Corner geometry first: racecraft wants the inside of the
        // next turn, and the corner-speed target needs it too.
        val sampleDist = lookAhead * 2.2f
        val (_, tangentFar) = track.pointAt(nearest.progress + sampleDist)
        val curvature = abs(wrapAngle(tangentFar.angle() - nearest.tangent.angle()))
        /** +1 = road turns left ahead (inside is the left), -1 right. */
        val turnSide = when {
            nearest.tangent.cross(tangentFar) > 0.02f -> 1
            nearest.tangent.cross(tangentFar) < -0.02f -> -1
            else -> 0
        }

        // Rivals in the track frame (locally exact; gaps that matter
        // for racecraft are all well under a corner length).
        val tangent = nearest.tangent
        val perp = tangent.perp()
        val myLateral = nearest.lateral
        val rivals = others.filter { it !== car }.map { other ->
            val rel = other.position - car.position
            val latDelta = rel.dot(perp)
            Rival(
                body = other,
                ahead = rel.dot(tangent),
                lateral = myLateral + latDelta,
                lateralDelta = latDelta,
                speed = other.forwardSpeed,
                facing = other.forward.dot(tangent),
                lateralVelocity = other.velocity.dot(perp),
            )
        }
        val limit = track.halfWidth * 0.75f // usable centreline offset
        // Racecraft only at racing speed, on the road, pointing the
        // right way: grid launches and recoveries stay gentle.
        val canRace = speed > 11f && !car.offTrack &&
            abs(car.spinRate) < 0.6f && yieldOffset == null && !caution
        if (switchCooldownLeft > 0f) switchCooldownLeft -= dt
        if (attackHoldLeft > 0f) attackHoldLeft -= dt
        if (defendHoldLeft > 0f) defendHoldLeft -= dt

        var desiredOffset = laneOffset
        var offsetRate = 1.9f + skill * 0.8f // easing back to the line
        /** Longitudinal cap from traffic (follow / don't ram), m/s. */
        var trafficCap = Float.MAX_VALUE
        var attackingAhead = Float.MAX_VALUE // gap to attack target
        var defendingGap = Float.MAX_VALUE   // gap to defended threat

        if (yieldOffset != null) {
            // Blue flag overrides racing line, attack and defence:
            // get to the requested edge and stay there until it clears.
            clearAttack(); clearDefend()
            avoidTarget = null; avoidSideState = 0
            desiredOffset = yieldOffset * personality.yieldOffsetScale
            currentOffset = clamp(desiredOffset, -limit, limit)
            offsetRate = Float.MAX_VALUE
        } else {
            // ---------- Attack ----------
            // Nearest car ahead in my corridor is the one to race;
            // a spinning/wrong-way car is a hazard, not a target.
            val attackRange = personality.attackRangeMeters *
                (0.82f + skill * 0.36f)
            val aheadRival = rivals
                .filter { it.ahead in 1.5f..attackRange &&
                    abs(it.lateralDelta) < 5f && it.facing > 0.55f }
                .minByOrNull { it.ahead }
            // Keep or release an existing commitment.
            if (attackTarget != null) {
                val t = rivals.firstOrNull { it.body === attackTarget }
                when {
                    !canRace || t == null -> clearAttack()
                    t.ahead < -6.5f -> clearAttack() // pass done, clear
                    t.ahead > attackRange * 1.5f + 8f &&
                        attackHoldLeft <= 0f -> clearAttack() // pulled away
                    attackHoldLeft <= 0f && !sideFeasible(
                        attackSideState, t, rivals, limit) -> {
                        // Corridor truly closed after a fair hold:
                        // abandon, and don't flip straight to the
                        // other side (that is weaving).
                        startCooldown(attackSideState)
                        clearAttack()
                    }
                }
            }
            if (canRace && attackTarget == null && aheadRival != null) {
                val closing = speed - aheadRival.speed
                val wantsAttack = closing > personality.attackClosingMin ||
                    aheadRival.ahead < 11f ||
                    aheadRival.speed < speed * 0.55f
                // Clean drivers don't start a lunge into a tight
                // corner; reckless ones still send it.
                val cornerOk = curvature < 0.45f + aggression * 0.5f ||
                    aheadRival.speed < speed * 0.55f
                if (wantsAttack && cornerOk) {
                    val side = chooseAttackSide(
                        aheadRival, rivals, limit, turnSide, myLateral)
                    if (side != 0 && !sideOnCooldown(side)) {
                        attackTarget = aheadRival.body
                        attackSideState = side
                        attackHoldLeft = personality.commitmentSeconds
                        clearDefend() // attacking wins over defending
                    }
                }
            }
            val attackRival = rivals.firstOrNull { it.body === attackTarget }
            if (attackRival != null && attackSideState != 0) {
                attackingAhead = attackRival.ahead
                // Pass line tracks the target (it may defend across),
                // but the SIDE never changes mid-pass.
                desiredOffset = clamp(
                    attackRival.lateral +
                        attackSideState * personality.attackRoomMeters,
                    -limit, limit)
                offsetRate = (3.2f + aggression * 2.2f) *
                    (0.85f + skill * 0.3f)
                // Still overlapping the car ahead while pulling out:
                // cap closing so the pass isn't a rear-end shunt.
                if (attackRival.ahead in 0f..12f &&
                    abs(attackRival.lateralDelta) < 2.6f) {
                    trafficCap = minOf(trafficCap, attackRival.speed +
                        1f + attackRival.ahead * 0.45f + aggression)
                }
                // The target is drifting across to close the door and
                // the gap is not yet made: lift rather than squeeze
                // into a closing wedge (reckless lifts least).
                if (attackRival.ahead in 0f..12f &&
                    attackSideState * attackRival.lateralVelocity > 0.8f &&
                    abs(attackRival.lateralDelta) <
                        personality.attackRoomMeters) {
                    trafficCap = minOf(trafficCap, attackRival.speed +
                        1f + attackRival.ahead * 0.35f + aggression * 1.5f)
                }
            } else if (aheadRival != null && speed > 8f &&
                (speed - aheadRival.speed > 0.5f ||
                    aheadRival.ahead < 11f)) {
                // No feasible side (boxed in / door closed / cooling
                // down): follow in the tow, lift to match, stay ready
                // to pounce when a corridor opens. Under caution the
                // hazard swing below owns the line instead.
                if (!caution) {
                    desiredOffset = clamp(aheadRival.lateral, -limit, limit)
                    offsetRate = 2.2f
                }
                if (aheadRival.ahead < 18f) {
                    trafficCap = minOf(trafficCap, aheadRival.speed +
                        0.5f + aheadRival.ahead * 0.3f + aggression * 0.8f)
                }
            }

            // ---------- Defence ----------
            val defendRange = personality.defendRangeMeters *
                (0.85f + skill * 0.3f)
            if (defendThreat != null) {
                val t = rivals.firstOrNull { it.body === defendThreat }
                when {
                    !canRace || t == null -> clearDefend()
                    // Attacker got alongside or past: the move is
                    // over, leave room (below) instead of chopping.
                    t.ahead > -4.5f -> {
                        startCooldown(defendSideState); clearDefend()
                    }
                    // Fell back out of range: defence done, ease
                    // back to the racing line (cooldown vs weaving).
                    t.ahead < -(defendRange + 7f) ||
                        (defendHoldLeft <= 0f &&
                            t.ahead < -defendRange * 0.85f &&
                            t.speed <= speed + 0.5f) -> {
                        startCooldown(defendSideState); clearDefend()
                    }
                }
            }
            // Attacking (or stuck behind a car just ahead) takes the
            // whole road: no defending at the same time.
            val busyAhead = attackTarget != null ||
                (aheadRival != null && aheadRival.ahead < 14f)
            if (canRace && defendThreat == null && !busyAhead) {
                val threat = rivals
                    .filter { it.ahead in -defendRange..-4.5f &&
                        abs(it.lateralDelta) < 5.5f && it.facing > 0.55f &&
                        (it.speed > speed + 1.2f || it.ahead > -6.5f) }
                    .maxByOrNull { it.ahead } // nearest behind
                if (threat != null) {
                    // Cover the attacker's side; dead behind, cover
                    // the inside of the next corner instead.
                    val side = when {
                        threat.lateralDelta > 0.7f -> 1
                        threat.lateralDelta < -0.7f -> -1
                        turnSide != 0 -> turnSide
                        laneOffset >= 0f -> 1
                        else -> -1
                    }
                    if (!sideOnCooldown(side)) {
                        // One fixed line: mirror the attacker by the
                        // personality cover fraction, clamped so the
                        // room it leaves to the edge is honoured. If
                        // already further over (racing line), hold
                        // that instead of opening the door.
                        val cap = (limit - personality.defendRoomMeters)
                            .coerceAtLeast(0f)
                        val cover = abs(threat.lateral) *
                            (0.6f + aggression * 0.55f)
                        val held = if (myLateral * side > 0f)
                            abs(myLateral) else 0f
                        defendOffsetState = side *
                            clamp(maxOf(cover, held), 0f,
                                maxOf(cap, held.coerceAtMost(limit)))
                        defendThreat = threat.body
                        defendSideState = side
                        defendHoldLeft = personality.commitmentSeconds
                    }
                }
            }
            if (defendThreat != null && defendSideState != 0) {
                val t = rivals.firstOrNull { it.body === defendThreat }
                if (t != null) defendingGap = -t.ahead
                // Fixed line, whatever feint the attacker tries next.
                desiredOffset = clamp(defendOffsetState, -limit, limit)
                offsetRate = (3f + aggression * 2f) *
                    (0.85f + skill * 0.3f)
            }

            // ---------- Hazard / emergency swing ----------
            // A stopped/spinning/wrong-way car, or anything dead
            // ahead at big closing speed: swing to the emptier side
            // early (earlier still under a yellow flag) and lock the
            // side until past it. A committed attack already owns
            // the line, so it is not second-guessed here.
            val avoidRange = if (caution) maxOf(26f, speed * 1.15f)
                else maxOf(13f, speed * 0.45f)
            val hazard = rivals
                .filter { it.ahead in 0f..avoidRange &&
                    abs(it.lateralDelta) < 2.6f &&
                    (it.facing <= 0.55f || it.speed < speed * 0.5f ||
                        speed - it.speed > 6f) }
                .minByOrNull { it.ahead }
            if (hazard != null && attackTarget == null) {
                if (avoidTarget !== hazard.body || avoidSideState == 0) {
                    avoidTarget = hazard.body
                    avoidSideState = emptierSide(hazard, rivals, limit)
                }
                desiredOffset = clamp(hazard.lateral +
                    avoidSideState * (2.9f + aggression * 0.7f),
                    -limit, limit)
                offsetRate = 7.5f
                if (hazard.ahead < 12f) {
                    trafficCap = minOf(trafficCap, hazard.speed +
                        maxOf(1.5f, hazard.ahead * 0.45f))
                }
            } else if (avoidTarget != null) {
                val t = rivals.firstOrNull { it.body === avoidTarget }
                if (t == null || t.ahead < -6f || t.ahead > avoidRange + 10f) {
                    avoidTarget = null; avoidSideState = 0
                }
            }

            // ---------- Leave room alongside ----------
            // A car already alongside (either side) is never chopped
            // across: cap the desired line away from it. Clean
            // drivers leave the most, reckless the least, but even
            // reckless leaves a car's width once a nose is there.
            val alongsideRoom = 3.1f - aggression * 0.65f
            for (rival in rivals) {
                if (rival.ahead !in -5.5f..5.5f) continue
                if (abs(rival.lateralDelta) !in 0.8f..3f) continue
                if (rival.body === attackTarget) continue // passing it
                desiredOffset = if (rival.lateralDelta > 0f)
                    minOf(desiredOffset, rival.lateral - alongsideRoom)
                else
                    maxOf(desiredOffset, rival.lateral + alongsideRoom)
                // Side by side into a corner, the car whose nose is
                // ahead owns it: tuck in behind instead of leaning
                // on it all the way round (reckless holds on longest).
                if (rival.ahead > 0.5f && curvature > 0.3f && !caution) {
                    trafficCap = minOf(trafficCap, rival.speed +
                        1.5f + aggression * 1.5f)
                }
            }
        }

        desiredOffset = clamp(desiredOffset, -limit, limit)
        // Move the targeted line at the chosen rate: decisive for an
        // attack/defence/hazard swing, gentle returning to the line.
        currentOffset += clamp(desiredOffset - currentOffset,
            -offsetRate * dt, offsetRate * dt)
        currentOffset = clamp(currentOffset, -limit, limit)
        val targetOffset = currentOffset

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
        // Traffic cap last: rubber-banding may urge the driver into
        // the car ahead, racecraft decides whether it may go there.
        val targetSpeed = minOf(
            car.spec.maxSpeed * cornerFactor *
                skillFactor * rubber * yieldFactor * cautionFactor,
            trafficCap,
        )

        val throttle: Float
        val brake: Float
        when {
            speed < targetSpeed - 1f -> { throttle = 1f; brake = 0f }
            speed > targetSpeed + 3f -> { throttle = 0f; brake = clamp((speed - targetSpeed) / 12f, 0.25f, 1f) }
            else -> { throttle = 0.55f; brake = 0f }
        }
        // Nitro: legacy catch-up to the player, plus burning it to
        // finish a committed pass or break a defended tow on a
        // straight (aggressive/reckless only; clean saves it).
        val racecraftNitro = aggression > 0.5f && curvature < 0.12f &&
            car.nitroTank > 0.5f &&
            ((attackSideState != 0 && attackingAhead in 7f..26f) ||
                (defendSideState != 0 && defendingGap < 13f))
        val nitro = yieldOffset == null && !caution &&
            ((gap > personality.nitroGapMeters &&
                curvature < 0.12f && car.nitroTank > 0.4f) ||
                racecraftNitro)
        return PlayerInput(steer = steerSmooth, throttle = throttle, brake = brake, nitro = nitro)
    }

    /** Is the corridor on [side] of [target] still passable: enough
     *  clearance to the edge and no third car sitting in it. */
    private fun sideFeasible(
        side: Int, target: Rival, rivals: List<Rival>, limit: Float,
    ): Boolean {
        if (side == 0) return false
        val passOffset = clamp(
            target.lateral + side * personality.attackRoomMeters,
            -limit, limit)
        val clearance = abs(passOffset - target.lateral)
        val minClearance = maxOf(2.05f, personality.attackRoomMeters * 0.78f)
        if (clearance < minClearance) return false
        return rivals.none { other ->
            other.body !== target.body &&
                other.ahead in -4f..20f &&
                abs(other.lateral - passOffset) < 2.5f &&
                other.facing > 0f
        }
    }

    /**
     * Score both sides of [target] and return the better feasible
     * one (0 = neither: follow instead of forcing it). Room to the
     * edge counts most, then blockers in the corridor, the inside of
     * the next corner, a target drifting across to close that door,
     * and how far across the road the move travels.
     */
    private fun chooseAttackSide(
        target: Rival, rivals: List<Rival>, limit: Float,
        turnSide: Int, myLateral: Float,
    ): Int {
        var bestSide = 0
        var bestScore = Float.NEGATIVE_INFINITY
        for (side in intArrayOf(-1, 1)) {
            if (!sideFeasible(side, target, rivals, limit)) continue
            val passOffset = clamp(
                target.lateral + side * personality.attackRoomMeters,
                -limit, limit)
            var score = (limit - abs(passOffset)) * 1.2f
            // Third cars near the corridor (further ones only warn).
            for (other in rivals) {
                if (other.body === target.body) continue
                if (other.ahead in 16f..32f &&
                    abs(other.lateral - passOffset) < 2.6f) score -= 2.5f
                // A car alongside me on that side: cannot move over.
                if (other.ahead in -5f..5f &&
                    other.lateralDelta * side > 0f &&
                    abs(other.lateralDelta) < 2.6f) score -= 50f
            }
            if (side == turnSide) score += 1.1f // inside of the corner
            // Target drifting toward this side is closing the door.
            score -= maxOf(0f, side * target.lateralVelocity) * 0.8f
            // Travel cost from the line I'm already on.
            score -= abs(passOffset - myLateral) * 0.45f
            if (score > bestScore) {
                bestScore = score
                bestSide = side
            }
        }
        return bestSide
    }

    /** Emptier side of a hazard: more edge room, no car sitting in
     *  the swing corridor. Used once, then locked until past it. */
    private fun emptierSide(
        hazard: Rival, rivals: List<Rival>, limit: Float,
    ): Int {
        fun score(side: Int): Float {
            val passOffset = clamp(hazard.lateral + side * 3.2f, -limit, limit)
            var s = (limit - abs(passOffset)) * 1.2f +
                abs(passOffset - hazard.lateral)
            for (other in rivals) {
                if (other.body === hazard.body) continue
                if (other.ahead in -4f..20f &&
                    abs(other.lateral - passOffset) < 2.3f) s -= 20f
            }
            return s
        }
        return if (score(1) >= score(-1)) 1 else -1
    }
}
