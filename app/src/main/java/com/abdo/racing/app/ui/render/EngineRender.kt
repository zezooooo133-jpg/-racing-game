package com.abdo.racing.app.ui.render

import android.content.Context
import android.view.Choreographer
import android.widget.FrameLayout
import com.abdo.racing.engine.CarSpec
import com.abdo.racing.engine.GraphicsSettings
import com.abdo.racing.engine.RaceSnapshot
import com.abdo.racing.render.GarageCarView
import com.abdo.racing.render.RaceRenderView

/**
 * The only place that talks to render/.
 *
 * Boda's renderer is two Android Views that the host has to drive every frame
 * (`setSnapshot` for the race, `carSpec` / `paintColor` / `rotation01` for the
 * garage). Screens never touch those classes: they hand this adapter a way to
 * read the current state, and the adapter pushes it on the frame clock. When
 * the renderer's API changes, this file changes and nothing else does.
 *
 * Both hosts draw their first frame on attach, so a paused or static screen
 * still shows a real scene instead of an empty box.
 */
private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT

/**
 * Capture switch for the screenshot harness. A host normally asks for a frame
 * every frame, which is right on a device and means Robolectric's looper never
 * goes idle. In capture mode the host pushes one frame and stops, so the
 * renderer can be photographed inside a real screen.
 */
object RenderHostConfig {
    @Volatile
    var staticCapture: Boolean = false
}

abstract class RenderHost(context: Context) : FrameLayout(context) {

    private var running = false

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            push()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Read the latest state and hand it to the renderer. */
    abstract fun push()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        push()
        if (RenderHostConfig.staticCapture) return
        Choreographer.getInstance().postFrameCallback(frame)
    }

    override fun onDetachedFromWindow() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frame)
        super.onDetachedFromWindow()
    }
}

/** How much the host scales the renderer's output to frame the shot. The
 *  renderer puts its horizon at 52% of the frame, which leaves more sky than
 *  road; scaling the surface about its bottom edge lifts the horizon to about a
 *  third and lets the road fill the rest, which is what tells the eye it is
 *  moving. The renderer's own framing is not ours to edit. */
private const val FRAME_SCALE = 1.45f

/** Race scene: engine snapshot in, rendered frame out. */
class RaceRenderHost(
    context: Context,
    private val snapshot: () -> RaceSnapshot,
    private val graphics: () -> GraphicsSettings,
) : RenderHost(context) {

    private val view = RaceRenderView(context).also {
        addView(it, LayoutParams(MATCH, MATCH))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Scale about the bottom edge so the road grows and the sky shrinks.
        pivotX = w / 2f
        pivotY = h.toFloat()
        scaleX = FRAME_SCALE
        scaleY = FRAME_SCALE
    }

    override fun push() {
        view.graphicsSettings = graphics()
        val s = snapshot()
        // Sense of speed is presentation, so it lives here rather than in the
        // engine's camera: the view widens as the car gets faster, the way a
        // racing camera does, and settles back when it slows.
        val speed01 = (kotlin.math.abs(s.player.forwardSpeed) / 62f).coerceIn(0f, 1f)
        val zoom = (s.camera.zoom * (1f + 0.22f * speed01)).coerceIn(0.6f, 1.6f)
        view.setSnapshot(s.copy(camera = s.camera.copy(zoom = zoom)))
    }
}

/** Garage turntable: the car being upgraded, turning on its own. */
class GarageRenderHost(
    context: Context,
    private val spec: () -> CarSpec,
    private val paint: () -> Int,
    private val graphics: () -> GraphicsSettings,
    /** GLB to draw when one ships in assets; null keeps the stylized body. */
    private val modelPath: String? = null,
) : RenderHost(context) {

    private val view = GarageCarView(context).also {
        // No GLB ships with the app yet; null is the renderer's stylized car,
        // which is a finished drawing rather than a placeholder.
        it.assetPath = modelPath
        addView(it, LayoutParams(MATCH, MATCH))
    }

    private var angle = 0f
    private var lastNanos = 0L

    override fun push() {
        val now = System.nanoTime()
        if (lastNanos != 0L) {
            angle = (angle + (now - lastNanos) / 1_000_000_000f * 0.22f) % 1f
        }
        lastNanos = now
        view.carSpec = spec()
        view.paintColor = paint()
        view.graphicsSettings = graphics()
        view.rotation01 = angle
    }
}
