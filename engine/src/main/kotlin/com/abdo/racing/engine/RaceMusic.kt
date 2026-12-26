package com.abdo.racing.engine

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Procedural race music: a deterministic, seamlessly looping synth
 * track, faster and harder-driving than the menu track, with no
 * audio assets and no third-party recordings, so there is nothing
 * to license. Pure Kotlin (no Android), unit-tested on the JVM;
 * render/ owns the AudioTrack that streams [render] output.
 *
 * The loop is four bars at [BPM] in D minor (Dm - Bb - F - A): a
 * driving sixteenth-note bass on the chord roots, a four-on-the-
 * floor kick and a quiet pad are always present. On top of that,
 * [intensity] (0..1) brings extra layers in smoothly as it rises —
 * sixteenth-note hats, a bright arpeggio, a snare/clap on beats
 * two and four, and an octave-up lead stab — and lifts the overall
 * level, so ui/ can tie the music to speed, position or the final
 * lap without the track ever restarting. Intensity is smoothed
 * per sample, so even a sudden 0-to-1 jump crossfades the layers
 * over a fraction of a second with no click or jump.
 *
 * Every layer is a pure function of the position inside the loop
 * (plus the smoothed intensity) and every note envelope starts and
 * ends at zero, so at constant intensity the loop point has no
 * click, jump or gap and playback repeats sample-for-sample.
 *
 * ui/ contract: [play] when entering the race, [stop] (fade out)
 * when leaving it or backgrounding, [musicVolume] wired to the
 * saved player settings (0..1), [muted] silences instantly, and
 * [intensity] updated whenever the race state changes. The musical
 * position keeps advancing while muted, at volume zero or at
 * intensity zero, so unmuting rejoins the track in time instead
 * of restarting it.
 */
class RaceMusicSynth(val sampleRate: Int = 44100) {

    /** Master music volume 0..1 (player settings). NaN reads as default. */
    var musicVolume: Float = 0.7f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0f, 1f) else 0.7f
        }

    var muted: Boolean = false

    /**
     * Race intensity 0..1: 0 = bass/kick/pad only (countdown, slow
     * cruising), 1 = every layer in (flat out, final lap). Safe to
     * change at any moment from any thread; the audible change is
     * smoothed per sample. NaN reads as the mid default.
     */
    @Volatile var intensity: Float = 0.5f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0f, 1f) else 0.5f
        }

    /** Smoothed intensity actually driving the layers right now. */
    @Volatile var smoothedIntensity01: Float = 0.5f
        private set

    /** Length of one full loop in samples (four bars). */
    val loopSamples: Int = (LOOP_SECONDS * sampleRate).toInt()

    /** Current fade gain 0..1 (0 = silent, 1 = full). */
    @Volatile var gain01: Float = 0f
        private set

    @Volatile private var targetGain = 0f
    @Volatile private var fadeRatePerSample = 0f

    // Audio-thread state.
    private var positionSamples = 0L
    private var curIntensity = 0.5f

    /** True while fading in or playing at full gain. */
    val isPlaying: Boolean get() = targetGain > 0f

    /** True once a fade-out has fully reached silence. */
    val isSilent: Boolean get() = targetGain <= 0f && gain01 <= 0.0001f

    /** Start (or resume) with a fade-in; safe to call repeatedly. */
    fun play(fadeSeconds: Float = 0.8f) {
        targetGain = 1f
        fadeRatePerSample = rateFor(fadeSeconds)
    }

    /** Fade out to silence (leaving the race / backgrounding). */
    fun stop(fadeSeconds: Float = 0.6f) {
        targetGain = 0f
        fadeRatePerSample = rateFor(fadeSeconds)
        if (fadeSeconds <= 0f) gain01 = 0f
    }

    private fun rateFor(fadeSeconds: Float): Float =
        if (fadeSeconds <= 0f) 1f else 1f / (fadeSeconds * sampleRate)

    // Chord roots (bass) and pad/arp tones per bar: Dm, Bb, F, A.
    private class Chord(val root: Float, val tones: FloatArray)

    /** Layer fade: 0 below [from], 1 above [to], smooth in between. */
    private fun layerGain(intensity: Float, from: Float, to: Float): Float {
        val x = ((intensity - from) / (to - from)).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun sampleAt(posInLoop: Int, inten: Float): Float {
        val t = posInLoop.toDouble() / sampleRate // seconds in loop
        val barSeconds = LOOP_SECONDS / BARS
        val bar = (t / barSeconds).toInt().coerceIn(0, BARS - 1)
        val barT = t - bar * barSeconds // seconds in bar
        val chord = CHORDS[bar]
        var mix = 0f

        // Pad: chord triad, quieter than the menu pad, zero at both
        // bar edges so bars join without a step.
        val padEnv = sin(PI * barT / barSeconds).toFloat().pow(1.5f)
        for (f in chord.tones) {
            mix += sin(2.0 * PI * f * t).toFloat() * 0.035f * padEnv
            mix += sin(2.0 * PI * f * 2.0 * t).toFloat() * 0.008f * padEnv
        }

        // Driving bass: sixteenth notes on the root, octave hops on
        // the off-beats, harder as intensity rises.
        val sixteenth = barSeconds / 16.0
        val step16 = (barT / sixteenth).toInt().coerceIn(0, 15)
        val t16 = barT - step16 * sixteenth
        val bassFreq = chord.root * if (step16 % 4 == 2) 2f else 1f
        val bassEnv = noteEnv(t16, sixteenth, attack = 0.003)
        val bassGain = 0.30f + 0.10f * inten
        mix += (sin(2.0 * PI * bassFreq * t16).toFloat() * bassGain +
            sin(2.0 * PI * bassFreq * 2.0 * t16).toFloat() * 0.09f +
            sin(2.0 * PI * bassFreq * 3.0 * t16).toFloat() * 0.04f) * bassEnv

        // Kick on every beat: pitch drop, envelope ends at zero.
        val beat = barSeconds / 4.0
        val beatIndex = (barT / beat).toInt().coerceIn(0, 3)
        val tBeat = barT - beatIndex * beat
        if (tBeat < 0.13) {
            val kickFreq = 42.0 + 85.0 * exp(-30.0 * tBeat)
            val kickEnv = noteEnv(tBeat, 0.13, attack = 0.002) *
                exp(-17.0 * tBeat).toFloat()
            mix += sin(2.0 * PI * kickFreq * tBeat).toFloat() *
                (0.34f + 0.08f * inten) * kickEnv
        }

        // Hats: sixteenth ticks, accents on the off-beats. First
        // layer intensity brings in. Deterministic hash noise so
        // the loop repeats sample-for-sample.
        val hatGain = layerGain(inten, 0.12f, 0.5f)
        if (hatGain > 0f && t16 < 0.04) {
            val accent = if (step16 % 2 == 1) 1f else 0.45f
            val hatEnv = noteEnv(t16, 0.04, attack = 0.001) *
                exp(-80.0 * t16).toFloat()
            mix += smoothNoise(posInLoop, 4) * 0.048f * accent * hatGain * hatEnv
        }

        // Arpeggio: sixteenth notes walking the chord tones plus
        // octave, brighter than the menu arp. Second intensity layer.
        val arpGain = layerGain(inten, 0.3f, 0.7f)
        if (arpGain > 0f) {
            val arpTone = chord.tones[ARP_PATTERN[step16] % chord.tones.size] *
                if (ARP_PATTERN[step16] >= chord.tones.size) 2f else 1f
            val arpEnv = noteEnv(t16, sixteenth, attack = 0.002) *
                exp(-7.0 * t16).toFloat()
            mix += (sin(2.0 * PI * arpTone * 2.0 * t16).toFloat() * 0.13f +
                sin(2.0 * PI * arpTone * 4.0 * t16).toFloat() * 0.04f) *
                arpGain * arpEnv
        }

        // Snare/clap on beats two and four: noise burst plus a body
        // tone. Third intensity layer.
        val snareGain = layerGain(inten, 0.45f, 0.8f)
        if (snareGain > 0f && beatIndex % 2 == 1 && tBeat < 0.16) {
            val snareEnv = noteEnv(tBeat, 0.16, attack = 0.001) *
                exp(-22.0 * tBeat).toFloat()
            mix += (smoothNoise(posInLoop * 31 + 7, 12, stride = 31) * 0.34f +
                sin(2.0 * PI * 190.0 * tBeat).toFloat() * 0.08f) *
                snareGain * snareEnv
        }

        // Lead stab: octave-up chord tone on the bar's syncopated
        // sixteenths. Top intensity layer, for flat-out moments.
        val leadGain = layerGain(inten, 0.65f, 0.95f)
        if (leadGain > 0f && (step16 == 0 || step16 == 7 || step16 == 10)) {
            val leadTone = chord.tones[2] * 4f
            val leadEnv = noteEnv(t16, sixteenth * 2, attack = 0.002) *
                exp(-9.0 * t16).toFloat()
            mix += (sin(2.0 * PI * leadTone * t16).toFloat() * 0.09f +
                sin(2.0 * PI * leadTone * 2.0 * t16).toFloat() * 0.03f) *
                leadGain * leadEnv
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

    /**
     * Deterministic noise averaged over the last [taps] positions:
     * raw white noise jumps sample-to-sample hard enough to click,
     * the short average keeps the hiss but bounds every step.
     */
    private fun smoothNoise(index: Int, taps: Int, stride: Int = 1): Float {
        var sum = 0f
        for (k in 0 until taps) sum += hashNoise(index - k * stride)
        return sum / taps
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
     * the audio thread only; [play]/[stop]/volume/[intensity] may run
     * anywhere. Position, fade and intensity smoothing advance even
     * while muted / volume zero / intensity zero.
     */
    fun render(out: FloatArray) {
        val silent = muted || musicVolume <= 0f
        // ~0.3s one-pole smoothing: intensity changes crossfade the
        // layers instead of clicking, yet still react within a beat.
        val k = 1f - exp(-1f / (0.3f * sampleRate))
        for (i in out.indices) {
            val g = gain01
            val target = targetGain
            if (g != target) {
                val step = fadeRatePerSample
                gain01 = if (target > g) minOf(target, g + step)
                    else maxOf(target, g - step)
            }
            val targetIntensity = intensity
            curIntensity += (targetIntensity - curIntensity) * k
            // Snap the last hair so constant intensity is exactly
            // constant and the loop repeats sample-for-sample.
            if (kotlin.math.abs(targetIntensity - curIntensity) < 0.001f) {
                curIntensity = targetIntensity
            }
            smoothedIntensity01 = curIntensity
            out[i] = if (silent || gain01 <= 0f) 0f else {
                val pos = (positionSamples % loopSamples).toInt()
                val level = 0.72f + 0.48f * curIntensity
                tanh(sampleAt(pos, curIntensity) * musicVolume * gain01 *
                    level * 1.05f).toFloat().coerceIn(-1f, 1f)
            }
            positionSamples++
        }
    }

    companion object {
        const val BPM = 140f
        const val BARS = 4
        /** Four bars of 4/4 at [BPM]. */
        val LOOP_SECONDS: Double = BARS * 4.0 * 60.0 / BPM

        private val CHORDS = arrayOf(
            // Dm: D2 root, D3 F3 A3
            Chord(73.42f, floatArrayOf(146.83f, 174.61f, 220.00f)),
            // Bb: Bb1 root, Bb2 D3 F3 (root kept low for phone speakers)
            Chord(58.27f, floatArrayOf(116.54f, 146.83f, 174.61f)),
            // F: F2 root, F3 A3 C4
            Chord(87.31f, floatArrayOf(174.61f, 220.00f, 261.63f)),
            // A: A1 root, A2 C#3 E3 (dominant tension back to Dm)
            Chord(55.00f, floatArrayOf(110.00f, 138.59f, 164.81f)),
        )

        // Indices into chord tones; >=3 means the tone an octave up.
        private val ARP_PATTERN = intArrayOf(
            0, 2, 4, 5, 4, 2, 3, 4, 0, 2, 4, 5, 3, 4, 2, 1
        )
    }
}
