package com.abdo.racing.render

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.abdo.racing.engine.RaceEvent
import com.abdo.racing.engine.RaceHapticCues
import com.abdo.racing.engine.RaceSnapshot

/**
 * Plays the pure [RaceHapticCues] on the phone vibrator: off-track
 * rumble, drift judder, nitro surge and impact thumps from the real
 * simulation state. Boda owns the feel; ui/ only wires the lifecycle,
 * exactly like [RaceAudioEngine]:
 *
 * ```kotlin
 * val haptics = RaceHapticsEngine(context)
 * haptics.enabled = save.settings.haptics // from player settings
 * // each frame:
 * haptics.update(engine.snapshot())
 * haptics.onEvents(events)
 * // leaving / backgrounding:
 * haptics.stop()
 * ```
 *
 * Needs `<uses-permission android:name="android.permission.VIBRATE" />`
 * in the app manifest (normal permission, no runtime prompt); it is
 * declared in this library's manifest so it merges automatically.
 * Continuous rumble is re-issued as short waveforms at most every
 * ~90ms and only while the level is meaningful, so a smooth cruise
 * never touches the motor and the Infinix HOT 60 Pro+ pays no
 * battery/heat for it. One-shot pulses pre-empt the rumble.
 * Safe without a vibrator / amplitude control (falls back to plain
 * timed pulses) and safe to call stop() repeatedly.
 */
class RaceHapticsEngine(context: Context) {

    private val cues = RaceHapticCues()
    private val vibrator: Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (e: Exception) {
        null
    }

    private var lastRumbleMs: Long = 0L
    private var rumbleLevel: Float = 0f

    /** Master switch; wire to `save.settings.haptics`. */
    var enabled: Boolean
        get() = cues.enabled
        set(value) {
            cues.enabled = value
            if (!value) stop()
        }

    fun update(snap: RaceSnapshot) {
        cues.update(snap)
        val level = cues.continuous()
        val now = System.currentTimeMillis()
        if (level < 0.08f) {
            if (rumbleLevel >= 0.08f) vibrator?.cancel()
            rumbleLevel = level
            return
        }
        // Re-issue before the previous waveform ends; skip if the
        // level barely moved and the last one is still playing.
        if (now - lastRumbleMs < 70 && kotlin.math.abs(level - rumbleLevel) < 0.15f) return
        lastRumbleMs = now
        rumbleLevel = level
        play(110, level)
    }

    fun onEvents(events: List<RaceEvent>) {
        for (pulse in cues.onEvents(events)) {
            play(pulse.durationMs, pulse.amplitude01)
            // A thump owns the motor; rumble resumes next update().
            lastRumbleMs = System.currentTimeMillis()
            rumbleLevel = 0f
        }
    }

    private fun play(durationMs: Long, amplitude01: Float) {
        val v = vibrator ?: return
        if (!v.hasVibrator() || durationMs <= 0) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amplitude = if (v.hasAmplitudeControl()) {
                    (amplitude01.coerceIn(0.05f, 1f) * 255).toInt().coerceIn(1, 255)
                } else {
                    VibrationEffect.DEFAULT_AMPLITUDE
                }
                v.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(durationMs)
            }
        } catch (e: Exception) {
            // No permission / motor gone: the race still runs.
        }
    }

    /** Cancel any rumble/pulse (leaving the race, backgrounding). */
    fun stop() {
        rumbleLevel = 0f
        try { vibrator?.cancel() } catch (e: Exception) { /* already gone */ }
    }
}
