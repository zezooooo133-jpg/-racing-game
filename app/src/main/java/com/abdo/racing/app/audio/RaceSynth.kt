package com.abdo.racing.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Every sound in the game, synthesised. No asset files, so nothing to license
 * and nothing to download.
 *
 * Pure Kotlin with no Android types: the same code renders the live AudioTrack
 * stream and the offline WAV the tests check, which is the only way to be sure
 * the thing that plays is the thing that was measured.
 *
 * Engine note: a harmonic stack whose fundamental follows road speed and whose
 * brightness follows throttle. It is driven by the engine snapshot each frame,
 * not by a timer of its own, so lifting off or hitting a wall is audible in the
 * same frame the physics changes.
 */
class RaceSynth(val sampleRate: Int = SAMPLE_RATE) {

    companion object {
        const val SAMPLE_RATE = 44_100
    }

    /** 0..1 of the car's top speed, from CarSnapshot.forwardSpeed / spec.maxSpeed. */
    var speedRatio: Float = 0f
    /** 0..1, throttle input. Drives brightness and the small rev flare. */
    var throttle: Float = 0f
    /** 0..1, how much the car is sliding. Drives the tyre screech. */
    var drift: Float = 0f
    /** Nitro held: opens the top end and adds a hiss. */
    var nitro: Boolean = false

    private var phase = 0.0
    private var phase2 = 0.0
    private var noisePhase = 0.0
    private var smoothedSpeed = 0f
    private var smoothedThrottle = 0f
    private var smoothedDrift = 0f
    private val rng = Random(7)

    private class OneShot(
        val kind: Kind,
        val length: Int,
        val amplitude: Float,
        var frame: Int = 0,
    )

    private enum class Kind { THUMP, WALL, WHOOSH, BEEP, BEEP_HIGH, CLICK, DROP }

    private val oneShots = ArrayList<OneShot>(8)
    private val pending = ArrayList<OneShot>(4)

    // ---------------------------------------------------------------- triggers

    /** A car-to-car or car-to-wall hit. impactSpeed is m/s from RaceEvent.Collision. */
    fun collision(impactSpeed: Float, withWall: Boolean) {
        val loudness = (impactSpeed / 22f).coerceIn(0.12f, 1f)
        val length = if (withWall) (0.42f * sampleRate).toInt() else (0.28f * sampleRate).toInt()
        pending += OneShot(if (withWall) Kind.WALL else Kind.THUMP, length, loudness)
    }

    fun nitroEngage() {
        pending += OneShot(Kind.WHOOSH, (0.45f * sampleRate).toInt(), 0.7f)
    }

    /** Countdown: secondsLeft 3,2,1 -> same beep; 0 (green) -> higher, longer. */
    fun countdownBeep(secondsLeft: Int) {
        if (secondsLeft <= 0) {
            pending += OneShot(Kind.BEEP_HIGH, (0.55f * sampleRate).toInt(), 0.85f)
        } else {
            pending += OneShot(Kind.BEEP, (0.16f * sampleRate).toInt(), 0.6f)
        }
    }

    fun uiClick() {
        pending += OneShot(Kind.CLICK, (0.03f * sampleRate).toInt(), 0.35f)
    }

    /** Boost pad: nitro's whoosh, shorter, so the two read apart. */
    fun boostPad() {
        pending += OneShot(Kind.WHOOSH, (0.3f * sampleRate).toInt(), 0.55f)
    }

    /** Nitro pickup: a bright blip, unmistakably a pickup. */
    fun pickup() {
        pending += OneShot(Kind.BEEP_HIGH, (0.18f * sampleRate).toInt(), 0.55f)
    }

    /** Barrel: heavier and sharper than a car hit. */
    fun barrel() {
        pending += OneShot(Kind.WALL, (0.5f * sampleRate).toInt(), 1f)
    }

    /** Knocked out of the race. */
    fun eliminated() {
        pending += OneShot(Kind.DROP, (0.6f * sampleRate).toInt(), 0.8f)
    }

    fun lapTone() {
        pending += OneShot(Kind.BEEP_HIGH, (0.3f * sampleRate).toInt(), 0.5f)
    }

    // ------------------------------------------------------------------ render

    /**
     * Fills [out] with [frames] mono samples. Returns nothing: the caller either
     * writes it to an AudioTrack or to a file.
     */
    fun render(out: ShortArray, frames: Int, master: Float = 1f) {
        synchronized(this) {
            if (pending.isNotEmpty()) {
                oneShots.addAll(pending)
                pending.clear()
            }
        }

        val dt = 1f / sampleRate
        // Smooth the inputs a little so a step in the snapshot does not click.
        val k = 0.0018f
        for (i in 0 until frames) {
            smoothedSpeed += (speedRatio - smoothedSpeed) * k * 60f
            smoothedThrottle += (throttle - smoothedThrottle) * k * 60f
            smoothedDrift += (drift - smoothedDrift) * k * 40f

            val speed = smoothedSpeed.coerceIn(0f, 1f)
            val throttle = smoothedThrottle.coerceIn(0f, 1f)
            val driftAmount = smoothedDrift.coerceIn(0f, 1f)

            // Engine: fundamental rises from idle to near-redline.
            val baseHz = 52.0 + speed * 168.0 + throttle * 12.0
            val revFlare = if (nitro) 1.06 else 1.0
            phase += 2.0 * PI * baseHz * revFlare / sampleRate
            if (phase > 2.0 * PI) phase -= 2.0 * PI
            phase2 += 2.0 * PI * baseHz * 0.5 / sampleRate
            if (phase2 > 2.0 * PI) phase2 -= 2.0 * PI

            // Harmonic stack; brightness opens with throttle, so it hardens when
            // he accelerates and settles when he lifts.
            val bright = 0.25f + 0.55f * throttle + 0.2f * speed
            var engine = sin(phase) * 0.55f
            engine += sin(phase * 2.0) * 0.30f * bright
            engine += sin(phase * 3.0) * 0.16f * bright
            engine += sin(phase * 4.0) * 0.09f * bright
            engine += sin(phase2) * 0.22f
            engine += (rng.nextFloat() * 2f - 1f) * 0.05f * bright

            val engineGain = 0.14f + 0.30f * speed + 0.16f * throttle

            // Tyre screech: noise around a mid band, wobbling, only while sliding.
            noisePhase += 2.0 * PI * (1_600.0 + 900.0 * speed) / sampleRate
            if (noisePhase > 2.0 * PI) noisePhase -= 2.0 * PI
            val rawNoise = rng.nextFloat() * 2f - 1f
            val wobble = 0.6f + 0.4f * sin(2.0 * PI * 7.5 * i / sampleRate)
            val screech = rawNoise * wobble * driftAmount * 0.34f

            var sample = engine * engineGain + screech

            // One-shots.
            var s = 0
            while (s < oneShots.size) {
                val shot = oneShots[s]
                val t = shot.frame.toDouble() / shot.length
                if (t >= 1f) {
                    oneShots.removeAt(s)
                    continue
                }
                val env = when (shot.kind) {
                    Kind.THUMP -> exp(-6.0 * t)
                    Kind.WALL -> exp(-4.5 * t)
                    Kind.WHOOSH -> sin(PI * t)
                    Kind.BEEP, Kind.BEEP_HIGH -> exp(-5.0 * t)
                    Kind.CLICK -> exp(-14.0 * t)
                    Kind.DROP -> exp(-3.5 * t)
                }
                val voice = when (shot.kind) {
                    Kind.THUMP -> sin(2.0 * PI * 68.0 * shot.frame / sampleRate.toDouble()) +
                        sin(2.0 * PI * 42.0 * shot.frame / sampleRate.toDouble()) * 0.6
                    Kind.WALL -> sin(2.0 * PI * 52.0 * shot.frame / sampleRate.toDouble()) * 0.8 +
                        rawNoise.toDouble() * 0.55
                    Kind.WHOOSH -> rawNoise.toDouble() * (0.4 + 0.6 * (1.0 - t))
                    Kind.BEEP -> sin(2.0 * PI * 880.0 * shot.frame / sampleRate.toDouble())
                    Kind.BEEP_HIGH -> sin(2.0 * PI * 1_320.0 * shot.frame / sampleRate.toDouble())
                    Kind.CLICK -> sin(2.0 * PI * 2_400.0 * shot.frame / sampleRate.toDouble())
                    // Falling pitch: knocked out reads as losing, not scoring.
                    Kind.DROP -> sin(2.0 * PI * (760.0 - 520.0 * t) *
                        shot.frame / sampleRate.toDouble())
                }
                sample += voice * env * shot.amplitude * when (shot.kind) {
                    Kind.THUMP, Kind.WALL -> 0.85f
                    Kind.WHOOSH -> 0.35f
                    Kind.BEEP, Kind.BEEP_HIGH -> 0.30f
                    Kind.CLICK -> 0.18f
                    Kind.DROP -> 0.30f
                }
                shot.frame++
                s++
            }

            val clipped = (sample * master).coerceIn(-1.0, 1.0)
            out[i] = (clipped * 32_000.0).toInt().toShort()
        }
        for (i in frames until out.size) out[i] = 0
    }

    /** Nothing playing: used when the race is paused. */
    fun silence(out: ShortArray, frames: Int) {
        for (i in 0 until frames.coerceAtMost(out.size)) out[i] = 0
    }

    fun reset() {
        synchronized(this) {
            oneShots.clear()
            pending.clear()
        }
        phase = 0.0
        phase2 = 0.0
        smoothedSpeed = 0f
        smoothedThrottle = 0f
        smoothedDrift = 0f
    }

    /** Rough level, for tests: peak absolute sample in the last render. */
    fun peakOf(buffer: ShortArray): Int = buffer.maxOfOrNull { abs(it.toInt()) } ?: 0
}
