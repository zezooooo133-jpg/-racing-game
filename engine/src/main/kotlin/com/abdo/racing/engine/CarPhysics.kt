package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.math.sign

/** Mutable physics state for one car. Engine-internal; ui/ sees [CarSnapshot]. */
class CarBody(val spec: CarSpec) {
    var position: Vec2 = Vec2.ZERO
    var velocity: Vec2 = Vec2.ZERO
    var heading: Float = 0f
    var nitroTank: Float = 0.5f
    var nitroActive: Boolean = false
    var drifting: Boolean = false
    var offTrack: Boolean = false
    /** Smoothed slipstream strength 0..1, set by the simulation from the
     *  car ahead before each step; physics turns it into less drag. */
    var slipstream01: Float = 0f
    var engineRpm01: Float = 0f
    var gear: Int = 1
    /** Grid-launch window: acceleration multiplier while [launchTimer]
     *  runs (>1 perfect/good start bonus, <1 wheelspin/bogged). */
    var launchAccelMul: Float = 1f
    var launchTimer: Float = 0f
    /** Yaw rate rad/s from off-center impacts (car-car, wall, barrel).
     *  Decays in physics; counter-steering recovers faster. Capped so a
     *  hit unsettles the car instead of spinning it forever. */
    var spinRate: Float = 0f
    /** Brake-light intensity 0..1, derived in physics from the actual
     *  brake input each step (see [CarPhysics.step]); snapshot cue. */
    var brakeLight01: Float = 0f
    /** Reverse lamp on (really reversing / reverse input at a crawl). */
    var reverseLight: Boolean = false
    /** Tire wear 0..1, accumulated in [CarPhysics.step] from the
     *  simulated state only (deterministic / replay-safe) and fed
     *  back into grip via [TireWear.gripMultiplier]. Fresh (0) on
     *  the grid; a new CarBody per restart resets it. */
    var tireWear01: Float = 0f
    /** Set by the simulation once the car is finished/eliminated:
     *  the cool-down cruise must not wear the tires further. */
    var tireWearFrozen: Boolean = false

    val forward: Vec2 get() = Vec2.fromAngle(heading)
    val forwardSpeed: Float get() = velocity.dot(forward)
    val lateralSpeed: Float get() = velocity.dot(forward.perp())
}

/**
 * Tire wear model: how fast tires wear and what worn tires cost.
 *
 * Tuning: clean driving wears by distance (~6.5e-5 per meter, so a
 * clean 3-lap race of ~3km lands around 20-30% once cornering and
 * braking add their share — noticeable, not punishing), while a
 * sustained full slide adds ~0.018/s on top, several times the clean
 * rate, so constant drifting eats the tires within a couple of
 * minutes. Hard braking at speed, wheelspin (full throttle at a
 * crawl) and off-track running each add their own smaller term.
 * Grip falls linearly with wear to 0.82 at fully worn; the
 * multiplier composes with weather/surface/wetness in
 * [CarPhysics.step] and in the AI's corner-speed estimate.
 */
object TireWear {
    /** Wear thresholds that fire [RaceEvent.TireWorn], once each. */
    val THRESHOLDS = floatArrayOf(0.5f, 0.8f)

    /** Grip multiplier for [wear01]: 1.0 fresh -> ~0.82 fully worn. */
    fun gripMultiplier(wear01: Float): Float =
        1f - 0.18f * clamp(wear01, 0f, 1f)

    /**
     * Wear gained per second in the given state. Pure function of
     * simulated state + input, so replays wear identically.
     * @param forwardSpeed signed m/s, @param lateralSpeed signed m/s.
     */
    fun ratePerSecond(
        forwardSpeed: Float, lateralSpeed: Float, input: PlayerInput,
        offTrack: Boolean,
    ): Float {
        val speed = abs(forwardSpeed)
        // Rolling wear by distance/speed.
        var rate = speed * 0.000065f
        // Cornering load: steering hard at speed scrubs the fronts.
        rate += abs(clamp(input.steer, -1f, 1f)) *
            clamp(speed / 40f, 0f, 1f) * 0.0008f
        // Sliding/drifting is by far the fastest wear.
        val slide01 = clamp((abs(lateralSpeed) - 1f) / 11f, 0f, 1f)
        rate += slide01 * 0.018f
        if (input.handbrake && speed > 4f) {
            rate += clamp(speed / 40f, 0f, 1f) * 0.004f
        }
        // Hard braking at speed flat-spots the tires.
        val brake = clamp(input.brake, 0f, 1f)
        if (brake > 0.6f && forwardSpeed > 15f) {
            rate += (brake - 0.6f) / 0.4f *
                clamp(forwardSpeed / 40f, 0f, 1f) * 0.0035f
        }
        // Wheelspin: full throttle at a crawl spins rubber away.
        val throttle = clamp(input.throttle, 0f, 1f)
        if (throttle > 0.85f && forwardSpeed in -1f..8f) {
            rate += (throttle - 0.85f) / 0.15f *
                (1f - clamp(forwardSpeed, 0f, 8f) / 8f) * 0.004f
        }
        // Gravel/grass/dirt off the road chews tires too.
        if (offTrack && speed > 3f) {
            rate += clamp(speed / 25f, 0f, 1f) * 0.0025f
        }
        return rate
    }
}

/**
 * Arcade car physics, one fixed step at a time.
 * Model: velocity split into forward/lateral; lateral velocity is killed by
 * grip (less grip or handbrake = drift), steering authority fades with speed,
 * engine force fades near top speed, off-track adds heavy drag.
 */
object CarPhysics {
    const val MAX_REVERSE_SPEED = 12f
    private const val NITRO_DRAIN_PER_SEC = 0.35f
    private const val NITRO_REFILL_DRIFT = 0.06f
    private const val NITRO_REFILL_DRIVE = 0.012f

    /**
     * @param gripMultiplier weather x surface grip (1 = dry asphalt).
     *   Scales lateral grip, braking and acceleration traction. Tire
     *   wear composes on top of it here, so every caller (player and
     *   AI alike) feels worn tires without passing anything extra.
     * @param dragMultiplier surface rolling drag (dirt/gravel > 1).
     */
    fun step(
        car: CarBody, input: PlayerInput, dt: Float,
        gripMultiplier: Float = 1f, dragMultiplier: Float = 1f,
    ) {
        val gripMul = clamp(
            gripMultiplier * TireWear.gripMultiplier(car.tireWear01),
            0.3f, 1.2f)
        val spec = car.spec
        val fwd = car.forward
        val right = fwd.perp() // left actually; naming: lateral axis
        var vF = car.velocity.dot(fwd)
        var vL = car.velocity.dot(right)

        // Nitro state.
        car.nitroActive = input.nitro && car.nitroTank > 0.01f && vF > 1f
        if (car.nitroActive) car.nitroTank = (car.nitroTank - NITRO_DRAIN_PER_SEC * dt).coerceAtLeast(0f)
        val boost = if (car.nitroActive) spec.nitroBoost else 1f
        // Slipstream: tucked behind another car the air drag drops and
        // the effective top speed rises a little, so a tow can set up a
        // pass. Capped small (+6%) so it never replaces nitro.
        val slip = clamp(car.slipstream01, 0f, 1f)
        val topSpeed = spec.maxSpeed * boost * (1f + 0.06f * slip) *
            (if (car.offTrack) 0.45f else 1f) /
            (1f + (dragMultiplier - 1f).coerceAtLeast(0f) * 0.18f)

        // Engine / brake / reverse.
        val throttle = clamp(input.throttle, 0f, 1f)
        val brake = clamp(input.brake, 0f, 1f)
        if (throttle > 0f && vF < topSpeed) {
            val fade = 1f - clamp(vF / topSpeed, 0f, 1f) * 0.75f
            val launch = if (car.launchTimer > 0f) car.launchAccelMul else 1f
            vF += spec.acceleration * boost * fade * throttle * launch *
                (0.55f + 0.45f * gripMul) * dt
        }
        if (car.launchTimer > 0f) car.launchTimer = (car.launchTimer - dt).coerceAtLeast(0f)
        if (brake > 0f) {
            if (vF > 0.5f) {
                vF -= spec.brakePower * brake * (0.5f + 0.5f * gripMul) * dt // wet/loose = longer braking
            } else {
                // Reverse.
                vF = (vF - spec.acceleration * 0.55f * brake * dt)
                    .coerceAtLeast(-MAX_REVERSE_SPEED)
            }
        }

        // Rolling + aero drag, much heavier off track.
        val drag = (if (car.offTrack) 0.9f else 0.12f * (1f - 0.55f * slip)) *
            dragMultiplier.coerceAtLeast(0.5f)
        vF -= vF * drag * dt
        if (throttle == 0f && brake == 0f) {
            // Engine braking toward standstill without sign flip.
            val decel = 4f * dt
            vF = if (abs(vF) <= decel) 0f else vF - sign(vF) * decel
        }
        vF = clamp(vF, -MAX_REVERSE_SPEED, topSpeed * 1.05f)

        // Steering: authority peaks at low-mid speed, fades at top speed,
        // and needs motion (no turning in place). Reverse flips steering.
        val speedAbs = abs(vF)
        // Minimum authority while on throttle/brake so a car nosed into a
        // wall can always steer itself free instead of pinning forever.
        val creep = if (throttle > 0f || brake > 0f) 0.3f else 0f
        val steerAuthority = maxOf(creep, clamp(speedAbs / 6f, 0f, 1f)) *
            (1f - clamp(speedAbs / spec.maxSpeed, 0f, 1f) * 0.45f)
        val steer = clamp(input.steer, -1f, 1f)
        val handbrake = input.handbrake && speedAbs > 4f
        val direction = when {
            vF > 0.1f -> 1f
            vF < -0.1f -> -1f
            throttle > 0f -> 1f
            brake > 0f -> -1f
            else -> 0f
        }
        car.heading = wrapAngle(
            car.heading + steer * spec.steerRate * steerAuthority *
                (if (handbrake) 1.5f else 1f) * direction * dt +
                car.spinRate * dt
        )
        // Impact spin bleeds off (~0.5s half-life); steering against the
        // spin is the recovery skill and bleeds it about twice as fast,
        // steering with it barely helps. Grip at speed also settles it.
        if (car.spinRate != 0f) {
            val counterSteer = steer * direction * car.spinRate < 0f
            val decay = if (counterSteer) 3.2f else 1.6f
            car.spinRate *= clamp(1f - decay * dt, 0f, 1f)
            if (abs(car.spinRate) < 0.02f) car.spinRate = 0f
        }

        // Grip: kill lateral velocity. Handbrake / low grip keeps the slide.
        val grip = (if (handbrake) spec.grip * 0.35f else spec.grip) * gripMul
        val lateralKeep = clamp(1f - grip * 9f * dt, 0f, 1f)
        vL *= lateralKeep
        car.drifting = (abs(vL) > 3.5f && speedAbs > 8f) || abs(car.spinRate) > 0.8f
        if (car.drifting) {
            car.nitroTank = (car.nitroTank + NITRO_REFILL_DRIFT * dt).coerceAtMost(1f)
            vF -= vF * 0.25f * dt // drift scrub
        } else if (speedAbs > 5f) {
            car.nitroTank = (car.nitroTank + NITRO_REFILL_DRIVE * dt).coerceAtMost(1f)
        }

        // Drivetrain cue for engine audio / HUD: 6 gears spread over the
        // car's top speed, revs sweep idle->redline inside each gear and
        // flare a little on throttle (launch / wheelspin feel).
        car.gear = when {
            vF < -0.5f -> 0
            else -> (1 + (clamp(vF / spec.maxSpeed, 0f, 0.999f) * 6).toInt())
                .coerceIn(1, 6)
        }
        val gearSpan = spec.maxSpeed / 6f
        val inGear = if (car.gear == 0) clamp(abs(vF) / MAX_REVERSE_SPEED, 0f, 1f)
            else clamp((vF - (car.gear - 1) * gearSpan) / gearSpan, 0f, 1f)
        car.engineRpm01 = clamp(
            0.14f + inGear * 0.78f + throttle * 0.08f +
                (if (car.nitroActive) 0.04f else 0f), 0f, 1f)

        // Brake / reverse lamps from the actual input (player and AI
        // feed the same PlayerInput, so both light up honestly).
        // Braking forward, held at a standstill or creeping: the brake
        // light tracks the pedal. As the held pedal turns into a real
        // reverse the brake light fades out (gone by -3 m/s) and the
        // reverse lamp takes over; it also lights the moment the pedal
        // is in its reverse zone at a crawl (vF <= 0.5, where physics
        // above accelerates backward instead of braking), and whenever
        // the car is plainly rolling backward even off the pedal.
        val reverseFade = clamp((-vF - 0.5f) / 2.5f, 0f, 1f)
        car.brakeLight01 = brake * (1f - reverseFade)
        car.reverseLight = vF < -0.5f || (brake > 0.05f && vF <= 0.5f)

        // Tire wear from this step's final state (slide, braking,
        // wheelspin, off-track all read the values physics just
        // produced). Capped at 1; frozen cars (finished/eliminated
        // cool-down cruise) wear no further. The simulation turns
        // threshold crossings into RaceEvent.TireWorn.
        if (!car.tireWearFrozen && car.tireWear01 < 1f) {
            car.tireWear01 = (car.tireWear01 + TireWear.ratePerSecond(
                vF, vL, input, car.offTrack) * dt).coerceAtMost(1f)
        }

        val newFwd = car.forward
        car.velocity = newFwd * vF + newFwd.perp() * vL
        car.position += car.velocity * dt
    }
}
