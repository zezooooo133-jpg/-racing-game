package com.abdo.racing.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.core.FrameStats
import com.abdo.racing.app.core.isDebuggable
import androidx.compose.ui.platform.LocalContext
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type
import java.util.Locale
import com.abdo.racing.app.audio.LocalUiSound
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.ui.screens.CarSelectScreen
import com.abdo.racing.app.ui.screens.CareerScreen
import com.abdo.racing.app.ui.screens.GarageScreen
import com.abdo.racing.app.ui.screens.MenuScreen
import com.abdo.racing.app.ui.screens.RaceScreen
import com.abdo.racing.app.ui.screens.ResultScreen
import com.abdo.racing.app.ui.screens.SettingsScreen
import com.abdo.racing.app.ui.theme.RacingTheme

@Composable
fun RacingApp(game: GameState) {
    RacingTheme(
        language = game.settings.language,
        reducedMotion = game.settings.reducedMotion,
    ) {
        CompositionLocalProvider(LocalUiSound provides { game.uiSounds.play() }) {
        BackHandler(enabled = game.route != Route.Menu) {
            when (game.route) {
                Route.Race -> game.quitRace()
                Route.Result -> game.go(Route.Menu)
                else -> game.go(Route.Menu)
            }
        }

        // Debug builds only: a frame counter over whatever is on screen, so the
        // renderer's real cost can be read on the phone it ships to.
        val debugBuild = isDebuggable(LocalContext.current)
        DisposableEffect(debugBuild, game.showFrameStats) {
            FrameStats.enabled = debugBuild && game.showFrameStats
            onDispose { FrameStats.enabled = false }
        }

        AnimatedContent(
            targetState = game.route,
            // Movement between screens reads as movement: the new screen rises
            // a little into place instead of cross-fading like a slideshow.
            // Reduced motion gets the plain fade.
            transitionSpec = {
                if (game.settings.reducedMotion) {
                    fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                } else {
                    (
                        fadeIn(tween(240)) +
                            androidx.compose.animation.slideInVertically(
                                animationSpec = tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                                initialOffsetY = { it / 18 },
                            )
                        ) togetherWith (
                        fadeOut(tween(150)) +
                            androidx.compose.animation.slideOutVertically(
                                animationSpec = tween(200),
                                targetOffsetY = { -it / 26 },
                            )
                        )
                }
            },
            label = "route",
        ) { route ->
            when (route) {
                Route.Menu -> MenuScreen(game)
                Route.CarSelect -> CarSelectScreen(game)
                Route.Garage -> GarageScreen(game)
                Route.Career -> CareerScreen(game)
                Route.Settings -> SettingsScreen(game)
                Route.Race -> RaceScreen(game)
                Route.Result -> ResultScreen(game)
            }
        }
        if (debugBuild && game.showFrameStats) FrameOverlay()
        }
    }
}

@Composable
private fun FrameOverlay() {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                String.format(
                    Locale.US, "%.1f ms  %d fps  max %.1f", FrameStats.frameMs, FrameStats.fps, FrameStats.worstMs,
                ),
                style = Type.caption,
                color = Palette.Accent,
            )
        }
    }
}
