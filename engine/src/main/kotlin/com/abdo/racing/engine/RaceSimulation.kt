package com.abdo.racing.engine

import kotlin.math.abs
import kotlin.random.Random

/**
 * Full race simulation: grid start, countdown, fixed-step physics, AI,
 * lap/sector validation, live ranking, lap timing, finish detection.
 *
 * Deterministic for a given [RaceConfig.seed] and input sequence: physics
 * always advances in [FIXED_DT] slices regardless of frame rate.
 */
class RaceSimulation(private val config: RaceConfig) : RaceEngine {

    companion object {
        const val FIXED_DT = 1f / 120f
        private const val MAX_FRAME_DT = 0.1f // tab-switch / hitch guard
    }

    private class Racer(
        val id: Int,
        val isPlayer: Boolean,
        val body: CarBody,
        val ai: AiDriver?,
    ) {
        var nearest: Track.Nearest? = null
        var lap = 1
        var nextSector = 1
        var totalProgress = 0f       // meters, grows across laps (ranking)
        var lastProgress = 0f
        var lapStartMs = 0L
        var bestLapMs: Long? = null
        var lastLapMs: Long? = null
        var finished = false
        var finishMs = 0L
        var finishPosition = 0
        var wrongWayWarned = false
    }

    private val track = Track(config.track)
    private val camera = RaceCamera()
    private val events = mutableListOf<RaceEvent>()
    private var racers: List<Racer> = emptyList()
    private var phase = RacePhase.COUNTDOWN
    private var countdownLeft = config.countdownSeconds
    private var lastCountdownTick = Int.MAX_VALUE
    private var raceTimeMs = 0L
    private var accumulator = 0f
    private var finishCounter = 0

    init { reset() }

    override fun restart() = reset()

    /** Combined weather x surface grip fed to physics and AI. */
    private val gripMultiplier =
        config.weather.gripMultiplier * config.surface.gripMultiplier

    private fun reset() {
        val random = Random(config.seed)
        // Mode rules (graceful until each mode's full rules land):
        // TIME_TRIAL is solo by definition; DRIFT runs solo scoring laps;
        // QUICK_RACE / CAREER / ELIMINATION / DAILY_CHALLENGE race the field
        // (elimination timers and career/daily scoring live in ui/ for now,
        // DAILY_CHALLENGE determinism comes from config.seed).
        val opponents = when (config.mode) {
            RaceMode.TIME_TRIAL, RaceMode.DRIFT -> 0
            else -> config.opponentCount.coerceAtLeast(0)
        }
        val total = 1 + opponents
        // Player starts mid-grid so there is someone to chase and someone behind.
        val playerSlot = (total / 2).coerceAtLeast(0)
        racers = (0 until total).map { slot ->
            val isPlayer = slot == playerSlot
            val spec = if (isPlayer) config.playerCar
                else CarCatalog.ALL[random.nextInt(CarCatalog.ALL.size)]
            val body = CarBody(spec)
            val (pos, heading) = track.gridSlot(slot)
            body.position = pos
            body.heading = heading
            val ai = if (isPlayer) null else AiDriver(
                skill = clamp(config.aiSkill + (random.nextFloat() - 0.5f) * 0.18f, 0.05f, 1f),
                laneOffset = (random.nextFloat() - 0.5f) * track.halfWidth * 0.9f,
                aggression = random.nextFloat(),
                random = random,
            )
            Racer(slot, isPlayer, body, ai).also {
                it.nearest = track.nearest(pos)
                it.lastProgress = it.nearest!!.progress
                it.totalProgress = it.nearest!!.progress - track.length // grid is behind the line
            }
        }
        phase = RacePhase.COUNTDOWN
        countdownLeft = config.countdownSeconds
        lastCountdownTick = Int.MAX_VALUE
        raceTimeMs = 0L
        accumulator = 0f
        finishCounter = 0
        events.clear()
        camera.reset(player().body)
    }

    private fun player(): Racer = racers.first { it.isPlayer }

    override fun step(frameDtSeconds: Float, playerInput: PlayerInput) {
        accumulator += frameDtSeconds.coerceIn(0f, MAX_FRAME_DT)
        while (accumulator >= FIXED_DT) {
            fixedStep(FIXED_DT, playerInput)
            accumulator -= FIXED_DT
        }
    }

    private fun fixedStep(dt: Float, playerInput: PlayerInput) {
        when (phase) {
            RacePhase.COUNTDOWN -> {
                countdownLeft -= dt
                val tick = kotlin.math.ceil(countdownLeft).toInt()
                if (tick in 1..3 && tick != lastCountdownTick) {
                    lastCountdownTick = tick
                    events += RaceEvent.CountdownTick(tick)
                }
                if (countdownLeft <= 0f) {
                    phase = RacePhase.RACING
                    racers.forEach { it.lapStartMs = 0L }
                    events += RaceEvent.GreenLight
                }
                return // cars held on the grid
            }
            RacePhase.RACING, RacePhase.FINISHED -> Unit
        }

        raceTimeMs += (dt * 1000f).toLong().coerceAtLeast(1L)
        val playerTotal = player().totalProgress
        val bodies = racers.map { it.body }

        for (racer in racers) {
            val input = when {
                racer.finished -> PlayerInput(throttle = 0.35f) // cool-down lap cruise
                racer.isPlayer -> playerInput
                else -> racer.ai!!.drive(
                    racer.body, racer.nearest!!, track, bodies,
                    playerTotal, racer.totalProgress, dt, gripMultiplier,
                )
            }
            CarPhysics.step(
                racer.body, input, dt,
                gripMultiplier = gripMultiplier,
                dragMultiplier = config.surface.dragMultiplier,
            )
        }

        // Track interaction + progress.
        for (racer in racers) {
            val nearest = track.nearest(racer.body.position, racer.nearest?.segmentIndex ?: -1)
            racer.nearest = nearest
            racer.body.offTrack = abs(nearest.lateral) > track.halfWidth
            Collision.resolveWall(racer.body, nearest, track.halfWidth)?.let { hit ->
                events += RaceEvent.Collision(racer.id, hit.impactSpeed, withWall = true)
            }
            updateProgress(racer, nearest)
        }

        for (hit in Collision.resolveCars(bodies)) {
            events += RaceEvent.Collision(hit.aId, hit.impactSpeed, withWall = false)
            events += RaceEvent.Collision(hit.bId, hit.impactSpeed, withWall = false)
        }

        if (phase == RacePhase.RACING && player().finished) {
            phase = RacePhase.FINISHED
        }
    }

    private fun updateProgress(racer: Racer, nearest: Track.Nearest) {
        // Unwrap progress across the start line.
        var delta = nearest.progress - racer.lastProgress
        if (delta < -track.length / 2f) delta += track.length
        if (delta > track.length / 2f) delta -= track.length
        racer.totalProgress += delta
        racer.lastProgress = nearest.progress

        if (racer.isPlayer && phase == RacePhase.RACING) {
            val facing = racer.body.forward.dot(nearest.tangent)
            if (facing < -0.4f && abs(racer.body.forwardSpeed) > 4f && !racer.wrongWayWarned) {
                racer.wrongWayWarned = true
                events += RaceEvent.PlayerWrongWay
            } else if (facing > 0.2f) {
                racer.wrongWayWarned = false
            }
        }

        if (racer.finished) return

        // Sector validation prevents shortcut laps.
        val sector = track.sectorOf(nearest.progress)
        if (sector == racer.nextSector) {
            racer.nextSector = (racer.nextSector + 1) % track.sectorCount
            if (racer.nextSector == 1) {
                // Crossed start/finish with all sectors visited.
                completeLap(racer)
            }
        }
    }

    private fun completeLap(racer: Racer) {
        val lapMs = raceTimeMs - racer.lapStartMs
        racer.lapStartMs = raceTimeMs
        if (racer.lap >= 1 && lapMs > 5_000L) {
            racer.lastLapMs = lapMs
            val isBest = racer.bestLapMs == null || lapMs < racer.bestLapMs!!
            if (isBest) racer.bestLapMs = lapMs
            events += RaceEvent.LapCompleted(racer.id, racer.lap, lapMs, isBest)
        }
        if (racer.lap >= config.laps) {
            racer.finished = true
            racer.finishMs = raceTimeMs
            racer.finishPosition = ++finishCounter
            events += RaceEvent.CarFinished(racer.id, racer.finishPosition, raceTimeMs)
        } else {
            racer.lap += 1
        }
    }

    private fun rankings(): Map<Int, Int> {
        val sorted = racers.sortedWith(
            compareByDescending<Racer> { it.finished }
                .thenBy { if (it.finished) it.finishPosition else Int.MAX_VALUE }
                .thenByDescending { it.totalProgress }
        )
        return sorted.mapIndexed { index, racer -> racer.id to index + 1 }.toMap()
    }

    override fun snapshot(): RaceSnapshot {
        val ranks = rankings()
        return RaceSnapshot(
            phase = phase,
            countdownLeft = countdownLeft.coerceAtLeast(0f),
            raceTimeMs = raceTimeMs,
            cars = racers.map { racer ->
                CarSnapshot(
                    id = racer.id,
                    isPlayer = racer.isPlayer,
                    specId = racer.body.spec.id,
                    position = racer.body.position,
                    heading = racer.body.heading,
                    velocity = racer.body.velocity,
                    forwardSpeed = racer.body.forwardSpeed,
                    drifting = racer.body.drifting,
                    offTrack = racer.body.offTrack,
                    nitroActive = racer.body.nitroActive,
                    nitroTank = racer.body.nitroTank,
                    lap = racer.lap.coerceAtMost(config.laps),
                    positionInRace = ranks.getValue(racer.id),
                    finished = racer.finished,
                    bestLapMs = racer.bestLapMs,
                    lastLapMs = racer.lastLapMs,
                )
            },
            camera = camera.update(player().body, FIXED_DT),
            trackCenterline = track.centerline,
            roadHalfWidth = track.halfWidth,
            totalLaps = config.laps,
            mode = config.mode,
            weather = config.weather,
            surface = config.surface,
        )
    }

    override fun drainEvents(): List<RaceEvent> {
        val out = events.toList()
        events.clear()
        return out
    }
}
