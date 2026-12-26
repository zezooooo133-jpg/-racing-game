package com.abdo.racing.render

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import com.abdo.racing.engine.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Public entry points ui/ hosts (Compose: AndroidView(factory={RaceRenderView(it)})).
 * OpenGL ES 2.0 scene (GlScene): real GLB cars/environment, shadows,
 * reflections, sky/weather. Same API as the Canvas v1; the Canvas
 * renderer remains as internal fallback classes. Honors
 * GraphicsSettings: renderScale caps the GL surface resolution
 * (720p-class internal + upscale on the target phone), shadows,
 * particles, reflectionMode, postEffects.
 */
class RaceRenderView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var graphicsSettings: GraphicsSettings = GraphicsSettings()
        set(v) {
            field = v
            governor = AutoQualityGovernor(v)
            effectiveSettings = governor.current
            applyRenderScale()
        }

    // AUTO: governor measures real frame times and steps the internal
    // resolution/effects ladder; fixed qualities pass through untouched.
    @Volatile private var governor = AutoQualityGovernor(graphicsSettings)
    @Volatile private var effectiveSettings: GraphicsSettings = governor.current
    private var lastFrameNanos: Long = 0L

    @Volatile private var snapshot: RaceSnapshot? = null
    private val scene = GlScene(context)
    private val glView: GLSurfaceView
    private val overlay: RaceOverlayView

    init {
        glView = GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 0, 16, 0)
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) =
                    scene.onSurfaceCreated()
                override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) =
                    scene.onSurfaceChanged(w, h)
                override fun onDrawFrame(gl: GL10?) {
                    val now = System.nanoTime()
                    if (lastFrameNanos != 0L) {
                        val frameMs = (now - lastFrameNanos) / 1_000_000f
                        governor.onFrame(frameMs)?.let { next ->
                            effectiveSettings = next
                            post { applyRenderScale() }
                        }
                    }
                    lastFrameNanos = now
                    scene.draw(snapshot, effectiveSettings, null)
                }
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        addView(glView, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay = RaceOverlayView(context)
        addView(overlay, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyRenderScale()
    }

    private fun applyRenderScale() {
        if (width == 0 || height == 0) return
        val scale = effectiveSettings.renderScale.coerceIn(0.3f, 1f)
        glView.holder.setFixedSize(
            max(2, (width * scale).toInt()), max(2, (height * scale).toInt()))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        glView.onResume()
    }

    override fun onDetachedFromWindow() {
        glView.onPause()
        super.onDetachedFromWindow()
    }

    fun setSnapshot(s: RaceSnapshot) {
        snapshot = s
        overlay.snapshot = s
        overlay.postInvalidateOnAnimation()
    }

    /** ui/ forwards drained RaceEvents here for sparks/explosions/shake. */
    fun onEvents(events: List<RaceEvent>) {
        val snap = snapshot ?: return
        for (e in events) when (e) {
            is RaceEvent.Collision -> if (e.impactSpeed > 3f) {
                glView.queueEvent {
                    scene.addBurst(e.position.x, -e.position.y,
                        (e.impactSpeed / 18f).coerceIn(0.2f, 1f), false)
                }
                val player = snap.cars.firstOrNull { it.isPlayer }
                if (player != null && e.carId == player.id)
                    scene.shake = max(scene.shake,
                        (e.impactSpeed / 22f).coerceIn(0.15f, 1f))
            }
            is RaceEvent.BarrelExploded -> {
                glView.queueEvent {
                    scene.addBurst(e.position.x, -e.position.y, 1f, true)
                }
                scene.shake = max(scene.shake, 0.55f)
            }
            else -> Unit
        }
    }
}

/** 2D overlay: minimap, flag strips, tire-wear bar (ui/ owns text HUD). */
internal class RaceOverlayView(context: Context) : View(context) {
    @Volatile var snapshot: RaceSnapshot? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val snap = snapshot ?: return
        val w = width.toFloat(); val h = height.toFloat()
        drawMinimap(canvas, w, h, snap)
        val player = snap.cars.firstOrNull { it.isPlayer } ?: return
        if (snap.phase != RacePhase.RACING) return
        var stripIndex = 0
        fun strip(color: Int, pulse: Boolean) {
            val stripW = min(w, h) * 0.26f
            val stripH = min(w, h) * 0.035f
            val top = h * 0.03f + stripIndex * min(w, h) * 0.045f
            val alpha = if (pulse)
                (0xE6 * (0.65f + 0.35f * sin(snap.raceTimeMs / 160f))).toInt()
            else 0xE6
            paint.color = (alpha shl 24) or (color and 0xFFFFFF)
            canvas.drawRect(w * 0.02f, top, w * 0.02f + stripW, top + stripH, paint)
            paint.color = 0xE6FFFFFF.toInt()
            canvas.drawRect(w * 0.02f, top, w * 0.02f + stripW * 0.08f,
                top + stripH, paint)
            stripIndex++
        }
        if (player.isFinalLap) {
            val cell = min(w, h) * 0.022f
            for (row in 0..1) for (col in 0 until 12) {
                paint.color = if ((row + col) % 2 == 0)
                    0xE6FFFFFF.toInt() else 0xE6111111.toInt()
                canvas.drawRect(w * 0.02f + col * cell, h * 0.03f + row * cell,
                    w * 0.02f + (col + 1) * cell, h * 0.03f + (row + 1) * cell, paint)
            }
            stripIndex++
        }
        if (player.blueFlag) strip(0x1450C8, true)
        if (player.yellowFlag) strip(0xF2C200, true)
        if (player.assistBraking) strip(0x0E7C86, false)
        if (player.wrongWay) {
            val pulse = 0.55f + 0.45f * sin(snap.raceTimeMs / 160f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = min(w, h) * 0.02f
            paint.color = ((0x99 * pulse).toInt() shl 24) or 0xCC1100
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawMinimap(c: Canvas, w: Float, h: Float, snap: RaceSnapshot) {
        val line = snap.trackCenterline
        if (line.size < 4) return
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (p in line) {
            minX = min(minX, p.x); maxX = max(maxX, p.x)
            minY = min(minY, p.y); maxY = max(maxY, p.y)
        }
        val box = min(w, h) * 0.30f
        val pad = box * 0.10f
        val left = w - box - w * 0.02f; val top = h * 0.03f
        paint.color = 0x55000000.toInt()
        c.drawRoundRect(RectF(left, top, left + box, top + box), 14f, 14f, paint)
        val scale = (box - pad * 2) / max(maxX - minX, maxY - minY).coerceAtLeast(1f)
        fun mx(x: Float) = left + pad + (x - minX) * scale +
            (box - pad * 2 - (maxX - minX) * scale) / 2f
        fun my(y: Float) = top + box - pad - (y - minY) * scale -
            (box - pad * 2 - (maxY - minY) * scale) / 2f
        path.reset()
        line.forEachIndexed { i, p ->
            if (i == 0) path.moveTo(mx(p.x), my(p.y)) else path.lineTo(mx(p.x), my(p.y))
        }
        path.close()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f
        paint.color = 0xCCFFFFFF.toInt(); c.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        for (car in snap.cars) {
            val cx = mx(car.position.x); val cy = my(car.position.y)
            if (car.hazard) {
                paint.color = 0xFFF2C200.toInt(); c.drawCircle(cx, cy, 7f, paint)
            }
            if (car.isPlayer) {
                paint.color = 0xFFFFFFFF.toInt(); c.drawCircle(cx, cy, 6f, paint)
                paint.color = 0xFFE63B2E.toInt(); c.drawCircle(cx, cy, 4f, paint)
            } else {
                if (car.blueFlag) {
                    paint.color = 0xFF1450C8.toInt(); c.drawCircle(cx, cy, 5.5f, paint)
                }
                paint.color = if (car.eliminated) 0xFF777777.toInt()
                    else 0xFFBFD8FF.toInt()
                c.drawCircle(cx, cy, 3.5f, paint)
            }
        }
        val wear = (snap.cars.firstOrNull { it.isPlayer }
            ?.tireWear01 ?: 0f).coerceIn(0f, 1f)
        val barTop = top + box + h * 0.012f
        val barH = max(4f, h * 0.014f)
        paint.color = 0x55000000.toInt()
        c.drawRoundRect(RectF(left, barTop, left + box, barTop + barH),
            barH / 2, barH / 2, paint)
        if (wear > 0.005f) {
            paint.color = when {
                wear >= 0.8f -> 0xFFE63B2E.toInt()
                wear >= 0.5f -> 0xFFF2B705.toInt()
                else -> 0xFF2EB872.toInt()
            }
            c.drawRoundRect(RectF(left, barTop, left + box * wear, barTop + barH),
                barH / 2, barH / 2, paint)
        }
        paint.color = 0xAAFFFFFF.toInt()
        for (tick in floatArrayOf(0.5f, 0.8f)) {
            val tx = left + box * tick
            c.drawRect(tx - 1f, barTop, tx + 1f, barTop + barH, paint)
        }
    }
}

/** Garage car display (OpenGL turntable). ui/ draws frame/motion around it. */
class GarageCarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    var carSpec: CarSpec = CarCatalog.STARTER
    var paintColor: Int = 0xFFE63B2E.toInt()
    var graphicsSettings: GraphicsSettings = GraphicsSettings()
        set(v) { field = v; applyRenderScale() }
    /** 0..1 turntable angle; ui/ animates it. */
    var rotation01: Float = 0f
    /** GLB asset path (see AssetCatalog); null = catalog model for carSpec. */
    var assetPath: String? = null
    /** Fitted garage cosmetics (save.customizationFor(carId)); when set
     *  it wins over [paintColor] and the preview shows neon/spoiler/
     *  decal/wheel rims exactly as equipped. Null = legacy paint only. */
    var customization: CarCustomization? = null

    private val scene = GlScene(context)
    private val glView: GLSurfaceView

    init {
        glView = GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 0, 16, 0)
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) =
                    scene.onSurfaceCreated()
                override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) =
                    scene.onSurfaceChanged(w, h)
                override fun onDrawFrame(gl: GL10?) = scene.draw(
                    null, graphicsSettings,
                    GlScene.GarageState(assetPath, paintColor, rotation01,
                        carSpec, customization))
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        addView(glView, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyRenderScale()
    }

    private fun applyRenderScale() {
        if (width == 0 || height == 0) return
        val scale = graphicsSettings.renderScale.coerceIn(0.3f, 1f)
        glView.holder.setFixedSize(
            max(2, (width * scale).toInt()), max(2, (height * scale).toInt()))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        glView.onResume()
    }

    override fun onDetachedFromWindow() {
        glView.onPause()
        super.onDetachedFromWindow()
    }
}
