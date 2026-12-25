package com.abdo.racing.render

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.abdo.racing.engine.*
import kotlin.math.*

/**
 * Public entry points ui/ hosts (Compose: AndroidView(factory={RaceRenderView(it)})).
 * Canvas fallback renderer (OpenGL ES scene in GlScene is primary). Honors GraphicsSettings: internal renderScale
 * offscreen + upscale, shadows, particles, reflectionMode, postEffects.
 */
internal class CanvasRaceRenderView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    var graphicsSettings: GraphicsSettings = GraphicsSettings()
        set(v) { field = v; invalidate() }
    @Volatile private var snapshot: RaceSnapshot? = null
    private var offscreen: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    // Persistent skid marks (world-space segments, capped ring) and
    // one-shot spark/explosion bursts fed from RaceEvents via onEvents.
    private data class Skid(val a: Vec2, val b: Vec2, val strength: Float, val bornMs: Long)
    private data class Burst(val at: Vec2, val bornMs: Long, val power: Float, val fire: Boolean)
    private val skids = ArrayDeque<Skid>()
    private val bursts = ArrayDeque<Burst>()
    private val lastRear = HashMap<Int, Pair<Vec2, Vec2>>()

    fun setSnapshot(s: RaceSnapshot) {
        snapshot = s
        if (graphicsSettings.particles && s.phase == RacePhase.RACING) {
            for (car in s.cars) {
                val fwd = Vec2.fromAngle(car.heading)
                val side = fwd.perp() * 0.8f
                val rear = car.position - fwd * 1.5f
                val wheels = (rear + side) to (rear - side)
                val prev = lastRear.put(car.id, wheels)
                if (prev != null && car.driftIntensity > 0.25f && !car.offTrack) {
                    skids.addLast(Skid(prev.first, wheels.first, car.driftIntensity, s.raceTimeMs))
                    skids.addLast(Skid(prev.second, wheels.second, car.driftIntensity, s.raceTimeMs))
                    while (skids.size > 900) skids.removeFirst()
                }
            }
            while (skids.isNotEmpty() && s.raceTimeMs - skids.first().bornMs > 20_000L)
                skids.removeFirst()
        }
        postInvalidateOnAnimation()
    }

    /** ui/ forwards drained RaceEvents here for sparks/explosions. */
    fun onEvents(events: List<RaceEvent>) {
        val now = snapshot?.raceTimeMs ?: return
        for (e in events) when (e) {
            is RaceEvent.Collision ->
                if (e.impactSpeed > 3f) bursts.addLast(
                    Burst(e.position, now, (e.impactSpeed / 18f).coerceIn(0.2f, 1f), false))
            is RaceEvent.BarrelExploded ->
                bursts.addLast(Burst(e.position, now, 1f, true))
            else -> Unit
        }
        while (bursts.size > 24) bursts.removeFirst()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = graphicsSettings.renderScale.coerceIn(0.3f, 1f)
        val w = max(2, (width * scale).toInt()); val h = max(2, (height * scale).toInt())
        var bmp = offscreen
        if (bmp == null || bmp.width != w || bmp.height != h) {
            bmp?.recycle(); bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); offscreen = bmp
        }
        drawScene(Canvas(bmp), w.toFloat(), h.toFloat())
        paint.isFilterBitmap = true
        canvas.drawBitmap(bmp, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
    }

    private fun drawScene(c: Canvas, w: Float, h: Float) {
        val snap = snapshot
        // Sky + ground (mood lighting; rain darkens)
        val rainy = snap?.weather == Weather.RAIN
        val tod = snap?.timeOfDay ?: TimeOfDay.SUNSET
        // Mood palette per time of day (rain greys every palette out).
        val (skyTop, skyBottom) = when {
            rainy -> 0xFF2A3542.toInt() to 0xFF5A6B7A.toInt()
            tod == TimeOfDay.DAY -> 0xFF3E8FE0.toInt() to 0xFFBFE3F5.toInt()
            tod == TimeOfDay.NIGHT -> 0xFF060B1E.toInt() to 0xFF1B2A4A.toInt()
            else -> 0xFF1B2A4A.toInt() to 0xFFFF9A5C.toInt() // SUNSET
        }
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.55f,
            skyTop, skyBottom, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h * 0.55f, paint); paint.shader = null
        if (!rainy) {
            if (tod == TimeOfDay.NIGHT) {
                // Deterministic star field + moon.
                paint.color = 0xCCFFFFFF.toInt()
                for (i in 0 until 70) {
                    val sx = (i * 173 % 1000) / 1000f * w
                    val sy = (i * 97 % 1000) / 1000f * h * 0.42f
                    c.drawCircle(sx, sy, if (i % 7 == 0) 2f else 1.1f, paint)
                }
                paint.color = 0xFFF4EFD8.toInt()
                c.drawCircle(w * 0.82f, h * 0.14f, h * 0.045f, paint)
                paint.color = skyTop
                c.drawCircle(w * 0.835f, h * 0.13f, h * 0.04f, paint)
            } else {
                // Sun: high and pale by day, low and warm at sunset.
                val sunY = if (tod == TimeOfDay.DAY) h * 0.13f else h * 0.40f
                paint.color = if (tod == TimeOfDay.DAY) 0x66FFF6D8 else 0x55FF8A3C
                c.drawCircle(w * 0.78f, sunY, h * 0.11f, paint)
                paint.color = if (tod == TimeOfDay.DAY) 0xFFFFF6D8.toInt() else 0xFFFFB35C.toInt()
                c.drawCircle(w * 0.78f, sunY, h * 0.055f, paint)
            }
        }
        paint.color = when {
            tod == TimeOfDay.NIGHT -> 0xFF0E241A.toInt()
            snap?.surface == SurfaceType.DIRT -> 0xFF6B4A2F.toInt()
            snap?.surface == SurfaceType.GRAVEL -> 0xFF5C5548.toInt()
            tod == TimeOfDay.DAY -> 0xFF2E7D4F.toInt()
            else -> 0xFF1E4634.toInt()
        }
        c.drawRect(0f, h * 0.55f, w, h, paint)
        if (snap == null) return

        val cam = snap.camera
        val fx = cos(cam.heading); val fy = sin(cam.heading)
        val rx = -fy; val ry = fx
        val horizon = h * 0.52f
        val focal = w * 0.9f * cam.zoom.coerceIn(0.6f, 1.6f)
        fun project(p: Vec2): FloatArray? {
            val dx = p.x - cam.position.x; val dy = p.y - cam.position.y
            val depth = dx * fx + dy * fy
            if (depth < 2f) return null
            val side = dx * rx + dy * ry
            return floatArrayOf(w / 2f + side / depth * focal, horizon + (h * 0.42f) / depth * 10f, depth)
        }
        // Road ribbon from centerline (near segments only)
        val pts = snap.trackCenterline
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            val dir = (b - a).normalized(); val n = Vec2(-dir.y, dir.x)
            val hw = snap.roadHalfWidth
            val corners = listOf(a + n * hw, a - n * hw, b - n * hw, b + n * hw)
                .map { project(it) }
            if (corners.any { it == null }) continue
            path.reset()
            corners.forEachIndexed { j, p -> if (j == 0) path.moveTo(p!![0], p[1]) else path.lineTo(p!![0], p[1]) }
            path.close()
            // Wet asphalt darkens toward blue-black with road wetness.
            paint.color = when {
                snap.wetness01 > 0.5f ->
                    if (i % 2 == 0) 0xFF232A33.toInt() else 0xFF1D232B.toInt()
                snap.wetness01 > 0.05f ->
                    if (i % 2 == 0) 0xFF2B3038.toInt() else 0xFF252A31.toInt()
                else -> if (i % 2 == 0) 0xFF33373D.toInt() else 0xFF2B2F35.toInt()
            }
            c.drawPath(path, paint)
            // Edge lines
            paint.color = 0xFFE8E8E8.toInt(); paint.strokeWidth = max(1f, 30f / corners[0]!![2])
            paint.style = Paint.Style.STROKE
            c.drawLine(corners[0]!![0], corners[0]!![1], corners[3]!![0], corners[3]!![1], paint)
            c.drawLine(corners[1]!![0], corners[1]!![1], corners[2]!![0], corners[2]!![1], paint)
            paint.style = Paint.Style.FILL
        }
        // Skid marks on the asphalt (fade over 20s), then spark bursts.
        if (graphicsSettings.particles) {
            paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
            for (sk in skids) {
                val a = project(sk.a) ?: continue; val b = project(sk.b) ?: continue
                val age = (snap.raceTimeMs - sk.bornMs).coerceAtLeast(0L) / 20_000f
                val alpha = ((1f - age) * sk.strength * 170).toInt().coerceIn(0, 255)
                if (alpha <= 4) continue
                paint.color = (alpha shl 24) or 0x0A0A0A
                paint.strokeWidth = (focal * 0.32f / b[2]).coerceIn(1f, w * 0.05f)
                c.drawLine(a[0], a[1], b[0], b[1], paint)
            }
            paint.style = Paint.Style.FILL
            val it = bursts.iterator()
            while (it.hasNext()) {
                val burst = it.next()
                val ageMs = snap.raceTimeMs - burst.bornMs
                if (ageMs > 650L) { it.remove(); continue }
                val p = project(burst.at) ?: continue
                val t = ageMs / 650f
                val size = (focal * (1.2f + 2.6f * burst.power) / p[2]).coerceIn(4f, w * 0.5f)
                if (burst.fire) {
                    paint.color = (((1f - t) * 200).toInt() shl 24) or 0xFF7A1A
                    c.drawCircle(p[0], p[1] - size * (0.3f + t * 0.5f),
                        size * (0.35f + t * 0.55f), paint)
                    paint.color = (((1f - t) * 160).toInt() shl 24) or 0x333333
                    c.drawCircle(p[0], p[1] - size * (0.6f + t * 0.9f),
                        size * (0.3f + t * 0.6f), paint)
                }
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
                for (i in 0 until 14) {
                    val ang = i * 2.39996f + burst.bornMs % 7 // golden-angle spread
                    val dist = size * t * (0.5f + (i % 5) * 0.18f) * burst.power
                    val sx = p[0] + cos(ang) * dist
                    val sy = p[1] - size * 0.25f + sin(ang) * dist * 0.6f + size * t * t * 0.5f
                    paint.color = (((1f - t) * 255).toInt() shl 24) or
                        if (i % 3 == 0) 0xFFFFFF else 0xFFC23D
                    paint.strokeWidth = max(1f, size * 0.03f)
                    c.drawLine(sx, sy, sx - cos(ang) * size * 0.12f,
                        sy - sin(ang) * size * 0.07f, paint)
                }
                paint.style = Paint.Style.FILL
            }
        }
        // Track elements (boost pads / nitro pickups / barrels), far-to-near
        val elems = snap.trackElements.filter { it.active }
            .mapNotNull { el -> project(el.position)?.let { el to it } }
            .sortedByDescending { it.second[2] }
        for ((el, p) in elems) {
            val depth = p[2]
            val size = (focal * el.radius / depth).coerceIn(2f, w * 0.3f)
            when (el.kind) {
                TrackElementKind.BOOST_PAD -> {
                    // Glowing chevron strip flat on the road.
                    paint.color = 0xCC22D3EE.toInt()
                    path.reset()
                    path.moveTo(p[0] - size, p[1]); path.lineTo(p[0], p[1] - size * 0.55f)
                    path.lineTo(p[0] + size, p[1]); path.lineTo(p[0], p[1] + size * 0.22f)
                    path.close(); c.drawPath(path, paint)
                    paint.color = 0xAAFFFFFF.toInt()
                    path.reset()
                    path.moveTo(p[0] - size * 0.55f, p[1]); path.lineTo(p[0], p[1] - size * 0.38f)
                    path.lineTo(p[0] + size * 0.55f, p[1]); path.lineTo(p[0], p[1] + size * 0.1f)
                    path.close(); c.drawPath(path, paint)
                }
                TrackElementKind.NITRO_PICKUP -> {
                    // Floating cyan canister with a soft glow ring.
                    val bob = sin(snap.raceTimeMs / 280f + el.id) * size * 0.12f
                    paint.color = 0x5533CCFF.toInt()
                    c.drawOval(RectF(p[0] - size * 0.7f, p[1] - size * 0.18f,
                        p[0] + size * 0.7f, p[1] + size * 0.18f), paint)
                    paint.color = 0xFF33CCFF.toInt()
                    c.drawRoundRect(RectF(p[0] - size * 0.32f, p[1] - size * 1.15f + bob,
                        p[0] + size * 0.32f, p[1] - size * 0.25f + bob),
                        size * 0.16f, size * 0.16f, paint)
                    paint.color = 0xFFFFFFFF.toInt()
                    c.drawRoundRect(RectF(p[0] - size * 0.32f, p[1] - size * 0.78f + bob,
                        p[0] + size * 0.32f, p[1] - size * 0.58f + bob),
                        size * 0.08f, size * 0.08f, paint)
                }
                TrackElementKind.EXPLOSIVE_BARREL -> {
                    paint.color = 0xFFC62F1D.toInt()
                    c.drawRoundRect(RectF(p[0] - size * 0.55f, p[1] - size * 1.5f,
                        p[0] + size * 0.55f, p[1]), size * 0.18f, size * 0.18f, paint)
                    paint.color = 0xFFF2B705.toInt()
                    c.drawRect(RectF(p[0] - size * 0.55f, p[1] - size * 1.05f,
                        p[0] + size * 0.55f, p[1] - size * 0.82f), paint)
                    paint.color = 0xFF7A1A0E.toInt()
                    c.drawOval(RectF(p[0] - size * 0.55f, p[1] - size * 1.62f,
                        p[0] + size * 0.55f, p[1] - size * 1.38f), paint)
                }
            }
        }
        // Cars far-to-near as shaded 3D-ish bodies (HOOD hides own body)
        val sorted = snap.cars
            .filter { !(snap.camera.mode == CameraMode.HOOD && it.isPlayer) }
            .mapNotNull { car -> project(car.position)?.let { car to it } }
            .sortedByDescending { it.second[2] }
        for ((car, p) in sorted) {
            val depth = p[2]; val size = (focal * 1.9f / depth).coerceIn(4f, w * 0.45f)
            val rel = car.heading - cam.heading
            drawCar(c, p[0], p[1], size, rel, car, graphicsSettings, tod,
                snap.wetness01)
        }
        if (rainy && graphicsSettings.particles) {
            paint.color = 0x66BFD8FF.toInt(); paint.strokeWidth = 1.5f
            val t = (snap.raceTimeMs % 1000) / 1000f
            // Streaks thicken as the road soaks (dynamic weather ramp).
            val streaks = 35 + (snap.wetness01 * 65).toInt()
            for (i in 0 until streaks) {
                val x = (i * 137 % 1000) / 1000f * w
                val y = ((i * 89 % 1000) / 1000f + t) % 1f * h
                c.drawLine(x, y, x - 4f, y + 14f, paint)
            }
        }
        if (snap.fogDensity > 0.01f) {
            // Distance fog: strongest at horizon, clear at the camera.
            val fogColor = when (tod) {
                TimeOfDay.DAY -> 0xDCEAF2; TimeOfDay.NIGHT -> 0x141E33; else -> 0xE8B48C
            }
            val alpha = (snap.fogDensity.coerceIn(0f, 1f) * 200).toInt()
            paint.shader = LinearGradient(0f, h * 0.30f, 0f, h,
                (alpha shl 24) or fogColor, fogColor, Shader.TileMode.CLAMP)
            c.drawRect(0f, h * 0.30f, w, h, paint); paint.shader = null
        }
        // Speed lines at high player speed / nitro (postEffects tier).
        val player = snap.cars.firstOrNull { it.isPlayer }
        if (graphicsSettings.postEffects && player != null &&
            (player.forwardSpeed > 38f || player.nitroActive)) {
            val strength = if (player.nitroActive) 1f
                else ((player.forwardSpeed - 38f) / 25f).coerceIn(0f, 1f)
            paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 26) {
                val ang = i / 26f * PI.toFloat() * 2f +
                    (snap.raceTimeMs % 90) / 90f * 0.12f
                val r0 = max(w, h) * (0.34f + (i % 4) * 0.05f)
                val len = max(w, h) * 0.10f * strength * (0.6f + (i % 3) * 0.3f)
                paint.color = ((strength * 110).toInt() shl 24) or 0xFFFFFF
                paint.strokeWidth = 2f
                c.drawLine(w / 2 + cos(ang) * r0, h / 2 + sin(ang) * r0 * 0.7f,
                    w / 2 + cos(ang) * (r0 + len), h / 2 + sin(ang) * (r0 + len) * 0.7f, paint)
            }
            paint.style = Paint.Style.FILL
        }
        // Slipstream wind streaks converging past the player while in a
        // tow (cheap lines, medium tier too: it is gameplay feedback).
        if (player != null && player.slipstream01 > 0.15f) {
            val s01 = player.slipstream01
            paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 14) {
                val side = if (i % 2 == 0) -1f else 1f
                val lane = 0.10f + (i / 2) * 0.045f
                val flow = ((snap.raceTimeMs / 7 + i * 137) % 1000) / 1000f
                val y = h * (0.30f + flow * 0.55f)
                val x = w / 2 + side * w * lane * (0.6f + flow)
                paint.color = ((s01 * (1f - flow) * 150).toInt() shl 24) or 0xCFEFFF
                paint.strokeWidth = 2.5f
                c.drawLine(x, y, x + side * w * 0.02f, y + h * 0.07f * s01, paint)
            }
            paint.style = Paint.Style.FILL
        }
        if (snap?.player?.wrongWay == true) {
            // Pulsing red edge warning while driving against the track.
            val pulse = 0.55f + 0.45f * sin(snap.raceTimeMs / 160f)
            paint.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.72f,
                0, ((0x88 * pulse).toInt() shl 24) or 0xCC1100, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
        if (snap.camera.mode == CameraMode.HOOD) {
            // Simple hood + dash silhouette so HOOD reads as on-car.
            paint.color = 0xE612161C.toInt()
            path.reset()
            path.moveTo(w * 0.18f, h); path.lineTo(w * 0.34f, h * 0.86f)
            path.lineTo(w * 0.66f, h * 0.86f); path.lineTo(w * 0.82f, h)
            path.close(); c.drawPath(path, paint)
            paint.color = 0x33FFFFFF.toInt()
            c.drawRoundRect(RectF(w * 0.36f, h * 0.875f, w * 0.64f, h * 0.90f),
                8f, 8f, paint)
        }
        if (snap.phase == RacePhase.RACING && snap.player.isFinalLap) {
            // Checkered strip top-left: player is on the final lap.
            // Cheap squares, no text (ui/ owns the banner wording).
            val cell = min(w, h) * 0.022f
            for (row in 0..1) for (col in 0 until 12) {
                paint.color = if ((row + col) % 2 == 0)
                    0xE6FFFFFF.toInt() else 0xE6111111.toInt()
                c.drawRect(w * 0.02f + col * cell, h * 0.03f + row * cell,
                    w * 0.02f + (col + 1) * cell,
                    h * 0.03f + (row + 1) * cell, paint)
            }
        }
        if (snap.phase == RacePhase.RACING && snap.player.blueFlag) {
            // Blue-flag strip top-left (below the checkered final-lap
            // strip when both show): a lapping car is coming through,
            // let it pass. Pulsing blue, cheap rects, no text.
            val pulse = 0.65f + 0.35f * sin(snap.raceTimeMs / 180f)
            val stripW = min(w, h) * 0.26f
            val stripH = min(w, h) * 0.035f
            val top = h * 0.03f + if (snap.player.isFinalLap)
                min(w, h) * 0.055f else 0f
            paint.color = ((0xE6 * pulse).toInt() shl 24) or 0x1450C8
            c.drawRect(w * 0.02f, top, w * 0.02f + stripW, top + stripH, paint)
            paint.color = 0xE6FFFFFF.toInt()
            c.drawRect(w * 0.02f, top, w * 0.02f + stripW * 0.08f,
                top + stripH, paint)
        }
        if (snap.phase == RacePhase.RACING && snap.player.yellowFlag) {
            // Yellow-flag strip top-left (stacked below the final-lap
            // and blue-flag strips): hazard car ahead, slow down.
            // Pulsing yellow with a black edge, cheap rects, no text.
            val pulse = 0.65f + 0.35f * sin(snap.raceTimeMs / 150f)
            val stripW = min(w, h) * 0.26f
            val stripH = min(w, h) * 0.035f
            val top = h * 0.03f +
                (if (snap.player.isFinalLap) min(w, h) * 0.055f else 0f) +
                (if (snap.player.blueFlag) min(w, h) * 0.045f else 0f)
            paint.color = ((0xE6 * pulse).toInt() shl 24) or 0xF2C200
            c.drawRect(w * 0.02f, top, w * 0.02f + stripW, top + stripH, paint)
            paint.color = 0xE6111111.toInt()
            c.drawRect(w * 0.02f, top, w * 0.02f + stripW * 0.08f,
                top + stripH, paint)
        }
        if (snap.phase == RacePhase.RACING && snap.player.assistBraking) {
            // Brake-assist strip top-left (stacked below the flag
            // strips): the assist is braking for a corner, so the
            // intervention is visible, never silent. Cheap rects.
            val stripW = min(w, h) * 0.26f
            val stripH = min(w, h) * 0.035f
            val top = h * 0.03f +
                (if (snap.player.isFinalLap) min(w, h) * 0.055f else 0f) +
                (if (snap.player.blueFlag) min(w, h) * 0.045f else 0f) +
                (if (snap.player.yellowFlag) min(w, h) * 0.045f else 0f)
            paint.color = 0xE60E7C86.toInt()
            c.drawRect(w * 0.02f, top, w * 0.02f + stripW, top + stripH, paint)
            paint.color = 0xE6FFFFFF.toInt()
            c.drawRect(w * 0.02f, top, w * 0.02f + stripW * 0.08f,
                top + stripH, paint)
        }
        drawMinimap(c, w, h, snap)
        if (snap.paused) { // frozen race under ui/ pause menu
            paint.color = 0x66000000.toInt()
            c.drawRect(0f, 0f, w, h, paint)
        }
        if (graphicsSettings.postEffects) { // vignette
            paint.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.75f,
                0, 0x66000000.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
    }

    /** Top-right minimap: centerline loop + car dots (player ringed white).
     *  Pure snapshot data, cheap enough for the medium tier every frame. */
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
            if (car.hazard) { // stopped/spinning on road: yellow ring
                paint.color = 0xFFF2C200.toInt()
                c.drawCircle(cx, cy, 7f, paint)
            }
            if (car.isPlayer) {
                paint.color = 0xFFFFFFFF.toInt(); c.drawCircle(cx, cy, 6f, paint)
                paint.color = 0xFFE63B2E.toInt(); c.drawCircle(cx, cy, 4f, paint)
            } else {
                if (car.blueFlag) { // being lapped: blue ring on minimap
                    paint.color = 0xFF1450C8.toInt()
                    c.drawCircle(cx, cy, 5.5f, paint)
                }
                paint.color = if (car.eliminated) 0xFF777777.toInt() else 0xFFBFD8FF.toInt()
                c.drawCircle(cx, cy, 3.5f, paint)
            }
        }
        // Player tire-wear bar under the minimap (the renderer's one
        // HUD-ish corner; ui/ owns any labelled HUD version). Two
        // rects, no text: green fresh -> amber -> red worn, with
        // ticks at the 50%/80% TireWorn warning thresholds.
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
            c.drawRoundRect(
                RectF(left, barTop, left + box * wear, barTop + barH),
                barH / 2, barH / 2, paint)
        }
        paint.color = 0xAAFFFFFF.toInt()
        for (tick in floatArrayOf(0.5f, 0.8f)) {
            val tx = left + box * tick
            c.drawRect(tx - 1f, barTop, tx + 1f, barTop + barH, paint)
        }
    }

    private fun drawCar(c: Canvas, x: Float, y: Float, s: Float, rel: Float,
                        car: CarSnapshot, gs: GraphicsSettings,
                        tod: TimeOfDay = TimeOfDay.SUNSET,
                        wetness01: Float = 0f) {
        val colors = intArrayOf(0xFFE63B2E.toInt(), 0xFF2E7DE6.toInt(), 0xFFF2B705.toInt(),
            0xFF2EB872.toInt(), 0xFF9B4DE6.toInt(), 0xFFE6E6E6.toInt())
        val base = if (car.isPlayer) 0xFFE63B2E.toInt() else colors[abs(car.id) % colors.size]
        if (gs.shadows && gs.maxShadowCasters > 0) {
            paint.color = 0x55000000.toInt()
            c.drawOval(RectF(x - s * 0.55f, y - s * 0.08f, x + s * 0.55f, y + s * 0.10f), paint)
        }
        if (tod != TimeOfDay.DAY) {
            // Headlight pool ahead of the car (cheap radial glow);
            // full strength at night, softer at sunset — same rule
            // as the GL renderer's beams.
            val pool = if (tod == TimeOfDay.NIGHT) 0x55FFE9A8 else 0x2AFFE9A8
            paint.shader = RadialGradient(x, y + s * 0.35f, s * 1.15f,
                pool, 0, Shader.TileMode.CLAMP)
            c.drawOval(RectF(x - s * 0.85f, y - s * 0.05f, x + s * 0.85f, y + s * 0.75f), paint)
            paint.shader = null
        }
        if (car.damage > 0.55f && gs.particles) {
            // Engine smoke once damage is heavy; density grows with damage.
            val puffs = 2 + (car.damage * 4).toInt()
            for (i in 0 until puffs) {
                val rise = ((i * 37 % 10) / 10f) * s * 0.55f
                paint.color = 0x55333333.toInt()
                c.drawCircle(x + sin(i * 2.3f) * s * 0.14f, y - s * 0.62f - rise,
                    s * (0.10f + i * 0.025f), paint)
            }
        }
        if (car.boostPadActive && gs.particles) {
            paint.color = 0xCCFF8A2A.toInt()
            path.reset(); path.moveTo(x - s * 0.24f, y - s * 0.10f)
            path.lineTo(x + s * 0.24f, y - s * 0.10f); path.lineTo(x, y + s * 0.58f); path.close()
            c.drawPath(path, paint)
        }
        if (car.nitroActive && gs.particles) {
            paint.color = 0xCC33CCFF.toInt()
            path.reset(); path.moveTo(x - s * 0.18f, y - s * 0.12f)
            path.lineTo(x + s * 0.18f, y - s * 0.12f); path.lineTo(x, y + s * 0.45f); path.close()
            c.drawPath(path, paint)
        }
        if (car.offTrack && abs(car.forwardSpeed) > 4f && gs.particles) {
            // Dust/dirt kicked up off the road, denser with speed.
            val n = 2 + (abs(car.forwardSpeed) / 10f).toInt().coerceAtMost(4)
            for (i in 0 until n) {
                val alpha = 90 - i * 14
                paint.color = (alpha shl 24) or 0xB08D57
                val r = s * (0.14f + i * 0.05f)
                c.drawCircle(x - s * 0.38f, y + i * s * 0.13f, r, paint)
                c.drawCircle(x + s * 0.38f, y + i * s * 0.13f, r, paint)
            }
        }
        if (wetness01 > 0.25f && abs(car.forwardSpeed) > 12f &&
            gs.particles && !car.offTrack) {
            // Rooster-tail spray off the rear tires on a wet road;
            // density follows wetness x speed (visibility cue in rain).
            val n = 2 + (wetness01 * 4).toInt()
            for (i in 0 until n) {
                val alpha = ((1f - i / (n + 1f)) * wetness01 * 120).toInt()
                paint.color = (alpha shl 24) or 0xC8DCEC
                val r = s * (0.12f + i * 0.045f)
                c.drawCircle(x - s * 0.36f, y + i * s * 0.12f, r, paint)
                c.drawCircle(x + s * 0.36f, y + i * s * 0.12f, r, paint)
            }
        }
        if (car.driftIntensity > 0.15f && gs.particles && !car.offTrack) {
            // Tire smoke scales with slide intensity and trails
            // sideways; worn tires smoke denser and darker (more,
            // bigger, greyer puffs), so wear reads at a glance on
            // every car. Same cheap alpha circles, no per-car shader.
            val wear = car.tireWear01.coerceIn(0f, 1f)
            val n = 2 + (car.driftIntensity * 4).toInt() + (wear * 3).toInt()
            val grey = (0xE8 - wear * 0x78).toInt().coerceIn(0, 255)
            val smokeRgb = (grey shl 16) or (grey shl 8) or grey
            for (i in 0 until n) {
                val back = i * s * 0.16f
                val alpha = ((1f - i / (n + 1f)) * car.driftIntensity *
                    (130 + wear * 80)).toInt().coerceIn(0, 255)
                paint.color = (alpha shl 24) or smokeRgb
                val r = s * (0.16f + i * 0.05f) *
                    (0.6f + car.driftIntensity) * (1f + wear * 0.35f)
                c.drawCircle(x - s * 0.4f, y + back * 0.4f, r, paint)
                c.drawCircle(x + s * 0.4f, y + back * 0.4f, r, paint)
            }
        }
        val skew = sin(rel) * s * 0.18f
        // Brake / reverse lamp glow behind the rear face. Rear
        // visibility follows the relative heading: full when the car
        // drives away from the camera, a faint halo spilling around
        // the body when it faces us and the rear is hidden. Layered
        // alpha circles only — no shader allocation per car.
        val rearVisible = ((cos(rel) + 0.35f) / 1.35f).coerceIn(0.12f, 1f)
        val lampY = y - s * 0.22f
        if (car.brakeLight01 > 0.03f) {
            val glowR = s * (0.17f + 0.24f * car.brakeLight01)
            for (sideSign in floatArrayOf(-1f, 1f)) {
                val lx = x + sideSign * s * 0.34f + skew
                for (layer in 0..2) {
                    val alpha = (car.brakeLight01 * rearVisible *
                        (46 - layer * 13)).toInt().coerceIn(0, 255)
                    paint.color = (alpha shl 24) or 0xFF2211
                    c.drawCircle(lx, lampY + s * 0.03f,
                        glowR * (1f - layer * 0.28f), paint)
                }
            }
        }
        if (car.reverseLight) {
            for (sideSign in floatArrayOf(-1f, 1f)) {
                val lx = x + sideSign * s * 0.16f + skew
                paint.color = ((rearVisible * 70).toInt() shl 24) or 0xFFFFFF
                c.drawCircle(lx, lampY + s * 0.02f, s * 0.13f, paint)
            }
        }
        // Body, cabin, wheels, lights
        paint.color = base
        c.drawRoundRect(RectF(x - s * 0.5f + skew, y - s * 0.42f, x + s * 0.5f + skew, y), s * 0.12f, s * 0.12f, paint)
        if (car.damage > 0.05f) {
            // Dents/scratches scale with damage (visual only).
            paint.color = ((car.damage * 110).toInt() shl 24) or 0x1A1A1A
            c.drawRoundRect(RectF(x - s * 0.5f + skew, y - s * 0.42f, x + s * 0.5f + skew, y), s * 0.12f, s * 0.12f, paint)
            paint.color = 0xAA222222.toInt(); paint.strokeWidth = max(1f, s * 0.02f)
            paint.style = Paint.Style.STROKE
            val scratches = 1 + (car.damage * 4).toInt()
            for (i in 0 until scratches) {
                val sx = x - s * 0.35f + skew + i * s * 0.16f
                c.drawLine(sx, y - s * 0.36f, sx + s * 0.10f, y - s * 0.10f, paint)
            }
            paint.style = Paint.Style.FILL
        }
        paint.color = shade(base, 0.65f)
        c.drawRoundRect(RectF(x - s * 0.34f + skew, y - s * 0.72f, x + s * 0.34f + skew, y - s * 0.38f), s * 0.1f, s * 0.1f, paint)
        paint.color = 0xFF101820.toInt()
        c.drawRoundRect(RectF(x - s * 0.28f + skew, y - s * 0.68f, x + s * 0.28f + skew, y - s * 0.44f), s * 0.08f, s * 0.08f, paint)
        paint.color = 0xFF111111.toInt()
        c.drawCircle(x - s * 0.42f, y - s * 0.02f, s * 0.13f, paint)
        c.drawCircle(x + s * 0.42f, y - s * 0.02f, s * 0.13f, paint)
        paint.color = 0xFFFFE9A8.toInt()
        c.drawCircle(x - s * 0.34f + skew, y - s * 0.22f, s * 0.06f, paint)
        c.drawCircle(x + s * 0.34f + skew, y - s * 0.22f, s * 0.06f, paint)
        // Lamp cores on the rear face, over the base lamps: bright
        // red scaled by brake intensity, small white reverse lamps
        // inboard of them. Alpha follows rear visibility (above).
        if (car.brakeLight01 > 0.03f) {
            val alpha = (car.brakeLight01 * rearVisible * 255).toInt()
                .coerceIn(0, 255)
            paint.color = (alpha shl 24) or 0xFF2A18
            val r = s * (0.055f + 0.045f * car.brakeLight01)
            c.drawCircle(x - s * 0.34f + skew, lampY, r, paint)
            c.drawCircle(x + s * 0.34f + skew, lampY, r, paint)
            paint.color = ((alpha * 0.85f).toInt() shl 24) or 0xFFD9C9
            c.drawCircle(x - s * 0.34f + skew, lampY, r * 0.45f, paint)
            c.drawCircle(x + s * 0.34f + skew, lampY, r * 0.45f, paint)
        }
        if (car.reverseLight) {
            val alpha = (rearVisible * 255).toInt().coerceIn(0, 255)
            paint.color = (alpha shl 24) or 0xFFFFFF
            c.drawCircle(x - s * 0.16f + skew, lampY, s * 0.045f, paint)
            c.drawCircle(x + s * 0.16f + skew, lampY, s * 0.045f, paint)
        }
        if (gs.reflectionMode == ReflectionMode.CUBEMAP) {
            paint.color = 0x33FFFFFF.toInt()
            c.drawRoundRect(RectF(x - s * 0.5f + skew, y - s * 0.42f, x + s * 0.5f + skew, y - s * 0.30f), s * 0.1f, s * 0.1f, paint)
        }
    }
}

/** Garage car display. ui/ draws frame/motion around it. */
internal class CanvasGarageCarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    var carSpec: CarSpec = CarCatalog.STARTER
        set(v) { field = v; invalidate() }
    var paintColor: Int = 0xFFE63B2E.toInt()
        set(v) { field = v; invalidate() }
    var graphicsSettings: GraphicsSettings = GraphicsSettings()
        set(v) { field = v; invalidate() }
    /** 0..1 turntable angle; ui/ animates it. */
    var rotation01: Float = 0f
        set(v) { field = v; invalidate() }
    /** GLB asset path (see AssetCatalog); null = stylized fallback car. */
    var assetPath: String? = AssetCatalog.RACE_CARS[0]
        set(v) { field = v; mesh = null; invalidate() }
    private var mesh: GlbMesh? = null
    private var meshTried = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        paint.shader = LinearGradient(0f, 0f, 0f, h, 0xFF0E1626.toInt(), 0xFF24344D.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint); paint.shader = null
        val cx = w / 2; val floor = h * 0.78f; val s = min(w, h)
        // Floor disc + shadow + reflection
        paint.color = 0xFF1A2638.toInt()
        canvas.drawOval(RectF(cx - s * 0.44f, floor - s * 0.07f, cx + s * 0.44f, floor + s * 0.07f), paint)
        if (graphicsSettings.shadows) {
            paint.color = 0x66000000.toInt()
            canvas.drawOval(RectF(cx - s * 0.38f, floor - s * 0.045f, cx + s * 0.38f, floor + s * 0.045f), paint)
        }
        val squash = 0.82f + 0.18f * abs(cos(rotation01 * PI.toFloat() * 2))
        val bw = s * 0.78f * squash; val bh = s * 0.20f
        fun body(alpha: Int, flip: Boolean) {
            paint.color = (paintColor and 0x00FFFFFF) or (alpha shl 24)
            val top = if (flip) floor + bh * 0.1f else floor - bh
            path.reset()
            path.moveTo(cx - bw / 2, top + bh * 0.75f)
            path.quadTo(cx - bw * 0.42f, top + bh * 0.25f, cx - bw * 0.18f, top + bh * 0.30f)
            path.quadTo(cx - bw * 0.05f, top - bh * 0.55f, cx + bw * 0.16f, top - bh * 0.50f)
            path.quadTo(cx + bw * 0.38f, top + bh * 0.15f, cx + bw / 2, top + bh * 0.55f)
            path.lineTo(cx + bw / 2, top + bh * 0.85f); path.lineTo(cx - bw / 2, top + bh * 0.85f)
            path.close(); canvas.drawPath(path, paint)
        }
        // Real GLB mesh when available (LOD per quality tier), else stylized.
        if (!meshTried) {
            meshTried = true
            mesh = assetPath?.let { p ->
                GlbLoader.loadFromAssets(context.assets, p)
                    ?.lod(AssetCatalog.garageTriangleBudget(graphicsSettings.quality.name))
            }
        }
        val drewMesh = drawGlbMesh(canvas, mesh, cx, floor, s * 0.82f,
            rotation01 * PI.toFloat() * 2f + 0.6f, paint, path)
        if (drewMesh) return
        if (graphicsSettings.reflectionMode == ReflectionMode.CUBEMAP) body(70, true)
        body(255, false)
        // Glass, wheels, highlight
        paint.color = 0xFF101820.toInt()
        canvas.drawRoundRect(RectF(cx - bw * 0.10f, floor - bh * 1.42f, cx + bw * 0.18f, floor - bh * 0.72f), bh * 0.3f, bh * 0.3f, paint)
        for (wx in floatArrayOf(cx - bw * 0.32f, cx + bw * 0.32f)) {
            paint.color = 0xFF0A0A0A.toInt(); canvas.drawCircle(wx, floor - bh * 0.12f, bh * 0.34f, paint)
            paint.color = 0xFFB8C4D4.toInt(); canvas.drawCircle(wx, floor - bh * 0.12f, bh * 0.16f, paint)
        }
        paint.color = 0x44FFFFFF.toInt()
        canvas.drawRoundRect(RectF(cx - bw / 2, floor - bh * 0.95f, cx + bw / 2, floor - bh * 0.75f), bh * 0.2f, bh * 0.2f, paint)
    }
}

internal fun shade(color: Int, f: Float): Int {
    val r = (Color.red(color) * f).toInt(); val g = (Color.green(color) * f).toInt()
    val b = (Color.blue(color) * f).toInt()
    return Color.rgb(r, g, b)
}

/**
 * Draws a GLB mesh with painter-sorted flat shading. yaw rotates around Y;
 * pitch tilts camera. Returns false when mesh is null (caller falls back).
 */
internal fun drawGlbMesh(c: Canvas, mesh: GlbMesh?, cx: Float, floorY: Float,
                         targetWidth: Float, yaw: Float, paint: Paint, path: Path): Boolean {
    if (mesh == null || mesh.triangles.isEmpty()) return false
    val scale = targetWidth / mesh.length
    val cosY = cos(yaw); val sinY = sin(yaw)
    data class Proj(val pts: FloatArray, val depth: Float, val color: Int, val emissive: Boolean)
    val projected = ArrayList<Proj>(mesh.triangles.size)
    for (t in mesh.triangles) {
        val pts = FloatArray(6); var depth = 0f; var ok = true
        val verts = floatArrayOf(t.ax, t.ay, t.az, t.bx, t.by, t.bz, t.cx, t.cy, t.cz)
        for (v in 0 until 3) {
            val x = (verts[v * 3] - mesh.centerX) * scale
            val y = (verts[v * 3 + 1] - mesh.minY) * scale
            val z = (verts[v * 3 + 2] - mesh.centerZ) * scale
            val rx = x * cosY - z * sinY
            val rz = x * sinY + z * cosY
            val persp = 1f + rz / (targetWidth * 2.2f)
            if (persp <= 0.2f) { ok = false; break }
            pts[v * 2] = cx + rx * persp
            pts[v * 2 + 1] = floorY - y * persp + rz * 0.18f
            depth += rz
        }
        if (ok) projected.add(Proj(pts, depth / 3f, t.color, t.emissive))
    }
    projected.sortBy { it.depth } // far (negative rz after rotation) first
    for (p in projected) {
        // Flat shade from screen-space normal-ish: use depth + emissive boost.
        paint.color = if (p.emissive) p.color else shade(p.color, 0.82f)
        path.reset()
        path.moveTo(p.pts[0], p.pts[1]); path.lineTo(p.pts[2], p.pts[3]); path.lineTo(p.pts[4], p.pts[5])
        path.close(); c.drawPath(path, paint)
    }
    return true
}
