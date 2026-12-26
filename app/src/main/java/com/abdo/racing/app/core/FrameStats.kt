package com.abdo.racing.app.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Frame pacing measured on the device the game is actually running on.
 *
 * The simulation's cost is known (see FrameBudgetTest); the renderer's canvas
 * draw is not, and no desktop JVM can tell us what it costs on a phone. This
 * reads the real frame clock instead of guessing, so the number exists the day
 * someone runs a build on hardware.
 *
 * Debug builds only: [enabled] is switched on from a settings row that is
 * compiled out of a release build, and nothing here runs until it is on.
 */
/** True in a debuggable build. The flag the installer already carries, so no
 *  generated BuildConfig class is needed and a release build answers false. */
fun isDebuggable(context: Context): Boolean =
    (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

object FrameStats {

    var enabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
        }

    /** Average frame interval over the last window, milliseconds. */
    var frameMs: Float by mutableStateOf(0f)
        private set

    var fps: Int by mutableStateOf(0)
        private set

    /** Worst frame in the last window: the number that reads as a stutter. */
    var worstMs: Float by mutableStateOf(0f)
        private set

    private var running = false
    private var lastFrameNanos = 0L
    private var sum = 0.0
    private var count = 0
    private var worst = 0f

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (lastFrameNanos != 0L) {
                val ms = (frameTimeNanos - lastFrameNanos) / 1_000_000f
                // A tab switch or a GC pause is not a rendering cost; cap the
                // sample so one 400ms stall does not poison the average.
                if (ms < 250f) {
                    sum += ms
                    count++
                    if (ms > worst) worst = ms
                }
            }
            lastFrameNanos = frameTimeNanos
            if (count >= 30) publish()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun publish() {
        if (count == 0) return
        val mean = (sum / count).toFloat()
        frameMs = mean
        fps = if (mean > 0f) (1000f / mean).toInt() else 0
        worstMs = worst
        sum = 0.0
        count = 0
        worst = 0f
    }

    private fun start() {
        if (running) return
        running = true
        lastFrameNanos = 0L
        sum = 0.0
        count = 0
        worst = 0f
        Choreographer.getInstance().postFrameCallback(callback)
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(callback)
        frameMs = 0f
        fps = 0
        worstMs = 0f
    }
}
