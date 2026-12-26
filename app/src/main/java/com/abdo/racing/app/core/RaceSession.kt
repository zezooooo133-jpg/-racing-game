package com.abdo.racing.app.core

import com.abdo.racing.app.data.GameMode
import com.abdo.racing.app.data.GameModeId
import com.abdo.racing.engine.PlayerInput
import com.abdo.racing.engine.RaceConfig
import com.abdo.racing.engine.RaceEvent
import com.abdo.racing.engine.RacePhase
import com.abdo.racing.engine.RaceSnapshot
import kotlin.math.abs

/** What the engine reported when the player crossed the line. */
data class RaceOutcome(
    val trackId: String,
    val modeId: GameModeId,
    val carId: String,
    val position: Int,
    val totalRacers: Int,
    val totalLaps: Int,
    val totalMs: Long,
    val bestLapMs: Long,
    val lapTimesMs: List<Long>,
    val topSpeedKph: Float,
    val finished: Boolean,
    /** DRIFT mode's banked score; also tracked in other modes, paid only in
     *  DRIFT (the engine's own reward table decides). */
    val driftScore: Long = 0L,
)

/**
 * One race, in progress. Holds the runner, collects lap times from the engine's
 * own events (not from UI timing) and produces the outcome the result screen
 * and the progression layer work from.
 */
class RaceSession(
    val config: RaceConfig,
    val trackId: String,
    val mode: GameMode,
    val carId: String,
    private val runner: RaceRunner,
) {
    private val lapTimes = mutableListOf<Long>()
    private var topSpeedKph = 0f

    /** Chase / far / hood, when the runner has a camera at all. */
    fun setCameraMode(mode: com.abdo.racing.engine.CameraMode) = runner.setCameraMode(mode)
    fun cameraMode(): com.abdo.racing.engine.CameraMode = runner.cameraMode()

    var snapshot: RaceSnapshot = runner.snapshot()
        private set

    var outcome: RaceOutcome? = null
        private set

    /** Events drained in the last [advance] call, for haptics and banners. */
    var lastEvents: List<RaceEvent> = emptyList()
        private set

    val playerId: Int get() = snapshot.player.id

    fun advance(dtSeconds: Float, input: PlayerInput) {
        runner.step(dtSeconds, input)
        snapshot = runner.snapshot()
        val player = snapshot.player
        val speed = abs(player.forwardSpeed) * 3.6f
        if (speed > topSpeedKph) topSpeedKph = speed

        val events = runner.drainEvents()
        lastEvents = events
        for (event in events) {
            when (event) {
                is RaceEvent.LapCompleted ->
                    if (event.carId == player.id && event.lapMs > 5_000L) lapTimes += event.lapMs

                is RaceEvent.CarFinished ->
                    if (event.carId == player.id) {
                        buildOutcome(event.positionInRace, event.totalMs, finished = true)
                    }

                else -> Unit
            }
        }

        if (outcome == null && snapshot.phase == RacePhase.FINISHED) {
            buildOutcome(player.positionInRace, snapshot.raceTimeMs, finished = true)
        }
    }

    private fun buildOutcome(position: Int, totalMs: Long, finished: Boolean) {
        if (outcome != null) return
        val player = snapshot.player
        val laps = if (lapTimes.isNotEmpty()) lapTimes.toList() else listOfNotNull(player.lastLapMs)
        outcome = RaceOutcome(
            trackId = trackId,
            modeId = mode.id,
            carId = carId,
            position = position,
            totalRacers = snapshot.cars.size,
            totalLaps = snapshot.totalLaps,
            totalMs = totalMs,
            bestLapMs = player.bestLapMs ?: laps.minOrNull() ?: 0L,
            lapTimesMs = laps,
            topSpeedKph = topSpeedKph,
            finished = finished,
            driftScore = player.driftScore,
        )
    }

    fun restart() {
        runner.restart()
        lapTimes.clear()
        topSpeedKph = 0f
        outcome = null
        lastEvents = emptyList()
        snapshot = runner.snapshot()
    }
}
