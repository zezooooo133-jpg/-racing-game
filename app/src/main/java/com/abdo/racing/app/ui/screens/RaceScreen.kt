package com.abdo.racing.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.abdo.racing.app.audio.AudioLevels
import com.abdo.racing.app.audio.RaceAudio
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.RaceSession
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.core.SpeedUnit
import com.abdo.racing.app.data.TrackMetaCatalog
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.render.RaceRenderHost
import com.abdo.racing.app.ui.render.RenderBridge
import com.abdo.racing.app.ui.render.RenderSurfaceSlot
import com.abdo.racing.app.ui.render.StandInBadge
import com.abdo.racing.app.ui.render.TopDownRaceView
import com.abdo.racing.app.ui.theme.LocalReducedMotion
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type
import com.abdo.racing.engine.PlayerInput
import com.abdo.racing.engine.RaceEvent
import com.abdo.racing.engine.RaceMode
import com.abdo.racing.engine.RacePhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Touch controls, held in plain state so the frame loop can read them cheaply. */
class ControlsState {
    var steer by mutableFloatStateOf(0f)
    var throttle by mutableFloatStateOf(0f)
    var brake by mutableFloatStateOf(0f)
    var nitro by mutableStateOf(false)

    fun toInput(): PlayerInput = PlayerInput(
        steer = steer,
        throttle = throttle,
        brake = brake,
        nitro = nitro,
        handbrake = false,
    )
}

data class HudState(
    val speed: Int = 0,
    val lap: Int = 1,
    val totalLaps: Int = 3,
    val position: Int = 1,
    val totalRacers: Int = 1,
    val timeMs: Long = 0,
    val bestLapMs: Long = 0,
    val nitro: Float = 0f,
    val phase: RacePhase = RacePhase.COUNTDOWN,
    val countdown: Int = 3,
    val mode: RaceMode = RaceMode.QUICK_RACE,
    val aliveCount: Int = 0,
    val nextDropMs: Long = 0,
    val driftScore: Long = 0,
    val driftCombo: Float = 1f,
)

@Composable
fun RaceScreen(game: GameState, startPaused: Boolean = false, driveFrames: Boolean = true) {
    val s = LocalStrings.current
    val session = game.session
    if (session == null) {
        LaunchedEffect(Unit) { game.go(Route.Menu) }
        return
    }
    val trackMeta = TrackMetaCatalog.of(session.trackId)
    val graphics = game.settings.graphics
    val unit = game.settings.speedUnit

    // Hand the race scene to Boda's renderer for as long as this screen is up.
    // The adapter reads the live snapshot on the frame clock; nothing below
    // knows the renderer exists.
    val renderOwner = remember { Any() }
    DisposableEffect(renderOwner) {
        if (!RenderBridge.attachAllowed) return@DisposableEffect onDispose { }
        RenderBridge.attachView(renderOwner) { ctx ->
            RaceRenderHost(ctx, { session.snapshot }, { game.settings.graphics })
        }
        onDispose { RenderBridge.detach(renderOwner) }
    }
    val hapticsOn = game.settings.haptics
    val reducedMotion = LocalReducedMotion.current

    var hud by remember {
        mutableStateOf(
            if (driveFrames) HudState(totalLaps = session.mode.laps)
            else hudFrom(session, unit),
        )
    }
    var paused by remember { mutableStateOf(startPaused) }
    var banner by remember { mutableStateOf<String?>(null) }
    var confirmQuit by remember { mutableStateOf(false) }
    val pausedState = rememberUpdatedState(paused)

    val context = LocalContext.current
    val levels = rememberUpdatedState(
        AudioLevels(
            master = game.settings.masterVolume,
            effects = game.settings.effectsVolume,
            muted = game.settings.muted,
        ),
    )
    val audio = remember { RaceAudio(context) { levels.value } }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(Unit) {
        audio.start()
        onDispose { audio.stop() }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> audio.setPaused(true)
                Lifecycle.Event.ON_START -> audio.setPaused(pausedState.value)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(paused) { audio.setPaused(paused) }
    val controls = remember { ControlsState() }
    var finished by remember { mutableStateOf(false) }

    LaunchedEffect(session, driveFrames) {
        if (!driveFrames) return@LaunchedEffect
        var last = 0L
        // The simulation runs every frame; the HUD does not need to. Numbers on
        // screen are re-formatted into strings, so updating them 30 times a
        // second instead of 60 halves that work and looks identical. Anything
        // the player must see immediately (lap, position, phase) still lands on
        // the frame it happens.
        var lastHudAt = 0L
        val hudIntervalNs = 33_000_000L
        while (isActive) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000.0).toFloat()
                last = now
                if (!pausedState.value && !finished) {
                    session.advance(dt.coerceIn(0f, 0.05f), controls.toInput())

                    audio.update(session.snapshot, session.config.playerCar.maxSpeed, controls.toInput())

                    for (event in session.lastEvents) {
                        audio.handle(event, session.playerId)
                        when (event) {
                            is RaceEvent.Collision ->
                                if (event.carId == session.playerId && event.impactSpeed > 3f) {
                                    game.haptics.bump(hapticsOn)
                                }
                            is RaceEvent.LapCompleted ->
                                if (event.carId == session.playerId) {
                                    game.haptics.tick(hapticsOn)
                                    if (event.isBest) banner = s.newBestLap
                                }
                            is RaceEvent.CarEliminated ->
                                if (event.carId == session.playerId) {
                                    banner = s.eliminated
                                    game.haptics.bump(hapticsOn)
                                }
                            RaceEvent.PlayerWrongWay -> banner = s.wrongWay
                            else -> Unit
                        }
                    }

                    val snap = session.snapshot
                    val player = snap.player
                    val speed = (unit.fromMetersPerSecond(player.forwardSpeed)).toInt().coerceAtLeast(0)
                    val nextHud = HudState(
                        speed = speed,
                        lap = player.lap,
                        totalLaps = snap.totalLaps,
                        position = player.positionInRace,
                        totalRacers = snap.cars.size,
                        timeMs = snap.raceTimeMs,
                        bestLapMs = player.bestLapMs ?: 0L,
                        nitro = player.nitroTank,
                        phase = snap.phase,
                        countdown = kotlin.math.ceil(snap.countdownLeft.toDouble()).toInt(),
                    )
                    val immediate = nextHud.phase != hud.phase ||
                        nextHud.lap != hud.lap ||
                        nextHud.position != hud.position ||
                        nextHud.totalRacers != hud.totalRacers ||
                        nextHud.countdown != hud.countdown
                    if (immediate || now - lastHudAt >= hudIntervalNs) {
                        hud = nextHud
                        lastHudAt = now
                    }

                    val outcome = session.outcome
                    if (outcome != null) {
                        finished = true
                        game.finishRace(outcome)
                    }
                }
            }
        }
    }

    LaunchedEffect(banner) {
        if (banner != null) {
            delay(1700)
            banner = null
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
        // The 3D renderer's slot. Until render/ registers, this is the top-down
        // stand-in drawing the engine's real snapshot.
        RenderSurfaceSlot(Modifier.fillMaxSize()) {
            TopDownRaceView(
                snapshotProvider = { session.snapshot },
                track = trackMeta.let { TrackMetaCatalog.spec(it.id) },
                mood = trackMeta.mood,
                graphics = graphics,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!com.abdo.racing.app.ui.render.RenderBridge.isAttached) {
            StandInBadge(
                text = "معاينة 2D",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
            )
        }

        // ---- top HUD ----
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.20f))
                        .border(0.8.dp, Palette.StrokeHi.copy(alpha = 0.55f), CircleShape)
                        .clickable { paused = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, s.pause, tint = Palette.Text, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.weight(1f))
                HudChip("${s.lap} ${Fmt.int(hud.lap)}/${Fmt.int(hud.totalLaps)}", Palette.Accent)
                Spacer(Modifier.width(8.dp))
                HudChip("${s.position} ${Fmt.int(hud.position)}/${Fmt.int(hud.totalRacers)}", Palette.Cyan)
                // Mode state the engine reports and the HUD used to drop on the floor.
                if (hud.mode == RaceMode.ELIMINATION && hud.aliveCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    HudChip("${s.remainingCars} ${Fmt.int(hud.aliveCount)}", Palette.Hot)
                }
                if (hud.mode == RaceMode.DRIFT && hud.driftScore > 0) {
                    Spacer(Modifier.width(8.dp))
                    HudChip("${s.driftScore} ${Fmt.int(hud.driftScore.toInt())}", Palette.Gold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    Fmt.ltr(Fmt.time(hud.timeMs)),
                    style = Type.numberAt(24),
                    color = Palette.Text,
                )
                Spacer(Modifier.weight(1f))
                if (hud.bestLapMs > 0) {
                    Text(
                        "${s.bestLapLabel} ${Fmt.ltr(Fmt.shortTime(hud.bestLapMs))}",
                        style = Type.caption,
                        color = Palette.TextDim,
                    )
                }
            }
        }

        // ---- speed: a corner readout, clear of the racing line ----
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 18.dp, bottom = 132.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    Fmt.int(hud.speed),
                    style = Type.numberAt(40, FontWeight.ExtraBold),
                    color = Palette.Text,
                )
                Spacer(Modifier.width(5.dp))
                Text(unit.label(), style = Type.label, color = Palette.TextDim, modifier = Modifier.padding(bottom = 6.dp))
            }
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .width(92.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Palette.SurfaceHi),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(hud.nitro.coerceIn(0f, 1f))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Palette.Cyan),
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(s.nitro, style = Type.label, color = Palette.TextFaint)
        }

        // ---- steering (bottom start = right in RTL) ----
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HoldPad(
                size = 64.dp,
                accent = Palette.Accent,
                onChange = { pressed -> controls.steer = if (pressed) 1f else 0f },
            ) { pressed -> Text("‹", style = Type.headline.copy(fontSize = 40.sp, lineHeight = 44.sp), color = if (pressed) Palette.OnAccent else Palette.Text) }
            HoldPad(
                size = 64.dp,
                accent = Palette.Accent,
                onChange = { pressed -> controls.steer = if (pressed) -1f else 0f },
            ) { pressed -> Text("›", style = Type.headline.copy(fontSize = 40.sp, lineHeight = 44.sp), color = if (pressed) Palette.OnAccent else Palette.Text) }
        }

        // ---- pedals (bottom end = left in RTL) ----
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 12.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HoldPad(
                size = 48.dp,
                accent = Palette.Cyan,
                onChange = { pressed -> controls.nitro = pressed },
            ) { pressed -> Text(s.nitro, style = Type.label, color = if (pressed) Palette.Bg else Palette.Cyan) }
            Spacer(Modifier.height(7.dp))
            HoldPad(
                size = 56.dp,
                accent = Palette.Hot,
                onChange = { pressed -> controls.brake = if (pressed) 1f else 0f },
            ) { pressed -> Text(s.brake, style = Type.label, color = if (pressed) Palette.Bg else Palette.Hot) }
            Spacer(Modifier.height(7.dp))
            HoldPad(
                size = 72.dp,
                accent = Palette.Accent,
                onChange = { pressed -> controls.throttle = if (pressed) 1f else 0f },
            ) { pressed -> Text(s.gas, style = Type.button, color = if (pressed) Palette.OnAccent else Palette.Text) }
        }

        // ---- banner ----
        banner?.let { text ->
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 120.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .border(1.dp, Palette.Accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(text, style = Type.bodyStrong, color = Palette.Accent)
            }
        }

        // ---- countdown ----
        if (hud.phase == RacePhase.COUNTDOWN) {
            CountdownOverlay(hud.countdown, s.go, reducedMotion)
        }

        // The lights going green is the one moment the whole screen should
        // react: it is the transition from waiting to racing.
        var goFlash by remember { mutableStateOf(false) }
        LaunchedEffect(hud.phase) {
            if (hud.phase == RacePhase.RACING) {
                goFlash = true
                kotlinx.coroutines.delay(if (reducedMotion) 220L else 560L)
                goFlash = false
            }
        }
        if (goFlash) GoFlash(s.go, reducedMotion)

        // ---- pause ----
        if (paused) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .zIndex(5f),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(s.paused, style = Type.title, color = Palette.Text)
                    Spacer(Modifier.height(24.dp))
                    PrimaryButton(s.resume, onClick = { paused = false }, leading = Icons.Filled.PlayArrow)
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(s.restart, onClick = {
                        paused = false
                        game.restartRace()
                    }, leading = Icons.Filled.Refresh)
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(s.quitToMenu, onClick = { confirmQuit = true }, leading = Icons.Filled.Close)
                }
            }
        }

        if (confirmQuit) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)).zIndex(6f),
                contentAlignment = Alignment.Center,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp)) {
                    Text(s.quitToMenu, style = Type.headline, color = Palette.Text)
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton(s.confirm, onClick = { game.quitRace() })
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(s.cancel, onClick = { confirmQuit = false })
                }
            }
        }
    }
}

/** Snapshot -> HUD values, also used by the screenshot harness when the frame
 *  loop is switched off. */
private fun hudFrom(session: RaceSession, unit: SpeedUnit): HudState {
    val snap = session.snapshot
    val player = snap.player
    return HudState(
        speed = unit.fromMetersPerSecond(player.forwardSpeed).toInt().coerceAtLeast(0),
        lap = player.lap,
        totalLaps = snap.totalLaps,
        position = player.positionInRace,
        totalRacers = snap.cars.size,
        timeMs = snap.raceTimeMs,
        bestLapMs = player.bestLapMs ?: 0L,
        nitro = player.nitroTank,
        phase = snap.phase,
        countdown = kotlin.math.ceil(snap.countdownLeft.toDouble()).toInt(),
        mode = snap.mode,
        aliveCount = snap.aliveCount,
        nextDropMs = snap.nextEliminationInMs ?: 0L,
        driftScore = player.driftScore,
        driftCombo = player.driftCombo,
    )
}

@Composable
private fun HudChip(text: String, color: Color) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.22f))
            .border(0.8.dp, color.copy(alpha = 0.30f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(text, style = Type.number.copy(fontSize = 13.sp, lineHeight = 17.sp), color = color)
    }
}

/**
 * Three, two, one. Each number lands with its own punch rather than one slow
 * swell, and a soft scrim sits under it so the count reads against a bright
 * road instead of disappearing into it.
 */
@Composable
private fun CountdownOverlay(count: Int, goText: String, reducedMotion: Boolean) {
    val value = count.coerceIn(0, 3)
    val scale = remember { Animatable(if (reducedMotion) 1f else 1.45f) }
    LaunchedEffect(value) {
        if (reducedMotion) {
            scale.snapTo(1f)
        } else {
            scale.snapTo(1.45f)
            scale.animateTo(1f, androidx.compose.animation.core.tween(320, easing = FastOutSlowInEasing))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent),
                        radius = 900f,
                    ),
                ),
        )
        Text(
            if (value > 0) Fmt.int(value) else goText,
            style = Type.numberAt(if (value > 0) 132 else 72, FontWeight.Black),
            color = if (value > 0) Palette.Text else Palette.Accent,
            modifier = Modifier.scale(scale.value),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The green light: a green wash over the frame and the word scaling up and
 * fading out. Short on purpose; it marks the moment, it does not delay it.
 */
@Composable
private fun GoFlash(goText: String, reducedMotion: Boolean) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (reducedMotion) {
            t.snapTo(0.5f)
        } else {
            t.animateTo(1f, androidx.compose.animation.core.tween(520, easing = FastOutLinearInEasing))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(
                            Palette.Accent.copy(alpha = (0.30f * (1f - t.value)).coerceAtLeast(0f)),
                            Color.Transparent,
                        ),
                        radius = 1200f,
                    ),
                ),
        )
        Text(
            goText,
            style = Type.numberAt(96, FontWeight.Black),
            color = Palette.Accent.copy(alpha = (1f - t.value * 0.85f).coerceIn(0f, 1f)),
            modifier = Modifier.scale(1f + t.value * 0.9f),
        )
    }
}

@Composable
private fun HoldPad(
    size: androidx.compose.ui.unit.Dp,
    accent: Color,
    onChange: (Boolean) -> Unit,
    content: @Composable (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(pressed) { onChange(pressed) }
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size / 2.4f))
            // Controls sit under the thumbs and the road shows through them:
            // a pressed pad lights up, an idle one is a hint, not a slab.
            .background(if (pressed) accent.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.16f))
            .border(
                if (pressed) 1.5.dp else 0.8.dp,
                accent.copy(alpha = if (pressed) 0.9f else 0.32f),
                RoundedCornerShape(size / 2.4f),
            )
            .clickable(interactionSource = interaction, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        content(pressed)
    }
}
