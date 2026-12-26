package com.abdo.racing.app.core

import com.abdo.racing.engine.CarSnapshot
import com.abdo.racing.engine.CameraSnapshot
import com.abdo.racing.engine.PlayerInput
import com.abdo.racing.engine.CameraMode
import com.abdo.racing.engine.RaceConfig
import com.abdo.racing.engine.RaceEngine
import com.abdo.racing.engine.RaceEvent
import com.abdo.racing.engine.RacePhase
import com.abdo.racing.engine.RaceSnapshot
import com.abdo.racing.engine.Track
import com.abdo.racing.engine.TrackElementKind
import com.abdo.racing.engine.TrackElementSnapshot
import com.abdo.racing.engine.TrackSpec
import com.abdo.racing.engine.Vec2

/**
 * The only door between the UI and a race simulation.
 *
 * The real implementation wraps the engine's [RaceEngine]. A scripted
 * implementation produces the same [RaceSnapshot] shapes without simulating
 * anything, which is what screenshots and UI tests run on. Nothing above this
 * interface knows which one it has.
 */
interface RaceRunner {
    fun step(dtSeconds: Float, input: PlayerInput)
    fun snapshot(): RaceSnapshot
    fun drainEvents(): List<RaceEvent>
    fun restart()

    /** Camera selection where the runner supports it; a scripted runner has no
     *  camera of its own and quietly keeps the default. */
    fun setCameraMode(mode: CameraMode) {}
    fun cameraMode(): CameraMode = CameraMode.CHASE
}

fun interface RaceRunnerFactory {
    fun create(config: RaceConfig): RaceRunner
}

/** Real engine behind the seam. */
class EngineRaceRunner(config: RaceConfig) : RaceRunner {
    private val engine: RaceEngine = RaceEngine.create(config)

    /**
     * CHASE and CHASE_FAR only. HOOD is refused rather than passed through: the
     * renderer draws the road and its lane markings from a chase distance, so
     * from a camera on the bonnet the road never lands under the car and the
     * markings float off the surface. A broken view a player can pick is worse
     * than one that is not there. `docs/UI-INTEGRATION.md` ("Camera modes")
     * records the evidence and what the renderer needs to change.
     */
    override fun setCameraMode(mode: CameraMode) =
        engine.setCameraMode(if (mode == CameraMode.HOOD) CameraMode.CHASE else mode)
    override fun cameraMode(): CameraMode = engine.cameraMode()

    override fun step(dtSeconds: Float, input: PlayerInput) = engine.step(dtSeconds, input)
    override fun snapshot(): RaceSnapshot = engine.snapshot()
    override fun drainEvents(): List<RaceEvent> = engine.drainEvents()
    override fun restart() = engine.restart()
}

object RealRaceRunnerFactory : RaceRunnerFactory {
    override fun create(config: RaceConfig): RaceRunner = EngineRaceRunner(config)
}

/**
 * Scripted runner: no physics, no timing, just a plausible frame (or a short
 * loop of frames) on the same contract. Used by the screenshot harness and by
 * UI tests so they never depend on simulation output.
 */
class ScriptedRaceRunner(
    private val trackSpec: TrackSpec,
    private val playerSpecId: String,
    private val phase: RacePhase = RacePhase.RACING,
    private val countdownLeft: Float = 0f,
    private val raceTimeMs: Long = 72_400L,
    private val playerLap: Int = 2,
    private val totalLaps: Int = 3,
    private val playerPosition: Int = 2,
    private val opponentCount: Int = 4,
    private val playerSpeedMps: Float = 44f,
    private val animate: Boolean = false,
) : RaceRunner {

    private val track = Track(trackSpec)
    private val centerline = track.centerline
    private var travelled = track.length * 0.28f

    override fun step(dtSeconds: Float, input: PlayerInput) {
        if (animate) travelled = (travelled + playerSpeedMps * dtSeconds) % track.length
    }

    override fun restart() {
        travelled = track.length * 0.28f
    }

    override fun drainEvents(): List<RaceEvent> = emptyList()

    /** Three elements on the road ahead of the player, at fixed offsets. */
    private fun elements(): List<TrackElementSnapshot> {
        fun at(along: Float, lateral: Float): Pair<Vec2, Float> {
            val (p, tangent) = track.pointAt((travelled + along) % track.length)
            val len = kotlin.math.hypot(tangent.x, tangent.y).coerceAtLeast(1e-4f)
            val nx = -tangent.y / len
            val ny = tangent.x / len
            return Vec2(p.x + nx * lateral, p.y + ny * lateral) to
                kotlin.math.atan2(tangent.y, tangent.x)
        }
        // Opponents sit at +12, +38, +64 ... so the elements go between those
        // slots: a pad hidden under a car is the same bug as no pad at all.
        val (padPos, padHeading) = at(46f, -2.5f)
        val (canPos, canHeading) = at(58f, 3.5f)
        val (barrelPos, barrelHeading) = at(20f, -4.5f)
        return listOf(
            TrackElementSnapshot(1, TrackElementKind.BOOST_PAD, padPos, padHeading, 2.6f, true),
            TrackElementSnapshot(2, TrackElementKind.NITRO_PICKUP, canPos, canHeading, 1.6f, true),
            TrackElementSnapshot(3, TrackElementKind.EXPLOSIVE_BARREL, barrelPos, barrelHeading, 1.4f, true),
        )
    }

    override fun snapshot(): RaceSnapshot {
        val countingDown = phase == RacePhase.COUNTDOWN
        val cars = ArrayList<CarSnapshot>(opponentCount + 1)
        var slot = 0
        // Opponents spread around the lap, the player slotted into the order.
        val total = opponentCount + 1
        for (i in 0 until total) {
            val isPlayer = i == playerPosition - 1
            val progress = if (isPlayer) travelled else (travelled + (i - playerPosition + 1) * 26f + 12f)
            val (pos, tangent) = track.pointAt(progress)
            val heading = kotlin.math.atan2(tangent.y, tangent.x)
            val speed = if (isPlayer) playerSpeedMps else playerSpeedMps * 0.94f
            cars += CarSnapshot(
                id = slot,
                isPlayer = isPlayer,
                specId = if (isPlayer) playerSpecId else com.abdo.racing.app.data.CarMetaCatalog.all[(slot % 4)].specId,
                position = pos,
                heading = heading,
                velocity = Vec2(kotlin.math.cos(heading) * speed, kotlin.math.sin(heading) * speed),
                forwardSpeed = speed,
                drifting = !isPlayer && i == 2,
                offTrack = false,
                nitroActive = false,
                nitroTank = 0.62f,
                lap = if (isPlayer) playerLap else playerLap,
                positionInRace = i + 1,
                finished = phase == RacePhase.FINISHED,
                bestLapMs = if (countingDown) null else 71_240L,
                lastLapMs = 73_910L,
            )
            slot++
        }
        val player = cars.first { it.isPlayer }
        return RaceSnapshot(
            phase = phase,
            countdownLeft = countdownLeft,
            raceTimeMs = if (countingDown) 0L else raceTimeMs,
            cars = cars,
            // Behind the car, along its own heading. A constant world offset
            // put the camera in front of the car whenever the car pointed +y,
            // which left the player behind the camera plane and out of frame.
            camera = CameraSnapshot(
                position = player.position - Vec2(
                    kotlin.math.cos(player.heading) * 12f,
                    kotlin.math.sin(player.heading) * 12f,
                ),
                heading = player.heading,
                zoom = 0.86f,
            ),
            trackCenterline = centerline,
            roadHalfWidth = trackSpec.roadHalfWidth,
            totalLaps = totalLaps,
            // A real race has pads, canisters and barrels; the fixture has to
            // as well, or the screenshots show a track the player never gets.
            trackElements = elements(),
        )
    }
}
