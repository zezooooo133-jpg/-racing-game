package com.abdo.racing.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.RaceResultView
import com.abdo.racing.app.core.RaceRunnerFactory
import com.abdo.racing.app.core.RaceSession
import com.abdo.racing.app.core.RaceSetup
import com.abdo.racing.app.core.RealRaceRunnerFactory
import com.abdo.racing.app.core.ScriptedRaceRunner
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.GameModes
import com.abdo.racing.app.data.Progression
import com.abdo.racing.app.data.Rewards
import com.abdo.racing.app.data.TrackMetaCatalog
import com.abdo.racing.app.data.UpgradePart
import com.abdo.racing.app.ui.render.GarageRenderHost
import com.abdo.racing.app.ui.render.RaceRenderHost
import com.abdo.racing.app.ui.render.RenderHostConfig
import com.abdo.racing.engine.CameraMode
import com.abdo.racing.engine.PlayerInput
import com.abdo.racing.app.ui.screens.CarSelectScreen
import com.abdo.racing.app.ui.screens.CareerScreen
import com.abdo.racing.app.ui.screens.GarageScreen
import com.abdo.racing.app.ui.screens.MenuScreen
import com.abdo.racing.app.ui.screens.RaceScreen
import com.abdo.racing.app.ui.screens.ResultScreen
import com.abdo.racing.app.ui.screens.SettingsScreen
import com.abdo.racing.app.ui.theme.RacingTheme
import com.abdo.racing.engine.RaceConfig
import com.abdo.racing.engine.RacePhase
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the real composables headlessly and writes one PNG per screen.
 *
 * Which screens run is chosen at run time: -Dshots.screens=menu,garage
 * so a batch can be small. Each screen is written the moment it is captured,
 * so a later failure never loses an earlier file.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class ScreenshotHarness {

    private val outDir: File = File(System.getProperty("shots.dir") ?: "/tmp/shots").apply { mkdirs() }

    private val scripted: RaceRunnerFactory = RaceRunnerFactory { config: RaceConfig ->
        ScriptedRaceRunner(
            trackSpec = config.track,
            playerSpecId = config.playerCar.id,
            phase = RacePhase.RACING,
            raceTimeMs = 74_320L,
            playerLap = 2,
            totalLaps = config.laps,
            playerPosition = 2,
            opponentCount = config.opponentCount,
            playerSpeedMps = config.playerCar.maxSpeed * 0.82f,
        )
    }

    private fun newGame(): GameState = GameState(ApplicationProvider.getApplicationContext(), scripted)

    private fun capture(name: String, content: @Composable () -> Unit) {
        // A screen that never disposes (the harness finishes activities without
        // running Compose disposal) would otherwise leave its renderer attached
        // and the next screen would draw the previous one's surface.
        com.abdo.racing.app.ui.render.RenderBridge.detach()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val view = ComposeView(activity)
        activity.setContentView(view)
        view.setContent { RacingTheme { content() } }
        shadowOf(Looper.getMainLooper()).idle()

        val width = 2400
        val height = 1080
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        repeat(3) { shadowOf(Looper.getMainLooper()).idle() }

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        FileOutputStream(File(outDir, "$name.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        activity.finish()
    }

    private fun raceGame(countdown: Boolean = false, paused: Boolean = false): GameState {
        val game = newGame()
        if (!countdown && !paused) {
            game.startRace()
            return game
        }
        val mode = GameModes.of(game.modeId)
        val track = TrackMetaCatalog.spec(game.trackId)
        val car = game.tunedSpec(game.save.garage.selectedCarId)
        game.session = RaceSession(
            config = RaceSetup.config(track, car, mode, game.settings.weather, mode.laps),
            trackId = game.trackId,
            mode = mode,
            carId = car.id,
            runner = ScriptedRaceRunner(
                trackSpec = track,
                playerSpecId = car.id,
                phase = if (countdown) RacePhase.COUNTDOWN else RacePhase.RACING,
                countdownLeft = if (countdown) 2.4f else 0f,
                playerLap = if (countdown) 1 else 2,
                totalLaps = mode.laps,
                playerPosition = 3,
                opponentCount = mode.opponents,
                playerSpeedMps = if (countdown) 0f else car.maxSpeed * 0.8f,
            ),
        )
        return game
    }

    private fun resultGame(): GameState {
        val game = newGame()
        val before = game.profile
        val levelBefore = Progression.levelFor(before.totalXp)
        val levelAfter = Progression.levelFor(before.totalXp + 140)
        game.result = RaceResultView(
            trackNameAr = "حلبة المدينة",
            trackNameEn = "City loop",
            modeNameAr = "سباق سريع",
            modeNameEn = "Quick race",
            carNameAr = "نمر",
            carNameEn = "Nimr",
            position = 2,
            totalRacers = 6,
            totalLaps = 3,
            totalMs = 214_880L,
            bestLapMs = 68_940L,
            lapTimesMs = listOf(72_410L, 68_940L, 73_530L),
            topSpeedKph = 148,
            finished = true,
            rewards = Rewards(coins = 245, xp = 140),
            coinsBefore = before.coins,
            coinsAfter = before.coins + 245,
            xpBefore = before.totalXp,
            xpAfter = before.totalXp + 140,
            levelBefore = levelBefore,
            levelAfter = levelAfter,
            unlocks = Progression.unlocksBetween(levelBefore, levelAfter),
            newBestLap = true,
            newBestRace = false,
            placementCoins = 180,
            driftCoins = 45,
            achievementCoins = 20,
            newAchievements = listOf("أول فوز"),
        )
        return game
    }

    private fun garageGame(): GameState {
        val game = newGame()
        game.buyUpgrade(game.save.garage.selectedCarId, UpgradePart.ENGINE)
        game.buyUpgrade(game.save.garage.selectedCarId, UpgradePart.TIRES)
        return game
    }

    /** A save at [level], so screens that gate on progression show what a
     *  player who has actually played sees. */
    private fun levelGame(level: Int = 5): GameState {
        val game = newGame()
        game.save = game.save.copy(
            profile = game.save.profile.copy(
                totalXp = Progression.totalXpForLevel(level),
                coins = 3_400,
            ),
        )
        return game
    }

    /** One cup finished, one part-raced, two still locked. */
    private fun careerGame(): GameState {
        val game = levelGame(6)
        game.save = game.save.copy(
            career = mapOf(
                "rookie_cup" to com.abdo.racing.engine.CareerProgress(
                    "rookie_cup", nextRound = 3, points = 58, wins = 2, podiums = 3,
                ),
                "street_cup" to com.abdo.racing.engine.CareerProgress(
                    "street_cup", nextRound = 2, points = 40, wins = 1, podiums = 2,
                ),
            ),
        )
        return game
    }

    private fun maxedGame(): GameState {
        val game = newGame()
        val id = game.save.garage.selectedCarId
        // Coins to spend on a full engine tune, then buy every level.
        game.save = game.save.copy(profile = game.save.profile.copy(coins = 20_000))
        repeat(5) { game.buyUpgrade(id, UpgradePart.ENGINE) }
        repeat(5) { game.buyUpgrade(id, UpgradePart.TIRES) }
        return game
    }

    private val screens: Map<String, () -> Unit> = mapOf(
        "menu" to { capture("01-menu") { MenuScreen(newGame()) } },
        "carselect" to { capture("02-car-select") { CarSelectScreen(newGame()) } },
        "garage" to { capture("03-garage") { GarageScreen(garageGame()) } },
        "settings" to { capture("04-settings") { SettingsScreen(newGame()) } },
        "race" to { capture("05-race-hud") { RaceScreen(raceGame(), driveFrames = false) } },
        "countdown" to { capture("06-race-countdown") { RaceScreen(raceGame(countdown = true), driveFrames = false) } },
        "paused" to { capture("07-race-paused") { RaceScreen(raceGame(paused = true), startPaused = true, driveFrames = false) } },
        "result" to { capture("08-result") { ResultScreen(resultGame()) } },
        "tracks" to { capture("09-tracks-open") { MenuScreen(newGame(), tracksExpanded = true) } },
        "maxed" to { capture("10-garage-maxed") { GarageScreen(maxedGame()) } },
        "career" to { capture("16-career") { CareerScreen(careerGame()) } },
        "menu-modes" to { capture("17-menu-modes") { MenuScreen(levelGame(5)) } },
    )

    /** Draws a renderer View on its own, so the shot shows what render/ draws
     *  rather than the app's stand-in. */
    private fun captureView(name: String, make: (android.content.Context) -> android.view.View) {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val view = make(activity)
        val width = 2400
        val height = 1080
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        (view as? com.abdo.racing.app.ui.render.RenderHost)?.push()
        shadowOf(Looper.getMainLooper()).idle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        FileOutputStream(File(outDir, "$name.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        activity.finish()
    }

    /**
     * A race running on the real engine, driven for [seconds] at full throttle,
     * so the frame is the simulation's own state rather than a fixture.
     */
    private fun realRaceGame(
        seconds: Float,
        camera: CameraMode = CameraMode.CHASE,
        timeOfDay: com.abdo.racing.engine.TimeOfDay? = null,
    ): GameState {
        val game = GameState(ApplicationProvider.getApplicationContext(), RealRaceRunnerFactory)
        // Highest preset the engine offers, so the pictures show the renderer's
        // ceiling rather than our default.
        game.save = game.save.copy(
            settings = game.save.settings.copy(
                graphics = com.abdo.racing.engine.GraphicsSettings.preset(
                    com.abdo.racing.engine.RenderQuality.HIGH,
                ),
            ),
        )
        game.startRace(timeOfDay = timeOfDay)
        val session = game.session!!
        session.setCameraMode(camera)
        repeat((seconds * 60f).toInt()) {
            session.advance(1f / 60f, PlayerInput(throttle = 1f))
        }
        return game
    }

    @Test(timeout = 300_000)
    fun captureAll() {
        // Screens are captured with the live renderer detached (its frame loop
        // never lets this looper idle); the renderer gets its own shots below.
        // 3D captures first, with the live renderer attached in static mode.
        RenderHostConfig.staticCapture = true
        System.setProperty("renderer.attach", "on")
        val wanted = (System.getProperty("shots.screens") ?: screens.keys.joinToString(","))
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if ("race3d-clean" in wanted) {
            val game = realRaceGame(seconds = 9f, timeOfDay = com.abdo.racing.engine.TimeOfDay.SUNSET)
            val session = game.session!!
            println("RENDER-3D t=${session.snapshot.raceTimeMs}ms cars=${session.snapshot.cars.size} " +
                "speed=${session.snapshot.player.forwardSpeed} camera=${session.snapshot.camera.mode} " +
                "tod=${session.snapshot.timeOfDay} fog=${session.snapshot.fogDensity}")
            captureView("12-3d-race-clean") { ctx ->
                RaceRenderHost(ctx, { session.snapshot }, { game.settings.graphics })
            }
        }
        if ("race3d-paused" in wanted) {
            // Paused, with the renderer attached in static mode: the pause
            // sheet over a real race frame rather than over the stand-in.
            val game = realRaceGame(seconds = 6f)
            capture("20-3d-paused") { RaceScreen(game, startPaused = true, driveFrames = false) }
        }
        if ("race3d-countdown" in wanted) {
            // Zero seconds driven: the session is still in COUNTDOWN, so this is
            // the real renderer with the real countdown overlay on top of it.
            val game = realRaceGame(seconds = 0f)
            capture("18-3d-countdown") { RaceScreen(game, driveFrames = false) }
        }
        if ("race3d-hud" in wanted) {
            val game = realRaceGame(seconds = 9f)
            capture("13-3d-race-hud") { RaceScreen(game, driveFrames = false) }
        }
        if ("race3d-sunset" in wanted) {
            val game = realRaceGame(seconds = 9f, timeOfDay = com.abdo.racing.engine.TimeOfDay.SUNSET)
            capture("15-3d-race-sunset") { RaceScreen(game, driveFrames = false) }
        }
        // No HOOD capture on purpose: the renderer projects the road and its
        // lane markings from a chase distance, so a camera on the bonnet has no
        // road under it (the frame is a black slab plus floating markings). The
        // view is not offered to the player until that changes; see
        // docs/UI-INTEGRATION.md, "Camera modes".
        RenderHostConfig.staticCapture = false
        System.setProperty("renderer.attach", "off")

        if ("race-renderer" in wanted) {
            val game = raceGame()
            val session = game.session!!
            // A snapshot at t=0 has every car still on the grid; drive the
            // session on so the shot shows a race in progress rather than the
            // starting frame.
            repeat(120) { session.advance(1f / 60f, com.abdo.racing.engine.PlayerInput()) }
            val snap = session.snapshot
            val cam = snap.camera
            println("RENDERER-SNAP t=${snap.raceTimeMs}ms cars=${snap.cars.size} " +
                "camera=(${cam.position.x},${cam.position.y}) heading=${cam.heading} zoom=${cam.zoom} " +
                "player=" + snap.cars.filter { it.isPlayer }.joinToString {
                    "(${it.position.x},${it.position.y})"
                })
            captureView("11-race-renderer") { ctx ->
                RaceRenderHost(ctx, { session.snapshot }, { game.settings.graphics })
            }
        }
        if ("garage-renderer" in wanted) {
            val game = garageGame()
            val id = game.save.garage.selectedCarId
            // Diagnostic knob: the triangle budget the loader is allowed is a
            // quality-tier decision, so it can be raised for one capture.
            val quality = System.getProperty("shots.quality", "")?.takeIf { it.isNotBlank() }
                ?.let { runCatching { com.abdo.racing.engine.RenderQuality.valueOf(it) }.getOrNull() }
            captureView("12-garage-renderer") { ctx ->
                GarageRenderHost(
                    context = ctx,
                    spec = { game.tunedSpec(id) },
                    paint = { CarMetaCatalog.of(id).paint.toInt() },
                    graphics = {
                        if (quality == null) game.settings.graphics
                        else com.abdo.racing.engine.GraphicsSettings.preset(quality)
                    },
                    // Diagnostic: point this at any GLB in assets/models with
                    // -Dshots.model=... to photograph the loader's output.
                    // Null (the shipped state) keeps the stylized body.
                    modelPath = System.getProperty("shots.model", "")?.takeIf { it.isNotBlank() },
                )
            }
        }
        val failures = StringBuilder()
        for (key in wanted) {
            val block = screens[key] ?: continue
            try {
                block()
            } catch (t: Throwable) {
                failures.append(key).append(": ").append(t.message).append('\n')
            }
        }
        if (failures.isNotEmpty()) {
            throw AssertionError("capture failures:\n$failures")
        }
    }
}
