package com.abdo.racing.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.data.CarMeta
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.CarTuning
import com.abdo.racing.app.data.GameModes
import com.abdo.racing.app.data.Stat
import com.abdo.racing.app.data.TrackMeta
import com.abdo.racing.app.data.TrackMetaCatalog
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.render.LocalCarPreview
import com.abdo.racing.app.ui.render.PreviewAngle
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type
import com.abdo.racing.app.data.GameModeId

@Composable
fun MenuScreen(game: GameState, tracksExpanded: Boolean = false) {
    val s = LocalStrings.current
    val car = game.selectedCarMeta()
    val spec = game.tunedSpec(car.specId)
    val trackMeta = TrackMetaCatalog.of(game.trackId)
    var tracksOpen by remember { mutableStateOf(tracksExpanded) }

    ScreenBackground(trackMeta.mood) {
        // Landscape, so the menu is two columns: who you are and what you drive
        // on the right, what you are about to race and the way in on the left.
        // As one scrolling column everything below the car was off-screen, and
        // the car card itself ran off the bottom edge.
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            PlayerStrip(game)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.weight(1f)) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Wordmark(
                        if (s.isArabic) androidx.compose.ui.res.stringResource(com.abdo.racing.app.R.string.app_name) else s.appName,
                        s.appTagline,
                    )
                    Spacer(Modifier.height(8.dp))
                    CarHero(game, car, spec, Modifier.weight(1f))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    ) {
                        TrackModeCard(
                            game = game,
                            trackMeta = trackMeta,
                            open = tracksOpen,
                            onToggle = { tracksOpen = !tracksOpen },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    // A daily challenge already raced today cannot start again;
                    // the button says why instead of doing nothing.
                    val dailySpent = game.modeId == GameModeId.DAILY_CHALLENGE && game.dailyDoneToday()
                    PrimaryButton(
                        if (dailySpent) s.doneToday else s.startRace,
                        onClick = { if (!dailySpent) game.startRace() },
                        enabled = !dailySpent,
                        leading = Icons.Filled.PlayArrow,
                    )
                    Spacer(Modifier.height(10.dp))
                    // Four destinations, each named for the job it does: career
                    // runs the cups, the showroom buys cars, the garage upgrades
                    // the one you own, settings configures.
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NavTile(s.careerTitle, Icons.Filled.Star, Modifier.weight(1f)) { game.go(Route.Career) }
                        NavTile(s.cars, Icons.Filled.ShoppingCart, Modifier.weight(1f)) { game.go(Route.CarSelect) }
                        NavTile(s.garage, Icons.Filled.Build, Modifier.weight(1f)) { game.go(Route.Garage) }
                        NavTile(s.settings, Icons.Filled.Settings, Modifier.weight(1f)) { game.go(Route.Settings) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PlayerStrip(game: GameState) {
    val s = LocalStrings.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Palette.Accent, Palette.AccentDark)))
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                Fmt.int(game.level),
                style = Type.numberAt(24),
                color = Palette.OnAccent,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.level, style = Type.caption, color = Palette.TextDim)
                Spacer(Modifier.width(6.dp))
                Text(Fmt.int(game.level), style = Type.bodyStrong, color = Palette.Text)
                Spacer(Modifier.width(8.dp))
                Text(
                    Fmt.ltr(
                        "${Fmt.int(com.abdo.racing.app.data.Progression.xpIntoLevel(game.profile.totalXp))}" +
                            " / " +
                            "${Fmt.int(com.abdo.racing.app.data.Progression.xpForLevelSpan(game.level))}",
                    ),
                    style = Type.label,
                    color = Palette.TextFaint,
                )
                Spacer(Modifier.width(4.dp))
                Text(s.xp, style = Type.label, color = Palette.TextFaint)
            }
            Spacer(Modifier.height(7.dp))
            ProgressLine(game.xpProgress, height = 5.dp)
        }
        Spacer(Modifier.width(12.dp))
        Pill(Fmt.coins(game.profile.coins), Palette.Gold)
    }
}

@Composable
private fun Wordmark(name: String, tagline: String) {
    Column {
        Text(name, style = Type.hero, color = Palette.Text)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .width(64.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(Palette.Accent),
        )
        Spacer(Modifier.height(8.dp))
        Text(tagline, style = Type.caption, color = Palette.TextDim)
    }
}

@Composable
private fun CarHero(
    game: GameState,
    car: CarMeta,
    spec: com.abdo.racing.engine.CarSpec,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val preview = LocalCarPreview.current
    val quality = game.settings.graphics
    AppCard(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF171B23), Color(0xFF0C0F14)),
                    ),
                ),
        ) {
            preview.Preview(
                car = spec,
                meta = car,
                angle = PreviewAngle.FRONT_THREE_QUARTER,
                quality = quality,
                modifier = Modifier.fillMaxSize(),
            )
            Pill(
                text = "${s.rating} ${Fmt.int(CarTuning.rating(spec))}",
                color = Palette.Accent,
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(car.nameAr, style = Type.cardTitle, color = Palette.Text)
                Spacer(Modifier.height(2.dp))
                Text(car.taglineAr, style = Type.caption, color = Palette.TextFaint)
            }
            Text(s.selectedCar, style = Type.label, color = Palette.TextFaint)
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TrackModeCard(
    game: GameState,
    trackMeta: TrackMeta,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val s = LocalStrings.current
    AppCard(Modifier.fillMaxWidth(), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Progression_trackName(game.trackId), style = Type.cardTitle, color = Palette.Text)
                    Spacer(Modifier.width(8.dp))
                    Text(s.track, style = Type.label, color = Palette.TextFaint)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${Fmt.int(TrackMetaCatalog.lengthMeters(game.trackId))} ${s.meters} · ${s.trackLaps(trackMeta.laps)} · ${difficultyDots(trackMeta.difficulty)}",
                    style = Type.caption,
                    color = Palette.TextDim,
                )
            }
            // Weather lives on the header line: it needs no row of its own, and
            // a row of its own pushed the mode chips through the card's edge.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val rain = game.settings.weather == com.abdo.racing.engine.Weather.RAIN
            Chip(
                text = if (rain) s.weatherRain else s.weatherClear,
                selected = rain,
                onClick = {
                    game.updateSettings {
                        it.copy(
                            weather = if (rain) com.abdo.racing.engine.Weather.CLEAR
                            else com.abdo.racing.engine.Weather.RAIN,
                        )
                    }
                },
                accent = if (rain) Palette.Cyan else Palette.Accent,
            )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, Palette.Stroke, RoundedCornerShape(10.dp))
                        .clickable(onClick = onToggle)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(s.change, style = Type.bodyStrong, color = Palette.Accent)
                }
            }
        }
        AnimatedVisibility(visible = open) {
            Column {
                Spacer(Modifier.height(10.dp))
                TrackMetaCatalog.all.forEach { t ->
                    val unlocked = game.isTrackUnlocked(t.id)
                    val active = t.id == game.trackId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) Palette.SurfaceHi else Color.Transparent)
                            .clickable(enabled = unlocked) { game.selectTrack(t.id); onToggle() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(Progression_trackName(t.id), style = Type.bodyStrong, color = if (unlocked) Palette.Text else Palette.TextFaint)
                            Text(
                                if (unlocked) t.taglineAr else "${s.needsLevel} ${Fmt.int(t.unlockLevel)}",
                                style = Type.caption,
                                color = Palette.TextFaint,
                            )
                        }
                        Text(difficultyDots(t.difficulty), style = Type.caption, color = Palette.TextDim)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(s.mode, style = Type.label, color = Palette.TextFaint)
        Spacer(Modifier.height(5.dp))
        // The real RaceMode set, wrapped: five short chips flow into the space
        // the card has, so no chip is ever cut by its edge. CAREER is a
        // destination with its own screen, not a chip: it has rounds and points
        // to show, which a toggle cannot.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GameModes.all.filter { it.id != GameModeId.CAREER }.forEach { mode ->
                        val label = if (s.isArabic) {
                            com.abdo.racing.app.data.Progression.modeNameAr(mode.id)
                        } else {
                            com.abdo.racing.app.data.Progression.modeNameEn(mode.id)
                        }
                        // Two different "not yet": a mode that is not built
                        // says so, and a built one the player has not reached
                        // says which level opens it. Neither is a dead chip.
                        val built = mode.id.available
                        val locked = built && game.level < mode.unlockLevel
                        val spent = built && mode.id == GameModeId.DAILY_CHALLENGE &&
                            game.dailyDoneToday()
                        // A lock mark instead of a "needs level 3" tail: the tail
                        // made the chip wider than the card could hold and the
                        // label itself was clipped. The requirement is on the
                        // chip's semantics, and the level is on screen top-right.
                        Chip(
                            text = label,
                            selected = game.modeId == mode.id,
                            onClick = { game.setMode(mode.id) },
                            accent = if (built && !locked && !spent) Palette.Accent else Palette.TextFaint,
                            enabled = built && !locked && !spent,
                            icon = when {
                                locked -> Icons.Filled.Lock
                                spent -> Icons.Filled.Check
                                else -> null
                            },
                        )
            }
        }
    }
}

@Composable
private fun NavTile(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val sound = com.abdo.racing.app.audio.LocalUiSound.current
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(16.dp))
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null) { sound(); onClick() }
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = Palette.Accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = Type.caption, color = Palette.Text, textAlign = TextAlign.Center)
    }
}

fun difficultyDots(level: Int): String = "●".repeat(level.coerceIn(1, 5)) + "○".repeat((5 - level).coerceIn(0, 4))

fun Progression_trackName(id: String): String =
    com.abdo.racing.app.data.Progression.trackNameAr(id)
