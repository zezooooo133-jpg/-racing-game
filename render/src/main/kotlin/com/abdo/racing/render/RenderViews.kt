package com.abdo.racing.render

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.abdo.racing.engine.*
import kotlin.math.*

/**
 * Public entry points ui/ hosts (Compose: AndroidView(factory={RaceRenderView(it)})).
 * Canvas 3D-perspective renderer v1 (OpenGL ES renderer replaces internals
 * behind this same API). Honors GraphicsSettings: internal renderScale
 * offscreen + upscale, shadows, particles, reflectionMode, postEffects.
 */
class RaceRenderView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    var graphicsSettings: GraphicsSettings = GraphicsSettings()
        set(v) { field = v; invalidate() }
    @Volatile private var snapshot: RaceSnapshot? = null
    private var offscreen: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    fun setSnapshot(s: RaceSnapshot) { snapshot = s; postInvalidateOnAnimation() }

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
            paint.color = if (i % 2 == 0) 0xFF33373D.toInt() else 0xFF2B2F35.toInt()
            c.drawPath(path, paint)
            // Edge lines
            paint.color = 0xFFE8E8E8.toInt(); paint.strokeWidth = max(1f, 30f / corners[0]!![2])
            paint.style = Paint.Style.STROKE
            c.drawLine(corners[0]!![0], corners[0]!![1], corners[3]!![0], corners[3]!![1], paint)
            c.drawLine(corners[1]!![0], corners[1]!![1], corners[2]!![0], corners[2]!![1], paint)
            paint.style = Paint.Style.FILL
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
        // Cars far-to-near as shaded 3D-ish bodies
        val sorted = snap.cars.mapNotNull { car -> project(car.position)?.let { car to it } }
            .sortedByDescending { it.second[2] }
        for ((car, p) in sorted) {
            val depth = p[2]; val size = (focal * 1.9f / depth).coerceIn(4f, w * 0.45f)
            val rel = car.heading - cam.heading
            drawCar(c, p[0], p[1], size, rel, car, graphicsSettings, tod)
        }
        if (rainy && graphicsSettings.particles) {
            paint.color = 0x66BFD8FF.toInt(); paint.strokeWidth = 1.5f
            val t = (snap.raceTimeMs % 1000) / 1000f
            for (i in 0 until 90) {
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
        if (graphicsSettings.postEffects) { // vignette
            paint.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.75f,
                0, 0x66000000.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
    }

    private fun drawCar(c: Canvas, x: Float, y: Float, s: Float, rel: Float,
                        car: CarSnapshot, gs: GraphicsSettings,
                        tod: TimeOfDay = TimeOfDay.SUNSET) {
        val colors = intArrayOf(0xFFE63B2E.toInt(), 0xFF2E7DE6.toInt(), 0xFFF2B705.toInt(),
            0xFF2EB872.toInt(), 0xFF9B4DE6.toInt(), 0xFFE6E6E6.toInt())
        val base = if (car.isPlayer) 0xFFE63B2E.toInt() else colors[abs(car.id) % colors.size]
        if (gs.shadows && gs.maxShadowCasters > 0) {
            paint.color = 0x55000000.toInt()
            c.drawOval(RectF(x - s * 0.55f, y - s * 0.08f, x + s * 0.55f, y + s * 0.10f), paint)
        }
        if (tod == TimeOfDay.NIGHT) {
            // Headlight pool ahead of the car (cheap radial glow).
            paint.shader = RadialGradient(x, y + s * 0.35f, s * 1.15f,
                0x55FFE9A8, 0, Shader.TileMode.CLAMP)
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
        if (car.drifting && gs.particles) {
            paint.color = 0x55FFFFFF.toInt()
            c.drawCircle(x - s * 0.4f, y, s * 0.22f, paint); c.drawCircle(x + s * 0.4f, y, s * 0.22f, paint)
        }
        val skew = sin(rel) * s * 0.18f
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
        if (gs.reflectionMode == ReflectionMode.CUBEMAP) {
            paint.color = 0x33FFFFFF.toInt()
            c.drawRoundRect(RectF(x - s * 0.5f + skew, y - s * 0.42f, x + s * 0.5f + skew, y - s * 0.30f), s * 0.1f, s * 0.1f, paint)
        }
    }
}

/** Garage car display. ui/ draws frame/motion around it. */
class GarageCarView @JvmOverloads constructor(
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
