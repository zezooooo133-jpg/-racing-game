package com.abdo.racing.engine

import kotlin.math.roundToInt

/**
 * Deterministic race replay: the simulation is fixed-step and seeded, so
 * recording the player's input for every fixed step (plus the race
 * config) is enough to re-run the whole race exactly — AI, weather,
 * track elements and collisions all re-derive themselves.
 *
 * Inputs are quantized to 1% steps before they are applied *and*
 * recorded, so the recorded stream is bit-for-bit what the physics saw;
 * playback therefore lands on the identical final state, not an
 * approximation. Quantization is invisible on touch/tilt controls.
 * Pause is not recorded (playback simply skips the paused wall-clock
 * time); reset-to-track is recorded as a flag on the next step;
 * camera mode is a view choice and stays free during playback.
 *
 * ui/ saves [RaceReplay.encode] text wherever it likes and plays it
 * back with [RaceReplayPlayer], feeding its snapshot to the same
 * RaceRenderView as a live race.
 */

/** Quantize to the 1% grid the replay records (see file doc). */
internal fun PlayerInput.quantized(): PlayerInput = PlayerInput(
    steer = (clamp(steer, -1f, 1f) * 100f).roundToInt() / 100f,
    throttle = (clamp(throttle, 0f, 1f) * 100f).roundToInt() / 100f,
    brake = (clamp(brake, 0f, 1f) * 100f).roundToInt() / 100f,
    nitro = nitro,
    handbrake = handbrake,
)

/** Pack one quantized step (+ optional reset flag) into a single Int. */
internal fun packReplayStep(input: PlayerInput, resetToTrack: Boolean): Int {
    val steerQ = (clamp(input.steer, -1f, 1f) * 100f).roundToInt() + 100
    val throttleQ = (clamp(input.throttle, 0f, 1f) * 100f).roundToInt()
    val brakeQ = (clamp(input.brake, 0f, 1f) * 100f).roundToInt()
    return steerQ or (throttleQ shl 8) or (brakeQ shl 15) or
        (if (input.nitro) 1 shl 22 else 0) or
        (if (input.handbrake) 1 shl 23 else 0) or
        (if (resetToTrack) 1 shl 24 else 0)
}

internal fun unpackReplayInput(packed: Int): PlayerInput = PlayerInput(
    steer = ((packed and 0xFF) - 100) / 100f,
    throttle = ((packed shr 8) and 0x7F) / 100f,
    brake = ((packed shr 15) and 0x7F) / 100f,
    nitro = packed and (1 shl 22) != 0,
    handbrake = packed and (1 shl 23) != 0,
)

internal fun replayStepHasReset(packed: Int): Boolean =
    packed and (1 shl 24) != 0

/**
 * A recorded race: full config (including an upgraded player car and a
 * non-catalog track, so garage builds replay faithfully) plus one
 * packed input per fixed step. Display names are not stored; catalog
 * names are restored by id, anything else falls back to its id.
 */
data class RaceReplay(
    val mode: RaceMode,
    val track: TrackSpec,
    val playerCar: CarSpec,
    val weather: Weather,
    val surface: SurfaceType,
    val opponentCount: Int,
    val laps: Int,
    val aiSkill: Float,
    val countdownSeconds: Float,
    val seed: Long,
    val eliminationIntervalSeconds: Float,
    val trackElements: Boolean,
    val timeOfDay: TimeOfDay?,
    val fogDensity: Float?,
    val dynamicWeather: Boolean,
    val weatherChangeSeconds: Float,
    /** Difficulty preset the race ran (null = custom/career, and
     *  null for recordings made before presets existed). Playback
     *  must bend/mistake exactly like the live race did. */
    val difficulty: Difficulty? = null,
    /** Driving assists the race ran (all-off for recordings made
     *  before assists existed). Recorded inputs are the player's
     *  raw inputs, so playback needs the same assists to shape
     *  them identically. */
    val assists: DrivingAssists = DrivingAssists.OFF,
    /** Garage cosmetics the player car wore (stock for recordings
     *  made before customization reached the renderer). Visual only;
     *  playback looks like the live race did. */
    val playerCustomization: CarCustomization = CarCustomization.DEFAULT,
    /** One packed input per fixed step (see packReplayStep). */
    val steps: List<Int>,
    /** Reset-to-track pressed after the last recorded step. */
    val trailingReset: Boolean = false,
) {
    /** Recorded duration including the countdown, ms. */
    val durationMs: Long get() = steps.size * 1000L / 120L

    fun config(): RaceConfig = RaceConfig(
        mode = mode, track = track, playerCar = playerCar,
        weather = weather, surface = surface,
        opponentCount = opponentCount, laps = laps, aiSkill = aiSkill,
        countdownSeconds = countdownSeconds, seed = seed,
        eliminationIntervalSeconds = eliminationIntervalSeconds,
        trackElements = trackElements, timeOfDay = timeOfDay,
        fogDensity = fogDensity, dynamicWeather = dynamicWeather,
        weatherChangeSeconds = weatherChangeSeconds,
        difficulty = difficulty,
        assists = assists,
        playerCustomization = playerCustomization,
        recordReplay = false, // playback does not re-record itself
    )

    /** Versioned text form; run-length encoded inputs keep a 3-minute
     *  race to a few KB. [decode] returns null on anything corrupt or
     *  from a newer version, so ui/ keeps the file instead of crashing. */
    fun encode(): String {
        val out = StringBuilder()
        out.appendLine("RACING-REPLAY $VERSION")
        out.appendLine("mode=$mode")
        out.appendLine("weather=$weather")
        out.appendLine("surface=$surface")
        out.appendLine("opponents=$opponentCount")
        out.appendLine("laps=$laps")
        out.appendLine("aiSkill=$aiSkill")
        out.appendLine("countdown=$countdownSeconds")
        out.appendLine("seed=$seed")
        out.appendLine("elimination=$eliminationIntervalSeconds")
        out.appendLine("elements=$trackElements")
        out.appendLine("timeOfDay=${timeOfDay ?: ""}")
        out.appendLine("fog=${fogDensity ?: ""}")
        out.appendLine("dynamicWeather=$dynamicWeather")
        out.appendLine("weatherChange=$weatherChangeSeconds")
        out.appendLine("difficulty=${difficulty ?: ""}")
        out.appendLine("assists=${assists.steeringAssist}," +
            "${assists.brakeAssist},${assists.autoAccelerate}")
        val cu = playerCustomization.normalized()
        out.appendLine("customization=${cu.paintId},${cu.wheelsId}," +
            "${cu.spoilerId},${cu.decalId},${cu.neonId}")
        out.appendLine("trailingReset=$trailingReset")
        out.appendLine("stepCount=${steps.size}")
        out.appendLine("checksum=${checksum(steps)}")
        val c = playerCar
        out.appendLine(
            "car=${c.id},${c.maxSpeed},${c.acceleration},${c.brakePower}," +
                "${c.steerRate},${c.grip},${c.radius},${c.nitroBoost}," +
                "${c.lengthMeters},${c.widthMeters}")
        val t = track
        out.appendLine(
            "track=${t.id},${t.roadHalfWidth},${t.defaultSurface}," +
                "${t.defaultWeather},${t.recommendedLaps},${t.defaultTimeOfDay}")
        out.appendLine("points=" + t.controlPoints.joinToString(";") {
            "${it.x},${it.y}"
        })
        // Run-length encode identical consecutive steps (held throttle
        // and straight steering compress to almost nothing).
        val runs = mutableListOf<String>()
        var i = 0
        while (i < steps.size) {
            var j = i + 1
            while (j < steps.size && steps[j] == steps[i]) j++
            runs += "${j - i}:${steps[i]}"
            i = j
        }
        for (chunk in runs.chunked(24)) {
            out.appendLine("inputs=" + chunk.joinToString(";"))
        }
        return out.toString()
    }

    companion object {
        const val VERSION = 1
        /** Corrupt-file guard: never expand more than 2 hours of steps. */
        private const val MAX_STEPS = 120 * 60 * 60 * 2

        private fun checksum(steps: List<Int>): Int {
            var h = 17
            for (packed in steps) h = h * 31 + packed
            return h
        }

        internal fun fromConfig(
            config: RaceConfig, steps: List<Int>,
            trailingReset: Boolean = false,
        ) =
            RaceReplay(
                mode = config.mode, track = config.track,
                playerCar = config.playerCar, weather = config.weather,
                surface = config.surface,
                opponentCount = config.opponentCount, laps = config.laps,
                aiSkill = config.aiSkill,
                countdownSeconds = config.countdownSeconds,
                seed = config.seed,
                eliminationIntervalSeconds = config.eliminationIntervalSeconds,
                trackElements = config.trackElements,
                timeOfDay = config.timeOfDay,
                fogDensity = config.fogDensity,
                dynamicWeather = config.dynamicWeather,
                weatherChangeSeconds = config.weatherChangeSeconds,
                difficulty = config.difficulty,
                assists = config.assists,
                playerCustomization = config.playerCustomization,
                steps = steps, trailingReset = trailingReset,
            )

        fun decode(text: String): RaceReplay? {
            return try {
                val lines = text.lines().filter { it.isNotBlank() }
                if (lines.firstOrNull() != "RACING-REPLAY $VERSION") return null
                val fields = mutableMapOf<String, String>()
                val inputLines = mutableListOf<String>()
                for (line in lines.drop(1)) {
                    val eq = line.indexOf('=')
                    if (eq <= 0) return null
                    val key = line.substring(0, eq)
                    val value = line.substring(eq + 1)
                    if (key == "inputs") inputLines += value
                    else fields[key] = value
                }
                fun req(key: String): String =
                    fields[key] ?: throw IllegalArgumentException(key)

                val carParts = req("car").split(",")
                // 8 parts = pre-OBB recording (catalog/default body
                // size); 10 adds lengthMeters,widthMeters so playback
                // collides with the exact box the live race used.
                if (carParts.size != 8 && carParts.size != 10) return null
                val catalogCar = CarCatalog.byId(carParts[0])
                val car = CarSpec(
                    id = carParts[0],
                    displayName = catalogCar?.displayName ?: carParts[0],
                    maxSpeed = carParts[1].toFloat(),
                    acceleration = carParts[2].toFloat(),
                    brakePower = carParts[3].toFloat(),
                    steerRate = carParts[4].toFloat(),
                    grip = carParts[5].toFloat(),
                    radius = carParts[6].toFloat(),
                    nitroBoost = carParts[7].toFloat(),
                    carClass = catalogCar?.carClass ?: CarClass.SPORT,
                    priceCoins = catalogCar?.priceCoins ?: 0,
                    lengthMeters = if (carParts.size == 10) carParts[8].toFloat()
                        else catalogCar?.lengthMeters ?: 4.4f,
                    widthMeters = if (carParts.size == 10) carParts[9].toFloat()
                        else catalogCar?.widthMeters ?: 1.9f,
                )
                val trackParts = req("track").split(",")
                if (trackParts.size != 6) return null
                val catalogTrack = TrackCatalog.byId(trackParts[0])
                val points = req("points").split(";").map { pair ->
                    val xy = pair.split(",")
                    if (xy.size != 2) throw IllegalArgumentException("points")
                    Vec2(xy[0].toFloat(), xy[1].toFloat())
                }
                if (points.size < 3) return null
                val track = TrackSpec(
                    id = trackParts[0],
                    displayName = catalogTrack?.displayName ?: trackParts[0],
                    controlPoints = points,
                    roadHalfWidth = trackParts[1].toFloat(),
                    defaultSurface = SurfaceType.valueOf(trackParts[2]),
                    defaultWeather = Weather.valueOf(trackParts[3]),
                    recommendedLaps = trackParts[4].toInt(),
                    defaultTimeOfDay = TimeOfDay.valueOf(trackParts[5]),
                )
                val steps = mutableListOf<Int>()
                val declaredCount = req("stepCount").toInt()
                if (declaredCount < 0 || declaredCount > MAX_STEPS) return null
                for (line in inputLines) {
                    if (line.isEmpty()) continue
                    for (run in line.split(";")) {
                        val colon = run.indexOf(':')
                        if (colon <= 0) return null
                        val count = run.substring(0, colon).toInt()
                        val packed = run.substring(colon + 1).toInt()
                        if (count <= 0 || packed < 0 ||
                            steps.size + count > MAX_STEPS
                        ) return null
                        repeat(count) { steps += packed }
                    }
                }
                // Truncated or corrupted files are rejected whole,
                // never played back as a shorter/different race.
                if (steps.size != declaredCount ||
                    checksum(steps) != req("checksum").toInt()
                ) return null
                RaceReplay(
                    mode = RaceMode.valueOf(req("mode")),
                    track = track, playerCar = car,
                    weather = Weather.valueOf(req("weather")),
                    surface = SurfaceType.valueOf(req("surface")),
                    opponentCount = req("opponents").toInt(),
                    laps = req("laps").toInt(),
                    aiSkill = req("aiSkill").toFloat(),
                    countdownSeconds = req("countdown").toFloat(),
                    seed = req("seed").toLong(),
                    eliminationIntervalSeconds = req("elimination").toFloat(),
                    trackElements = req("elements").toBooleanStrict(),
                    timeOfDay = req("timeOfDay").ifEmpty { null }
                        ?.let { TimeOfDay.valueOf(it) },
                    fogDensity = req("fog").ifEmpty { null }?.toFloat(),
                    dynamicWeather = req("dynamicWeather").toBooleanStrict(),
                    weatherChangeSeconds = req("weatherChange").toFloat(),
                    // Optional: pre-preset recordings have no line.
                    difficulty = fields["difficulty"]?.ifEmpty { null }
                        ?.let { Difficulty.valueOf(it) },
                    // Optional: pre-assists recordings have no line
                    // and play back unassisted, as they were driven.
                    assists = fields["assists"]?.let { line ->
                        val parts = line.split(",")
                        if (parts.size != 3) return null
                        DrivingAssists(
                            steeringAssist = parts[0].toFloat()
                                .coerceIn(0f, 1f),
                            brakeAssist = parts[1].toBooleanStrict(),
                            autoAccelerate = parts[2].toBooleanStrict(),
                        )
                    } ?: DrivingAssists.OFF,
                    // Optional: pre-customization recordings have no
                    // line and play back stock, as they looked live.
                    playerCustomization = fields["customization"]
                        ?.let { line ->
                            val parts = line.split(",")
                            if (parts.size != 5) return null
                            CarCustomization(parts[0], parts[1], parts[2],
                                parts[3], parts[4]).normalized()
                        } ?: CarCustomization.DEFAULT,
                    steps = steps,
                    trailingReset = fields["trailingReset"]
                        ?.toBooleanStrict() ?: false,
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * Plays a [RaceReplay] back through a fresh engine. ui/ steps it with
 * real frame time exactly like a live race and renders [snapshot];
 * events drain the same way, so banners/sound cues replay too.
 * Playback speed is ui/'s choice: scale the frame dt it passes in.
 */
class RaceReplayPlayer(private val replay: RaceReplay) {
    private val engine = RaceSimulation(replay.config())
    private var index = 0
    private var accumulator = 0f
    private var trailingResetApplied = false

    val isFinished: Boolean get() = index >= replay.steps.size
    /** 0..1 through the recording (seek bar / progress cue). */
    val progress01: Float
        get() = if (replay.steps.isEmpty()) 1f
            else index.toFloat() / replay.steps.size

    fun step(frameDtSeconds: Float) {
        accumulator += frameDtSeconds.coerceIn(0f, 0.1f)
        while (accumulator >= RaceSimulation.FIXED_DT && !isFinished) {
            val packed = replay.steps[index++]
            // Reset was applied between steps live; applying it just
            // before this step reproduces the identical state point.
            if (replayStepHasReset(packed)) engine.resetPlayerToTrack()
            engine.step(RaceSimulation.FIXED_DT, unpackReplayInput(packed))
            accumulator -= RaceSimulation.FIXED_DT
        }
        if (isFinished) {
            accumulator = 0f
            if (replay.trailingReset && !trailingResetApplied) {
                trailingResetApplied = true
                engine.resetPlayerToTrack()
            }
        }
    }

    fun snapshot(): RaceSnapshot = engine.snapshot()
    fun drainEvents(): List<RaceEvent> = engine.drainEvents()
    /** Camera stays a free view choice during playback. */
    fun cycleCameraMode(): CameraMode = engine.cycleCameraMode()
}
