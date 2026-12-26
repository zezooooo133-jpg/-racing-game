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
        /** Race progress frozen at the finish (cool-down cruise keeps
         *  adding totalProgress; gaps/laps-down must not follow it). */
        var finishProgress = 0f
        // Blue flag state: a car (nearly) a lap ahead closing from
        // behind. announced id stops the event repeating every step.
        var blueFlag = false
        var blueFlagLappingId: Int? = null
        var blueFlagAnnouncedId: Int? = null
        // Yellow flag state: hazard car ahead on the road, plus
        // whether this car is itself the hazard (stopped/spinning/
        // wrong-way, sustained 0.5s after the launch grace).
        var yellowFlag = false
        var yellowHazardId: Int? = null
        var yellowAnnouncedId: Int? = null
        var hazard = false
        var hazardSinceMs = -1L
        var wrongWayWarned = false
        var wrongWay = false
        var eliminated = false
        var eliminationPosition = 0
        var driftScore = 0.0
        var driftCombo = 1f
        var driftGraceLeft = 0f // seconds of combo grace after a slide ends
        var lastBoostPadMs = Long.MIN_VALUE / 2
        var boostFlameUntilMs = 0L
        var damage = 0f // visual only, 0..1
        // Timing sectors S1/S2/S3: thirds of lap progress from the start
        // line (lapBaseProgress), independent of the 8 validation sectors.
        var timingSector = 1
        var sectorStartMs = 0L
        var lapBaseProgress = 0f
        var lastSectorMs: Long? = null
        var lastSectorDeltaMs: Long? = null
        val bestSectorMs = arrayOfNulls<Long>(3)
        var startQuality = StartQuality.NONE
        /** AI rev target held through the countdown (player revs live). */
        var launchRevTarget = 0.7f
        // Race-director style scoring (player only; AI stays 0).
        var styleScore = 0L
        var overtakes = 0
        var nearMisses = 0
        // Race telemetry (results screen + lifetime stats): frozen
        // once finished/eliminated, zero through the countdown.
        var topSpeed = 0f
        var distanceMeters = 0f
        var collisionCount = 0
        var lastCollisionCountMs = Long.MIN_VALUE / 2
        var nitroSeconds = 0f
        var offTrackSeconds = 0f
        // Tire-wear thresholds already announced (50% / 80%), so
        // RaceEvent.TireWorn fires once per car per threshold.
        var tireWornAnnounced = 0
        // Driving-assist intervention this step (player only), for
        // the snapshot HUD cue; cleared whenever assist stands down.
        var assistBraking = false
        var assistSteer = 0f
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
    private var nextEliminationAtMs = Long.MAX_VALUE
    private var elements: List<TrackElement> = emptyList()
    private var paused = false
    // Dynamic weather: current sky, road wetness following it gradually,
    // and the seeded next flip (Long.MAX_VALUE = fixed weather).
    private var currentWeather = config.weather
    private var wetness01 = if (config.weather == Weather.RAIN) 1f else 0f
    private var nextWeatherChangeAtMs = Long.MAX_VALUE
    private var weatherRandom = Random(config.seed)
    // Replay recording: one packed quantized input per fixed step.
    private val recordedSteps = mutableListOf<Int>()
    private var pendingResetRecord = false
    // Race director: fastest lap holder, per-opponent progress gaps for
    // overtake crossing detection, award cooldowns, settled position.
    private var fastestLapMs: Long? = null
    private var fastestLapCarId: Int? = null
    private val prevGapByOpponent = mutableMapOf<Int, Float>()
    private val lastStyleAwardMs = mutableMapOf<Int, Long>()
    private var announcedPosition = 0
    private var pendingPosition = 0
    private var pendingSinceMs = 0L

    init { reset() }

    override fun restart() = reset()

    override fun setPaused(paused: Boolean) {
        this.paused = paused
        if (paused) accumulator = 0f // resume must not replay held frame time
    }

    override fun isPaused(): Boolean = paused

    override fun setCameraMode(mode: CameraMode) { camera.mode = mode }
    override fun cameraMode(): CameraMode = camera.mode
    override fun cycleCameraMode(): CameraMode {
        camera.mode = when (camera.mode) {
            CameraMode.CHASE -> CameraMode.CHASE_FAR
            CameraMode.CHASE_FAR -> CameraMode.HOOD
            CameraMode.HOOD -> CameraMode.CHASE
        }
        return camera.mode
    }

    override fun resetPlayerToTrack() {
        val p = player()
        if (phase != RacePhase.RACING || p.finished || p.eliminated) return
        // Back to the centerline at the last known progress (never the
        // geometric nearest point, so cutting across cannot gain ground),
        // facing the driving direction and stopped: the time lost is the
        // penalty, sectors/lap state are untouched.
        val (point, tangent) = track.pointAt(p.lastProgress)
        p.body.position = point
        p.body.heading = tangent.angle()
        p.body.velocity = Vec2.ZERO
        p.body.nitroActive = false
        p.body.drifting = false
        p.body.offTrack = false
        p.body.slipstream01 = 0f
        p.body.spinRate = 0f
        p.body.brakeLight01 = 0f
        p.body.reverseLight = false
        // Feel state settles with the car: no leftover pedal/steer
        // inertia, body lean or g-load on the reset pose.
        p.body.throttleApplied = 0f
        p.body.brakeApplied = 0f
        p.body.steerApplied = 0f
        p.body.bodyRoll = 0f; p.body.bodyRollVel = 0f
        p.body.bodyPitch = 0f; p.body.bodyPitchVel = 0f
        p.body.wheelSteer = 0f
        p.body.longitudinalAccel = 0f
        p.body.lateralAccel = 0f
        p.wrongWay = false
        p.wrongWayWarned = false
        p.nearest = track.nearest(point)
        camera.reset(p.body)
        pendingResetRecord = true // replay applies it before the next step
        events += RaceEvent.PlayerResetToTrack
    }

    override fun replay(): RaceReplay? =
        if (config.recordReplay)
            RaceReplay.fromConfig(config, recordedSteps.toList(),
                trailingReset = pendingResetRecord)
        else null

    /** Grade each car's held revs at the green light and arm its launch
     *  window. Sweet zone 0.62..0.82 = PERFECT (+35% accel, 1.2s), the
     *  shoulders GOOD (+15%, 0.9s); floored = wheelspin, idle = bogged
     *  (both POOR, weaker accel briefly). A countdown under 0.5s is a
     *  preview/test start and is not graded. */
    private fun gradeLaunches() {
        if (config.countdownSeconds < 0.5f) return
        for (racer in racers) {
            val rev = racer.body.engineRpm01
            val (quality, mul, seconds) = when {
                rev in 0.62f..0.82f -> Triple(StartQuality.PERFECT, 1.35f, 1.2f)
                rev in 0.45f..0.92f -> Triple(StartQuality.GOOD, 1.15f, 0.9f)
                rev > 0.92f -> Triple(StartQuality.POOR, 0.55f, 0.9f)
                else -> Triple(StartQuality.POOR, 0.75f, 0.7f)
            }
            racer.startQuality = quality
            racer.body.launchAccelMul = mul
            racer.body.launchTimer = seconds
            events += RaceEvent.RaceStart(racer.id, quality)
        }
    }

    /** Combined wetness x surface grip fed to physics and AI. Wetness
     *  interpolates dry <-> full rain grip, so a shower costs grip as
     *  the road soaks and hands it back slowly as it dries. Fixed
     *  weather pins wetness at 0/1, i.e. the old static multiplier. */
    private val gripMultiplier: Float
        get() = (1f - wetness01 * (1f - Weather.RAIN.gripMultiplier)) *
            config.surface.gripMultiplier

    /** Next dynamic-weather flip: mean interval with seeded ±35% jitter. */
    private fun scheduleWeatherChange(fromMs: Long) {
        if (!config.dynamicWeather) {
            nextWeatherChangeAtMs = Long.MAX_VALUE
            return
        }
        val mean = config.weatherChangeSeconds.coerceAtLeast(15f)
        val seconds = mean * (0.65f + weatherRandom.nextFloat() * 0.7f)
        nextWeatherChangeAtMs = fromMs + (seconds * 1000f).toLong()
    }

    /**
     * Dynamic weather step: flip the sky on schedule (RACING only, so
     * no post-race banners) and walk wetness toward soaked/dry —
     * soaking in ~20s, drying in ~40s. Grip, AI corner speeds and fog
     * all read wetness, so the whole field feels the same surface.
     */
    private fun updateWeather(dt: Float) {
        if (phase == RacePhase.RACING && raceTimeMs >= nextWeatherChangeAtMs) {
            currentWeather = if (currentWeather == Weather.RAIN)
                Weather.CLEAR else Weather.RAIN
            events += RaceEvent.WeatherChanged(currentWeather)
            scheduleWeatherChange(raceTimeMs)
        }
        val target = if (currentWeather == Weather.RAIN) 1f else 0f
        val rate = if (target > wetness01) 0.05f else 0.025f
        wetness01 += clamp(target - wetness01, -rate * dt, rate * dt)
    }

    private fun reset() {
        val random = Random(config.seed)
        // Mode rules: TIME_TRIAL is solo by definition; DRIFT runs solo
        // scoring laps; QUICK_RACE / CAREER / ELIMINATION / DAILY_CHALLENGE
        // race the field. ELIMINATION knocks out last place on a timer
        // (see updateElimination); career points / daily seed are pure
        // helpers in ModeRules.kt shared with ui/.
        val opponents = when (config.mode) {
            RaceMode.TIME_TRIAL, RaceMode.DRIFT -> 0
            else -> config.opponentCount.coerceAtLeast(0)
        }
        val total = 1 + opponents
        // Player starts mid-grid so there is someone to chase and someone behind.
        val playerSlot = (total / 2).coerceAtLeast(0)
        // Personalities rotate deterministically from the seed so every
        // field mixes clean/aggressive/reckless drivers.
        val personalityRotation = random.nextInt(AiPersonality.entries.size)
        var opponentIndex = 0
        racers = (0 until total).map { slot ->
            val isPlayer = slot == playerSlot
            val spec = if (isPlayer) config.playerCar
                else CarCatalog.ALL[random.nextInt(CarCatalog.ALL.size)]
            val body = CarBody(spec)
            val (pos, heading) = track.gridSlot(slot)
            body.position = pos
            body.heading = heading
            val ai = if (isPlayer) null else AiDriver(
                skill = clamp(config.effectiveAiSkill +
                    (random.nextFloat() - 0.5f) * 0.18f, 0.05f, 1f),
                laneOffset = (random.nextFloat() - 0.5f) * track.halfWidth * 0.9f,
                personality = AiPersonality.entries[
                    (personalityRotation + opponentIndex++) % AiPersonality.entries.size],
                random = random,
                rubberBandStrength = config.rubberBandStrength,
                mistakeScale = config.mistakeScale,
            )
            Racer(slot, isPlayer, body, ai).also {
                it.nearest = track.nearest(pos)
                it.lastProgress = it.nearest!!.progress
                it.totalProgress = it.nearest!!.progress - track.length // grid is behind the line
            }
        }
        phase = RacePhase.COUNTDOWN
        paused = false
        countdownLeft = config.countdownSeconds
        lastCountdownTick = Int.MAX_VALUE
        raceTimeMs = 0L
        accumulator = 0f
        finishCounter = 0
        nextEliminationAtMs =
            (config.eliminationIntervalSeconds.coerceAtLeast(1f) * 1000f).toLong()
        // AI launch revs: skill centres them in the sweet zone, reckless
        // drivers over-rev toward wheelspin, clean ones play safe.
        for (racer in racers) {
            val ai = racer.ai ?: continue
            val personalityBias = when (ai.personality) {
                AiPersonality.RECKLESS -> 0.14f
                AiPersonality.AGGRESSIVE -> 0.06f
                AiPersonality.CLEAN -> -0.05f
            }
            racer.launchRevTarget = clamp(
                0.52f + ai.skill * 0.22f + personalityBias +
                    (random.nextFloat() - 0.5f) * 0.22f, 0.3f, 1f)
        }
        elements = if (config.trackElements) TrackElements.build(track) else emptyList()
        // Weather restarts with the grid; its RNG is separate so toggling
        // dynamicWeather never reshuffles the field or AI personalities.
        currentWeather = config.weather
        wetness01 = if (config.weather == Weather.RAIN) 1f else 0f
        weatherRandom = Random(config.seed * 31L + 7919L)
        scheduleWeatherChange(0L)
        recordedSteps.clear()
        pendingResetRecord = false
        fastestLapMs = null
        fastestLapCarId = null
        prevGapByOpponent.clear()
        lastStyleAwardMs.clear()
        announcedPosition = rankings().getValue(player().id)
        pendingPosition = announcedPosition
        pendingSinceMs = 0L
        events.clear()
        camera.reset(player().body)
    }

    private fun player(): Racer = racers.first { it.isPlayer }

    override fun step(frameDtSeconds: Float, playerInput: PlayerInput) {
        if (paused) return // paused wall-clock time is not recorded
        // While recording, physics sees the quantized input so the
        // replay stream is exactly what was simulated (see Replay.kt).
        val input = if (config.recordReplay) playerInput.quantized()
            else playerInput
        accumulator += frameDtSeconds.coerceIn(0f, MAX_FRAME_DT)
        while (accumulator >= FIXED_DT) {
            if (config.recordReplay) {
                recordedSteps += packReplayStep(input, pendingResetRecord)
                pendingResetRecord = false
            }
            fixedStep(FIXED_DT, input)
            accumulator -= FIXED_DT
        }
    }

    private fun fixedStep(dt: Float, playerInput: PlayerInput) {
        when (phase) {
            RacePhase.COUNTDOWN -> {
                // Rev on the grid: rpm chases the throttle (player) or the
                // AI's launch target, so the rev bar/audio teach the start
                // and the grade at green reads the held revs.
                for (racer in racers) {
                    val target = if (racer.isPlayer)
                        0.14f + clamp(playerInput.throttle, 0f, 1f) * 0.86f
                    else racer.launchRevTarget
                    val body = racer.body
                    body.engineRpm01 += (target - body.engineRpm01) *
                        clamp(dt * 6f, 0f, 1f)
                    body.gear = 1
                    // Held on the grid: brake lamps show the launch
                    // hold (player's real pedal; AI hold theirs while
                    // revving). No reverse lamp on the grid.
                    body.brakeLight01 = if (racer.isPlayer)
                        clamp(playerInput.brake, 0f, 1f) else 0.85f
                    body.reverseLight = false
                }
                countdownLeft -= dt
                val tick = kotlin.math.ceil(countdownLeft).toInt()
                if (tick in 1..3 && tick != lastCountdownTick) {
                    lastCountdownTick = tick
                    events += RaceEvent.CountdownTick(tick)
                }
                if (countdownLeft <= 0f) {
                    phase = RacePhase.RACING
                    racers.forEach { it.lapStartMs = 0L }
                    gradeLaunches()
                    events += RaceEvent.GreenLight
                    // A 1-lap race is on its final lap from the green.
                    if (config.laps == 1 &&
                        config.mode != RaceMode.ELIMINATION) {
                        racers.forEach { events += RaceEvent.FinalLap(it.id) }
                    }
                }
                camera.update(player().body, dt)
                return // cars held on the grid
            }
            RacePhase.RACING, RacePhase.FINISHED -> Unit
        }

        raceTimeMs += (dt * 1000f).toLong().coerceAtLeast(1L)
        updateWeather(dt)
        val playerTotal = player().totalProgress
        val bodies = racers.map { it.body }

        updateSlipstream(dt)
        for (racer in racers) {
            // Finished/eliminated cars cruise out of the race; their
            // tires freeze with their telemetry.
            racer.body.tireWearFrozen = racer.finished || racer.eliminated
            val input = when {
                racer.finished || racer.eliminated ->
                    PlayerInput(throttle = 0.35f) // cool-down cruise, out of the race
                racer.isPlayer -> assistedPlayerInput(racer, playerInput)
                else -> racer.ai!!.drive(
                    racer.body, racer.nearest!!, track, bodies,
                    playerTotal, racer.totalProgress, dt,
                    // AI brakes for its own worn tires too, not just
                    // the weather/surface (physics composes the same
                    // wear factor into the actual grip).
                    gripMultiplier *
                        TireWear.gripMultiplier(racer.body.tireWear01),
                    // Blue flag from last step: move to the edge away
                    // from the lapping car (personality scales it).
                    yieldOffset = yieldOffsetFor(racer),
                    // Yellow flag from last step: lift, no nitro,
                    // earlier avoidance until the hazard clears.
                    caution = racer.yellowFlag,
                )
            }
            CarPhysics.step(
                racer.body, input, dt,
                gripMultiplier = gripMultiplier,
                dragMultiplier = config.surface.dragMultiplier,
            )
            // One-shot wear warnings at 50% / 80%, once per car.
            while (racer.tireWornAnnounced < TireWear.THRESHOLDS.size &&
                racer.body.tireWear01 >=
                    TireWear.THRESHOLDS[racer.tireWornAnnounced]
            ) {
                events += RaceEvent.TireWorn(
                    racer.id,
                    TireWear.THRESHOLDS[racer.tireWornAnnounced])
                racer.tireWornAnnounced += 1
            }
        }

        // Track interaction + progress.
        for (racer in racers) {
            val nearest = track.nearest(racer.body.position, racer.nearest?.segmentIndex ?: -1)
            racer.nearest = nearest
            racer.body.offTrack = abs(nearest.lateral) > track.halfWidth
            Collision.resolveWall(racer.body, nearest, track.halfWidth)?.let { hit ->
                addDamage(racer, (hit.impactSpeed - 2.5f) / 80f)
                countCollision(racer)
                if (racer.isPlayer) camera.addImpact(
                    clamp((hit.impactSpeed - 2.5f) / 18f, 0.08f, 1f))
                events += RaceEvent.Collision(racer.id, hit.impactSpeed, withWall = true,
                    position = racer.body.position)
            }
            updateProgress(racer, nearest)
        }

        updateTelemetry(dt)
        updateTrackElements()
        updateDriftScoring(dt)
        if (config.mode == RaceMode.ELIMINATION && phase == RacePhase.RACING) {
            updateElimination()
        }
        updateRaceDirector()
        updateBlueFlags()
        updateYellowFlags()

        for (hit in Collision.resolveCars(bodies)) {
            // resolveCars indexes bodies in racer order, ids match slots.
            racers.getOrNull(hit.aId)?.let {
                addDamage(it, (hit.impactSpeed - 3f) / 100f); countCollision(it)
            }
            racers.getOrNull(hit.bId)?.let {
                addDamage(it, (hit.impactSpeed - 3f) / 100f); countCollision(it)
            }
            if (racers.getOrNull(hit.aId)?.isPlayer == true ||
                racers.getOrNull(hit.bId)?.isPlayer == true) {
                camera.addImpact(
                    clamp((hit.impactSpeed - 3f) / 18f, 0.08f, 1f))
            }
            val mid = (bodies[hit.aId].position + bodies[hit.bId].position) * 0.5f
            events += RaceEvent.Collision(hit.aId, hit.impactSpeed, withWall = false, position = mid)
            events += RaceEvent.Collision(hit.bId, hit.impactSpeed, withWall = false, position = mid)
        }

        camera.update(player().body, dt)
        if (phase == RacePhase.RACING && (player().finished || player().eliminated)) {
            phase = RacePhase.FINISHED
        }
    }

    /**
     * Driving assists (see [DrivingAssists]): shape the player's raw
     * input inside the simulation so replays (which record the raw
     * input + the assists config) reproduce the same help. Steering
     * assist blends toward a centerline point ahead, scaled so the
     * player's own lock keeps the larger say; brake assist brakes
     * for curvature ahead using the AI's corner-speed estimate
     * (grip and tire wear included, a touch conservative);
     * auto-accelerate holds full throttle until brake/handbrake.
     * Steering/brake assist stand down in DRIFT mode, while
     * handbraking, reversing or crawling — sliding and manoeuvring
     * stay fully the player's. Intervention is exposed on the
     * snapshot (assistBraking/assistSteer), never silent.
     */
    private fun assistedPlayerInput(
        racer: Racer, raw: PlayerInput,
    ): PlayerInput {
        val assists = config.assists
        racer.assistBraking = false
        racer.assistSteer = 0f
        if (assists == DrivingAssists.OFF) return raw
        var steer = clamp(raw.steer, -1f, 1f)
        var throttle = clamp(raw.throttle, 0f, 1f)
        var brake = clamp(raw.brake, 0f, 1f)
        if (assists.autoAccelerate && brake < 0.05f && !raw.handbrake) {
            throttle = 1f
        }
        val body = racer.body
        val nearest = racer.nearest
        val sliding = config.mode == RaceMode.DRIFT || raw.handbrake
        if (nearest != null && !sliding && body.forwardSpeed > 3f) {
            val speed = body.forwardSpeed
            val strength = assists.steeringAssist.coerceIn(0f, 1f)
            if (strength > 0f) {
                val lookAhead = clamp(12f + speed * 0.55f, 12f, 45f)
                val (linePoint, _) =
                    track.pointAt(nearest.progress + lookAhead)
                val headingError = wrapAngle(
                    (linePoint - body.position).angle() - body.heading)
                // Only help while roughly facing the road; a spun or
                // wrong-way car is the player's to recover (or reset).
                if (kotlin.math.abs(headingError) < 1.2f) {
                    val wanted = clamp(headingError * 1.6f, -1f, 1f)
                    val contribution = wanted * strength *
                        (1f - kotlin.math.abs(steer) * 0.65f)
                    racer.assistSteer = contribution
                    steer = clamp(steer + contribution, -1f, 1f)
                }
            }
            if (assists.brakeAssist) {
                // Same curvature estimate the AI brakes by, with a
                // slightly smaller lateral-accel budget so the help
                // arrives before the corner, not in it.
                val sampleDist = (14f + speed * 1.1f) * 2.2f
                val (_, tangentFar) =
                    track.pointAt(nearest.progress + sampleDist)
                val curvature = kotlin.math.abs(wrapAngle(
                    tangentFar.angle() - nearest.tangent.angle()))
                if (curvature >= 0.02f) {
                    val radius = sampleDist / curvature
                    val grip = gripMultiplier *
                        TireWear.gripMultiplier(body.tireWear01)
                    val cornerSpeed = kotlin.math.sqrt(
                        17f * clamp(grip, 0.3f, 1.2f) * radius)
                    if (speed > cornerSpeed + 2f) {
                        val needed = clamp(
                            (speed - cornerSpeed) / 14f, 0.25f, 1f)
                        if (needed > brake) {
                            brake = needed
                            throttle = 0f
                            racer.assistBraking = true
                        }
                    }
                }
            }
        }
        return PlayerInput(steer = steer, throttle = throttle,
            brake = brake, nitro = raw.nitro, handbrake = raw.handbrake)
    }

    /**
     * Slipstream: a car tucked 4..28m behind another, roughly aligned
     * and at speed, gets a smoothed tow strength (strongest close and
     * centered, fading with distance/lateral offset). Solo modes and
     * finished/eliminated cars neither give nor take a tow. The value
     * feeds CarPhysics (drag cut + small top-speed gain) and the
     * snapshot HUD cue; smoothing stops it flickering in traffic.
     */
    private fun updateSlipstream(dt: Float) {
        for (racer in racers) {
            var target = 0f
            val body = racer.body
            if (!racer.finished && !racer.eliminated && !body.offTrack &&
                body.forwardSpeed > 15f
            ) {
                for (other in racers) {
                    if (other === racer || other.finished || other.eliminated) continue
                    val rel = other.body.position - body.position
                    val ahead = rel.dot(body.forward)
                    if (ahead < 4f || ahead > 28f) continue
                    val lateral = abs(rel.dot(body.forward.perp()))
                    if (lateral > 2.4f) continue
                    if (body.forward.dot(other.body.forward) < 0.7f) continue
                    val distFade = 1f - (ahead - 4f) / 24f
                    val latFade = 1f - lateral / 2.4f
                    target = maxOf(target, clamp(
                        (0.35f + 0.65f * distFade) * (0.4f + 0.6f * latFade),
                        0f, 1f))
                }
            }
            val rate = if (target > body.slipstream01) 2.5f else 1.2f
            body.slipstream01 += clamp(target - body.slipstream01,
                -rate * dt, rate * dt)
        }
    }

    private fun updateProgress(racer: Racer, nearest: Track.Nearest) {
        // Unwrap progress across the start line.
        var delta = nearest.progress - racer.lastProgress
        if (delta < -track.length / 2f) delta += track.length
        if (delta > track.length / 2f) delta -= track.length
        racer.totalProgress += delta
        racer.lastProgress = nearest.progress

        val facing = racer.body.forward.dot(nearest.tangent)
        racer.wrongWay = phase == RacePhase.RACING &&
            facing < -0.4f && abs(racer.body.forwardSpeed) > 4f
        if (racer.isPlayer && phase == RacePhase.RACING) {
            if (racer.wrongWay && !racer.wrongWayWarned) {
                racer.wrongWayWarned = true
                events += RaceEvent.PlayerWrongWay
            } else if (facing > 0.2f) {
                racer.wrongWayWarned = false
            }
        }

        if (racer.finished || racer.eliminated) return

        // Timing splits at 1/3 and 2/3 of lap progress; S3 closes with
        // the lap in completeLap. Progress-based, so a reset-to-track
        // (same progress) can neither gain nor lose a split.
        while (racer.timingSector in 1..2 &&
            racer.totalProgress >= racer.lapBaseProgress +
                track.length * racer.timingSector / 3f
        ) {
            completeTimingSector(racer, racer.timingSector)
            racer.timingSector += 1
        }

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

    /** Record one S1/S2/S3 split: best per sector, delta vs previous best. */
    private fun completeTimingSector(racer: Racer, sector: Int) {
        val sectorMs = raceTimeMs - racer.sectorStartMs
        racer.sectorStartMs = raceTimeMs
        if (sectorMs <= 1_000L) return // grid shuffle / degenerate, not a split
        val previousBest = racer.bestSectorMs[sector - 1]
        val delta = previousBest?.let { sectorMs - it }
        val isBest = previousBest == null || sectorMs < previousBest
        if (isBest) racer.bestSectorMs[sector - 1] = sectorMs
        racer.lastSectorMs = sectorMs
        racer.lastSectorDeltaMs = delta
        events += RaceEvent.SectorCompleted(
            racer.id, sector, sectorMs, delta, isBest)
    }

    private fun completeLap(racer: Racer) {
        if (racer.timingSector == 3) completeTimingSector(racer, 3)
        racer.timingSector = 1
        racer.lapBaseProgress += track.length
        val lapMs = raceTimeMs - racer.lapStartMs
        racer.lapStartMs = raceTimeMs
        if (racer.lap >= 1 && lapMs > 5_000L) {
            racer.lastLapMs = lapMs
            val isBest = racer.bestLapMs == null || lapMs < racer.bestLapMs!!
            if (isBest) racer.bestLapMs = lapMs
            events += RaceEvent.LapCompleted(racer.id, racer.lap, lapMs, isBest)
            if (fastestLapMs == null || lapMs < fastestLapMs!!) {
                fastestLapMs = lapMs
                fastestLapCarId = racer.id
                events += RaceEvent.FastestLap(racer.id, lapMs)
            }
        }
        if (racer.lap >= config.laps) {
            racer.finished = true
            racer.finishMs = raceTimeMs
            racer.finishProgress = racer.totalProgress
            racer.finishPosition = ++finishCounter
            events += RaceEvent.CarFinished(racer.id, racer.finishPosition, raceTimeMs)
        } else {
            racer.lap += 1
            if (racer.lap >= config.laps &&
                config.mode != RaceMode.ELIMINATION) {
                events += RaceEvent.FinalLap(racer.id)
            }
        }
    }

    /** Live delta vs the car's best for its current timing sector:
     *  sector time elapsed minus the best sector scaled by progress
     *  through the sector (same boundaries the splits trigger on).
     *  Null before a best exists or once out of the race. */
    private fun liveDeltaMs(racer: Racer): Long? {
        if (phase == RacePhase.COUNTDOWN || racer.finished ||
            racer.eliminated) return null
        val sector = racer.timingSector.coerceIn(1, 3)
        val best = racer.bestSectorMs[sector - 1] ?: return null
        val sectorLength = track.length / 3f
        if (sectorLength <= 0f) return null
        val sectorStart = racer.lapBaseProgress + sectorLength * (sector - 1)
        val fraction = ((racer.totalProgress - sectorStart) / sectorLength)
            .coerceIn(0f, 1f)
        val elapsed = (raceTimeMs - racer.sectorStartMs).coerceAtLeast(0L)
        return elapsed - (best * fraction).toLong()
    }

    /**
     * Drift scoring (the DRIFT-mode score; tracked in every mode for HUD):
     * points grow with slide angle x speed, the combo builds while sliding
     * (cap x5) and survives a short grace window so chained corners keep
     * it. Leaving the road breaks the combo and scores nothing.
     */
    private fun updateDriftScoring(dt: Float) {
        for (racer in racers) {
            val body = racer.body
            if (body.drifting && !body.offTrack && !racer.finished && !racer.eliminated) {
                racer.driftCombo = (racer.driftCombo + 0.5f * dt).coerceAtMost(5f)
                racer.driftGraceLeft = 2f
                racer.driftScore += abs(body.lateralSpeed) *
                    body.forwardSpeed.coerceAtLeast(0f) * 0.5 * racer.driftCombo * dt
            } else if (body.offTrack) {
                racer.driftCombo = 1f
                racer.driftGraceLeft = 0f
            } else if (racer.driftGraceLeft > 0f) {
                racer.driftGraceLeft -= dt
                if (racer.driftGraceLeft <= 0f) racer.driftCombo = 1f
            }
        }
    }

    /**
     * Race director: player overtake / near-miss style points and the
     * settled-position banner. A pass counts when the player's race
     * progress crosses an opponent's at speed, on the road, facing the
     * right way — progress-based, so it stays true through corners
     * and lap wraps, and reset-to-track (same progress) cannot fake
     * one. One award per opponent per cooldown stops yo-yo farming;
     * gaps keep updating through ineligible moments so a later clean
     * crossing is judged fresh. Position banners only after the new
     * place holds, so side-by-side flicker stays silent.
     */
    private fun updateRaceDirector() {
        if (phase != RacePhase.RACING) return
        val p = player()
        if (p.finished || p.eliminated) return
        val position = rankings().getValue(p.id)
        when {
            position == announcedPosition -> pendingPosition = position
            position != pendingPosition -> {
                pendingPosition = position
                pendingSinceMs = raceTimeMs
            }
            raceTimeMs - pendingSinceMs >= RaceDirector.POSITION_SETTLE_MS -> {
                val gained = position < announcedPosition
                announcedPosition = position
                events += RaceEvent.PlayerPositionChanged(position, gained)
            }
        }
        val eligible = !p.body.offTrack && !p.wrongWay &&
            p.body.forwardSpeed >= RaceDirector.MIN_OVERTAKE_SPEED
        for (other in racers) {
            if (other.isPlayer) continue
            if (other.finished || other.eliminated) {
                prevGapByOpponent.remove(other.id)
                continue
            }
            val gap = other.totalProgress - p.totalProgress
            val prev = prevGapByOpponent.put(other.id, gap)
            if (!eligible || prev == null || prev <= 0f || gap > 0f) continue
            val lastAward = lastStyleAwardMs[other.id]
            if (lastAward != null &&
                raceTimeMs - lastAward < RaceDirector.AWARD_COOLDOWN_MS
            ) continue
            val lateral = abs((other.body.position - p.body.position)
                .dot(p.body.forward.perp()))
            val points = RaceDirector.overtakePoints(
                lateral, p.body.forwardSpeed)
            if (points <= 0) continue
            val nearMiss = RaceDirector.isNearMiss(
                lateral, p.body.forwardSpeed)
            lastStyleAwardMs[other.id] = raceTimeMs
            p.styleScore += points
            p.overtakes += 1
            if (nearMiss) p.nearMisses += 1
            events += RaceEvent.Overtake(other.id, points, nearMiss)
        }
    }

    /**
     * ELIMINATION: every interval the last-place live car is knocked out.
     * The race ends when the player is knocked out or is the sole survivor
     * (a win); surviving AI cars keep their live ranking behind finishers.
     */
    private fun updateElimination() {
        val alive = racers.filter { !it.finished && !it.eliminated }
        if (alive.size <= 1 || raceTimeMs < nextEliminationAtMs) return
        nextEliminationAtMs +=
            (config.eliminationIntervalSeconds.coerceAtLeast(1f) * 1000f).toLong()
        val victim = alive.minByOrNull { it.totalProgress } ?: return
        victim.eliminated = true
        victim.eliminationPosition = alive.size // first out = last place
        events += RaceEvent.CarEliminated(
            victim.id, victim.eliminationPosition, alive.size - 1,
        )
        val survivors = alive.filter { it !== victim }
        if (survivors.size == 1) {
            val winner = survivors.single()
            if (!winner.finished) {
                winner.finished = true
                winner.finishMs = raceTimeMs
                winner.finishProgress = winner.totalProgress
                winner.finishPosition = ++finishCounter
                events += RaceEvent.CarFinished(winner.id, winner.finishPosition, raceTimeMs)
            }
        }
    }

    /**
     * Boost pads / nitro pickups / explosive barrels. Pads need forward
     * motion roughly along the road (no reverse/wrong-way farming) and a
     * per-car cooldown; pickups and barrels deactivate and respawn.
     */
    private fun updateTrackElements() {
        if (elements.isEmpty()) return
        for (element in elements) {
            if (!element.active && raceTimeMs >= element.respawnAtMs) {
                element.active = true
            }
        }
        for (racer in racers) {
            if (racer.finished || racer.eliminated) continue
            val body = racer.body
            for (element in elements) {
                if (!element.active) continue
                val reach = element.radius + body.spec.radius
                if (body.position.distanceTo(element.position) > reach) continue
                when (element.kind) {
                    TrackElementKind.BOOST_PAD -> {
                        val aligned = body.forward.dot(Vec2.fromAngle(element.heading)) > 0.3f
                        if (body.forwardSpeed > 3f && aligned &&
                            raceTimeMs - racer.lastBoostPadMs >= TrackElements.BOOST_COOLDOWN_MS
                        ) {
                            racer.lastBoostPadMs = raceTimeMs
                            racer.boostFlameUntilMs = raceTimeMs + TrackElements.BOOST_FLAME_MS
                            body.velocity += body.forward * TrackElements.BOOST_IMPULSE
                            body.nitroTank = (body.nitroTank +
                                TrackElements.BOOST_NITRO_GAIN).coerceAtMost(1f)
                            events += RaceEvent.BoostPadHit(racer.id)
                        }
                    }
                    TrackElementKind.NITRO_PICKUP -> {
                        element.active = false
                        element.respawnAtMs = raceTimeMs + TrackElements.PICKUP_RESPAWN_MS
                        body.nitroTank = (body.nitroTank +
                            TrackElements.PICKUP_NITRO_GAIN).coerceAtMost(1f)
                        events += RaceEvent.NitroPickup(racer.id)
                    }
                    TrackElementKind.EXPLOSIVE_BARREL -> {
                        element.active = false
                        element.respawnAtMs = raceTimeMs + TrackElements.BARREL_RESPAWN_MS
                        val away = (body.position - element.position).normalized()
                        body.velocity = body.velocity * TrackElements.BARREL_SPEED_KEEP +
                            away * TrackElements.BARREL_PUSH
                        // Blast yaws the car toward the side it was
                        // pushed, as recoverable spin (not an instant
                        // heading snap): counter-steer brings it back.
                        val side = away.dot(body.forward.perp())
                        Collision.addSpin(body,
                            (if (side >= 0f) 1f else -1f) * 0.9f)
                        addDamage(racer, 0.08f)
                        countCollision(racer)
                        if (racer.isPlayer) camera.addImpact(0.7f)
                        events += RaceEvent.BarrelExploded(racer.id, element.position)
                    }
                }
            }
        }
    }

    /**
     * Per-car race telemetry for the results screen and lifetime
     * stats: odometer distance, top speed, nitro / off-track time.
     * Racing only and frozen once a car finishes or is eliminated,
     * so the cool-down cruise never inflates the summary.
     */
    private fun updateTelemetry(dt: Float) {
        if (phase != RacePhase.RACING) return
        for (racer in racers) {
            if (racer.finished || racer.eliminated) continue
            val body = racer.body
            racer.distanceMeters += body.velocity.length() * dt
            if (body.forwardSpeed > racer.topSpeed) {
                racer.topSpeed = body.forwardSpeed
            }
            if (body.nitroActive) racer.nitroSeconds += dt
            if (body.offTrack) racer.offTrackSeconds += dt
        }
    }

    /** One counted collision per contact: a 0.5s per-car cooldown
     *  keeps a long scrape / pack rub from counting every step. */
    private fun countCollision(racer: Racer) {
        if (phase != RacePhase.RACING || racer.finished ||
            racer.eliminated) return
        if (raceTimeMs - racer.lastCollisionCountMs < 500L) return
        racer.lastCollisionCountMs = raceTimeMs
        racer.collisionCount += 1
    }

    /** Visual damage accumulates per impact, capped per hit so one
     *  scrape cannot total the car; reset with the grid. */
    private fun addDamage(racer: Racer, amount: Float) {
        if (amount <= 0f) return
        racer.damage = (racer.damage + amount.coerceAtMost(0.25f)).coerceAtMost(1f)
    }

    /** Progress that counts for gaps/laps-down: frozen at the finish
     *  so the cool-down cruise cannot inflate a finished car's lead. */
    private fun effectiveProgress(racer: Racer): Float =
        if (racer.finished) racer.finishProgress else racer.totalProgress

    /** Whole laps of race progress behind [leaderProgress]. */
    private fun lapsDown(racer: Racer, leaderProgress: Float): Int {
        if (track.length <= 0f) return 0
        val behind = leaderProgress - effectiveProgress(racer)
        return if (behind < track.length) 0
            else (behind / track.length).toInt()
    }

    /**
     * Blue flags: a live car gets one when another live car is at
     * least 80% of a lap ahead in race progress and within 90m of
     * catching it from behind (progress modulo the lap), closing at
     * speed. Solo modes never trigger (no other car). The flag is
     * steady state for HUD/AI yielding; the event fires once per
     * lapping car until the flag clears. Derived from simulation
     * state only, so replays reproduce it exactly.
     */
    private fun updateBlueFlags() {
        for (racer in racers) {
            var lapping: Racer? = null
            var bestCatchGap = Float.MAX_VALUE
            if (phase == RacePhase.RACING &&
                !racer.finished && !racer.eliminated
            ) {
                for (other in racers) {
                    if (other === racer || other.finished ||
                        other.eliminated) continue
                    val diff = other.totalProgress - racer.totalProgress
                    if (diff < track.length * 0.8f) continue
                    val catchGap = track.length - (diff % track.length)
                    if (catchGap > 90f || catchGap >= bestCatchGap) continue
                    val closing = other.body.forwardSpeed >
                        racer.body.forwardSpeed + 1f || catchGap < 25f
                    if (!closing || other.body.forwardSpeed < 10f) continue
                    lapping = other
                    bestCatchGap = catchGap
                }
            }
            racer.blueFlag = lapping != null
            racer.blueFlagLappingId = lapping?.id
            if (lapping == null) {
                racer.blueFlagAnnouncedId = null
            } else if (racer.blueFlagAnnouncedId != lapping.id) {
                racer.blueFlagAnnouncedId = lapping.id
                events += RaceEvent.BlueFlag(racer.id, lapping.id)
            }
        }
    }

    /** Edge offset an AI car under a blue flag should move to: the
     *  side away from the lapping car, or its nearer edge when the
     *  lapping car is dead behind. Null when not yielding. */
    private fun yieldOffsetFor(racer: Racer): Float? {
        if (!racer.blueFlag || racer.isPlayer) return null
        val lapping = racers.firstOrNull {
            it.id == racer.blueFlagLappingId } ?: return null
        val side = (lapping.body.position - racer.body.position)
            .dot(racer.body.forward.perp())
        val sign = when {
            side > 0.5f -> -1f   // lapping car left: yield right
            side < -0.5f -> 1f   // lapping car right: yield left
            (racer.nearest?.lateral ?: 0f) >= 0f -> 1f
            else -> -1f
        }
        return sign * track.halfWidth * 0.62f
    }

    /**
     * Yellow flags: a live car stopped, spinning or wrong-way ON
     * the road for at least 0.5s is a hazard (6s launch grace, so
     * the grid never flags itself; off-road cars are already out
     * of the way). Every other live car with that hazard ahead
     * within 160m of track (progress modulo the lap, so lapped
     * traffic counts too) is under a yellow flag until it passes
     * the hazard or the hazard moves again, with 210m hysteresis
     * so the flag cannot flicker at the edge. AI cars lift under
     * it; the event fires once per hazard car, and GreenFlag
     * fires when a shown yellow clears. Derived from simulation
     * state only, so replays reproduce it exactly.
     */
    private fun updateYellowFlags() {
        for (racer in racers) {
            val lateral = racer.nearest?.lateral
            val hazardNow = phase == RacePhase.RACING &&
                raceTimeMs > 6_000L &&
                !racer.finished && !racer.eliminated &&
                lateral != null && abs(lateral) <= track.halfWidth &&
                (abs(racer.body.forwardSpeed) < 3f ||
                    abs(racer.body.spinRate) > 0.8f || racer.wrongWay)
            if (!hazardNow) {
                racer.hazardSinceMs = -1L
                racer.hazard = false
            } else {
                if (racer.hazardSinceMs < 0L) {
                    racer.hazardSinceMs = raceTimeMs
                }
                racer.hazard =
                    raceTimeMs - racer.hazardSinceMs >= 500L
            }
        }
        for (racer in racers) {
            var hazardCar: Racer? = null
            var bestGap = Float.MAX_VALUE
            if (phase == RacePhase.RACING &&
                !racer.finished && !racer.eliminated
            ) {
                for (other in racers) {
                    if (other === racer || !other.hazard) continue
                    var gap = (other.totalProgress -
                        racer.totalProgress) % track.length
                    if (gap < 0f) gap += track.length
                    // Hysteresis: a shown yellow holds a little
                    // longer than it takes to raise one.
                    val range = if (racer.yellowFlag &&
                        racer.yellowHazardId == other.id) 210f else 160f
                    if (gap > range || gap >= bestGap) continue
                    hazardCar = other
                    bestGap = gap
                }
            }
            racer.yellowFlag = hazardCar != null
            racer.yellowHazardId = hazardCar?.id
            when {
                hazardCar == null -> {
                    if (racer.yellowAnnouncedId != null &&
                        phase == RacePhase.RACING &&
                        !racer.finished && !racer.eliminated
                    ) {
                        events += RaceEvent.GreenFlag(racer.id)
                    }
                    racer.yellowAnnouncedId = null
                }
                racer.yellowAnnouncedId != hazardCar.id -> {
                    racer.yellowAnnouncedId = hazardCar.id
                    events += RaceEvent.YellowFlag(
                        racer.id, hazardCar.id)
                }
            }
        }
    }

    private fun orderedRacers(): List<Racer> = racers.sortedWith(
            compareByDescending<Racer> { it.finished }
                .thenBy { if (it.finished) it.finishPosition else Int.MAX_VALUE }
                .thenBy { it.eliminated } // live cars ahead of knocked-out ones
                .thenBy {
                    if (it.eliminated) it.eliminationPosition else Int.MAX_VALUE
                }
                .thenByDescending { it.totalProgress }
        )

    private fun rankings(): Map<Int, Int> =
        orderedRacers().mapIndexed { index, racer -> racer.id to index + 1 }.toMap()

    override fun snapshot(): RaceSnapshot {
        val ordered = orderedRacers()
        val ranks = ordered.mapIndexed { index, racer -> racer.id to index + 1 }.toMap()
        val leaderProgress = ordered.firstOrNull()
            ?.let { effectiveProgress(it) } ?: 0f
        val winnerFinishMs = racers.filter { it.finished }
            .minOfOrNull { it.finishMs }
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
                    eliminated = racer.eliminated,
                    driftScore = racer.driftScore.toLong(),
                    driftCombo = racer.driftCombo,
                    boostPadActive = raceTimeMs < racer.boostFlameUntilMs,
                    aiPersonality = racer.ai?.personality,
                    customization = if (racer.isPlayer)
                        config.playerCustomization.normalized() else null,
                    damage = racer.damage,
                    lateralSpeed = racer.body.lateralSpeed,
                    driftIntensity = (abs(racer.body.lateralSpeed) / 12f).coerceIn(0f, 1f),
                    wrongWay = racer.wrongWay,
                    currentLapMs = if (phase == RacePhase.COUNTDOWN) 0L
                        else (raceTimeMs - racer.lapStartMs).coerceAtLeast(0L),
                    gapToAheadMeters = ordered.getOrNull(ranks.getValue(racer.id) - 2)
                        ?.let { (effectiveProgress(it) -
                            effectiveProgress(racer)).coerceAtLeast(0f) },
                    gapToAheadSeconds = ordered.getOrNull(ranks.getValue(racer.id) - 2)
                        ?.let {
                            val meters = (effectiveProgress(it) -
                                effectiveProgress(racer)).coerceAtLeast(0f)
                            meters / racer.body.forwardSpeed.coerceAtLeast(8f)
                        },
                    gapToBehindMeters = ordered.getOrNull(ranks.getValue(racer.id))
                        ?.let { (effectiveProgress(racer) -
                            effectiveProgress(it)).coerceAtLeast(0f) },
                    currentSector = racer.timingSector,
                    lastSectorMs = racer.lastSectorMs,
                    bestSectorMs = racer.bestSectorMs.toList(),
                    lastSectorDeltaMs = racer.lastSectorDeltaMs,
                    slipstream01 = racer.body.slipstream01,
                    engineRpm01 = racer.body.engineRpm01,
                    gear = racer.body.gear,
                    startQuality = racer.startQuality,
                    launching = racer.body.launchTimer > 0f,
                    spinRate = racer.body.spinRate,
                    // Lamps go dark once a car is out of the race
                    // (finished/eliminated cruise), whatever its
                    // last pedal input was.
                    brakeLight01 = if (racer.finished || racer.eliminated)
                        0f else racer.body.brakeLight01,
                    reverseLight = !racer.finished && !racer.eliminated &&
                        racer.body.reverseLight,
                    styleScore = racer.styleScore,
                    overtakes = racer.overtakes,
                    nearMisses = racer.nearMisses,
                    isFinalLap = config.mode != RaceMode.ELIMINATION &&
                        !racer.finished && !racer.eliminated &&
                        racer.lap >= config.laps,
                    liveDeltaMs = liveDeltaMs(racer),
                    theoreticalBestLapMs =
                        if (racer.bestSectorMs.all { it != null })
                            racer.bestSectorMs.sumOf { it!! } else null,
                    topSpeed = racer.topSpeed,
                    distanceMeters = racer.distanceMeters,
                    averageSpeed = run {
                        val elapsedMs = if (racer.finished)
                            racer.finishMs else raceTimeMs
                        if (elapsedMs > 0L)
                            racer.distanceMeters / (elapsedMs / 1000f)
                        else 0f
                    },
                    collisionCount = racer.collisionCount,
                    nitroTimeMs = (racer.nitroSeconds * 1000f).toLong(),
                    offTrackTimeMs = (racer.offTrackSeconds * 1000f).toLong(),
                    tireWear01 = racer.body.tireWear01,
                    lapsDown = lapsDown(racer, leaderProgress),
                    blueFlag = racer.blueFlag,
                    yellowFlag = racer.yellowFlag,
                    hazard = racer.hazard,
                    assistBraking = racer.isPlayer &&
                        !racer.finished && !racer.eliminated &&
                        racer.assistBraking,
                    assistSteer = if (racer.isPlayer &&
                        !racer.finished && !racer.eliminated)
                        racer.assistSteer else 0f,
                    // Driving-feel visuals (weight transfer + wheels),
                    // straight from physics state; see Contracts.
                    bodyRoll = racer.body.bodyRoll,
                    bodyPitch = racer.body.bodyPitch,
                    wheelSteer = racer.body.wheelSteer,
                    wheelSpin = racer.body.wheelSpin,
                    longitudinalAccel = racer.body.longitudinalAccel,
                    lateralAccel = racer.body.lateralAccel,
                )
            },
            camera = camera.current(),
            trackCenterline = track.centerline,
            roadHalfWidth = track.halfWidth,
            totalLaps = config.laps,
            mode = config.mode,
            weather = currentWeather,
            surface = config.surface,
            nextEliminationInMs = if (config.mode == RaceMode.ELIMINATION &&
                phase == RacePhase.RACING
            ) (nextEliminationAtMs - raceTimeMs).coerceAtLeast(0L) else null,
            aliveCount = racers.count { !it.finished && !it.eliminated },
            trackElements = elements.map { it.snapshot() },
            timeOfDay = config.timeOfDay ?: config.track.defaultTimeOfDay,
            fogDensity = (config.fogDensity ?: RaceEnvironment.fogDensity(
                config.timeOfDay ?: config.track.defaultTimeOfDay, wetness01,
            )).coerceIn(0f, 1f),
            paused = paused,
            standings = ordered.mapIndexed { index, racer ->
                StandingEntry(
                    position = index + 1,
                    carId = racer.id,
                    isPlayer = racer.isPlayer,
                    specId = racer.body.spec.id,
                    finished = racer.finished,
                    eliminated = racer.eliminated,
                    totalMs = if (racer.finished) racer.finishMs else null,
                    bestLapMs = racer.bestLapMs,
                    gapToLeaderMeters = (leaderProgress -
                        effectiveProgress(racer)).coerceAtLeast(0f),
                    driftScore = racer.driftScore.toLong(),
                    lapsDown = lapsDown(racer, leaderProgress),
                    gapToLeaderSeconds = when {
                        index == 0 -> 0f
                        racer.eliminated -> null
                        racer.finished && winnerFinishMs != null ->
                            (racer.finishMs - winnerFinishMs) / 1000f
                        else -> (leaderProgress -
                            effectiveProgress(racer)).coerceAtLeast(0f) /
                            racer.body.forwardSpeed.coerceAtLeast(8f)
                    },
                    finishGapMs = if (racer.finished &&
                        winnerFinishMs != null)
                        racer.finishMs - winnerFinishMs else null,
                )
            },
            wetness01 = wetness01,
            upcomingWeather = if (config.dynamicWeather &&
                phase == RacePhase.RACING
            ) {
                if (currentWeather == Weather.RAIN) Weather.CLEAR else Weather.RAIN
            } else null,
            weatherChangeInMs = if (config.dynamicWeather &&
                phase == RacePhase.RACING
            ) (nextWeatherChangeAtMs - raceTimeMs).coerceAtLeast(0L) else null,
            fastestLapMs = fastestLapMs,
            fastestLapCarId = fastestLapCarId,
            difficulty = config.difficulty,
            leaderCarId = ordered.firstOrNull()?.id,
            assists = config.assists,
        )
    }

    override fun drainEvents(): List<RaceEvent> {
        val out = events.toList()
        events.clear()
        return out
    }
}
