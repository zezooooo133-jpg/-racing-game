package com.abdo.racing.render

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.abdo.racing.engine.RaceAudioSynth
import com.abdo.racing.engine.RaceEvent
import com.abdo.racing.engine.RaceSnapshot

/**
 * Streams the procedural [RaceAudioSynth] to the speaker: engine, skid,
 * wind, nitro, rain and event one-shots, all synthesized — no audio
 * assets. Boda owns the sound itself; ui/ only wires the lifecycle:
 *
 * ```kotlin
 * val audio = RaceAudioEngine()
 * audio.sfxVolume = save.settings.sfxVolume // 0..1 from player settings
 * audio.start()                              // entering the race screen
 * // each frame:
 * audio.update(engine.snapshot())
 * audio.onEvents(events)
 * // leaving / backgrounding:
 * audio.stop()                               // or release() for good
 * ```
 *
 * Safe to call start/stop repeatedly and from the main thread; synthesis
 * runs on its own low-priority thread with a small buffer, cheap enough
 * for the Infinix HOT 60 Pro+ alongside the 720p-class renderer. When the
 * snapshot says paused the mix ducks to near-silence on its own.
 */
class RaceAudioEngine {

    private val synth = RaceAudioSynth()
    private var track: AudioTrack? = null
    private var thread: Thread? = null

    @Volatile private var running = false

    /** Master SFX volume 0..1 (wire to the saved player settings). */
    var sfxVolume: Float
        get() = synth.sfxVolume
        set(value) { synth.sfxVolume = value }

    var muted: Boolean
        get() = synth.muted
        set(value) { synth.muted = value }

    val isRunning: Boolean get() = running

    fun update(snap: RaceSnapshot) = synth.update(snap)

    fun onEvents(events: List<RaceEvent>) = synth.onEvents(events)

    @Synchronized
    fun start() {
        if (running) return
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
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                // ~90ms of audio: low latency without underrun chatter.
                .setBufferSizeInBytes(maxOf(minBuffer, rate * 2 / 11))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return // no audio device: the race still runs silent
        }
        if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); return }
        track = t
        running = true
        t.play()
        thread = Thread({
            val floats = FloatArray(1024)
            val shorts = ShortArray(1024)
            while (running) {
                synth.render(floats)
                for (i in floats.indices) {
                    shorts[i] = (floats[i] * 32767f).toInt()
                        .coerceIn(-32768, 32767).toShort()
                }
                if (t.write(shorts, 0, shorts.size) < 0) break
            }
        }, "race-audio").apply {
            priority = Thread.MIN_PRIORITY + 2
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
        track?.let {
            try { it.pause(); it.flush() } catch (e: Exception) { /* already gone */ }
            it.release()
        }
        track = null
    }

    /** stop() and forget everything; create a new engine to play again. */
    fun release() = stop()
}
