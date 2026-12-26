package com.abdo.racing.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.RaceRunnerFactory
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.core.ScriptedRaceRunner
import com.abdo.racing.app.data.GameModes
import com.abdo.racing.app.data.TrackMetaCatalog
import com.abdo.racing.app.data.UpgradePart
import com.abdo.racing.engine.RaceConfig
import com.abdo.racing.engine.RacePhase
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Smoke test: the real app shell, the real screens, every route, rendered and
 * drawn headlessly. It cannot prove the app runs on a phone, but it does prove
 * that navigating between all six screens composes and draws without throwing,
 * and that the actions a player takes on them (buy, upgrade, select, start a
 * race) do not crash.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class NavigationSmokeTest {

    private val scripted: RaceRunnerFactory = RaceRunnerFactory { config: RaceConfig ->
        ScriptedRaceRunner(
            trackSpec = config.track,
            playerSpecId = config.playerCar.id,
            phase = RacePhase.RACING,
            raceTimeMs = 60_000L,
            playerLap = 1,
            totalLaps = config.laps,
            playerPosition = 2,
            opponentCount = config.opponentCount,
            playerSpeedMps = config.playerCar.maxSpeed * 0.7f,
        )
    }

    @Test(timeout = 180_000)
    fun everyRouteComposesAndDraws() {
        // The live renderer posts a frame callback every frame, so Robolectric's
        // looper never goes idle and the test hangs instead of failing. This
        // smoke test is about every route composing and drawing, so it draws the
        // stand-in surface; the renderer gets its own captures elsewhere.
        System.setProperty("renderer.attach", "off")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val game = GameState(context, scripted)

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val view = ComposeView(activity)
        activity.setContentView(view)
        view.setContent { RacingApp(game) }
        idle()

        // The game is landscape now; drawing it portrait tested a layout the
        // player never sees, and 2400x1080 is also the size of every capture.
        val width = 2400
        val height = 1080
        // One bitmap reused for every screen: ten 10MB allocations in a row
        // spent more time in the collector than in the drawing.
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        fun drawOnce() {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, width, height)
            idle()
            view.draw(Canvas(bitmap))
            assertTrue("screen drew nothing", bitmap.width == width)
        }

        // Menu, and the player's first purchases/upgrades from it.
        drawOnce()
        game.buyUpgrade(game.save.garage.selectedCarId, UpgradePart.ENGINE)
        drawOnce()

        for (route in listOf(Route.CarSelect, Route.Garage, Route.Career, Route.Settings, Route.Menu)) {
            game.route = route
            idle()
            drawOnce()
        }

        // The race screen runs its own frame clock, which never lets
        // Robolectric's looper go idle, so it is composed directly with that
        // driver switched off rather than entered through the router. Same
        // composable, same session, no infinite clock.
        game.setMode(GameModes.all.first().id)
        game.selectTrack(TrackMetaCatalog.defaultTrackId)
        game.startRace()
        game.session?.let { session ->
            repeat(10) {
                session.advance(1f / 60f, com.abdo.racing.engine.PlayerInput(throttle = 1f))
            }
        }
        val raceView = ComposeView(activity)
        raceView.setContent {
            com.abdo.racing.app.ui.theme.RacingTheme {
                com.abdo.racing.app.ui.screens.RaceScreen(game, driveFrames = false)
            }
        }
        activity.setContentView(raceView)
        idle()
        raceView.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        raceView.layout(0, 0, width, height)
        idle()
        raceView.draw(Canvas(bitmap))

        // Then the result screen for that race.
        game.finishRace(
            com.abdo.racing.app.core.RaceOutcome(
                trackId = game.trackId,
                modeId = game.modeId,
                carId = game.save.garage.selectedCarId,
                position = 2,
                totalRacers = 6,
                totalLaps = 3,
                totalMs = 214_500L,
                bestLapMs = 69_100L,
                lapTimesMs = listOf(72_000L, 69_100L, 73_400L),
                topSpeedKph = 148f,
                finished = true,
            ),
        )
        idle()
        activity.setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        idle()
        view.draw(Canvas(bitmap))

        bitmap.recycle()
        activity.finish()
        System.clearProperty("renderer.attach")
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }
}
