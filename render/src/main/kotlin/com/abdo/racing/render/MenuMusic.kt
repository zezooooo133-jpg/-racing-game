package com.abdo.racing.render

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.abdo.racing.engine.MenuMusicSynth

/**
 * Streams the procedural [MenuMusicSynth] menu track to the speaker:
 * a deterministic bass/pad/arpeggio loop, synthesized — no audio
 * assets and nothing to license. Boda owns the music itself; ui/ only
 * wires the lifecycle, exactly like [RaceAudioEngine]:
 *
 * ```kotlin
 * val music = MenuMusicEngine()
 * music.musicVolume = save.settings.musicVolume // 0..1 from settings
 * music.start()   // menu / garage / career screens show
 * music.stop()    // entering the race, or backgrounding (fades out)
 * ```
 *
 * [stop] fades the track out and only then releases the AudioTrack,
 * so entering a race never clicks. Calling [start] again during that
 * fade cancels it and fades back in on the same stream. Safe to call
 * start/stop repeatedly and from the main thread; synthesis runs on
 * its own low-priority thread with a small buffer, cheap enough for
 * the Infinix HOT 60 Pro+ alongside the menus and garage view.
 */
class MenuMusicEngine {

    private val synth = MenuMusicSynth()
    private var track: AudioTrack? = null
    private var thread: Thread? = null

    @Volatile private var running = false
    @Volatile private var stopping = false

    /** Master music volume 0..1 (wire to the saved player settings). */
    var musicVolume: Float
        get() = synth.musicVolume
        set(value) { synth.musicVolume = value }

    var muted: Boolean
        get() = synth.muted
        set(value) { synth.muted = value }

    val isRunning: Boolean get() = running && !stopping

    @Synchronized
    fun start() {
        if (running) {
            // Cancel a fade-out still in flight on the same stream.
            stopping = false
            synth.play()
            return
        }
        val rate = synth.sampleRate
        val minBuffer = AudioTrack.getMinBufferSize(
            rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                // ~180ms of audio: music tolerates more latency than
                // race SFX and a bigger buffer never underruns in menus.
                .setBufferSizeInBytes(maxOf(minBuffer, rate * 2 / 6))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return // no audio device: menus still run silent
        }
        if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); return }
        track = t
        running = true
        stopping = false
        synth.play()
        t.play()
        thread = Thread({
            val floats = FloatArray(1024)
            val shorts = ShortArray(1024)
            try {
                while (running) {
                    synth.render(floats)
                    for (i in floats.indices) {
                        shorts[i] = (floats[i] * 32767f).toInt()
                            .coerceIn(-32768, 32767).toShort()
                    }
                    if (t.write(shorts, 0, shorts.size) < 0) break
                    // Fade-out finished: release instead of streaming
                    // silence forever.
                    if (stopping && synth.isSilent) break
                }
            } finally {
                synchronized(this@MenuMusicEngine) {
                    if (track === t) {
                        running = false
                        stopping = false
                        thread = null
                        track = null
                    }
                }
                try { t.pause(); t.flush() } catch (e: Exception) { /* gone */ }
                t.release()
            }
        }, "menu-music").apply {
            priority = Thread.MIN_PRIORITY + 2
            isDaemon = true
            start()
        }
    }

    /** Fade out, then release. Safe to call when already stopped. */
    @Synchronized
    fun stop(fadeSeconds: Float = 0.6f) {
        if (!running || stopping) return
        stopping = true
        synth.stop(fadeSeconds)
        if (fadeSeconds <= 0f) {
            // Immediate stop: kill the stream now, thread cleans up.
            running = false
            thread?.interrupt()
            thread = null
            track?.let {
                try { it.pause(); it.flush() } catch (e: Exception) { /* gone */ }
                it.release()
            }
            track = null
            stopping = false
        }
    }

    /** stop() with no fade; create a new engine to play again. */
    fun release() = stop(0f)
}
