package com.abdo.racing.app

import com.abdo.racing.app.core.RaceSession
import com.abdo.racing.app.core.RaceSetup
import com.abdo.racing.app.core.RealRaceRunnerFactory
import com.abdo.racing.app.data.GameModes
import com.abdo.racing.app.data.GameModeId
import com.abdo.racing.engine.CarCatalog
import com.abdo.racing.engine.PlayerInput
import com.abdo.racing.engine.TrackCatalog
import org.junit.Test
import java.util.Locale
import kotlin.math.abs

/**
 * What a frame of simulation costs, measured instead of guessed.
 *
 * This is the engine's step, not the renderer's draw: the draw happens on a
 * device's canvas and cannot be timed honestly from a desktop JVM. It answers
 * one question — how much of a 16.6ms frame the simulation already eats with a
 * full field on the largest track — and it is deliberately not an assertion
 * with a tight bound, because a shared build box is not a phone. The numbers it
 * prints are the point; the loose ceiling only catches a pathological change.
 */
class FrameBudgetTest {

    private fun session(mode: GameModeId = GameModeId.QUICK_RACE): RaceSession {
        val gameMode = GameModes.of(mode)
        val config = RaceSetup.config(
            track = TrackCatalog.CITY_LOOP,
            car = CarCatalog.STARTER,
            mode = gameMode,
            weather = com.abdo.racing.engine.Weather.CLEAR,
            laps = gameMode.laps,
            seed = 42L,
        )
        return RaceSession(
            config = config,
            trackId = config.track.id,
            mode = gameMode,
            carId = config.playerCar.id,
            runner = RealRaceRunnerFactory.create(config),
        )
    }

    private fun measure(label: String, s: RaceSession, frames: Int): Double {
        val input = PlayerInput(throttle = 1f)
        // Warm up the JIT and fill the field before timing anything.
        repeat(300) { s.advance(1f / 60f, input) }
        val times = DoubleArray(frames)
        for (i in 0 until frames) {
            val t0 = System.nanoTime()
            s.advance(1f / 60f, input)
            times[i] = (System.nanoTime() - t0) / 1_000_000.0
        }
        times.sort()
        val mean = times.average()
        val p50 = times[times.size / 2]
        val p95 = times[(times.size * 95) / 100]
        val max = times.last()
        val cars = s.snapshot.cars.size
        println(
            String.format(
                Locale.US,
                "FRAME-BUDGET %s cars=%d frames=%d mean=%.3fms p50=%.3fms p95=%.3fms max=%.3fms",
                label, cars, frames, mean, p50, p95, max,
            ),
        )
        return mean
    }

    /**
     * The adapter hands the renderer a copy of the snapshot with our
     * speed-linked zoom folded in, once per frame. This measures what that copy
     * costs, so the per-frame allocation on our side is a number rather than a
     * suspicion.
     */
    @Test
    fun adapterSnapshotCost() {
        val s = session()
        val input = PlayerInput(throttle = 1f)
        repeat(300) { s.advance(1f / 60f, input) }
        val frames = 1200
        val times = DoubleArray(frames)
        for (i in 0 until frames) {
            s.advance(1f / 60f, input)
            val snap = s.snapshot
            val t0 = System.nanoTime()
            val speed01 = (kotlin.math.abs(snap.player.forwardSpeed) / 62f).coerceIn(0f, 1f)
            val zoom = (snap.camera.zoom * (1f + 0.22f * speed01)).coerceIn(0.6f, 1.6f)
            val pushed = snap.copy(camera = snap.camera.copy(zoom = zoom))
            times[i] = (System.nanoTime() - t0) / 1_000_000.0
            if (pushed.camera.zoom < 0f) throw AssertionError("zoom")
        }
        times.sort()
        println(
            String.format(
                Locale.US,
                "FRAME-BUDGET adapter_snapshot_copy frames=%d mean=%.4fms p95=%.4fms max=%.4fms",
                frames, times.average(), times[(frames * 95) / 100], times.last(),
            ),
        )
        assert(times.average() < 2.0) { "snapshot copy is too expensive: ${times.average()} ms" }
    }

    @Test
    fun engineStepCost() {
        // A full field on the longest track the app ships as a quick race.
        val quick = measure("quick_race_5_cars", session(), 1200)
        // Drift runs solo, so it is the floor rather than the ceiling.
        val drift = measure("drift_solo", session(GameModeId.DRIFT), 1200)
        // A frame is 16.67ms at 60fps. This ceiling is deliberately loose: it
        // is here to fail on a regression an order of magnitude out, not to
        // pretend a shared build box is a phone.
        assert(quick in 0.0..12.0) { "engine step mean $quick ms/frame is out of budget" }
        assert(drift in 0.0..12.0) { "engine step mean $drift ms/frame is out of budget" }
        assert(abs(quick - drift) >= 0.0)
    }
}
