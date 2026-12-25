package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Smooth chase camera in world space. ui/ decides the actual projection
 * (top-down, tilted, pseudo-3D); the engine supplies position/heading/zoom
 * that already feel right: lag behind the car, look-ahead with speed,
 * wider view (smaller zoom) the faster you go.
 *
 * Feel layer (see [CameraSnapshot.shakeOffset]/[CameraSnapshot.fovKick01]):
 * a small deterministic vibration near top speed, more on nitro and
 * off-track, a decaying thump after player impacts fed in through
 * [addImpact], and a smoothed speed/nitro FOV cue. Everything is a
 * function of simulation state advanced by the fixed dt — no wall
 * clock, no randomness — so replays shake frame-for-frame identically.
 */
class RaceCamera {
    /** Player view preference; survives reset()/restart on purpose. */
    var mode: CameraMode = CameraMode.CHASE
    private var position: Vec2 = Vec2.ZERO
    private var heading: Float = 0f
    private var zoom: Float = 1f
    private var initialized = false

    // Shake/FOV feel state. impactShake01 is kicked by addImpact()
    // and decays in update(); shakePhase drives the offset waveform.
    private var impactShake01: Float = 0f
    private var shakePhase: Float = 0f
    private var shake01: Float = 0f
    private var shakeOffset: Vec2 = Vec2.ZERO
    private var fovKick01: Float = 0f

    fun reset(car: CarBody) {
        position = if (mode == CameraMode.HOOD) car.position + car.forward * 1.6f
            else car.position - car.forward * 10f
        heading = car.heading
        zoom = 1f
        impactShake01 = 0f
        shakePhase = 0f
        shake01 = 0f
        shakeOffset = Vec2.ZERO
        fovKick01 = 0f
        initialized = true
    }

    /**
     * Player impact thump (wall / car / barrel), strength 0..1.
     * Takes the max with any shake already decaying, so a scrape
     * train never stacks into an earthquake. The simulation calls
     * this only for the player's own hits.
     */
    fun addImpact(strength01: Float) {
        impactShake01 = maxOf(impactShake01, clamp(strength01, 0f, 1f))
    }

    fun update(car: CarBody, dt: Float): CameraSnapshot {
        if (!initialized) reset(car)
        val speed = abs(car.forwardSpeed)
        val speedRatio = clamp(speed / car.spec.maxSpeed, 0f, 1f)
        // HOOD sits on the car (fast blend, no lag); CHASE_FAR pulls back
        // and widens so traffic around the player stays readable.
        val (desiredPos, posRate, headRate, desiredZoom) = when (mode) {
            CameraMode.HOOD -> CameraFrame(
                car.position + car.forward * 1.6f, 18f, 14f,
                clamp(1.18f - speedRatio * 0.22f, 0.92f, 1.18f))
            CameraMode.CHASE_FAR -> CameraFrame(
                car.position - car.forward * (16f + speed * 0.22f) +
                    car.velocity * 0.22f, 4.5f, 3.2f,
                clamp(0.92f - speedRatio * 0.28f, 0.60f, 0.92f))
            CameraMode.CHASE -> CameraFrame(
                car.position - car.forward * (10f + speed * 0.16f) +
                    car.velocity * 0.22f, 4.5f, 3.2f,
                clamp(1.12f - speedRatio * 0.34f, 0.72f, 1.12f))
        }

        // Critically-damped-ish exponential smoothing, frame-rate independent.
        position += (desiredPos - position) * (1f - exp(-dt * posRate))

        val headingError = wrapAngle(car.heading - heading)
        heading = wrapAngle(heading + headingError * (1f - exp(-dt * headRate)))

        zoom += (desiredZoom - zoom) * (1f - exp(-dt * 2.0f))

        // ---- Shake: speed vibration + nitro/off-track roughness +
        // decaying impact thump. HOOD feels it most (bolted to the
        // car), CHASE_FAR least (farther = calmer framing).
        impactShake01 *= exp(-3.5f * dt)
        if (impactShake01 < 0.001f) impactShake01 = 0f
        val speedVibe = clamp((speedRatio - 0.65f) / 0.35f, 0f, 1f) * 0.12f
        val nitroVibe = if (car.nitroActive) 0.22f else 0f
        val roughVibe = if (car.offTrack)
            clamp(speed / 25f, 0f, 1f) * 0.30f else 0f
        val modeScale = when (mode) {
            CameraMode.HOOD -> 1.6f
            CameraMode.CHASE -> 1f
            CameraMode.CHASE_FAR -> 0.6f
        }
        shake01 = clamp(
            (speedVibe + nitroVibe + roughVibe + impactShake01) * modeScale,
            0f, 1f)
        // Offset waveform: two incommensurate sines in the camera's
        // own frame so it never looks like a metronome; amplitude
        // quadratic in intensity (gentle vibe, real thump). Phase
        // only advances with simulation dt (deterministic replay).
        shakePhase += dt * (26f + 30f * shake01)
        val amp = shake01 * shake01 * 0.45f
        val camFwd = Vec2.fromAngle(heading)
        shakeOffset = camFwd * (sin(shakePhase * 1.7f) * amp * 0.6f) +
            camFwd.perp() * (cos(shakePhase) * amp)

        // FOV kick: speed widens a little, nitro widens a lot,
        // smoothed both ways so lifting off settles instead of snapping.
        val fovTarget = clamp(
            speedRatio * speedRatio * 0.55f +
                (if (car.nitroActive) 0.45f else 0f), 0f, 1f)
        fovKick01 += (fovTarget - fovKick01) * (1f - exp(-dt * 3.0f))

        return current()
    }

    /** Current framing without advancing smoothing (snapshot reads this;
     *  update() runs inside the fixed simulation step, so camera feel
     *  does not depend on how often ui/ asks for a snapshot). */
    fun current(): CameraSnapshot = CameraSnapshot(
        position, heading, zoom, mode,
        shakeOffset = shakeOffset, shake01 = shake01,
        fovKick01 = fovKick01)
}

/** Per-mode framing targets for one update. */
private data class CameraFrame(
    val desiredPos: Vec2, val posRate: Float, val headRate: Float,
    val desiredZoom: Float,
)
