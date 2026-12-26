package com.abdo.racing.app

import com.abdo.racing.app.audio.AudioLevels
import com.abdo.racing.app.audio.RaceSynth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * The audio cannot be listened to from a test, so it is measured instead: level,
 * silence when muted, and whether the engine note actually tracks speed.
 *
 * It also renders a WAV of a whole race's worth of cues, so a human can hear the
 * thing the app will play without installing the app.
 */
class AudioSynthTest {

    private val rate = RaceSynth.SAMPLE_RATE

    private fun render(seconds: Float, configure: (RaceSynth) -> Unit): ShortArray {
        val synth = RaceSynth()
        configure(synth)
        val frames = (seconds * rate).toInt()
        val buffer = ShortArray(frames)
        // Render in the same 1024-frame chunks the AudioTrack loop uses, so the
        // measurement sees exactly what playback sees.
        var offset = 0
        while (offset < frames) {
            val n = minOf(1024, frames - offset)
            val chunk = ShortArray(n)
            synth.render(chunk, n, 1f)
            System.arraycopy(chunk, 0, buffer, offset, n)
            offset += n
        }
        return buffer
    }

    private fun peak(buffer: ShortArray): Int = buffer.maxOfOrNull { abs(it.toInt()) } ?: 0

    private fun rms(buffer: ShortArray): Double {
        if (buffer.isEmpty()) return 0.0
        var sum = 0.0
        for (s in buffer) sum += s.toDouble() * s.toDouble()
        return kotlin.math.sqrt(sum / buffer.size)
    }

    /** Rough fundamental, by counting zero crossings. Good enough to prove the
     *  pitch moves in the right direction. */
    private fun estimateHz(buffer: ShortArray): Double {
        if (buffer.size < 2) return 0.0
        var crossings = 0
        for (i in 1 until buffer.size) {
            val a = buffer[i - 1]
            val b = buffer[i]
            if ((a < 0 && b >= 0) || (a >= 0 && b < 0)) crossings++
        }
        val seconds = buffer.size.toDouble() / rate
        return crossings / 2.0 / seconds
    }

    @Test
    fun engineNoteRisesWithSpeed() {
        val idle = render(1.5f) { synth ->
            synth.speedRatio = 0.05f
            synth.throttle = 0f
        }
        val fast = render(1.5f) { synth ->
            synth.speedRatio = 0.95f
            synth.throttle = 1f
        }
        val idleHz = estimateHz(idle.copyOfRange(rate / 2, rate))
        val fastHz = estimateHz(fast.copyOfRange(rate / 2, rate))

        assertTrue("idle should make sound (peak ${peak(idle)})", peak(idle) > 1_000)
        assertTrue("fast should make sound (peak ${peak(fast)})", peak(fast) > 1_000)
        assertTrue(
            "engine pitch should rise with speed: idle ${idleHz}Hz fast ${fastHz}Hz",
            fastHz > idleHz * 1.5,
        )
        assertTrue(
            "louder at speed than at idle: ${rms(idle)} vs ${rms(fast)}",
            rms(fast) > rms(idle),
        )
    }

    @Test
    fun mutedMeansSilence() {
        val synth = RaceSynth()
        synth.speedRatio = 0.8f
        synth.throttle = 1f
        synth.collision(18f, withWall = true)
        val frames = 8_192
        val buffer = ShortArray(frames)
        synth.render(buffer, frames, AudioLevels(master = 0.8f, effects = 0.9f, muted = true).gain)
        assertEquals("muted output must be digital silence", 0, peak(buffer))
    }

    @Test
    fun everyCueProducesSound() {
        val cases: List<Pair<String, (RaceSynth) -> Unit>> = listOf(
            "collision car" to { s: RaceSynth -> s.collision(12f, withWall = false) },
            "collision wall" to { s: RaceSynth -> s.collision(20f, withWall = true) },
            "nitro whoosh" to { s: RaceSynth -> s.nitroEngage() },
            "countdown beep" to { s: RaceSynth -> s.countdownBeep(3) },
            "green light" to { s: RaceSynth -> s.countdownBeep(0) },
            "lap tone" to { s: RaceSynth -> s.lapTone() },
            "ui click" to { s: RaceSynth -> s.uiClick() },
            "tyre screech" to { s: RaceSynth ->
                s.speedRatio = 0.5f
                s.drift = 1f
            },
        )
        for ((name, cue) in cases) {
            val buffer = render(0.6f, cue)
            assertTrue("$name produced no sound", peak(buffer) > 300)
        }
    }

    @Test
    fun aWallHitIsHeavierThanACarHit() {
        val car = render(0.6f) { it.collision(14f, withWall = false) }
        val wall = render(0.6f) { it.collision(14f, withWall = true) }
        assertTrue(
            "wall hit should carry more energy than a car hit: ${rms(car)} vs ${rms(wall)}",
            rms(wall) > rms(car),
        )
    }

    /** Writes a listenable WAV of a whole race's cues to audio.dir. */
    @Test
    fun renderDemoWav() {
        val dir = File(System.getProperty("audio.dir") ?: "/tmp/audio").apply { mkdirs() }
        val synth = RaceSynth()
        val out = ArrayList<Short>()

        fun play(seconds: Float, configure: (RaceSynth) -> Unit = {}) {
            configure(synth)
            val frames = (seconds * rate).toInt()
            var offset = 0
            while (offset < frames) {
                val n = minOf(1024, frames - offset)
                val chunk = ShortArray(n)
                synth.render(chunk, n, 0.85f)
                for (v in chunk) out.add(v)
                offset += n
            }
        }

        // Lights out.
        play(0.6f) { it.speedRatio = 0f; it.throttle = 0f; it.countdownBeep(3) }
        play(0.6f) { it.countdownBeep(2) }
        play(0.6f) { it.countdownBeep(1) }
        play(0.8f) { it.countdownBeep(0) }

        // Accelerating through the gears.
        for (step in 1..40) {
            val ratio = step / 40f
            play(0.1f) { it.speedRatio = ratio; it.throttle = 1f; it.drift = 0f }
        }
        // Lifting off.
        play(0.8f) { it.throttle = 0f }

        // A drift.
        for (step in 1..12) {
            play(0.1f) { it.throttle = 0.8f; it.drift = step / 12f }
        }
        play(0.4f) { it.drift = 0f }

        // Nitro.
        play(1.2f) { it.throttle = 1f; it.nitroEngage() }
        play(0.3f) { it.throttle = 0.4f }

        // A car hit, then a wall hit.
        play(0.7f) { it.collision(11f, withWall = false) }
        play(0.2f) {}
        play(0.9f) { it.collision(19f, withWall = true) }

        // A lap tone, then coasting down.
        play(0.6f) { it.lapTone() }
        for (step in 20 downTo 1) {
            play(0.1f) { it.speedRatio = step / 40f; it.throttle = 0f }
        }
        play(0.8f) { it.speedRatio = 0f }

        val samples = out.toShortArray()
        val file = File(dir, "race-audio-demo.wav")
        writeWav(file, samples, rate)
        assertTrue("wav was not written", file.exists() && file.length() > 10_000)
        assertTrue("wav is silent", peak(samples) > 1_000)
    }

    private fun writeWav(file: File, samples: ShortArray, sampleRate: Int) {
        val dataSize = samples.size * 2
        val out = FileOutputStream(file)
        fun le32(v: Int) = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v shr 8) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(),
            ((v shr 24) and 0xFF).toByte(),
        )
        fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
        out.write("RIFF".toByteArray())
        out.write(le32(36 + dataSize))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(le32(16))
        out.write(le16(1))               // PCM
        out.write(le16(1))               // mono
        out.write(le32(sampleRate))
        out.write(le32(sampleRate * 2))  // byte rate
        out.write(le16(2))               // block align
        out.write(le16(16))              // bits
        out.write("data".toByteArray())
        out.write(le32(dataSize))
        val bytes = ByteArray(dataSize)
        for (i in samples.indices) {
            bytes[i * 2] = (samples[i].toInt() and 0xFF).toByte()
            bytes[i * 2 + 1] = ((samples[i].toInt() shr 8) and 0xFF).toByte()
        }
        out.write(bytes)
        out.close()
    }
}
