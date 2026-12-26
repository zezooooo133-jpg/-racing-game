package com.abdo.racing.engine

/**
 * Shared contracts between engine/ (Boda) and ui/ (the other assistant).
 * SHARED FILE: agree before changing anything here (see README rules).
 *
 * ui/ only ever touches these types plus [RaceEngine]. Ownership:
 * render/ (Boda) = physics, track, collision, camera, AI, timing
 * AND all 3D rendering, including the race scene and the garage car view.
 * ui/ (Compose) = menus, garage frame/screens, settings, results, saving
 * and motion around the renderer's view — it does not draw the 3D scene.
 */

/** One frame of player input. All values are analog so touch, tilt and
 *  gamepad controls in ui/ can feed the same contract. */
data class PlayerInput(
    /** -1 (full left) .. 1 (full right). */
    val steer: Float = 0f,
    /** 0..1 throttle. */
    val throttle: Float = 0f,
    /** 0..1 brake; held at standstill it becomes reverse. */
    val brake: Float = 0f,
    val nitro: Boolean = false,
    val handbrake: Boolean = false,
) {
    companion object { val NONE = PlayerInput() }
}

/** Static car performance. ui/ garage picks/upgrades these; engine simulates them. */
data class CarSpec(
    val id: String,
    val displayName: String,
    /** Top speed, m/s. */
    val maxSpeed: Float,
    /** Engine acceleration at full throttle, m/s^2. */
    val acceleration: Float,
    /** Brake deceleration, m/s^2. */
    val brakePower: Float,
    /** Max steering rate at low speed, rad/s. */
    val steerRate: Float,
    /** Lateral grip 0..1; lower = driftier. */
    val grip: Float,
    /** Wall/track-element collision radius, meters. Car-car uses the
     *  oriented lengthMeters x widthMeters box instead. */
    val radius: Float = 1.1f,
    /** Nitro boost multiplier on acceleration/top speed. */
    val nitroBoost: Float = 1.45f,
    /** Garage class for ui/ filtering; additive, defaults keep old code compiling. */
    val carClass: CarClass = CarClass.SPORT,
    /** Unlock price in coins (0 = owned from the start). ui/ owns the wallet. */
    val priceCoins: Int = 0,
    /** Body length nose-to-tail, meters. Car-car collision is an oriented
     *  box of lengthMeters x widthMeters aligned to the heading, so a
     *  drifting car presents its real footprint; render/ sizes the model
     *  and ui/ garage previews from the same numbers. Additive with
     *  defaults so old ui/ constructions keep compiling. */
    val lengthMeters: Float = 4.4f,
    /** Body width side-to-side, meters (see [lengthMeters]). */
    val widthMeters: Float = 1.9f,
)

/** Garage classes from the roadmap; ui/ groups/filters the catalog by these. */
enum class CarClass { STARTER, SPORT, DRIFT, MUSCLE, CLASSIC, RALLY, SUPERCAR, HYPER }

object CarCatalog {
    val STARTER = CarSpec("starter", "البداية", maxSpeed = 42f, acceleration = 14f,
        brakePower = 26f, steerRate = 2.6f, grip = 0.86f,
        carClass = CarClass.STARTER, priceCoins = 0, lengthMeters = 4.3f, widthMeters = 1.85f)
    val HATCH = CarSpec("hatch", "هاتشباك المدينة", maxSpeed = 45f, acceleration = 15.5f,
        brakePower = 28f, steerRate = 3.0f, grip = 0.88f, radius = 1.0f,
        carClass = CarClass.STARTER, priceCoins = 800, lengthMeters = 3.9f, widthMeters = 1.8f)
    val SEDAN = CarSpec("sedan", "سيدان عائلية", maxSpeed = 48f, acceleration = 16f,
        brakePower = 29f, steerRate = 2.7f, grip = 0.87f, radius = 1.15f,
        carClass = CarClass.STARTER, priceCoins = 1500, lengthMeters = 4.7f, widthMeters = 1.88f)
    val SPORT = CarSpec("sport", "رياضية", maxSpeed = 55f, acceleration = 19f,
        brakePower = 32f, steerRate = 2.9f, grip = 0.82f,
        carClass = CarClass.SPORT, priceCoins = 4000, lengthMeters = 4.45f, widthMeters = 1.92f)
    val DRIFT = CarSpec("drift", "دريفت", maxSpeed = 50f, acceleration = 18f,
        brakePower = 30f, steerRate = 3.3f, grip = 0.62f,
        carClass = CarClass.DRIFT, priceCoins = 4500, lengthMeters = 4.4f, widthMeters = 1.9f)
    val MUSCLE = CarSpec("muscle", "عضلات أمريكية", maxSpeed = 58f, acceleration = 22f,
        brakePower = 28f, steerRate = 2.4f, grip = 0.72f, radius = 1.2f, nitroBoost = 1.55f,
        carClass = CarClass.MUSCLE, priceCoins = 7000, lengthMeters = 5.0f, widthMeters = 2.0f)
    val CLASSIC = CarSpec("classic", "كلاسيك السبعينات", maxSpeed = 52f, acceleration = 17f,
        brakePower = 26f, steerRate = 2.8f, grip = 0.76f,
        carClass = CarClass.CLASSIC, priceCoins = 9000, lengthMeters = 5.1f, widthMeters = 2.02f)
    val RALLY = CarSpec("rally", "رالي ترابي", maxSpeed = 53f, acceleration = 20f,
        brakePower = 34f, steerRate = 3.2f, grip = 0.8f,
        carClass = CarClass.RALLY, priceCoins = 11000, lengthMeters = 4.3f, widthMeters = 1.92f)
    val GT = CarSpec("gt", "جي تي للمسافات", maxSpeed = 62f, acceleration = 21f,
        brakePower = 36f, steerRate = 2.8f, grip = 0.88f, nitroBoost = 1.5f,
        carClass = CarClass.SPORT, priceCoins = 16000, lengthMeters = 4.7f, widthMeters = 1.95f)
    val SUPERCAR = CarSpec("supercar", "خارقة", maxSpeed = 68f, acceleration = 25f,
        brakePower = 40f, steerRate = 3.0f, grip = 0.9f, nitroBoost = 1.6f,
        carClass = CarClass.SUPERCAR, priceCoins = 30000, lengthMeters = 4.6f, widthMeters = 2.0f)
    val HYPER = CarSpec("hyper", "هايبر المستقبل", maxSpeed = 76f, acceleration = 29f,
        brakePower = 45f, steerRate = 3.1f, grip = 0.92f, nitroBoost = 1.7f,
        carClass = CarClass.HYPER, priceCoins = 60000, lengthMeters = 4.7f, widthMeters = 2.05f)
    val DRIFT_PRO = CarSpec("drift_pro", "دريفت المحترفين", maxSpeed = 57f, acceleration = 21f,
        brakePower = 33f, steerRate = 3.5f, grip = 0.58f, nitroBoost = 1.5f,
        carClass = CarClass.DRIFT, priceCoins = 20000, lengthMeters = 4.45f, widthMeters = 1.95f)
    /** All 12 garage cars, cheapest first; ids are stable save-game keys. */
    val ALL = listOf(STARTER, HATCH, SEDAN, SPORT, DRIFT, MUSCLE, CLASSIC,
        RALLY, GT, DRIFT_PRO, SUPERCAR, HYPER)
    fun byId(id: String): CarSpec? = ALL.firstOrNull { it.id == id }
}

/** A track is control points for a closed spline plus road width.
 *  ui/ track-select shows these; engine builds the drivable road from them. */
data class TrackSpec(
    val id: String,
    val displayName: String,
    val controlPoints: List<Vec2>,
    val roadHalfWidth: Float = 9f,
    /** Surface ui/ preselects for this track (player can still override). */
    val defaultSurface: SurfaceType = SurfaceType.ASPHALT,
    /** Weather ui/ preselects for this track. */
    val defaultWeather: Weather = Weather.CLEAR,
    /** Laps ui/ preselects; longer tracks suggest fewer. */
    val recommendedLaps: Int = 3,
    /** Mood lighting ui/ preselects (player can override in RaceConfig). */
    val defaultTimeOfDay: TimeOfDay = TimeOfDay.SUNSET,
)

/** Time of day: mood lighting + fog base. Renderer owns the palette;
 *  engine resolves track default vs player override into the snapshot. */
enum class TimeOfDay { DAY, SUNSET, NIGHT }

/** Fog resolution shared by engine snapshot and ui/ preview. 0..1 density:
 *  night and rain stack; explicit RaceConfig.fogDensity overrides all. */
object RaceEnvironment {
    fun fogDensity(timeOfDay: TimeOfDay, weather: Weather): Float =
        fogDensity(timeOfDay, if (weather == Weather.RAIN) 1f else 0f)

    /** Fog from road wetness 0..1, so dynamic weather thickens and
     *  clears gradually instead of popping with the rain toggle. */
    fun fogDensity(timeOfDay: TimeOfDay, wetness01: Float): Float {
        val base = when (timeOfDay) {
            TimeOfDay.DAY -> 0.04f
            TimeOfDay.SUNSET -> 0.10f
            TimeOfDay.NIGHT -> 0.16f
        }
        return (base + wetness01.coerceIn(0f, 1f) * 0.22f).coerceIn(0f, 1f)
    }
}

object TrackCatalog {
    val CITY_LOOP = TrackSpec(
        id = "city_loop", displayName = "حلبة المدينة",
        controlPoints = listOf(
            Vec2(0f, -120f), Vec2(90f, -110f), Vec2(140f, -40f), Vec2(110f, 40f),
            Vec2(150f, 110f), Vec2(60f, 150f), Vec2(-40f, 120f), Vec2(-120f, 140f),
            Vec2(-150f, 40f), Vec2(-100f, -30f), Vec2(-140f, -100f), Vec2(-60f, -140f),
        ),
        defaultTimeOfDay = TimeOfDay.NIGHT,
    )
    val MOUNTAIN = TrackSpec(
        id = "mountain", displayName = "الطريق الجبلي",
        controlPoints = listOf(
            Vec2(0f, -160f), Vec2(70f, -90f), Vec2(30f, -10f), Vec2(110f, 50f),
            Vec2(70f, 130f), Vec2(-20f, 90f), Vec2(-90f, 150f), Vec2(-140f, 60f),
            Vec2(-70f, 0f), Vec2(-130f, -80f), Vec2(-60f, -150f),
        ),
        roadHalfWidth = 8f, defaultTimeOfDay = TimeOfDay.SUNSET,
    )
    val OVAL = TrackSpec(
        id = "oval", displayName = "المضمار البيضاوي",
        controlPoints = listOf(
            Vec2(0f, -90f), Vec2(120f, -80f), Vec2(170f, 0f), Vec2(120f, 80f),
            Vec2(0f, 90f), Vec2(-120f, 80f), Vec2(-170f, 0f), Vec2(-120f, -80f),
        ),
        roadHalfWidth = 11f, defaultTimeOfDay = TimeOfDay.DAY,
    )
    val COASTAL = TrackSpec(
        id = "coastal", displayName = "الطريق الساحلي",
        controlPoints = listOf(
            Vec2(0f, -150f), Vec2(110f, -130f), Vec2(170f, -50f), Vec2(130f, 30f),
            Vec2(180f, 100f), Vec2(90f, 160f), Vec2(-10f, 120f), Vec2(-90f, 170f),
            Vec2(-160f, 80f), Vec2(-110f, -10f), Vec2(-170f, -90f), Vec2(-80f, -160f),
        ),
        roadHalfWidth = 9.5f, defaultTimeOfDay = TimeOfDay.SUNSET,
    )
    val DESERT = TrackSpec(
        id = "desert", displayName = "رمال الصحراء",
        controlPoints = listOf(
            Vec2(0f, -170f), Vec2(130f, -140f), Vec2(190f, -30f), Vec2(120f, 60f),
            Vec2(170f, 150f), Vec2(40f, 180f), Vec2(-80f, 130f), Vec2(-180f, 160f),
            Vec2(-200f, 30f), Vec2(-120f, -60f), Vec2(-180f, -150f), Vec2(-70f, -180f),
        ),
        roadHalfWidth = 10f, defaultSurface = SurfaceType.DIRT, recommendedLaps = 2,
        defaultTimeOfDay = TimeOfDay.DAY,
    )
    val PORT = TrackSpec(
        id = "port", displayName = "ميناء الحاويات",
        controlPoints = listOf(
            Vec2(0f, -110f), Vec2(80f, -110f), Vec2(80f, -30f), Vec2(150f, -30f),
            Vec2(150f, 60f), Vec2(60f, 60f), Vec2(60f, 140f), Vec2(-50f, 140f),
            Vec2(-50f, 50f), Vec2(-140f, 50f), Vec2(-140f, -60f), Vec2(-60f, -110f),
        ),
        roadHalfWidth = 8.5f, defaultTimeOfDay = TimeOfDay.NIGHT,
    )
    val FOREST = TrackSpec(
        id = "forest", displayName = "درب الغابة",
        controlPoints = listOf(
            Vec2(0f, -140f), Vec2(60f, -80f), Vec2(20f, -10f), Vec2(100f, 40f),
            Vec2(60f, 120f), Vec2(-30f, 80f), Vec2(-80f, 150f), Vec2(-150f, 70f),
            Vec2(-90f, 0f), Vec2(-150f, -70f), Vec2(-70f, -130f),
        ),
        roadHalfWidth = 7.5f, defaultSurface = SurfaceType.GRAVEL,
        defaultWeather = Weather.RAIN, defaultTimeOfDay = TimeOfDay.DAY,
    )
    val PRO_CIRCUIT = TrackSpec(
        id = "pro_circuit", displayName = "الحلبة الاحترافية",
        controlPoints = listOf(
            Vec2(0f, -180f), Vec2(140f, -160f), Vec2(200f, -60f), Vec2(140f, 20f),
            Vec2(190f, 110f), Vec2(100f, 190f), Vec2(-20f, 150f), Vec2(-120f, 190f),
            Vec2(-200f, 90f), Vec2(-150f, -20f), Vec2(-210f, -120f), Vec2(-90f, -190f),
        ),
        roadHalfWidth = 10.5f, recommendedLaps = 5,
        defaultTimeOfDay = TimeOfDay.DAY,
    )
    /** All 8 tracks from the roadmap; ids are stable save-game keys. */
    val ALL = listOf(CITY_LOOP, MOUNTAIN, OVAL, COASTAL, DESERT, PORT, FOREST, PRO_CIRCUIT)
    fun byId(id: String): TrackSpec? = ALL.firstOrNull { it.id == id }
}

enum class RacePhase { COUNTDOWN, RACING, FINISHED }

/** Rendering quality tiers. ui/ settings exposes these and the renderer
 *  applies them; the engine only defines the contract (see docs/GRAPHICS.md).
 *  AUTO = renderer measures frame stability and picks a tier per device. */
enum class RenderQuality { AUTO, LOW, MEDIUM, HIGH }
// No ULTRA tier: the target device (Mali-G57 MC2, 2 cores) cannot reach it,
// so the contract does not advertise a level it cannot deliver.

/** Reflection technique. Real-time SSR is not viable on the target device
 *  (Infinix HOT 60 Pro+, Mali-G57 MC2 2-core); pre-baked cubemaps only. */
enum class ReflectionMode { OFF, CUBEMAP }

data class GraphicsSettings(
    val quality: RenderQuality = RenderQuality.AUTO,
    /** Internal render scale vs native panel. Target device panel is
     *  1224x2720 @144Hz; never render native — 720p internal + upscale
     *  (scale ~0.59 of the 1224 short side) is the MEDIUM baseline. */
    val renderScale: Float = 0.59f,
    /** Internal render height in px (short side, landscape); upscale to panel. */
    val internalRenderHeight: Int = 720,
    val shadows: Boolean = true,
    /** Hard cap on real shadow-casting lights: 1-2 on target device. */
    val maxShadowCasters: Int = 1,
    val particles: Boolean = true,
    /** OFF by default: reflections stay off until the device proves it can
     *  hold frame rate with them (AUTO may enable cubemap after measuring). */
    val reflectionMode: ReflectionMode = ReflectionMode.OFF,
    /** Simple single-layer PBR only; no multi-layer materials on target GPU. */
    val simplePbr: Boolean = true,
    /** OFF by default for the same reason; HIGH preset opts in explicitly. */
    val postEffects: Boolean = false,
    /** Target frame rate; renderer may drop effects to hold it.
     *  MEDIUM targets 60fps; HIGH targets 30fps with extra effects. */
    val targetFps: Int = 60,
) {
    companion object {
        /** Presets tuned for Infinix HOT 60 Pro+ (Helio G200, Mali-G57 MC2
         *  2-core, 8GB LPDDR4X, 1224x2720 144Hz). Scene is built on MEDIUM;
         *  HIGH is extra effects at 30fps, not the baseline. */
        fun preset(quality: RenderQuality): GraphicsSettings = when (quality) {
            RenderQuality.AUTO, RenderQuality.MEDIUM -> GraphicsSettings(
                quality = quality, renderScale = 0.59f, internalRenderHeight = 720,
                maxShadowCasters = 1, reflectionMode = ReflectionMode.OFF,
                postEffects = false, targetFps = 60,
            )
            RenderQuality.LOW -> GraphicsSettings(
                quality = quality, renderScale = 0.44f, internalRenderHeight = 540,
                shadows = false, maxShadowCasters = 0, particles = false,
                reflectionMode = ReflectionMode.OFF, postEffects = false, targetFps = 60,
            )
            // HIGH is the only preset that opts into cubemap reflections and
            // post effects, at 720p internal and a 30fps target.
            RenderQuality.HIGH -> GraphicsSettings(
                quality = quality, renderScale = 0.59f, internalRenderHeight = 720,
                maxShadowCasters = 2, reflectionMode = ReflectionMode.CUBEMAP,
                postEffects = true, targetFps = 30,
            )
        }
    }
}

/** Explicit game mode. Rules differ per mode (not just opponent count),
 *  so the mode is stated, never inferred. Implemented rules: QUICK_RACE /
 *  CAREER / DAILY_CHALLENGE = full field race (career points and the daily
 *  seed live in ModeRules.kt); TIME_TRIAL = solo vs the clock; DRIFT =
 *  solo with drift score/combo; ELIMINATION = last place is knocked out
 *  every [RaceConfig.eliminationIntervalSeconds] until one car remains. */
enum class RaceMode {
    QUICK_RACE, CAREER, TIME_TRIAL, ELIMINATION, DRIFT, DAILY_CHALLENGE
}

/** Weather at race start. Grip multiplier is applied by the physics. */
enum class Weather(val gripMultiplier: Float) {
    CLEAR(1f),
    /** Wet road: less lateral grip and longer braking. */
    RAIN(0.72f),
}

/** Road surface. Grip multiplier is applied by the physics. */
enum class SurfaceType(val gripMultiplier: Float, val dragMultiplier: Float) {
    ASPHALT(1f, 1f),
    /** Loose surface: slidey, draggy, lower top speed. */
    DIRT(0.68f, 2.2f),
    GRAVEL(0.8f, 1.5f),
}

/**
 * Difficulty preset ui/ offers as one select. A preset is more than
 * raw [RaceConfig.aiSkill]: harder fields also rubber-band less (the
 * gap you earn stays earned), make fewer human mistakes, and pay
 * more at settlement (see RaceSettlement) — easier fields stay close
 * and forgiving but pay less. Set [RaceConfig.difficulty] and the
 * preset wins over aiSkill; leave it null (career rounds, custom
 * races, old replays) and aiSkill + full rubber-banding apply
 * exactly as before.
 */
enum class Difficulty(
    val displayName: String,
    /** Centre of the AI skill spread (per-driver jitter ±0.09). */
    val aiSkill: Float,
    /** 0..1 rubber-band strength toward the player (1 = strongest). */
    val rubberBandStrength: Float,
    /** Multiplier on AI human-mistake rate. */
    val mistakeScale: Float,
    /** Multiplier on race coins + XP at settlement. */
    val rewardMultiplier: Float,
) {
    EASY("سهل", aiSkill = 0.45f, rubberBandStrength = 1f,
        mistakeScale = 1.7f, rewardMultiplier = 0.8f),
    NORMAL("عادي", aiSkill = 0.7f, rubberBandStrength = 0.65f,
        mistakeScale = 1f, rewardMultiplier = 1f),
    HARD("صعب", aiSkill = 0.85f, rubberBandStrength = 0.35f,
        mistakeScale = 0.65f, rewardMultiplier = 1.3f),
    PRO("محترف", aiSkill = 0.95f, rubberBandStrength = 0.12f,
        mistakeScale = 0.4f, rewardMultiplier = 1.6f),
}

/**
 * Optional driving assists for touch play (ui/ settings toggles).
 * All off by default, so a race without them behaves exactly as
 * before. Assists shape the player's input inside the simulation
 * (never the AI's), derive only from simulation state, and are
 * recorded in replays, so playback assists identically.
 * Steering/brake assist stand down in DRIFT mode, where sliding is
 * the point; auto-accelerate still applies there. None of them act
 * during the countdown, so launch revs stay the player's own.
 */
data class DrivingAssists(
    /** 0 = off .. 1 = strong: blends steering toward the road ahead.
     *  The player's own steering always keeps the larger say, and
     *  full opposite lock still wins most of the wheel. */
    val steeringAssist: Float = 0f,
    /** Brake for corners the player is arriving at too fast for
     *  (curvature + grip + tire wear, like the AI's estimate). */
    val brakeAssist: Boolean = false,
    /** Full throttle unless the player brakes or handbrakes, so
     *  touch play is steering + brake only. */
    val autoAccelerate: Boolean = false,
) {
    companion object {
        val OFF = DrivingAssists()
        /** One-toggle casual preset for ui/ ("مساعدات القيادة"). */
        val CASUAL = DrivingAssists(
            steeringAssist = 0.85f, brakeAssist = true,
            autoAccelerate = true)
    }
}

data class RaceConfig(
    val mode: RaceMode = RaceMode.QUICK_RACE,
    val track: TrackSpec = TrackCatalog.CITY_LOOP,
    val playerCar: CarSpec = CarCatalog.STARTER,
    val weather: Weather = Weather.CLEAR,
    val surface: SurfaceType = SurfaceType.ASPHALT,
    /** AI opponents. Ignored (forced 0) in TIME_TRIAL mode. */
    val opponentCount: Int = 5,
    val laps: Int = 3,
    /** 0..1 AI skill for custom/career races. Ignored when
     *  [difficulty] is set (the preset's skill wins). */
    val aiSkill: Float = 0.7f,
    /** Difficulty preset (skill + rubber-band + mistakes + rewards).
     *  Null = custom race on [aiSkill] with full rubber-banding,
     *  exactly the pre-preset behaviour. */
    val difficulty: Difficulty? = null,
    val countdownSeconds: Float = 3f,
    val seed: Long = 42L,
    /** ELIMINATION only: seconds between knockouts of the last-place car. */
    val eliminationIntervalSeconds: Float = 20f,
    /** Boost pads / nitro pickups / explosive barrels on track (see
     *  TrackElements.kt). On by default; ui/ can disable for pure laps. */
    val trackElements: Boolean = true,
    /** null = track's defaultTimeOfDay; set to override mood lighting. */
    val timeOfDay: TimeOfDay? = null,
    /** null = derived from time of day + weather (RaceEnvironment). */
    val fogDensity: Float? = null,
    /** Weather flips CLEAR <-> RAIN mid-race on a seeded schedule; the
     *  road wets and dries gradually (see RaceSnapshot.wetness01), so
     *  grip and fog follow the surface, not the toggle. Off by default:
     *  a fixed-weather race behaves exactly as before. */
    val dynamicWeather: Boolean = false,
    /** Mean seconds between dynamic-weather flips (seeded jitter
     *  ±35% around it, minimum 15s). Ignored unless dynamicWeather. */
    val weatherChangeSeconds: Float = 75f,
    /** Record the player's inputs for an exact deterministic replay
     *  (see Replay.kt; ui/ fetches it with [RaceEngine.replay]).
     *  On by default so every race can offer "watch replay"; while
     *  recording, inputs are quantized to 1% steps before physics so
     *  the recording is exactly what was simulated. */
    val recordReplay: Boolean = true,
    /** Driving assists for the player (see [DrivingAssists]);
     *  default all-off keeps legacy behaviour exactly. */
    val assists: DrivingAssists = DrivingAssists.OFF,
    /** Cosmetics fitted to the player's car (paint/wheels/spoiler/
     *  decal/neon from the garage); render/ draws them on the player
     *  car only. Default = stock look, exactly the pre-garage race. */
    val playerCustomization: CarCustomization = CarCustomization.DEFAULT,
) {
    /** AI skill centre actually used (preset wins over [aiSkill]). */
    val effectiveAiSkill: Float get() = difficulty?.aiSkill ?: aiSkill
    /** Rubber-band strength actually used (custom races: full). */
    val rubberBandStrength: Float get() = difficulty?.rubberBandStrength ?: 1f
    /** AI mistake-rate scale actually used (custom races: 1). */
    val mistakeScale: Float get() = difficulty?.mistakeScale ?: 1f
}

/** Immutable per-car view for rendering/HUD. Positions are world meters,
 *  heading is radians (0 = +X axis, counter-clockwise positive). */
data class CarSnapshot(
    val id: Int,
    val isPlayer: Boolean,
    val specId: String,
    val position: Vec2,
    val heading: Float,
    val velocity: Vec2,
    /** Signed forward speed, m/s (negative = reversing). */
    val forwardSpeed: Float,
    val drifting: Boolean,
    val offTrack: Boolean,
    val nitroActive: Boolean,
    /** 0..1 nitro tank. */
    val nitroTank: Float,
    val lap: Int,
    /** 1-based race position. */
    val positionInRace: Int,
    val finished: Boolean,
    val bestLapMs: Long?,
    val lastLapMs: Long?,
    /** ELIMINATION: knocked out; cruises slowly, no longer ranked live. */
    val eliminated: Boolean = false,
    /** Drift points banked so far (all modes; the score in DRIFT mode). */
    val driftScore: Long = 0L,
    /** Current drift combo multiplier, 1..5 (HUD flame/scale cue). */
    val driftCombo: Float = 1f,
    /** Just hit a boost pad (render flame / HUD cue, ~0.9s window). */
    val boostPadActive: Boolean = false,
    /** AI driving personality (null for the player); ui/ badges opponents. */
    val aiPersonality: AiPersonality? = null,
    /** Visual damage 0..1 from impacts/barrels; renderer dents/smokes,
     *  physics is unaffected (roadmap: visual damage, no death spiral). */
    val damage: Float = 0f,
    /** Signed sideways speed m/s (drift direction/strength for smoke,
     *  skid marks, tire audio and haptics). */
    val lateralSpeed: Float = 0f,
    /** 0..1 slide intensity: 0 straight, 1 full drift. Renderer scales
     *  smoke/skid darkness by it; ui/ can scale tire sound/haptics. */
    val driftIntensity: Float = 0f,
    /** Driving against the track direction at speed (HUD warning state;
     *  the one-shot PlayerWrongWay event still fires on entry). */
    val wrongWay: Boolean = false,
    /** Ms elapsed in the current lap (0 in countdown; HUD lap timer). */
    val currentLapMs: Long = 0L,
    /** Meters of race progress to the car directly ahead (null = leader).
     *  Progress-based, so it stays true through corners and lap wraps. */
    val gapToAheadMeters: Float? = null,
    /** Approx seconds to the car ahead at this car's current pace
     *  (null = leader); HUD "+1.2s" style. Estimate, not a timing loop. */
    val gapToAheadSeconds: Float? = null,
    /** Meters of race progress to the car directly behind (null = last). */
    val gapToBehindMeters: Float? = null,
    /** Timing sector the car is in now, 1..3 (HUD S1/S2/S3). */
    val currentSector: Int = 1,
    /** Last completed timing-sector time, ms (null before the first split). */
    val lastSectorMs: Long? = null,
    /** Best time per timing sector, 3 entries (null = not set yet). */
    val bestSectorMs: List<Long?> = emptyList(),
    /** Last split vs the previous best for that sector, ms
     *  (negative = improved; null = first time through). */
    val lastSectorDeltaMs: Long? = null,
    /** Slipstream strength 0..1 from the car ahead (HUD wind cue; the
     *  physics already applied the drag cut / top-speed gain). */
    val slipstream01: Float = 0f,
    /** Engine revs 0..1 (idle..redline) for ui/ engine audio pitch and
     *  the HUD rev bar; derived from speed, gear and throttle. */
    val engineRpm01: Float = 0f,
    /** Current gear 1..6 (0 = reverse); HUD/audio cue only. */
    val gear: Int = 1,
    /** Grid-launch grade, set at the green light (HUD banner cue). */
    val startQuality: StartQuality = StartQuality.NONE,
    /** True while the launch bonus/wheelspin window is still acting. */
    val launching: Boolean = false,
    /** Yaw rate rad/s from off-center impacts (0 = settled). Renderer
     *  can lean/smoke by it; ui/ haptics scale with |spinRate|, and a
     *  HUD "counter-steer" cue fits above ~0.8. */
    val spinRate: Float = 0f,
    /** Brake-light intensity 0..1 from the car's actual brake input
     *  (player and AI alike): full while braking forward or held at a
     *  standstill / creeping, fading out as the same input becomes a
     *  fast reverse. Renderer glows the rear lamps by it; ui/ can
     *  scale brake squeal / haptics. Off once finished/eliminated. */
    val brakeLight01: Float = 0f,
    /** Reverse lamp: the car is really reversing (forwardSpeed clearly
     *  negative) or the brake input is in its reverse zone at a crawl.
     *  Renderer draws the white lamp; ui/ can beep/haptic on entry. */
    val reverseLight: Boolean = false,
    /** Style points from clean overtakes / near misses (player only;
     *  0 for AI). Settlement turns them into capped bonus coins. */
    val styleScore: Long = 0L,
    /** Awarded overtakes so far (player only; see RaceEvent.Overtake). */
    val overtakes: Int = 0,
    /** Of those, close passes at speed (player only). */
    val nearMisses: Int = 0,
    /** On the last lap (never in ELIMINATION, which ends by knockout;
     *  false once finished). HUD white-flag / final-lap banner cue. */
    val isFinalLap: Boolean = false,
    /** Live delta vs this car's best time for the current timing
     *  sector, ms: negative = ahead of best-sector pace at this point
     *  of the sector, positive = behind. Null until a best exists for
     *  the sector (first lap) or once finished/eliminated. Estimate
     *  from sector progress, not a timing loop. */
    val liveDeltaMs: Long? = null,
    /** Sum of the three best sector times once all are set: the lap
     *  this car could do by stringing its best sectors together.
     *  Null until every sector has a best. */
    val theoreticalBestLapMs: Long? = null,
    /** Highest forward speed reached this race, m/s (results screen;
     *  frozen at the finish / elimination, 0 on the grid). */
    val topSpeed: Float = 0f,
    /** Distance actually driven this race, meters (odometer: counts
     *  reverse and off-track driving too, unlike race progress). */
    val distanceMeters: Float = 0f,
    /** Mean speed over the car's racing time, m/s (0 before green). */
    val averageSpeed: Float = 0f,
    /** Wall / car / barrel impacts counted once per contact (0.5s
     *  per-car cooldown, so one scrape is one collision). */
    val collisionCount: Int = 0,
    /** Time spent on nitro this race, ms. */
    val nitroTimeMs: Long = 0L,
    /** Time spent off the road this race, ms. */
    val offTrackTimeMs: Long = 0L,
    /** Tire wear 0..1 (0 = fresh, 1 = fully worn). Grows while
     *  racing — fastest drifting/sliding, extra under hard braking
     *  at speed, wheelspin and off-track running — and really costs
     *  grip: the physics grip multiplier falls smoothly from 1.0 at
     *  fresh toward ~0.82 at full wear, composing with weather and
     *  surface, for player and AI alike. Zero on the grid, frozen
     *  once finished/eliminated, reset on restart. HUD: show it as
     *  a tire bar/percentage (green -> amber -> red); the one-shot
     *  [RaceEvent.TireWorn] warnings fire at 50% and 80%. */
    val tireWear01: Float = 0f,
    /** Whole laps behind the classification leader's race progress
     *  (0 = on the lead lap). Progress-based, so a car is only a lap
     *  down once the leader has really covered a full extra lap of
     *  race distance — HUD tower / results "+1 LAP" cue. */
    val lapsDown: Int = 0,
    /** Blue flag: a car (nearly) a lap ahead is closing from behind
     *  to lap this one. AI cars yield for it (move to the edge away
     *  from the lapping car and lift, clean drivers most); for the
     *  player it is the HUD/banner cue to let the leader through.
     *  False in countdown, solo modes, and once finished/eliminated. */
    val blueFlag: Boolean = false,
    /** Yellow flag: a hazard car (stopped / spinning / wrong-way on
     *  the road, see [hazard]) is ahead within ~160m of track. AI
     *  cars lift and stay off nitro under it (clean drivers most);
     *  for the player it is the HUD/banner cue to slow down and
     *  expect a blocked road. Clears with hysteresis once the
     *  hazard is passed or moving again ([RaceEvent.GreenFlag]).
     *  False in countdown, solo modes, and once finished/eliminated. */
    val yellowFlag: Boolean = false,
    /** This car IS the hazard: stopped, spinning or wrong-way on
     *  the road for at least 0.5s (after a 6s launch grace, so the
     *  grid never flags itself). Cars approaching it get
     *  [yellowFlag]; ui/ can ring it on the minimap / warn its
     *  driver to get moving or reset to track. */
    val hazard: Boolean = false,
    /** Brake assist is braking for a corner right now (player only;
     *  HUD cue so the intervention is never silent). */
    val assistBraking: Boolean = false,
    /** Steering-assist contribution this step, -1..1 (player only,
     *  0 = not intervening); ui/ can lean a wheel/HUD cue by it. */
    val assistSteer: Float = 0f,
    /** Visual body roll, radians: positive = top of the body leaning
     *  toward the car's left (the +90° side of [heading]). Weight
     *  transfer from cornering: turning left rolls the body right
     *  (negative), with spring lag/overshoot so the mass feels real.
     *  Renderer rotates the body mesh around its forward axis by
     *  this; physics heading/position are unaffected. |value| stays
     *  under ~0.10 rad. Zero on the grid / in old previews. */
    val bodyRoll: Float = 0f,
    /** Visual body pitch, radians: positive = nose up (squat under
     *  acceleration / nitro), negative = nose dive under braking.
     *  Spring-smoothed from the car's real longitudinal acceleration,
     *  so it builds and settles like suspension, never snaps.
     *  Renderer rotates the body mesh around its lateral axis.
     *  Range about -0.075..+0.06 rad. */
    val bodyPitch: Float = 0f,
    /** Front-wheel visual steer angle, radians, same sign as the
     *  steer input (+ = wheels turned toward the car's left).
     *  Already speed-shaped: full lock (~0.58 rad) at a crawl,
     *  ~0.20 rad at top speed, and smoothed with the same heavy
     *  steering response physics uses, so wheels and heading agree.
     *  Renderer yaws the front wheel meshes by this. */
    val wheelSteer: Float = 0f,
    /** Wheel spin angle, radians, wrapped to [0, 2π). Advances with
     *  real forward speed (reverse runs it backward), spins faster
     *  under launch wheelspin and nearly locks under handbrake.
     *  Renderer rotates wheel meshes around their axle by this;
     *  at speed it aliases like a real wheel, which is fine. */
    val wheelSpin: Float = 0f,
    /** Smoothed longitudinal acceleration, m/s² (+ speeding up,
     *  - braking/drag). The same signal [bodyPitch] springs from;
     *  ui/ can drive haptics / engine-load audio / HUD g-meter. */
    val longitudinalAccel: Float = 0f,
    /** Smoothed lateral (cornering) acceleration, m/s², positive
     *  toward the car's left. The signal [bodyRoll] springs from;
     *  ui/ can scale tire squeal / haptics by |value|. */
    val lateralAccel: Float = 0f,
    /** Garage cosmetics fitted to this car (player only; null for AI,
     *  which keeps its stock tint). Render/ draws paint/neon/spoiler/
     *  decal/wheel rims from it; physics never reads it. */
    val customization: CarCustomization? = null,
) {
    /** True while the car has hit nothing and stayed on the road. */
    val cleanRace: Boolean get() = collisionCount == 0 && offTrackTimeMs == 0L

    /** This car's race summary, ready for settlement / results. */
    val telemetry: RaceTelemetry get() = RaceTelemetry(
        distanceMeters = distanceMeters, topSpeed = topSpeed,
        overtakes = overtakes, nearMisses = nearMisses,
        collisions = collisionCount, nitroTimeMs = nitroTimeMs,
        offTrackTimeMs = offTrackTimeMs,
    )
}

/**
 * One car's finished-race summary (player's, from
 * [CarSnapshot.telemetry]). Settlement folds it into lifetime stats
 * and achievements; ui/ shows it on the results screen. All fields
 * default to zero so older callers settle exactly as before.
 */
data class RaceTelemetry(
    val distanceMeters: Float = 0f,
    /** Highest forward speed reached, m/s. */
    val topSpeed: Float = 0f,
    val overtakes: Int = 0,
    val nearMisses: Int = 0,
    val collisions: Int = 0,
    val nitroTimeMs: Long = 0L,
    val offTrackTimeMs: Long = 0L,
)

/** One row of the live/final classification (result screen + HUD tower). */
data class StandingEntry(
    val position: Int,
    val carId: Int,
    val isPlayer: Boolean,
    val specId: String,
    val finished: Boolean,
    val eliminated: Boolean = false,
    /** Finish time once finished, else null. */
    val totalMs: Long? = null,
    val bestLapMs: Long? = null,
    /** Meters behind the leader's race progress (0 for the leader).
     *  A finished leader's progress is frozen at the finish, so gaps
     *  do not grow during the cool-down cruise. */
    val gapToLeaderMeters: Float = 0f,
    val driftScore: Long = 0L,
    /** Whole laps behind the leader (0 = lead lap); results "+1 LAP". */
    val lapsDown: Int = 0,
    /** Gap to the leader in seconds: exact finish gap for finished
     *  cars, pace estimate (gap meters / current speed) for live
     *  ones, 0 for the leader, null for eliminated cars. */
    val gapToLeaderSeconds: Float? = null,
    /** Finished cars only: ms behind the winner's finish time
     *  (0 for the winner, null while still racing / eliminated). */
    val finishGapMs: Long? = null,
)

/** Camera view ui/ cycles with one button; engine owns the framing. */
enum class CameraMode { CHASE, CHASE_FAR, HOOD }

/** How a car left the grid. Revving into the sweet zone during the
 *  countdown (see [CarSnapshot.engineRpm01]) earns PERFECT/GOOD and a
 *  short acceleration bonus; flooring it wheelspins and idling bogs
 *  down (both POOR). NONE = countdown too short to grade (previews). */
enum class StartQuality { NONE, POOR, GOOD, PERFECT }

data class CameraSnapshot(
    val position: Vec2,
    val heading: Float,
    /** Suggested zoom: renderer multiplies its base scale by this (speed widens view). */
    val zoom: Float,
    /** Active view; renderer hides the player car body in HOOD. */
    val mode: CameraMode = CameraMode.CHASE,
    /** Deterministic camera shake offset, world meters, to ADD to
     *  [position] when framing. Small vibration near top speed,
     *  stronger on nitro / off-track, a decaying thump after player
     *  impacts (wall / car / barrel). Computed inside the fixed
     *  simulation step from simulation state only — no wall clock,
     *  no randomness — so replays shake identically. Zero at rest. */
    val shakeOffset: Vec2 = Vec2.ZERO,
    /** Shake intensity 0..1 behind [shakeOffset]; ui/ can scale
     *  haptics / vignette by it. ~0 cruising, ~0.3 nitro at speed,
     *  up to 1 on a hard impact, decaying in well under a second. */
    val shake01: Float = 0f,
    /** Speed/nitro FOV cue 0..1: 0 at rest, ~0.55 at top speed,
     *  1 on nitro at speed. Renderer widens FOV (or pulls zoom)
     *  by it for the rush; smoothed so it never pops. */
    val fovKick01: Float = 0f,
)

/** Everything the renderer/HUD needs for one frame. Produced after each engine step. */
data class RaceSnapshot(
    val phase: RacePhase,
    /** Seconds left in countdown (0 when racing). */
    val countdownLeft: Float,
    /** Race clock, ms since green light. */
    val raceTimeMs: Long,
    val cars: List<CarSnapshot>,
    val camera: CameraSnapshot,
    /** Sampled centerline for drawing the road; constant during a race. */
    val trackCenterline: List<Vec2>,
    val roadHalfWidth: Float,
    val totalLaps: Int,
    val mode: RaceMode = RaceMode.QUICK_RACE,
    val weather: Weather = Weather.CLEAR,
    val surface: SurfaceType = SurfaceType.ASPHALT,
    /** ELIMINATION: ms until the next knockout (null in other modes). */
    val nextEliminationInMs: Long? = null,
    /** Cars still racing (not finished/eliminated); 0 = unset in previews. */
    val aliveCount: Int = 0,
    /** Boost pads / nitro pickups / barrels for rendering; empty when
     *  [RaceConfig.trackElements] is off. Positions are constant per race. */
    val trackElements: List<TrackElementSnapshot> = emptyList(),
    /** Resolved mood lighting (config override or track default). */
    val timeOfDay: TimeOfDay = TimeOfDay.SUNSET,
    /** Resolved fog 0..1 for renderer distance fade / ui preview. */
    val fogDensity: Float = 0f,
    /** True while ui/ has the race paused; step() advances nothing. */
    val paused: Boolean = false,
    /** Live classification in race order (result screen reads it as-is). */
    val standings: List<StandingEntry> = emptyList(),
    /** Road wetness 0..1: rises while it rains, dries slower after.
     *  Physics grip and fog already follow it; renderer darkens the
     *  asphalt / scales spray by it, HUD can show a wet-track cue. */
    val wetness01: Float = 0f,
    /** Dynamic weather only: what the sky flips to next (null = fixed
     *  weather or race over); HUD forecast banner with the countdown. */
    val upcomingWeather: Weather? = null,
    /** Dynamic weather only: ms until the flip (null like above). */
    val weatherChangeInMs: Long? = null,
    /** Fastest completed lap of the race so far (null before the first
     *  lap is completed); HUD purple-sector style banner. */
    val fastestLapMs: Long? = null,
    /** Car holding [fastestLapMs] (null like above). */
    val fastestLapCarId: Int? = null,
    /** Difficulty preset this race runs (null = custom/career);
     *  HUD badge + settlement reward multiplier source. */
    val difficulty: Difficulty? = null,
    /** Car currently leading the classification (null only in empty
     *  previews); HUD tower / leader banner without scanning cars. */
    val leaderCarId: Int? = null,
    /** Assists this race runs (HUD badge / settings echo). */
    val assists: DrivingAssists = DrivingAssists.OFF,
) {
    val player: CarSnapshot get() = cars.first { it.isPlayer }
}

/** One-shot things ui/ reacts to (sound, haptics, banners). Drain after each step. */
sealed interface RaceEvent {
    data class CountdownTick(val secondsLeft: Int) : RaceEvent
    data object GreenLight : RaceEvent
    /** A car left the grid; ui/ banners the player's [quality] and can
     *  sting AI launches. Fires once per car at the green light. */
    data class RaceStart(val carId: Int, val quality: StartQuality) : RaceEvent
    data class LapCompleted(val carId: Int, val lap: Int, val lapMs: Long, val isBest: Boolean) : RaceEvent
    /** Timing-sector split (sector 1..3); [deltaVsBestMs] negative = faster
     *  than that car's previous best for the sector (null = first time). */
    data class SectorCompleted(val carId: Int, val sector: Int, val sectorMs: Long,
        val deltaVsBestMs: Long? = null, val isBestSector: Boolean = false) : RaceEvent
    data class CarFinished(val carId: Int, val positionInRace: Int, val totalMs: Long) : RaceEvent
    /** ELIMINATION knockout; [remainingCount] cars are still alive after it. */
    data class CarEliminated(val carId: Int, val positionInRace: Int, val remainingCount: Int) : RaceEvent
    data class Collision(val carId: Int, val impactSpeed: Float, val withWall: Boolean,
        /** World position of the impact (sparks/camera shake origin). */
        val position: Vec2 = Vec2.ZERO) : RaceEvent
    data object PlayerWrongWay : RaceEvent
    /** Player used reset-to-track (sound/haptic cue; car is stopped on the
     *  centerline at its last known progress, no shortcut gain). */
    data object PlayerResetToTrack : RaceEvent
    /** Car crossed a boost pad and got the impulse (sound/flame cue). */
    data class BoostPadHit(val carId: Int) : RaceEvent
    /** Car collected a nitro pickup (tank refilled). */
    data class NitroPickup(val carId: Int) : RaceEvent
    /** Car touched an explosive barrel; blast already applied. */
    data class BarrelExploded(val carId: Int, val position: Vec2) : RaceEvent
    /** Dynamic weather flipped; wetness (and grip) follow gradually. */
    data class WeatherChanged(val weather: Weather) : RaceEvent
    /** Player cleanly passed [opponentId] at speed and earned [points]
     *  style points; [nearMiss] = close pass (extra points). At most
     *  one award per opponent per 10s, so yo-yoing cannot farm it. */
    data class Overtake(val opponentId: Int, val points: Int,
        val nearMiss: Boolean = false) : RaceEvent
    /** Player's race position settled at [position] (held ~0.6s, so
     *  pack flicker never banners); [gained] = moved up the order. */
    data class PlayerPositionChanged(val position: Int,
        val gained: Boolean) : RaceEvent
    /** A car took the race's fastest lap (fires for the first completed
     *  lap too, and again whenever the holder changes). */
    data class FastestLap(val carId: Int, val lapMs: Long) : RaceEvent
    /** A car started its last lap (white flag; ui/ banners the player's,
     *  can sting the leader's). Fires once per car; a 1-lap race fires
     *  it at the green light. Never in ELIMINATION. */
    data class FinalLap(val carId: Int) : RaceEvent
    /** A car's tires crossed a wear threshold: fires once per car at
     *  50% wear and once at 80% ([wear01] is the threshold crossed,
     *  0.5f / 0.8f). ui/ banners/warns the player ("الإطارات
     *  بتتاكل" / "الإطارات خلصت تقريبًا") and can sting AI cars;
     *  the live value is [CarSnapshot.tireWear01] for the HUD bar. */
    data class TireWorn(val carId: Int, val wear01: Float) : RaceEvent
    /** Blue flag shown to [carId]: [lappingCarId], (nearly) a lap
     *  ahead, is closing from behind to lap it. Fires once when the
     *  flag comes out for a given lapping car (again if it clears
     *  and a car comes round once more). AI cars yield on their own;
     *  ui/ banners/warns when [carId] is the player. The steady
     *  state is [CarSnapshot.blueFlag]. */
    data class BlueFlag(val carId: Int, val lappingCarId: Int) : RaceEvent
    /** Yellow flag shown to [carId]: [hazardCarId] is stopped /
     *  spinning / wrong-way on the road ahead. Fires once when the
     *  flag comes out for a given hazard car. AI cars lift on
     *  their own; ui/ banners/warns when [carId] is the player.
     *  The steady state is [CarSnapshot.yellowFlag]. */
    data class YellowFlag(val carId: Int, val hazardCarId: Int) : RaceEvent
    /** [carId]'s yellow flag cleared (hazard passed or moving
     *  again): racing resumes. ui/ can banner "green" for the
     *  player; never fires without a preceding [YellowFlag]. */
    data class GreenFlag(val carId: Int) : RaceEvent
}

/**
 * The engine facade ui/ drives:
 *   val engine = RaceEngine.create(config)
 *   each frame: engine.step(frameDtSeconds, input); draw(engine.snapshot())
 *   react to engine.drainEvents()
 */
interface RaceEngine {
    /** Advance by real frame time; internally fixed-stepped for determinism. */
    fun step(frameDtSeconds: Float, playerInput: PlayerInput)
    fun snapshot(): RaceSnapshot
    fun drainEvents(): List<RaceEvent>
    /** Reset to the grid with the same config (ui/ "restart race"). */
    fun restart()
    /** Put the player back on the centerline facing the driving direction,
     *  stopped, at the last known progress (ui/ "reset car" button for a
     *  stuck/flipped/wrong-way car). No-op in countdown or after finish. */
    fun resetPlayerToTrack() {}
    /** Pause/resume (ui/ pause menu, app backgrounded). While paused step()
     *  is a no-op and the accumulator is dropped, so resuming never lurches
     *  forward; countdown, timers and elimination all freeze with the race. */
    fun setPaused(paused: Boolean) {}
    fun isPaused(): Boolean = false
    /** Switch camera view (ui/ camera button); persists across restart. */
    fun setCameraMode(mode: CameraMode) {}
    fun cameraMode(): CameraMode = CameraMode.CHASE
    /** CHASE -> CHASE_FAR -> HOOD -> CHASE; returns the new mode. */
    fun cycleCameraMode(): CameraMode = CameraMode.CHASE
    /** The race so far as a replayable recording (null when
     *  [RaceConfig.recordReplay] is off). Safe to call mid-race or
     *  after the finish; restart starts a fresh recording. */
    fun replay(): RaceReplay? = null

    companion object {
        fun create(config: RaceConfig): RaceEngine = RaceSimulation(config)
    }
}
