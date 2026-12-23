package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * Smooth chase camera in world space. ui/ decides the actual projection
 * (top-down, tilted, pseudo-3D); the engine supplies position/heading/zoom
 * that already feel right: lag behind the car, look-ahead with speed,
 * wider view (smaller zoom) the faster you go.
 */
class RaceCamera {
    /** Player view preference; survives reset()/restart on purpose. */
    var mode: CameraMode = CameraMode.CHASE
    private var position: Vec2 = Vec2.ZERO
    private var heading: Float = 0f
    private var zoom: Float = 1f
    private var initialized = false

    fun reset(car: CarBody) {
        position = if (mode == CameraMode.HOOD) car.position + car.forward * 1.6f
            else car.position - car.forward * 10f
        heading = car.heading
        zoom = 1f
        initialized = true
    }

    fun update(car: CarBody, dt: Float): CameraSnapshot {
        if (!initialized) reset(car)
        val speed = abs(car.forwardSpeed)
        // HOOD sits on the car (fast blend, no lag); CHASE_FAR pulls back
        // and widens so traffic around the player stays readable.
        val (desiredPos, posRate, headRate, desiredZoom) = when (mode) {
            CameraMode.HOOD -> CameraFrame(
                car.position + car.forward * 1.6f, 18f, 14f,
                clamp(1.18f - speed / car.spec.maxSpeed * 0.22f, 0.92f, 1.18f))
            CameraMode.CHASE_FAR -> CameraFrame(
                car.position - car.forward * (16f + speed * 0.22f) +
                    car.velocity * 0.22f, 4.5f, 3.2f,
                clamp(0.92f - speed / car.spec.maxSpeed * 0.28f, 0.60f, 0.92f))
            CameraMode.CHASE -> CameraFrame(
                car.position - car.forward * (10f + speed * 0.16f) +
                    car.velocity * 0.22f, 4.5f, 3.2f,
                clamp(1.12f - speed / car.spec.maxSpeed * 0.34f, 0.72f, 1.12f))
        }

        // Critically-damped-ish exponential smoothing, frame-rate independent.
        position += (desiredPos - position) * (1f - exp(-dt * posRate))

        val headingError = wrapAngle(car.heading - heading)
        heading = wrapAngle(heading + headingError * (1f - exp(-dt * headRate)))

        zoom += (desiredZoom - zoom) * (1f - exp(-dt * 2.0f))

        return CameraSnapshot(position, heading, zoom, mode)
    }

    /** Current framing without advancing smoothing (snapshot reads this;
     *  update() runs inside the fixed simulation step, so camera feel
     *  does not depend on how often ui/ asks for a snapshot). */
    fun current(): CameraSnapshot = CameraSnapshot(position, heading, zoom, mode)
}

/** Per-mode framing targets for one update. */
private data class CameraFrame(
    val desiredPos: Vec2, val posRate: Float, val headRate: Float,
    val desiredZoom: Float,
)
