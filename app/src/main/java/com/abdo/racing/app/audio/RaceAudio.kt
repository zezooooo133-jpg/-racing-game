package com.abdo.racing.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.abdo.racing.engine.PlayerInput
import com.abdo.racing.engine.RaceEvent
import com.abdo.racing.engine.RaceSnapshot
import kotlin.math.abs

/** What the mixer is allowed to do right now, read fresh on every buffer. */
data class AudioLevels(
    val master: Float = 0.8f,
    val effects: Float = 0.9f,
    val muted: Boolean = false,
) {
    val gain: Float get() = if (muted) 0f else (master * effects).coerceIn(0f, 1f)
}

/**
 * The race's sound. Owns one AudioTrack, one render thread and one synthesiser,
 * and takes its state from the engine snapshot every frame — no timers of its
 * own, so what you hear is what the simulation is doing.
 *
 * Lifecycle is explicit: [start] when the race screen appears, [stop] when it
 * goes away or the activity is destroyed. Pausing the game pauses the sound
 * without tearing the track down, and losing audio focus silences it until focus
 * comes back.
 */
class RaceAudio(
    context: Context,
    private val levels: () -> AudioLevels,
) {
    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val synth = RaceSynth()
    private var track: AudioTrack? = null
    private var thread: Thread? = null

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var hasFocus = true
    @Volatile private var lastNitro = false
    private var focusRequest: AudioFocusRequest? = null
    private var lastMaster = -1f

    fun start() {
        if (running) return
        requestFocus()
        running = true
        thread = Thread({ renderLoop() }, "race-audio").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    fun stop() {
        running = false
        runCatching { thread?.join(400) }
        thread = null
        releaseTrack()
        abandonFocus()
        synth.reset()
    }

    /** Race paused: keep the stream alive but silent, so resuming is instant. */
    fun setPaused(value: Boolean) {
        paused = value
    }

    /** Called once per rendered frame, straight from the snapshot. */
    fun update(snapshot: RaceSnapshot, playerMaxSpeed: Float, input: PlayerInput) {
        val player = snapshot.cars.firstOrNull { it.isPlayer } ?: return
        val max = playerMaxSpeed.coerceAtLeast(1f)
        synth.speedRatio = (abs(player.forwardSpeed) / max).coerceIn(0f, 1f)
        synth.throttle = input.throttle.coerceIn(0f, 1f)
        synth.drift = when {
            player.drifting -> 1f
            player.offTrack -> 0.35f
            else -> 0f
        }
        synth.nitro = player.nitroActive
        if (input.nitro && !lastNitro && player.nitroTank > 0.02f) synth.nitroEngage()
        lastNitro = input.nitro
    }

    /** One-shot sounds, from the engine's own events. */
    fun handle(event: RaceEvent, playerId: Int) {
        when (event) {
            is RaceEvent.Collision ->
                if (event.carId == playerId) synth.collision(event.impactSpeed, event.withWall)
            is RaceEvent.CountdownTick -> synth.countdownBeep(event.secondsLeft)
            RaceEvent.GreenLight -> synth.countdownBeep(0)
            is RaceEvent.LapCompleted ->
                if (event.carId == playerId) synth.lapTone()
            // The events the engine gained after the first contract: without
            // these branches a boost pad, a pickup, a barrel and a knockout
            // all play nothing, which reads as the game being broken.
            is RaceEvent.BoostPadHit ->
                if (event.carId == playerId) synth.boostPad()
            is RaceEvent.NitroPickup ->
                if (event.carId == playerId) synth.pickup()
            is RaceEvent.BarrelExploded ->
                if (event.carId == playerId) synth.barrel()
            is RaceEvent.CarEliminated ->
                if (event.carId == playerId) synth.eliminated()
            else -> Unit
        }
    }

    // ------------------------------------------------------------------ internals

    private fun renderLoop() {
        val frames = 1_024
        val buffer = ShortArray(frames)
        val output = ensureTrack() ?: return
        while (running) {
            val gain = if (paused || !hasFocus) 0f else levels().gain
            if (gain <= 0.001f) {
                synth.silence(buffer, frames)
            } else {
                synth.render(buffer, frames, gain)
            }
            val written = runCatching { output.write(buffer, 0, frames) }.getOrNull()
            if (written == null || written < 0) break
        }
        releaseTrack()
    }

    private fun ensureTrack(): AudioTrack? {
        track?.let { return it }
        val minBuffer = AudioTrack.getMinBufferSize(
            RaceSynth.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4_096)

        val created = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RaceSynth.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuffer)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return null

        created.playState.let { state ->
            if (state != AudioTrack.PLAYSTATE_PLAYING) runCatching { created.play() }
        }
        track = created
        return created
    }

    private fun releaseTrack() {
        val t = track ?: return
        track = null
        runCatching { t.pause() }
        runCatching { t.flush() }
        runCatching { t.stop() }
        runCatching { t.release() }
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        hasFocus = false
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            hasFocus = change == AudioManager.AUDIOFOCUS_GAIN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(listener)
                .build()
            focusRequest = request
            hasFocus = am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            hasFocus = am.requestAudioFocus(
                listener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(null) }
        }
    }

    /** Exposed for the offline render test: the same synth the race plays. */
    fun synthForTest(): RaceSynth = synth
}
