package com.abdo.racing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Procedural race audio: every sound is synthesized here, no audio assets
 * and no third-party recordings, so there is nothing to license and the
 * APK stays small. Pure Kotlin (no Android), so the synth is unit-tested
 * on the JVM; render/ owns the AudioTrack that streams [render] output.
 *
 * ui/ contract: create one synth per race screen, call [update] with each
 * snapshot and [onEvents] with each drained event list, and let the audio
 * thread pull samples with [render]. Volumes come from the saved player
 * settings (sfx 0..1); [muted] silences everything instantly.
 *
 * Layers, all driven by real simulation state:
 *  - engine: harmonic stack whose pitch follows engineRpm01 (idle rumble
 *    to redline scream), louder under load, quieter coasting/finished;
 *  - tires: filtered noise scaled by driftIntensity and speed (skid),
 *    plus a low rumble off-track;
 *  - wind: low-passed noise rising with speed, stronger in slipstream;
 *  - nitro/boost: bright noise whoosh while nitroActive/boostPadActive;
 *  - rain: soft patter while the weather is RAIN.
 * One-shots from events: countdown beeps, green-light tone, collision
 * thud scaled by impact, barrel boom, boost/nitro pickup chirps, lap and
 * finish chimes. Player events are full volume, AI events are ducked so
 * the field never drowns the player's own car.
 */
class RaceAudioSynth(val sampleRate: Int = 44100) {

    /** Master SFX volume 0..1 (player settings). */
    var sfxVolume: Float = 0.9f
        set(value) { field = value.coerceIn(0f, 1f) }

    var muted: Boolean = false

    // Smoothed layer targets, written by update(), read by render().
    @Volatile private var rpm01 = 0f
    @Volatile private var engineLoad = 0f
    @Volatile private var skid01 = 0f
    @Volatile private var wind01 = 0f
    @Volatile private var nitro01 = 0f
    @Volatile private var rain01 = 0f
    @Volatile private var offTrack01 = 0f
    @Volatile private var paused = false
    @Volatile private var playerId = -1

    // Oscillator / filter state (audio thread only).
    private var enginePhase = 0.0
    private var subPhase = 0.0
    private var noiseState = 0x2545F491
    private var skidLp = 0f
    private var windLp = 0f
    private var rainLp = 0f
    private var curRpm = 0f
    private var curLoad = 0f
    private var curSkid = 0f
    private var curWind = 0f
    private var curNitro = 0f
    private var curRain = 0f
    private var curOff = 0f

    private class Voice(
        val kind: Int, // 0 tone, 1 thud, 2 boom, 3 chirp
        var freq: Float,
        val freqEnd: Float,
        var gain: Float,
        var samplesLeft: Int,
        val totalSamples: Int,
    ) { var phase = 0.0; var lp = 0f }

    private val voices = ArrayList<Voice>()
    private val voiceLock = Any()

    /** Feed the latest snapshot (any thread, once per frame is plenty). */
    fun update(snap: RaceSnapshot) {
        val p = snap.cars.firstOrNull { it.isPlayer } ?: return
        playerId = p.id
        paused = snap.paused
        rpm01 = p.engineRpm01.coerceIn(0f, 1f)
        val speed01 = (abs(p.forwardSpeed) / 70f).coerceIn(0f, 1f)
        engineLoad = when {
            p.finished || p.eliminated -> 0.25f
            snap.phase == RacePhase.COUNTDOWN -> 0.55f + 0.45f * rpm01
            else -> (0.35f + 0.65f * speed01).coerceIn(0f, 1f)
        }
        skid01 = if (p.finished) 0f else
            (p.driftIntensity * (0.35f + 0.65f * speed01)).coerceIn(0f, 1f)
        wind01 = if (p.finished) speed01 * 0.4f else
            (speed01 * speed01 * (0.8f + 0.5f * p.slipstream01)).coerceIn(0f, 1f)
        nitro01 = if (p.nitroActive || p.boostPadActive) 1f else 0f
        rain01 = if (snap.weather == Weather.RAIN) 0.7f + 0.3f * snap.wetness01 else 0f
        offTrack01 = if (p.offTrack && !p.finished) speed01 else 0f
    }

    /** One-shot sounds for drained events (any thread). */
    fun onEvents(events: List<RaceEvent>) {
        for (e in events) when (e) {
            is RaceEvent.CountdownTick -> tone(440f, 0.16f, 0.5f)
            RaceEvent.GreenLight -> tone(880f, 0.45f, 0.55f)
            is RaceEvent.Collision -> {
                val g = (e.impactSpeed / 18f).coerceIn(0.08f, 1f) *
                    if (e.carId == playerId) 0.9f else 0.3f
                thud(g)
            }
            is RaceEvent.BarrelExploded ->
                boom(if (e.carId == playerId) 0.95f else 0.45f)
            is RaceEvent.BoostPadHit ->
                if (e.carId == playerId) chirp(520f, 1180f, 0.28f, 0.4f)
            is RaceEvent.NitroPickup ->
                if (e.carId == playerId) chirp(700f, 1400f, 0.18f, 0.35f)
            is RaceEvent.LapCompleted ->
                if (e.carId == playerId) { tone(660f, 0.14f, 0.35f); tone(990f, 0.2f, 0.3f) }
            is RaceEvent.CarFinished ->
                if (e.carId == playerId) {
                    tone(523f, 0.22f, 0.4f); tone(659f, 0.22f, 0.4f)
                    tone(784f, 0.4f, 0.45f)
                }
            is RaceEvent.PlayerWrongWay -> tone(196f, 0.3f, 0.4f)
            is RaceEvent.PlayerResetToTrack -> chirp(900f, 420f, 0.22f, 0.3f)
            else -> Unit
        }
    }

    private fun addVoice(v: Voice) = synchronized(voiceLock) {
        if (voices.size < 24) voices.add(v)
    }

    private fun tone(freq: Float, seconds: Float, gain: Float) {
        val n = (seconds * sampleRate).toInt().coerceAtLeast(1)
        addVoice(Voice(0, freq, freq, gain, n, n))
    }

    private fun chirp(from: Float, to: Float, seconds: Float, gain: Float) {
        val n = (seconds * sampleRate).toInt().coerceAtLeast(1)
        addVoice(Voice(3, from, to, gain, n, n))
    }

    private fun thud(gain: Float) {
        val n = (0.28f * sampleRate).toInt()
        addVoice(Voice(1, 110f, 38f, gain, n, n))
    }

    private fun boom(gain: Float) {
        val n = (0.7f * sampleRate).toInt()
        addVoice(Voice(2, 90f, 30f, gain, n, n))
    }

    private fun noise(): Float {
        // Deterministic LCG white noise in -1..1.
        noiseState = noiseState * 1664525 + 1013904223
        return ((noiseState ushr 9) and 0xFFFF) / 32768f - 1f
    }

    /**
     * Fill [out] with mono samples in -1..1 (soft-clipped). Call from the
     * audio thread only; [update]/[onEvents] may run on any thread.
     */
    fun render(out: FloatArray) {
        if (muted || sfxVolume <= 0f) { out.fill(0f); return }
        val duck = if (paused) 0.12f else 1f
        // Per-sample smoothing so frame-rate target changes never zipper.
        val k = 1f - exp(-1f / (0.045f * sampleRate))
        for (i in out.indices) {
            curRpm += (rpm01 - curRpm) * k
            curLoad += (engineLoad - curLoad) * k
            curSkid += (skid01 - curSkid) * k
            curWind += (wind01 - curWind) * k
            curNitro += (nitro01 - curNitro) * k
            curRain += (rain01 - curRain) * k
            curOff += (offTrack01 - curOff) * k

            val w = noise()
            // Engine: fundamental 52Hz idle -> 235Hz redline, saw-ish stack
            // (1/n harmonics) + sub sine an octave down + breath noise.
            val f0 = 52f + 183f * curRpm * curRpm + 28f * curRpm
            enginePhase += 2.0 * PI * f0 / sampleRate
            if (enginePhase > 2.0 * PI) enginePhase -= 2.0 * PI
            subPhase += PI * f0 / sampleRate
            if (subPhase > 2.0 * PI) subPhase -= 2.0 * PI
            val bright = 0.35f + 0.65f * curRpm
            var eng = sin(enginePhase).toFloat() * 0.55f +
                sin(enginePhase * 2).toFloat() * 0.30f * bright +
                sin(enginePhase * 3).toFloat() * 0.20f * bright +
                sin(enginePhase * 4).toFloat() * 0.12f * bright +
                sin(enginePhase * 6).toFloat() * 0.07f * bright +
                sin(subPhase).toFloat() * 0.35f
            eng *= 0.16f + 0.34f * curLoad

            // Skid: band-ish noise (low-passed, then differenced feel via
            // mixing raw) — screech rises with slide.
            skidLp += (w - skidLp) * 0.32f
            val skid = (w * 0.55f + skidLp * 0.75f) * curSkid * 0.55f
            // Wind + off-track rumble share a deep low-pass.
            windLp += (w - windLp) * 0.045f
            val wind = windLp * (curWind * 0.85f + curOff * 0.9f)
            // Nitro whoosh: bright raw noise, gated by the tank flame.
            val nitro = (w - skidLp) * curNitro * 0.30f
            // Rain patter: gentle high noise.
            rainLp += (w - rainLp) * 0.6f
            val rain = (w - rainLp) * curRain * 0.10f

            var mix = (eng + skid + wind + nitro + rain) * duck
            synchronized(voiceLock) {
                val it = voices.iterator()
                while (it.hasNext()) {
                    val v = it.next()
                    val t = 1f - v.samplesLeft.toFloat() / v.totalSamples
                    val env = when (v.kind) {
                        0, 3 -> sin(PI * t.coerceIn(0f, 1f)).toFloat()
                        else -> exp(-4.5f * t)
                    }
                    val freq = v.freq + (v.freqEnd - v.freq) * t
                    v.phase += 2.0 * PI * freq / sampleRate
                    if (v.phase > 2.0 * PI) v.phase -= 2.0 * PI
                    v.lp += (w - v.lp) * 0.12f
                    mix += when (v.kind) {
                        0, 3 -> sin(v.phase).toFloat() * env * v.gain * 0.6f
                        1 -> (sin(v.phase).toFloat() * 0.9f + v.lp * 0.7f) * env * v.gain
                        else -> (sin(v.phase).toFloat() + v.lp * 1.3f) * env * v.gain
                    }
                    if (--v.samplesLeft <= 0) it.remove()
                }
            }
            out[i] = tanh(mix * sfxVolume * 1.15f).toFloat().coerceIn(-1f, 1f)
        }
    }
}
