package com.abdo.racing.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdo.racing.render.GlbLoader
import com.abdo.racing.render.GlbMesh
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Throwaway probe. Two questions, one run:
 *
 * 1. Can this environment give us a real GL context? If yes, a GPU prototype
 *    can be photographed here. If no, it has to be judged on hardware.
 * 2. If the canvas shard field is a sorting problem, does a depth buffer close
 *    the model up? This rasterises the same mesh, with the same projection the
 *    renderer uses, but with a z-buffer and one directional light, and writes a
 *    picture next to the shard frame.
 *
 * Nothing here ships. It lives in the test source set on purpose.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class ZBufferProbeTest {

    private val outDir: File = File(System.getProperty("shots.dir") ?: "/tmp/shots").apply { mkdirs() }

    @Test
    fun probe() {
        probeGl()
        val path = System.getProperty("shots.model", "")?.takeIf { it.isNotBlank() }
            ?: "models/sports_car.glb"
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        val mesh = GlbLoader.loadFromAssets(assets, path)
        println("PROBE mesh=$path triangles=${mesh?.triangles?.size ?: -1}")
        if (mesh != null) rasterise(mesh, File(outDir, "19-toycar-zbuffer.png"))
    }

    /** EGL first: an offscreen GL context is the whole question. */
    private fun probeGl() {
        try {
            val egl = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY)
            val noDisplay = egl == android.opengl.EGL14.EGL_NO_DISPLAY
            println("PROBE-EGL display=$egl noDisplay=$noDisplay")
            if (!noDisplay) {
                val major = IntArray(1); val minor = IntArray(1)
                val ok = android.opengl.EGL14.eglInitialize(egl, major, 0, minor, 0)
                println("PROBE-EGL initialize=$ok version=${major[0]}.${minor[0]}")
            }
        } catch (t: Throwable) {
            println("PROBE-EGL unavailable: ${t::class.java.simpleName}: ${t.message}")
        }
        val gl = runCatching {
            android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_VERSION)
        }.getOrNull()
        println("PROBE-GLES glGetString=${gl ?: "null (no current context)"}")
    }

    /**
     * Rasterises [mesh] with the renderer's own projection, but with a depth
     * buffer per pixel and a Lambert term from one directional light, so the
     * only difference from the shard frame is the depth test and the shading.
     */
    private fun rasterise(mesh: GlbMesh, out: File) {
        val w = 2400
        val h = 1080
        val cx = w / 2f
        val floorY = h * 0.78f
        val targetWidth = minOf(w, h) * 0.82f
        val yaw = 0.6f
        val scale = targetWidth / mesh.length
        val cosY = cos(yaw)
        val sinY = sin(yaw)

        // Background: the garage gradient, so the two pictures share a frame.
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bg = Paint()
        bg.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(0xFF10141B.toInt(), 0xFF070A0E.toInt()), null,
            android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val t0 = System.nanoTime()
        val pixels = IntArray(w * h) { 0 }
        val depth = FloatArray(w * h) { Float.NEGATIVE_INFINITY }

        // One directional light, from above-left-behind the camera.
        val lx = -0.4f; val ly = 0.75f; val lz = 0.52f
        val ll = sqrt(lx * lx + ly * ly + lz * lz)
        val lnx = lx / ll; val lny = ly / ll; val lnz = lz / ll

        for (t in mesh.triangles) {
            // Model -> view, exactly as the renderer projects it.
            fun proj(vx: Float, vy: Float, vz: Float): FloatArray {
                val x = (vx - mesh.centerX) * scale
                val y = (vy - mesh.minY) * scale
                val z = (vz - mesh.centerZ) * scale
                val rx = x * cosY - z * sinY
                val rz = x * sinY + z * cosY
                val persp = 1f + rz / (targetWidth * 2.2f)
                return floatArrayOf(cx + rx * persp, floorY - y * persp + rz * 0.18f, rz)
            }
            val a = proj(t.ax, t.ay, t.az)
            val b = proj(t.bx, t.by, t.bz)
            val c = proj(t.cx, t.cy, t.cz)

            // Lambert from the triangle's own normal, in model space.
            val ux = t.bx - t.ax; val uy = t.by - t.ay; val uz = t.bz - t.az
            val vx2 = t.cx - t.ax; val vy2 = t.cy - t.ay; val vz2 = t.cz - t.az
            var nx = uy * vz2 - uz * vy2
            var ny = uz * vx2 - ux * vz2
            var nz = ux * vy2 - uy * vx2
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            nx /= nl; ny /= nl; nz /= nl
            val lambert = abs(nx * lnx + ny * lny + nz * lnz)
            val light = 0.35f + 0.65f * lambert

            val cr = Color.red(t.color) / 255f
            val cg = Color.green(t.color) / 255f
            val cb = Color.blue(t.color) / 255f
            val col = Color.rgb(
                (cr * light * 255f).toInt().coerceIn(0, 255),
                (cg * light * 255f).toInt().coerceIn(0, 255),
                (cb * light * 255f).toInt().coerceIn(0, 255),
            )

            // Bounding box + edge functions, with a z-buffer per pixel.
            val minX = maxOf(0, kotlin.math.floor(minOf(a[0], b[0], c[0])).toInt())
            val maxX = minOf(w - 1, kotlin.math.ceil(maxOf(a[0], b[0], c[0])).toInt())
            val minY = maxOf(0, kotlin.math.floor(minOf(a[1], b[1], c[1])).toInt())
            val maxY = minOf(h - 1, kotlin.math.ceil(maxOf(a[1], b[1], c[1])).toInt())
            if (minX > maxX || minY > maxY) continue
            val area = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
            if (abs(area) < 1e-4f) continue
            for (py in minY..maxY) {
                for (px in minX..maxX) {
                    val fx = px + 0.5f
                    val fy = py + 0.5f
                    var w0 = (b[0] - a[0]) * (fy - a[1]) - (b[1] - a[1]) * (fx - a[0])
                    var w1 = (c[0] - b[0]) * (fy - b[1]) - (c[1] - b[1]) * (fx - b[0])
                    var w2 = (a[0] - c[0]) * (fy - c[1]) - (a[1] - c[1]) * (fx - c[0])
                    if (area > 0) { if (w0 < 0 || w1 < 0 || w2 < 0) continue }
                    else { if (w0 > 0 || w1 > 0 || w2 > 0) continue }
                    w0 /= area; w1 /= area; w2 /= area
                    val z = w0 * c[2] + w1 * a[2] + w2 * b[2]
                    val i = py * w + px
                    if (z > depth[i]) {
                        depth[i] = z
                        pixels[i] = col
                    }
                }
            }
        }

        val rasterMs = (System.nanoTime() - t0) / 1_000_000.0
        val t1 = System.nanoTime()
        for (py in 0 until h) for (px in 0 until w) {
            val p = pixels[py * w + px]
            if (p != 0) bitmap.setPixel(px, py, p)
        }
        val blitMs = (System.nanoTime() - t1) / 1_000_000.0
        println(
            "PROBE-TIME triangles=${mesh.triangles.size} raster=%.1fms blit=%.1fms total=%.1fms"
                .format(rasterMs, blitMs, rasterMs + blitMs),
        )
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val covered = pixels.count { it != 0 }
        println("PROBE-ZBUFFER wrote=${out.absolutePath} coveredPixels=$covered of ${w * h}")
    }
}
