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
    /** Collision radius, meters. */
    val radius: Float = 1.1f,
    /** Nitro boost multiplier on acceleration/top speed. */
    val nitroBoost: Float = 1.45f,
)

object CarCatalog {
    val STARTER = CarSpec("starter", "البداية", maxSpeed = 42f, acceleration = 14f,
        brakePower = 26f, steerRate = 2.6f, grip = 0.86f)
    val SPORT = CarSpec("sport", "رياضية", maxSpeed = 55f, acceleration = 19f,
        brakePower = 32f, steerRate = 2.9f, grip = 0.82f)
    val DRIFT = CarSpec("drift", "دريفت", maxSpeed = 50f, acceleration = 18f,
        brakePower = 30f, steerRate = 3.3f, grip = 0.62f)
    val SUPERCAR = CarSpec("supercar", "خارقة", maxSpeed = 68f, acceleration = 25f,
        brakePower = 40f, steerRate = 3.0f, grip = 0.9f, nitroBoost = 1.6f)
    val ALL = listOf(STARTER, SPORT, DRIFT, SUPERCAR)
}

/** A track is control points for a closed spline plus road width.
 *  ui/ track-select shows these; engine builds the drivable road from them. */
data class TrackSpec(
    val id: String,
    val displayName: String,
    val controlPoints: List<Vec2>,
    val roadHalfWidth: Float = 9f,
)

object TrackCatalog {
    val CITY_LOOP = TrackSpec(
        id = "city_loop", displayName = "حلبة المدينة",
        controlPoints = listOf(
            Vec2(0f, -120f), Vec2(90f, -110f), Vec2(140f, -40f), Vec2(110f, 40f),
            Vec2(150f, 110f), Vec2(60f, 150f), Vec2(-40f, 120f), Vec2(-120f, 140f),
            Vec2(-150f, 40f), Vec2(-100f, -30f), Vec2(-140f, -100f), Vec2(-60f, -140f),
        ),
    )
    val MOUNTAIN = TrackSpec(
        id = "mountain", displayName = "الطريق الجبلي",
        controlPoints = listOf(
            Vec2(0f, -160f), Vec2(70f, -90f), Vec2(30f, -10f), Vec2(110f, 50f),
            Vec2(70f, 130f), Vec2(-20f, 90f), Vec2(-90f, 150f), Vec2(-140f, 60f),
            Vec2(-70f, 0f), Vec2(-130f, -80f), Vec2(-60f, -150f),
        ),
        roadHalfWidth = 8f,
    )
    val OVAL = TrackSpec(
        id = "oval", displayName = "المضمار البيضاوي",
        controlPoints = listOf(
            Vec2(0f, -90f), Vec2(120f, -80f), Vec2(170f, 0f), Vec2(120f, 80f),
            Vec2(0f, 90f), Vec2(-120f, 80f), Vec2(-170f, 0f), Vec2(-120f, -80f),
        ),
        roadHalfWidth = 11f,
    )
    val ALL = listOf(CITY_LOOP, MOUNTAIN, OVAL)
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

data class RaceConfig(
    val mode: RaceMode = RaceMode.QUICK_RACE,
    val track: TrackSpec = TrackCatalog.CITY_LOOP,
    val playerCar: CarSpec = CarCatalog.STARTER,
    val weather: Weather = Weather.CLEAR,
    val surface: SurfaceType = SurfaceType.ASPHALT,
    /** AI opponents. Ignored (forced 0) in TIME_TRIAL mode. */
    val opponentCount: Int = 5,
    val laps: Int = 3,
    /** 0..1 AI skill; ui/ difficulty select maps onto this. */
    val aiSkill: Float = 0.7f,
    val countdownSeconds: Float = 3f,
    val seed: Long = 42L,
    /** ELIMINATION only: seconds between knockouts of the last-place car. */
    val eliminationIntervalSeconds: Float = 20f,
)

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
)

data class CameraSnapshot(
    val position: Vec2,
    val heading: Float,
    /** Suggested zoom: renderer multiplies its base scale by this (speed widens view). */
    val zoom: Float,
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
) {
    val player: CarSnapshot get() = cars.first { it.isPlayer }
}

/** One-shot things ui/ reacts to (sound, haptics, banners). Drain after each step. */
sealed interface RaceEvent {
    data class CountdownTick(val secondsLeft: Int) : RaceEvent
    data object GreenLight : RaceEvent
    data class LapCompleted(val carId: Int, val lap: Int, val lapMs: Long, val isBest: Boolean) : RaceEvent
    data class CarFinished(val carId: Int, val positionInRace: Int, val totalMs: Long) : RaceEvent
    /** ELIMINATION knockout; [remainingCount] cars are still alive after it. */
    data class CarEliminated(val carId: Int, val positionInRace: Int, val remainingCount: Int) : RaceEvent
    data class Collision(val carId: Int, val impactSpeed: Float, val withWall: Boolean) : RaceEvent
    data object PlayerWrongWay : RaceEvent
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

    companion object {
        fun create(config: RaceConfig): RaceEngine = RaceSimulation(config)
    }
}
