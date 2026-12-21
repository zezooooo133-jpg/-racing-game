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

    @Test
    fun `graphics defaults are safe for target device`() {
        val d = GraphicsSettings()
        assertEquals(RenderQuality.AUTO, d.quality)
        assertTrue(d.renderScale in 0.55f..0.65f, "never native, was ${d.renderScale}")
        assertEquals(ReflectionMode.OFF, d.reflectionMode)
        assertEquals(false, d.postEffects)
        // Only HIGH opts into reflections/post; every preset caps scale.
        for (q in RenderQuality.entries) {
            val preset = GraphicsSettings.preset(q)
            assertTrue(preset.renderScale <= 0.6f, "$q scale ${preset.renderScale}")
            if (q != RenderQuality.HIGH) {
                assertEquals(ReflectionMode.OFF, preset.reflectionMode, "$q")
                assertEquals(false, preset.postEffects, "$q")
            }
        }
    }

    @Test
    fun `time trial and drift are solo regardless of opponentCount`() {
        for (mode in listOf(RaceMode.TIME_TRIAL, RaceMode.DRIFT)) {
            val engine = RaceEngine.create(
                RaceConfig(mode = mode, opponentCount = 7, countdownSeconds = 0f)
            )
            val snap = engine.snapshot()
            assertEquals(1, snap.cars.size, "$mode")
            assertEquals(mode, snap.mode)
        }
        val quick = RaceEngine.create(RaceConfig(opponentCount = 3, countdownSeconds = 0f))
        assertEquals(4, quick.snapshot().cars.size)
        assertEquals(RaceMode.QUICK_RACE, quick.snapshot().mode)
    }

    @Test
    fun `rain and dirt reduce grip and lengthen braking`() {
        fun lateralAfter(grip: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = Vec2(20f, 8f) // forward + lateral slide
            repeat(30) {
                CarPhysics.step(car, PlayerInput(throttle = 0.5f), 1f / 120f,
                    gripMultiplier = grip)
            }
            return kotlin.math.abs(car.lateralSpeed)
        }
        assertTrue(lateralAfter(Weather.RAIN.gripMultiplier) > lateralAfter(1f),
            "wet road should keep more slide")
        assertTrue(
            lateralAfter(Weather.RAIN.gripMultiplier * SurfaceType.DIRT.gripMultiplier) >
                lateralAfter(Weather.RAIN.gripMultiplier),
            "rain on dirt should slide most",
        )

        fun speedAfterBraking(grip: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = Vec2(40f, 0f)
            repeat(60) {
                CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f,
                    gripMultiplier = grip)
            }
            return car.forwardSpeed
        }
        assertTrue(speedAfterBraking(Weather.RAIN.gripMultiplier) > speedAfterBraking(1f),
            "wet braking should be longer")

        // Snapshot carries weather/surface for renderer and HUD.
        val engine = RaceEngine.create(
            RaceConfig(weather = Weather.RAIN, surface = SurfaceType.DIRT,
                countdownSeconds = 0f)
        )
        assertEquals(Weather.RAIN, engine.snapshot().weather)
        assertEquals(SurfaceType.DIRT, engine.snapshot().surface)
    }

    @Test
    fun `elimination knocks out last place on the timer until one remains`() {
        val engine = RaceEngine.create(
            RaceConfig(
                mode = RaceMode.ELIMINATION, opponentCount = 3, laps = 99,
                countdownSeconds = 0f, eliminationIntervalSeconds = 2f, seed = 11L,
            )
        )
        var eliminations = 0
        var sawCountdown = false
        // Up to 60 simulated seconds; player drives flat out.
        repeat(60 * 60) {
            engine.step(1f / 60f, PlayerInput(throttle = 1f))
            val snap = engine.snapshot()
            if (snap.nextEliminationInMs != null) sawCountdown = true
            eliminations += engine.drainEvents().count { it is RaceEvent.CarEliminated }
            if (snap.phase == RacePhase.FINISHED) return@repeat
        }
        val snap = engine.snapshot()
        assertTrue(sawCountdown, "HUD needs the knockout countdown")
        assertTrue(eliminations >= 1, "someone must be knocked out, was $eliminations")
        assertEquals(eliminations, snap.cars.count { it.eliminated })
        assertTrue(snap.aliveCount <= 3, "field shrinks, alive=${snap.aliveCount}")
        // Knocked-out cars rank behind every live car.
        val liveWorst = snap.cars.filter { !it.eliminated }.maxOfOrNull { it.positionInRace } ?: 0
        assertTrue(snap.cars.filter { it.eliminated }.all { it.positionInRace > liveWorst })
        // Deterministic: same seed/inputs knock out the same cars.
        fun runIds(): List<Int> {
            val e = RaceEngine.create(
                RaceConfig(
                    mode = RaceMode.ELIMINATION, opponentCount = 3, laps = 99,
                    countdownSeconds = 0f, eliminationIntervalSeconds = 2f, seed = 11L,
                )
            )
            val ids = mutableListOf<Int>()
            repeat(60 * 30) {
                e.step(1f / 60f, PlayerInput(throttle = 1f))
                ids += e.drainEvents().filterIsInstance<RaceEvent.CarEliminated>().map { it.carId }
            }
            return ids
        }
        assertEquals(runIds(), runIds())
    }

    @Test
    fun `drift mode scores slides and builds combo`() {
        val engine = RaceEngine.create(
            RaceConfig(
                mode = RaceMode.DRIFT, playerCar = CarCatalog.DRIFT,
                laps = 99, countdownSeconds = 0f,
            )
        )
        // Alternate full-lock handbrake slides for 40 simulated seconds.
        for (second in 0 until 40) {
            val steer = if (second % 4 < 2) 1f else -1f
            repeat(60) {
                engine.step(1f / 60f, PlayerInput(steer = steer, throttle = 1f, handbrake = true))
            }
        }
        val player = engine.snapshot().player
        assertTrue(player.driftScore > 0L, "slides must score, was ${player.driftScore}")
        assertTrue(player.driftCombo in 1f..5f, "combo capped, was ${player.driftCombo}")
    }

    @Test
    fun `daily challenge seed is stable per day and career points descend`() {
        assertEquals(
            DailyChallenge.seedFor(2026, 12, 21),
            DailyChallenge.seedFor(2026, 12, 21),
        )
        assertTrue(DailyChallenge.seedFor(2026, 12, 21) != DailyChallenge.seedFor(2026, 12, 22))
        val config = DailyChallenge.configFor(2026, 12, 21)
        assertEquals(RaceMode.DAILY_CHALLENGE, config.mode)
        assertEquals(DailyChallenge.seedFor(2026, 12, 21), config.seed)
        assertEquals(25, CareerPoints.forPosition(1))
        assertTrue(CareerPoints.forPosition(1) > CareerPoints.forPosition(2))
        assertTrue(CareerPoints.forPosition(10) > CareerPoints.forPosition(11))
        assertEquals(0, CareerPoints.forPosition(0))
    }
}
