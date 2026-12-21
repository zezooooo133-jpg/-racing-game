package com.abdo.racing.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineTest {

    @Test
    fun `car accelerates, brakes and reverses`() {
        val car = CarBody(CarCatalog.SPORT)
        repeat(240) { CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f) }
        assertTrue(car.forwardSpeed > 20f, "should be moving fast, was ${car.forwardSpeed}")
        repeat(480) { CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f) }
        assertTrue(car.forwardSpeed < 0f, "held brake should reverse, was ${car.forwardSpeed}")
    }

    @Test
    fun `steering needs motion and turns the car`() {
        val car = CarBody(CarCatalog.SPORT)
        val startHeading = car.heading
        repeat(120) { CarPhysics.step(car, PlayerInput(steer = 1f), 1f / 120f) }
        assertEquals(startHeading, car.heading, 0.001f, "no turning in place")
        repeat(360) { CarPhysics.step(car, PlayerInput(steer = 1f, throttle = 0.8f), 1f / 120f) }
        assertTrue(kotlin.math.abs(wrapAngle(car.heading - startHeading)) > 0.5f)
    }

    @Test
    fun `track centerline is closed and grid sits behind the line`() {
        val track = Track(TrackCatalog.CITY_LOOP)
        assertTrue(track.length > 500f)
        val (pos, _) = track.gridSlot(0)
        val nearest = track.nearest(pos)
        assertTrue(kotlin.math.abs(nearest.lateral) < track.halfWidth)
        assertTrue(nearest.progress > track.length - 60f, "grid behind start line")
    }

    @Test
    fun `wall keeps car inside the corridor`() {
        val track = Track(TrackCatalog.OVAL)
        val car = CarBody(CarCatalog.SPORT)
        val (point, tangent) = track.pointAt(100f)
        car.position = point + tangent.perp() * (track.halfWidth + 5f)
        car.velocity = tangent.perp() * 20f
        val hit = Collision.resolveWall(car, track.nearest(car.position), track.halfWidth)
        assertTrue(hit != null && hit.impactSpeed > 0f)
        assertTrue(kotlin.math.abs(track.nearest(car.position).lateral) <= track.halfWidth)
    }

    @Test
    fun `race runs countdown then cars move and rank`() {
        val engine = RaceEngine.create(
            RaceConfig(opponentCount = 3, laps = 1, countdownSeconds = 1f)
        )
        assertEquals(RacePhase.COUNTDOWN, engine.snapshot().phase)
        // 30 simulated seconds at 60fps, player flat out.
        repeat(60 * 30) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val snap = engine.snapshot()
        assertEquals(RacePhase.RACING, snap.phase)
        assertEquals(4, snap.cars.size)
        assertEquals(setOf(1, 2, 3, 4), snap.cars.map { it.positionInRace }.toSet())
        assertTrue(snap.cars.all { it.forwardSpeed > 1f || it.finished })
        assertTrue(engine.drainEvents().any { it is RaceEvent.GreenLight })
    }

    @Test
    fun `simulation is deterministic for same seed and inputs`() {
        fun run(): Vec2 {
            val engine = RaceEngine.create(RaceConfig(seed = 7L))
            repeat(60 * 20) { engine.step(1f / 60f, PlayerInput(throttle = 1f, steer = 0.2f)) }
            return engine.snapshot().player.position
        }
        assertEquals(run(), run())
    }
}
