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
    private var position: Vec2 = Vec2.ZERO
    private var heading: Float = 0f
    private var zoom: Float = 1f
    private var initialized = false

    fun reset(car: CarBody) {
        position = car.position - car.forward * 10f
        heading = car.heading
        zoom = 1f
        initialized = true
    }

    fun update(car: CarBody, dt: Float): CameraSnapshot {
        if (!initialized) reset(car)
        val speed = abs(car.forwardSpeed)
        val back = 10f + speed * 0.16f
        val lookAhead = car.velocity * 0.22f
        val desiredPos = car.position - car.forward * back + lookAhead

        // Critically-damped-ish exponential smoothing, frame-rate independent.
        val posBlend = 1f - exp(-dt * 4.5f)
        position += (desiredPos - position) * posBlend

        val headingError = wrapAngle(car.heading - heading)
        heading = wrapAngle(heading + headingError * (1f - exp(-dt * 3.2f)))

        val desiredZoom = clamp(1.12f - speed / car.spec.maxSpeed * 0.34f, 0.72f, 1.12f)
        zoom += (desiredZoom - zoom) * (1f - exp(-dt * 2.0f))

        return CameraSnapshot(position, heading, zoom)
    }
}
