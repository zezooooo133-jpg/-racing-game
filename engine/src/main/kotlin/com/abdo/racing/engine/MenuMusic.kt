package com.abdo.racing.engine

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Procedural menu music: a deterministic, seamlessly looping synth track
 * with no audio assets and no third-party recordings, so there is
 * nothing to license. Pure Kotlin (no Android), unit-tested on the JVM;
 * render/ owns the AudioTrack that streams [render] output.
 *
 * The loop is four bars at [BPM] in A minor (Am - F - C - G): a pulsing
 * bass line on the chord roots, a soft pad triad per bar, a light
 * arpeggio over the chord tones, plus a soft kick on the beats and a
 * hat tick off-beat. Every layer is a pure function of the position
 * inside the loop and every note envelope starts and ends at zero, so
 * the loop point has no click, jump or gap and playback is identical
 * on every run.
 *
 * ui/ contract: [play] when a menu/garage screen shows, [stop] (fade
 * out) when entering the race or backgrounding, [musicVolume] wired to
 * the saved player settings (0..1), [muted] silences instantly. The
 * musical position keeps advancing while muted or at volume zero, so
 * unmuting rejoins the track in time instead of restarting it.
 */
class MenuMusicSynth(val sampleRate: Int = 44100) {

    /** Master music volume 0..1 (player settings). NaN reads as default. */
    var musicVolume: Float = 0.7f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0f, 1f) else 0.7f
        }

    var muted: Boolean = false

    /** Length of one full loop in samples (four bars). */
    val loopSamples: Int = (LOOP_SECONDS * sampleRate).toInt()

    /** Current fade gain 0..1 (0 = silent, 1 = full). */
    @Volatile var gain01: Float = 0f
        private set

    @Volatile private var targetGain = 0f
    @Volatile private var fadeRatePerSample = 0f

    // Audio-thread state.
    private var positionSamples = 0L

    /** True while fading in or playing at full gain. */
    val isPlaying: Boolean get() = targetGain > 0f

    /** True once a fade-out has fully reached silence. */
    val isSilent: Boolean get() = targetGain <= 0f && gain01 <= 0.0001f

    /** Start (or resume) with a fade-in; safe to call repeatedly. */
    fun play(fadeSeconds: Float = 1.2f) {
        targetGain = 1f
        fadeRatePerSample = rateFor(fadeSeconds)
    }

    /** Fade out to silence (entering the race / backgrounding). */
    fun stop(fadeSeconds: Float = 0.6f) {
        targetGain = 0f
        fadeRatePerSample = rateFor(fadeSeconds)
        if (fadeSeconds <= 0f) gain01 = 0f
    }

    private fun rateFor(fadeSeconds: Float): Float =
        if (fadeSeconds <= 0f) 1f else 1f / (fadeSeconds * sampleRate)

    // Chord roots (bass) and pad/arp tones per bar: Am, F, C, G.
    private class Chord(val root: Float, val tones: FloatArray)

    private fun sampleAt(posInLoop: Int): Float {
        val t = posInLoop.toDouble() / sampleRate // seconds in loop
        val barSeconds = LOOP_SECONDS / BARS
        val bar = (t / barSeconds).toInt().coerceIn(0, BARS - 1)
        val barT = t - bar * barSeconds // seconds in bar
        val chord = CHORDS[bar]
        var mix = 0f

        // Pad: chord triad, slow swell that is zero at both bar edges.
        val padEnv = sin(PI * barT / barSeconds).toFloat().pow(1.5f)
        for (f in chord.tones) {
            mix += sin(2.0 * PI * f * t).toFloat() * 0.055f * padEnv
            mix += sin(2.0 * PI * f * 2.0 * t).toFloat() * 0.012f * padEnv
        }

        // Bass: eighth notes on the root, octave hops for movement.
        val eighth = barSeconds / 8.0
        val step8 = (barT / eighth).toInt().coerceIn(0, 7)
        val t8 = barT - step8 * eighth
        val bassFreq = chord.root * if (step8 == 3 || step8 == 6) 2f else 1f
        val bassEnv = noteEnv(t8, eighth, attack = 0.004)
        mix += (sin(2.0 * PI * bassFreq * t8).toFloat() * 0.34f +
            sin(2.0 * PI * bassFreq * 2.0 * t8).toFloat() * 0.10f) * bassEnv

        // Arpeggio: sixteenth notes walking the chord tones + octave.
        val sixteenth = barSeconds / 16.0
        val step16 = (barT / sixteenth).toInt().coerceIn(0, 15)
        val t16 = barT - step16 * sixteenth
        val arpTone = chord.tones[ARP_PATTERN[step16] % chord.tones.size] *
            if (ARP_PATTERN[step16] >= chord.tones.size) 2f else 1f
        val arpEnv = noteEnv(t16, sixteenth, attack = 0.003) *
            exp(-6.0 * t16).toFloat()
        mix += (sin(2.0 * PI * arpTone * 2.0 * t16).toFloat() * 0.11f +
            sin(2.0 * PI * arpTone * 4.0 * t16).toFloat() * 0.03f) * arpEnv

        // Soft kick on every beat: pitch drop, envelope ends at zero.
        val beat = barSeconds / 4.0
        val tBeat = barT % beat
        if (tBeat < 0.14) {
            val kickFreq = 45.0 + 75.0 * exp(-28.0 * tBeat)
            val kickEnv = noteEnv(tBeat, 0.14, attack = 0.002) *
                exp(-16.0 * tBeat).toFloat()
            mix += sin(2.0 * PI * kickFreq * tBeat).toFloat() * 0.30f * kickEnv
        }

        // Hat tick on off-beat eighths: deterministic hash noise so the
        // loop repeats sample-for-sample.
        if (step8 % 2 == 1 && t8 < 0.05) {
            val hatEnv = noteEnv(t8, 0.05, attack = 0.001) *
                exp(-70.0 * t8).toFloat()
            mix += hashNoise(posInLoop) * 0.018f * hatEnv
        }
        return mix
    }

    /** Attack ramp then decay to exactly zero at the note end. */
    private fun noteEnv(t: Double, length: Double, attack: Double): Float {
        if (t <= 0.0 || t >= length) return 0f
        val a = (t / attack).coerceAtMost(1.0)
        val d = 1.0 - t / length
        return (a * d * d).toFloat()
    }

    private fun hashNoise(index: Int): Float {
        var x = index * 1103515245 + 12345
        x = x xor (x ushr 13)
        x *= 1274126177
        x = x xor (x ushr 16)
        return ((x ushr 9) and 0xFFFF) / 32768f - 1f
    }

    /**
     * Fill [out] with mono samples in -1..1 (soft-clipped). Call from
     * the audio thread only; [play]/[stop]/volume may run anywhere.
     * Position and fade advance even while muted / volume zero.
     */
    fun render(out: FloatArray) {
        val silent = muted || musicVolume <= 0f
        for (i in out.indices) {
            val g = gain01
            val target = targetGain
            if (g != target) {
                val step = fadeRatePerSample
                gain01 = if (target > g) minOf(target, g + step)
                    else maxOf(target, g - step)
            }
            out[i] = if (silent || gain01 <= 0f) 0f else {
                val pos = (positionSamples % loopSamples).toInt()
                tanh(sampleAt(pos) * musicVolume * gain01 * 1.1f)
                    .toFloat().coerceIn(-1f, 1f)
            }
            positionSamples++
        }
    }

    companion object {
        const val BPM = 112f
        const val BARS = 4
        /** Four bars of 4/4 at [BPM]. */
        val LOOP_SECONDS: Double = BARS * 4.0 * 60.0 / BPM

        private val CHORDS = arrayOf(
            // Am: A2 root, A3 C4 E4
            Chord(110.00f, floatArrayOf(220.00f, 261.63f, 329.63f)),
            // F: F2 root, F3 A3 C4
            Chord(87.31f, floatArrayOf(174.61f, 220.00f, 261.63f)),
            // C: C3 root, C4 E4 G4 (root kept low for phone speakers)
            Chord(130.81f, floatArrayOf(261.63f, 329.63f, 392.00f)),
            // G: G2 root, G3 B3 D4
            Chord(98.00f, floatArrayOf(196.00f, 246.94f, 293.66f)),
        )

        // Indices into chord tones; >=3 means the tone an octave up.
        private val ARP_PATTERN = intArrayOf(
            0, 1, 2, 3, 2, 1, 2, 4, 0, 1, 2, 3, 5, 4, 2, 1
        )
    }
}
