package com.abdo.racing.render

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import com.abdo.racing.engine.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import kotlin.math.*

/**
 * OpenGL ES 2.0 race scene: real GLB cars + environment props, procedural
 * track surroundings (barriers, curbs, buildings with lit windows, lamp
 * posts, signs, grandstand crowd, start gantry), sky/sun/moon/stars
 * with drifting procedural clouds, podium confetti, fog, rain,
 * particles, skid marks, one shadow-map caster (sun) plus
 * blob shadows, and fresnel sky reflections on paint (cubemap-style,
 * no SSR — Mali-G57 MC2 budget). Internal resolution is capped by
 * GraphicsSettings.renderScale via the surface holder in RenderViews.
 */
internal class GlScene(private val context: Context) {

    // ---------- GL resources ----------
    private var program = 0
    private var skyProgram = 0
    private var pointProgram = 0
    private var depthProgram = 0
    private var shadowFbo = 0
    private var shadowTex = 0
    private var shadowSize = 1024
    private var width = 1
    private var height = 1

    private class GpuMesh(
        val vbo: Int, val ibo: Int, val indexCount: Int,
        val baseColor: FloatArray, val emissive: FloatArray,
        val metallic: Float, val roughness: Float,
        val texture: Int, val alphaBlend: Boolean, val doubleSided: Boolean,
    )
    private class GpuModel(val meshes: List<GpuMesh>, val model: GlbModel)

    private val modelCache = HashMap<String, GpuModel?>()
    private val textureCache = HashMap<Bitmap, Int>()
    private var trackMeshes: List<GpuMesh> = emptyList()
    private var trackKey: Int = 0
    private var propPlacements: List<Prop> = emptyList()
    private data class Prop(
        val asset: String, val x: Float, val z: Float,
        val yaw: Float, val targetHeight: Float, val maxDist: Float,
    )
    private var lampPositions: List<FloatArray> = emptyList()

    // Particles (CPU pool, drawn as GL points)
    private class Particle(
        var x: Float, var y: Float, var z: Float,
        var vx: Float, var vy: Float, var vz: Float,
        var life: Float, var maxLife: Float,
        var r: Float, var g: Float, var b: Float, var a: Float,
        var size: Float, var gravity: Float,
    )
    private val particles = ArrayList<Particle>()
    private var lastFrameMs = 0L
    private val skidSegments = ArrayDeque<FloatArray>() // x1,z1,x2,z2,alpha
    private val lastRear = HashMap<Int, Pair<FloatArray, FloatArray>>()
    @Volatile var shake = 0f
    // True while the countdown intro orbit is framing the player car
    // (HOOD mode shows the car then; it hides again at the green).
    private var introActive = false

    fun onSurfaceCreated() {
        program = buildProgram(VERT, FRAG)
        skyProgram = buildProgram(SKY_VERT, SKY_FRAG)
        pointProgram = buildProgram(POINT_VERT, POINT_FRAG)
        depthProgram = buildProgram(DEPTH_VERT, DEPTH_FRAG)
        modelCache.clear(); textureCache.clear(); locCache.clear()
        skyCubeBuffers = null; floorDiscMesh = null; blobMesh = null
        trackMeshes = emptyList(); trackKey = 0
        createShadowMap()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
    }

    fun onSurfaceChanged(w: Int, h: Int) {
        width = max(1, w); height = max(1, h)
    }

    fun addBurst(x: Float, z: Float, power: Float, fire: Boolean) {
        val n = if (fire) 42 else 22
        for (i in 0 until n) {
            val ang = i * 2.39996f
            val sp = (2f + (i % 7)) * power
            particles.add(Particle(
                x, 0.5f, z,
                cos(ang) * sp, 2.5f + (i % 5) * 1.4f * power, sin(ang) * sp,
                0f, if (fire) 0.9f else 0.55f,
                if (fire) 1f else 1f, if (fire) 0.45f else 0.78f,
                if (fire) 0.12f else 0.25f, 0.9f,
                if (fire) 26f else 9f, -7f))
        }
        while (particles.size > 900) particles.removeAt(0)
    }

    // ---------- frame ----------
    fun draw(snap: RaceSnapshot?, gs: GraphicsSettings, garage: GarageState?) {
        val now = System.nanoTime() / 1_000_000
        val dt = if (lastFrameMs == 0L) 0.016f
            else ((now - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastFrameMs = now
        if (garage != null) { drawGarage(garage, gs, dt); return }
        if (snap == null) {
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0.05f, 0.08f, 0.16f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            return
        }
        ensureTrack(snap)
        updateParticles(snap, gs, dt)
        updateSkids(snap, gs)

        val tod = snap.timeOfDay
        val rainy = snap.weather == Weather.RAIN
        val palette = Palette.of(tod, rainy)
        val player = snap.cars.firstOrNull { it.isPlayer }
        val cam = snap.camera
        val speed = abs(player?.forwardSpeed ?: 0f)
        var fov = 62f + (speed / 70f).coerceIn(0f, 1f) * 13f +
            if (player?.nitroActive == true) 5f else 0f

        val camHeight = when (cam.mode) {
            CameraMode.HOOD -> 1.15f
            CameraMode.CHASE_FAR -> 5.2f
            CameraMode.CHASE -> 3.1f
        }
        shake = max(0f, shake - dt * 2.2f)
        val shakeAmp = shake * shake * 0.35f +
            if (gs.postEffects) (speed / 75f).coerceIn(0f, 1f) * 0.012f else 0f
        val shX = sin(now * 0.09f) * shakeAmp
        val shY = cos(now * 0.11f) * shakeAmp * 0.7f
        var eyeX = cam.position.x + shX + cam.shakeOffset.x
        var eyeZ = -cam.position.y - cam.shakeOffset.y
        var eyeY = camHeight + shY
        val fwdX = cos(cam.heading); val fwdZ = -sin(cam.heading)
        val lookDist = if (cam.mode == CameraMode.HOOD) 30f else 14f
        var lookX = eyeX + fwdX * lookDist
        var lookY = eyeY - camHeight * 0.42f
        var lookZ = eyeZ + fwdZ * lookDist
        // Cinematic grid intro: during the countdown the eye orbits
        // the player's car from a low front-quarter hero shot and
        // lands exactly on the framing above at the green light
        // (IntroCamera returns null then, so racing is untouched).
        // Paused countdowns hold whatever frame they froze on.
        introActive = false
        if (snap.phase == RacePhase.COUNTDOWN && player != null) {
            val chaseEye = Vec2(eyeX, -eyeZ)
            val chaseLook = Vec2(lookX, -lookZ)
            val pose = IntroCamera.pose(
                snap.countdownLeft, player.position, player.heading,
                chaseEye, eyeY, chaseLook, lookY)
            if (pose != null) {
                introActive = true
                eyeX = pose.eye.x; eyeZ = -pose.eye.y
                eyeY = pose.eyeHeight
                lookX = pose.lookAt.x; lookZ = -pose.lookAt.y
                lookY = pose.lookHeight
                // Slightly narrower lens for the hero shot, opening
                // to the normal FOV as the sweep lands on chase.
                fov = 56f + (fov - 56f) * pose.progress
            }
        }
        val proj = FloatArray(16)
        Matrix.perspectiveM(proj, 0, fov, width.toFloat() / height, 0.3f, 900f)
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ,
            lookX, lookY, lookZ, 0f, 1f, 0f)
        val vp = FloatArray(16)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        // Sun direction (from sun toward scene) + light VP for shadows.
        val sunDir = palette.sunDir
        val useShadow = gs.shadows && gs.maxShadowCasters > 0 &&
            tod != TimeOfDay.NIGHT && shadowFbo != 0
        var lightVp: FloatArray? = null
        if (useShadow) {
            lightVp = renderShadowMap(snap, sunDir, player)
        }

        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(palette.fog[0], palette.fog[1], palette.fog[2], 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        drawSky(vp, eyeX, eyeY, eyeZ, palette, snap.raceTimeMs, gs)
        val env = Env(vp, eyeX, eyeY, eyeZ, palette, sunDir,
            snap.fogDensity, snap.wetness01, gs, lightVp, snap.raceTimeMs)
        // Ground + track static geometry
        for (m in trackMeshes) drawMesh(m, IDENTITY, env, 1f, 1f, 1f)
        drawSkids(env)
        drawWetReflections(snap, env)
        // Environment props within draw distance
        val maxPropDist = if (gs.quality == RenderQuality.LOW) 190f else 320f
        for (p in propPlacements) {
            val dx = p.x - eyeX; val dz = p.z - eyeZ
            val d2 = dx * dx + dz * dz
            if (d2 > min(maxPropDist, p.maxDist).let { it * it }) continue
            val gm = gpuModel(p.asset) ?: continue
            val scale = p.targetHeight / max(0.01f, gm.model.sizeY)
            val m = modelMatrix(gm.model, p.x, 0f, p.z, p.yaw, scale)
            for (mesh in gm.meshes) drawMesh(mesh, m, env, 1f, 1f, 1f)
        }
        // Track elements
        for (el in snap.trackElements) if (el.active) drawElement(el, env, snap)
        // Cars
        for (car in snap.cars) {
            if (cam.mode == CameraMode.HOOD && car.isPlayer &&
                !introActive) continue
            drawCar(car, env, snap)
        }
        drawParticles(env, snap, gs)
        if (gs.particles && player != null && player.finished &&
            player.positionInRace in 1..3) {
            drawPodiumConfetti(env, snap, gs, player)
        }
        if (rainy && gs.particles) drawRain(env, snap)
        drawSpeedLines(snap, env, player, speed)
        if (snap.paused) {
            // Dim overlay quad in NDC via sky program trick: dark clear blend
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            drawFullscreenQuad(0f, 0f, 0f, 0.45f)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    class GarageState(
        val assetPath: String?, val paintColor: Int,
        val rotation01: Float, val spec: CarSpec,
        val customization: CarCustomization? = null,
    )

    private fun drawGarage(g: GarageState, gs: GraphicsSettings, dt: Float) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0.03f, 0.05f, 0.10f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val proj = FloatArray(16)
        Matrix.perspectiveM(proj, 0, 42f, width.toFloat() / height, 0.1f, 100f)
        val yaw = g.rotation01 * PI.toFloat() * 2f + 0.7f
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, sin(yaw) * 7.5f, 2.4f, cos(yaw) * 7.5f,
            0f, 0.55f, 0f, 0f, 1f, 0f)
        val vp = FloatArray(16)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        val palette = Palette.of(TimeOfDay.NIGHT, false)
        val env = Env(vp, sin(yaw) * 7.5f, 2.4f, cos(yaw) * 7.5f, palette,
            floatArrayOf(-0.4f, -0.8f, -0.45f), 0f, 0f, gs, null, 0L)
        // Showroom floor disc + backdrop ring
        drawMesh(floorDisc(), IDENTITY, env, 1f, 1f, 1f)
        val path = g.assetPath ?: AssetCatalog.carAssetFor(g.spec.id)
        val gm = gpuModel(path) ?: gpuModel(AssetCatalog.RACE_CARS[0])
        if (gm != null) {
            val scale = g.spec.lengthMeters / gm.model.length
            val m = modelMatrix(gm.model, 0f, 0.02f, 0f, 0f, scale)
            // Fitted garage cosmetics win over the legacy paintColor,
            // so the preview shows exactly what the player equipped.
            val tint = paintTint(g.customization?.paintArgb?.toInt()
                ?: g.paintColor)
            for (mesh in gm.meshes)
                drawMesh(mesh, m, env, tint[0], tint[1], tint[2])
            // Floor reflection: mirrored, faded (cubemap-tier only)
            if (gs.reflectionMode == ReflectionMode.CUBEMAP) {
                val flip = FloatArray(16)
                Matrix.setIdentityM(flip, 0); flip[5] = -1f
                val rm = FloatArray(16)
                Matrix.multiplyMM(rm, 0, flip, 0, m, 0)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glCullFace(GLES20.GL_FRONT)
                for (mesh in gm.meshes)
                    drawMesh(mesh, rm, env, tint[0], tint[1], tint[2], 0.22f)
                GLES20.glCullFace(GLES20.GL_BACK)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
            g.customization?.let { custom ->
                // Model yaw 0 in the garage equals this race heading
                // (race yaw = pi/2 + heading + model offset).
                val heading = -AssetCatalog.carYawOffset(path) -
                    PI.toFloat() / 2f
                drawCustomization(0f, 0f, heading, g.spec, custom, env, 1f)
            }
        }
    }

    private var floorDiscMesh: GpuMesh? = null
    private fun floorDisc(): GpuMesh {
        floorDiscMesh?.let { return it }
        val b = MeshBuilder()
        val seg = 40
        for (i in 0 until seg) {
            val a0 = i / seg.toFloat() * PI.toFloat() * 2
            val a1 = (i + 1) / seg.toFloat() * PI.toFloat() * 2
            b.tri(
                0f, 0f, 0f, cos(a0) * 4.6f, 0f, sin(a0) * 4.6f,
                cos(a1) * 4.6f, 0f, sin(a1) * 4.6f,
                0.10f, 0.14f, 0.22f, 1f)
            // gold rim
            b.quad(
                cos(a0) * 4.6f, 0f, sin(a0) * 4.6f, cos(a1) * 4.6f, 0f, sin(a1) * 4.6f,
                cos(a1) * 4.85f, 0f, sin(a1) * 4.85f, cos(a0) * 4.85f, 0f, sin(a0) * 4.85f,
                0.85f, 0.65f, 0.25f, 1f)
        }
        val m = b.build(0.15f, 0.35f)
        floorDiscMesh = m
        return m
    }

    // ---------- environment / palette ----------
    private class Palette(
        val skyTop: FloatArray, val skyBottom: FloatArray,
        val fog: FloatArray, val sunDir: FloatArray,
        val sunColor: FloatArray, val ambient: FloatArray,
        val ground: FloatArray, val night: Float,
        // Procedural cloud layer: lit color + 0..1 sky coverage.
        val cloudColor: FloatArray = floatArrayOf(0.96f, 0.98f, 1f),
        val cloudCover: Float = 0.5f,
    ) {
        companion object {
            fun of(tod: TimeOfDay, rainy: Boolean): Palette {
                val p = when (tod) {
                    TimeOfDay.DAY -> Palette(
                        floatArrayOf(0.16f, 0.42f, 0.85f),
                        floatArrayOf(0.75f, 0.88f, 0.97f),
                        floatArrayOf(0.72f, 0.83f, 0.92f),
                        floatArrayOf(-0.45f, -0.85f, -0.28f),
                        floatArrayOf(1.25f, 1.18f, 1.05f),
                        floatArrayOf(0.42f, 0.46f, 0.52f),
                        floatArrayOf(0.16f, 0.38f, 0.20f), 0f,
                        floatArrayOf(0.97f, 0.98f, 1f), 0.58f)
                    TimeOfDay.NIGHT -> Palette(
                        floatArrayOf(0.012f, 0.03f, 0.10f),
                        floatArrayOf(0.06f, 0.10f, 0.22f),
                        floatArrayOf(0.05f, 0.08f, 0.16f),
                        floatArrayOf(-0.3f, -0.9f, -0.32f),
                        floatArrayOf(0.35f, 0.42f, 0.60f),
                        floatArrayOf(0.16f, 0.19f, 0.28f),
                        floatArrayOf(0.04f, 0.10f, 0.07f), 1f,
                        floatArrayOf(0.10f, 0.13f, 0.23f), 0.44f)
                    TimeOfDay.SUNSET -> Palette(
                        floatArrayOf(0.10f, 0.16f, 0.42f),
                        floatArrayOf(1.0f, 0.55f, 0.30f),
                        floatArrayOf(0.92f, 0.62f, 0.45f),
                        floatArrayOf(-0.85f, -0.30f, -0.42f),
                        floatArrayOf(1.35f, 0.82f, 0.52f),
                        floatArrayOf(0.34f, 0.30f, 0.38f),
                        floatArrayOf(0.10f, 0.26f, 0.16f), 0f,
                        floatArrayOf(1f, 0.63f, 0.46f), 0.51f)
                }
                if (!rainy) return p
                fun grey(c: FloatArray, f: Float) = floatArrayOf(
                    (c[0] + c[1] + c[2]) / 3f * f + c[0] * (1 - f),
                    (c[0] + c[1] + c[2]) / 3f * f + c[1] * (1 - f),
                    (c[0] + c[1] + c[2]) / 3f * f + c[2] * (1 - f))
                return Palette(
                    grey(p.skyTop, 0.75f), grey(p.skyBottom, 0.7f),
                    grey(p.fog, 0.65f), p.sunDir,
                    floatArrayOf(p.sunColor[0] * 0.45f, p.sunColor[1] * 0.48f,
                        p.sunColor[2] * 0.55f),
                    p.ambient, grey(p.ground, 0.5f), p.night,
                    // Rain: heavy grey overcast, sun/moon/stars hidden.
                    grey(p.cloudColor, 0.85f).let {
                        floatArrayOf(it[0] * 0.52f, it[1] * 0.54f,
                            it[2] * 0.58f)
                    }, 0.9f)
            }
        }
    }

    private class Env(
        val vp: FloatArray, val eyeX: Float, val eyeY: Float, val eyeZ: Float,
        val palette: Palette, val sunDir: FloatArray,
        val fogDensity: Float, val wetness: Float,
        val gs: GraphicsSettings, val lightVp: FloatArray?,
        val raceTimeMs: Long,
    )

    // ---------- drawing primitives ----------
    private fun drawMesh(
        mesh: GpuMesh, model: FloatArray, env: Env,
        tintR: Float, tintG: Float, tintB: Float, alphaMul: Float = 1f,
    ) {
        GLES20.glUseProgram(program)
        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, env.vp, 0, model, 0)
        uMat("uMvp", mvp); uMat("uModel", model)
        if (env.lightVp != null) {
            val lm = FloatArray(16)
            Matrix.multiplyMM(lm, 0, env.lightVp, 0, model, 0)
            uMat("uLightMvp", lm)
            u1f("uShadowOn", 1f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, shadowTex)
            u1i("uShadowMap", 1)
        } else u1f("uShadowOn", 0f)
        u3f("uEye", env.eyeX, env.eyeY, env.eyeZ)
        u3f("uSunDir", env.sunDir[0], env.sunDir[1], env.sunDir[2])
        u3f("uSunColor", env.palette.sunColor)
        u3f("uAmbient", env.palette.ambient)
        u3f("uFogColor", env.palette.fog)
        u3f("uSkyTop", env.palette.skyTop)
        u3f("uSkyBottom", env.palette.skyBottom)
        u1f("uFogDensity", 0.0016f + env.fogDensity * 0.010f)
        // LOW keeps a hint of wet sheen in the shader but much lighter;
        // the geometry reflection streaks thin out the same way.
        u1f("uWetness", env.wetness *
            if (env.gs.quality == RenderQuality.LOW) 0.45f else 1f)
        u1f("uNight", env.palette.night)
        u1f("uTime", env.raceTimeMs / 1000f)
        u4f("uBaseColor", mesh.baseColor[0] * tintR, mesh.baseColor[1] * tintG,
            mesh.baseColor[2] * tintB, mesh.baseColor[3] * alphaMul)
        u3f("uEmissive", mesh.emissive)
        u1f("uMetallic", mesh.metallic)
        u1f("uRoughness", mesh.roughness)
        u1f("uReflect", if (env.gs.reflectionMode == ReflectionMode.CUBEMAP) 1f else 0.45f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (mesh.texture != 0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mesh.texture)
            u1i("uTex", 0); u1f("uHasTex", 1f)
        } else u1f("uHasTex", 0f)
        if (mesh.alphaBlend || alphaMul < 1f) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
        }
        if (mesh.doubleSided) GLES20.glDisable(GLES20.GL_CULL_FACE)
        bindMesh(mesh)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indexCount,
            GLES20.GL_UNSIGNED_INT, 0)
        unbindMesh()
        if (mesh.doubleSided) GLES20.glEnable(GLES20.GL_CULL_FACE)
        if (mesh.alphaBlend || alphaMul < 1f) {
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    private fun bindMesh(mesh: GpuMesh) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vbo)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.ibo)
        val stride = 12 * 4
        attrib("aPos", 3, stride, 0)
        attrib("aNormal", 3, stride, 3 * 4)
        attrib("aUv", 2, stride, 6 * 4)
        attrib("aColor", 4, stride, 8 * 4)
    }
    private val locCache = HashMap<String, Int>()
    private fun loc(name: String): Int =
        locCache.getOrPut(name) { GLES20.glGetAttribLocation(program, name) }
    private fun uloc(name: String): Int =
        locCache.getOrPut("u:$name") { GLES20.glGetUniformLocation(program, name) }

    private fun attrib(name: String, size: Int, stride: Int, offset: Int) {
        val loc = loc(name)
        if (loc < 0) return
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, stride, offset)
    }
    private fun unbindMesh() {
        for (name in arrayOf("aPos", "aNormal", "aUv", "aColor")) {
            val loc = loc(name)
            if (loc >= 0) GLES20.glDisableVertexAttribArray(loc)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }
    private fun uMat(name: String, m: FloatArray) {
        val loc = uloc(name)
        if (loc >= 0) GLES20.glUniformMatrix4fv(loc, 1, false, m, 0)
    }
    private fun u1f(name: String, v: Float) {
        val loc = uloc(name)
        if (loc >= 0) GLES20.glUniform1f(loc, v)
    }
    private fun u1i(name: String, v: Int) {
        val loc = uloc(name)
        if (loc >= 0) GLES20.glUniform1i(loc, v)
    }
    private fun u3f(name: String, v: FloatArray) = u3f(name, v[0], v[1], v[2])
    private fun u3f(name: String, x: Float, y: Float, z: Float) {
        val loc = uloc(name)
        if (loc >= 0) GLES20.glUniform3f(loc, x, y, z)
    }
    private fun u4f(name: String, x: Float, y: Float, z: Float, w: Float) {
        val loc = uloc(name)
        if (loc >= 0) GLES20.glUniform4f(loc, x, y, z, w)
    }

    private fun drawSky(
        vp: FloatArray, eyeX: Float, eyeY: Float, eyeZ: Float,
        palette: Palette, timeMs: Long, gs: GraphicsSettings,
    ) {
        GLES20.glUseProgram(skyProgram)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        // Big inverted sphere via cube geometry scaled around eye.
        val model = FloatArray(16)
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, eyeX, eyeY, eyeZ)
        Matrix.scaleM(model, 0, 700f, 700f, 700f)
        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        var loc = GLES20.glGetUniformLocation(skyProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, mvp, 0)
        loc = GLES20.glGetUniformLocation(skyProgram, "uModel")
        GLES20.glUniformMatrix4fv(loc, 1, false, model, 0)
        fun u3(name: String, v: FloatArray) {
            val l = GLES20.glGetUniformLocation(skyProgram, name)
            if (l >= 0) GLES20.glUniform3f(l, v[0], v[1], v[2])
        }
        u3("uTop", palette.skyTop); u3("uBottom", palette.skyBottom)
        u3("uSunDir", palette.sunDir); u3("uSunColor", palette.sunColor)
        var l = GLES20.glGetUniformLocation(skyProgram, "uNight")
        if (l >= 0) GLES20.glUniform1f(l, palette.night)
        l = GLES20.glGetUniformLocation(skyProgram, "uTime")
        if (l >= 0) GLES20.glUniform1f(l, timeMs / 1000f)
        u3("uCloudColor", palette.cloudColor)
        // LOW keeps the clouds but drops the finest noise octave and
        // thins coverage: same sky, cheaper fragment work on Mali-G57.
        val low = gs.quality == RenderQuality.LOW
        l = GLES20.glGetUniformLocation(skyProgram, "uCloudCover")
        if (l >= 0) GLES20.glUniform1f(l,
            palette.cloudCover * if (low) 0.75f else 1f)
        l = GLES20.glGetUniformLocation(skyProgram, "uCloudDetail")
        if (l >= 0) GLES20.glUniform1f(l, if (low) 0f else 1f)
        val cube = skyCube()
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cube.first)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, cube.second)
        val aPos = GLES20.glGetAttribLocation(skyProgram, "aPos")
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, 36, GLES20.GL_UNSIGNED_INT, 0)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
    }
    private var skyCubeBuffers: Pair<Int, Int>? = null
    private fun skyCube(): Pair<Int, Int> {
        skyCubeBuffers?.let { return it }
        val v = floatArrayOf(
            -1f,-1f,-1f, 1f,-1f,-1f, 1f,1f,-1f, -1f,1f,-1f,
            -1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,1f,1f)
        val idx = intArrayOf(
            0,1,2, 0,2,3, 4,6,5, 4,7,6, 0,4,5, 0,5,1,
            2,6,7, 2,7,3, 0,3,7, 0,7,4, 1,5,6, 1,6,2)
        val pair = uploadBuffers(v, idx)
        skyCubeBuffers = pair
        return pair
    }

    private fun drawFullscreenQuad(r: Float, g: Float, b: Float, a: Float) {
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, IDENTITY, 0)
        val verts = floatArrayOf(
            -1f,-1f,0f, r,g,b,a, 1f,  1f,-1f,0f, r,g,b,a, 1f,
            -1f,1f,0f, r,g,b,a, 1f,   1f,1f,0f, r,g,b,a, 1f)
        drawPointBuffer(verts, GLES20.GL_TRIANGLE_STRIP, true)
    }

    /** verts: x,y,z,r,g,b,a,size per vertex. [rawAlpha] draws plain
     *  triangles with per-vertex alpha (headlight beams): gl_PointCoord
     *  is only meaningful for GL_POINTS, so the shader skips it. */
    private fun drawPointBuffer(
        verts: FloatArray, mode: Int, soft: Boolean, rawAlpha: Boolean = false,
    ) {
        if (verts.isEmpty()) return
        val buf = ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(verts); buf.position(0)
        val aPos = GLES20.glGetAttribLocation(pointProgram, "aPos")
        val aCol = GLES20.glGetAttribLocation(pointProgram, "aColor")
        val aSize = GLES20.glGetAttribLocation(pointProgram, "aSize")
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 32, buf)
        buf.position(3)
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, 32, buf)
        buf.position(7)
        GLES20.glEnableVertexAttribArray(aSize)
        GLES20.glVertexAttribPointer(aSize, 1, GLES20.GL_FLOAT, false, 32, buf)
        val l = GLES20.glGetUniformLocation(pointProgram, "uSoft")
        if (l >= 0) GLES20.glUniform1f(l,
            if (rawAlpha) 2f else if (soft) 1f else 0f)
        GLES20.glDrawArrays(mode, 0, verts.size / 8)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aCol)
        GLES20.glDisableVertexAttribArray(aSize)
    }

    // ---------- cars & elements ----------
    private fun drawCar(car: CarSnapshot, env: Env, snap: RaceSnapshot) {
        val spec = CarCatalog.byId(car.specId) ?: CarCatalog.STARTER
        val path = AssetCatalog.carAssetFor(car.specId)
        val gm = gpuModel(path) ?: gpuModel(AssetCatalog.RACE_CARS[0]) ?: return
        val scale = spec.lengthMeters / gm.model.length
        val yaw = atan2(cos(car.heading), -sin(car.heading)) +
            AssetCatalog.carYawOffset(path)
        // Body roll/pitch from slide + speed (visual weight transfer).
        val roll = if (car.bodyRoll != 0f) car.bodyRoll else (-car.lateralSpeed * 0.006f).coerceIn(-0.06f, 0.06f)
        val pitch = if (car.bodyPitch != 0f) car.bodyPitch else if (car.brakeLight01 > 0.4f) 0.018f else 0f
        val m = modelMatrix(gm.model, car.position.x, 0.02f, -car.position.y,
            yaw, scale, roll, pitch)
        val fitted = car.customization
        val tint = when {
            fitted != null -> paintTint(fitted.paintArgb.toInt())
            car.isPlayer -> floatArrayOf(1f, 1f, 1f)
            else -> AI_TINTS[abs(car.id) % AI_TINTS.size]
        }
        // Blob shadow under every car (grounds it even without shadow map)
        if (env.gs.shadows) drawBlobShadow(car, env, spec)
        // Headlight beams light the road ahead at night/sunset; drawn
        // before the body so the car occludes the near end naturally.
        drawHeadlightBeams(car, env, snap, spec)
        for (mesh in gm.meshes) drawMesh(mesh, m, env, tint[0], tint[1], tint[2])
        car.customization?.let { custom ->
            val nightF = when (snap.timeOfDay) {
                TimeOfDay.NIGHT -> 1f
                TimeOfDay.SUNSET -> 0.7f
                TimeOfDay.DAY -> 0.35f
            }
            drawCustomization(car.position.x, -car.position.y,
                car.heading, spec, custom, env, nightF)
        }
        if (car.nitroActive || car.boostPadActive)
            drawExhaustFlames(car, env, spec)
        // Brake / reverse / nitro glow sprites at the rear
        val rearX = car.position.x - cos(car.heading) * spec.lengthMeters * 0.52f
        val rearZ = -car.position.y + sin(car.heading) * spec.lengthMeters * 0.52f
        val glows = ArrayList<Float>()
        if (car.brakeLight01 > 0.03f) {
            val sideX = -sin(car.heading); val sideZ = -cos(car.heading)
            for (s in floatArrayOf(-0.62f, 0.62f)) {
                glows.addAll(listOf(
                    rearX + sideX * s, 0.62f, rearZ + sideZ * s,
                    1f, 0.12f, 0.06f, car.brakeLight01 * 0.85f,
                    22f + car.brakeLight01 * 26f))
            }
        }
        if (car.reverseLight) glows.addAll(listOf(
            rearX, 0.55f, rearZ, 1f, 1f, 1f, 0.8f, 18f))
        if (car.nitroActive || car.boostPadActive) {
            // Small nozzle halo only — the layered flame cone drawn in
            // drawExhaustFlames carries the effect now.
            val flame = if (car.boostPadActive) floatArrayOf(1f, 0.55f, 0.15f)
                else floatArrayOf(0.35f, 0.8f, 1f)
            glows.addAll(listOf(
                rearX - cos(car.heading) * 0.35f, 0.38f,
                rearZ + sin(car.heading) * 0.35f,
                flame[0], flame[1], flame[2], 0.55f, 26f))
        }
        if (snap.timeOfDay != TimeOfDay.DAY) {
            // Two headlamp glows at the front corners (dimmer at sunset).
            val dim = if (snap.timeOfDay == TimeOfDay.NIGHT) 1f else 0.45f
            val fx = car.position.x + cos(car.heading) * spec.lengthMeters * 0.55f
            val fz = -car.position.y - sin(car.heading) * spec.lengthMeters * 0.55f
            val sideX = -sin(car.heading); val sideZ = -cos(car.heading)
            for (s in floatArrayOf(-0.62f, 0.62f)) {
                glows.addAll(listOf(
                    fx + sideX * s, 0.55f, fz + sideZ * s,
                    1f, 0.92f, 0.7f, 0.75f * dim, 30f))
            }
        }
        if (glows.isNotEmpty()) {
            GLES20.glUseProgram(pointProgram)
            val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
            GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
            GLES20.glDepthMask(false)
            drawPointBuffer(glows.toFloatArray(), GLES20.GL_POINTS, true)
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }


    /**
     * Garage cosmetics on the player car, in world space from the
     * car's heading (fwd/side vectors like the headlight beams), so
     * every GLB model wears them the same way: neon underglow pool,
     * GT/carbon rear wing on struts with endplates, racing stripes
     * or side flames, and rim discs for sport/chrome wheels. A
     * handful of emissive quads — no extra lights or shadow casters,
     * sized for Mali-G57. Stock options draw nothing.
     */
    private fun drawCustomization(
        cx: Float, cz: Float, heading: Float, spec: CarSpec,
        custom: CarCustomization, env: Env, nightF: Float,
    ) {
        val fwdX = cos(heading); val fwdZ = -sin(heading)
        val sideX = -sin(heading); val sideZ = -cos(heading)
        val len = spec.lengthMeters; val wid = spec.widthMeters
        fun px(along: Float, side: Float) = cx + fwdX * along + sideX * side
        fun pz(along: Float, side: Float) = cz + fwdZ * along + sideZ * side
        val b = MeshBuilder()
        fun quadBoth(
            a: FloatArray, c: FloatArray, d: FloatArray, e: FloatArray,
            r: Float, g: Float, bl: Float, al: Float,
        ) {
            b.quad(a[0], a[1], a[2], c[0], c[1], c[2],
                d[0], d[1], d[2], e[0], e[1], e[2], r, g, bl, al)
            b.quad(e[0], e[1], e[2], d[0], d[1], d[2],
                c[0], c[1], c[2], a[0], a[1], a[2], r, g, bl, al)
        }
        // Box in car space: along/side/height centre + sizes.
        fun box(
            along: Float, side: Float, h: Float,
            dAlong: Float, dSide: Float, dH: Float,
            r: Float, g: Float, bl: Float, al: Float = 1f,
        ) {
            val a0 = along - dAlong / 2; val a1 = along + dAlong / 2
            val s0 = side - dSide / 2; val s1 = side + dSide / 2
            val h0 = h - dH / 2; val h1 = h + dH / 2
            fun p(a: Float, s: Float, hh: Float) =
                floatArrayOf(px(a, s), hh, pz(a, s))
            quadBoth(p(a0, s0, h1), p(a1, s0, h1), p(a1, s1, h1),
                p(a0, s1, h1), r, g, bl, al) // top
            quadBoth(p(a0, s0, h0), p(a1, s0, h0), p(a1, s0, h1),
                p(a0, s0, h1), r, g, bl, al) // left
            quadBoth(p(a0, s1, h0), p(a1, s1, h0), p(a1, s1, h1),
                p(a0, s1, h1), r, g, bl, al) // right
            quadBoth(p(a1, s0, h0), p(a1, s1, h0), p(a1, s1, h1),
                p(a1, s0, h1), r, g, bl, al) // front
            quadBoth(p(a0, s0, h0), p(a0, s1, h0), p(a0, s1, h1),
                p(a0, s0, h1), r, g, bl, al) // rear
        }
        // Neon underglow: soft ellipse pool under the car.
        if (custom.neonArgb != 0L) {
            val argb = custom.neonArgb
            val r = ((argb shr 16) and 0xFF) / 255f
            val g = ((argb shr 8) and 0xFF) / 255f
            val bl = (argb and 0xFF) / 255f
            val seg = 24
            for (i in 0 until seg) {
                val t0 = i / seg.toFloat() * PI.toFloat() * 2
                val t1 = (i + 1) / seg.toFloat() * PI.toFloat() * 2
                fun rim(t: Float) = floatArrayOf(
                    px(cos(t) * len * 0.62f, sin(t) * wid * 0.85f), 0.035f,
                    pz(cos(t) * len * 0.62f, sin(t) * wid * 0.85f))
                val p0 = rim(t0); val p1 = rim(t1)
                val al = 0.30f * nightF + 0.08f
                b.tri(cx, 0.035f, cz, p0[0], p0[1], p0[2],
                    p1[0], p1[1], p1[2], r, g, bl, al)
                b.tri(cx, 0.035f, cz, p1[0], p1[1], p1[2],
                    p0[0], p0[1], p0[2], r, g, bl, al)
            }
        }
        // Rear wing: GT modest, carbon wider/higher/darker.
        when (custom.spoilerId) {
            "spoiler_gt", "spoiler_carbon" -> {
                val carbon = custom.spoilerId == "spoiler_carbon"
                val wingW = wid * if (carbon) 1.02f else 0.88f
                val wingH = if (carbon) 1.14f else 1.0f
                val shade = if (carbon) 0.08f else 0.16f
                val rear = -len * 0.46f
                box(rear, 0f, wingH, 0.34f, wingW, 0.05f,
                    shade, shade, shade + 0.03f)
                for (s in floatArrayOf(-1f, 1f)) {
                    box(rear, s * wingW * 0.5f, wingH - 0.06f,
                        0.42f, 0.04f, 0.24f, shade, shade, shade + 0.03f)
                    box(rear + 0.05f, s * wid * 0.28f, wingH * 0.72f,
                        0.07f, 0.07f, wingH * 0.55f,
                        shade, shade, shade + 0.03f)
                }
            }
        }
        // Decals: twin top stripes, or flames low on both flanks.
        when (custom.decalId) {
            "decal_stripes" -> for (s in floatArrayOf(-1f, 1f))
                box(0f, s * wid * 0.14f, 0.99f, len * 0.92f, wid * 0.13f,
                    0.03f, 0.92f, 0.92f, 0.95f)
            "decal_flames" -> for (s in floatArrayOf(-1f, 1f)) {
                val side = s * (wid * 0.5f + 0.02f)
                fun p(a: Float, h: Float) =
                    floatArrayOf(px(a, side), h, pz(a, side))
                // Three tapering tongues, red under orange under yellow.
                val layers = arrayOf(
                    floatArrayOf(0.85f, 0.16f, 0.05f, 1.0f),
                    floatArrayOf(0.98f, 0.48f, 0.08f, 0.72f),
                    floatArrayOf(1f, 0.82f, 0.20f, 0.45f),
                )
                for ((li, layer) in layers.withIndex()) {
                    val reach = len * 0.42f * layer[3]
                    val baseH = 0.30f + li * 0.07f
                    quadBoth(p(len * 0.38f, baseH), p(len * 0.38f, baseH + 0.34f),
                        p(len * 0.38f - reach, baseH + 0.17f),
                        p(len * 0.38f - reach * 0.55f, baseH + 0.02f),
                        layer[0], layer[1], layer[2], 0.95f)
                }
            }
        }
        // Wheel rims: sport = dark gold, chrome = bright silver discs
        // just outboard of each wheel (stock draws nothing).
        val rim = when (custom.wheelsId) {
            "wheels_sport" -> floatArrayOf(0.72f, 0.55f, 0.22f)
            "wheels_chrome" -> floatArrayOf(0.92f, 0.95f, 1f)
            else -> null
        }
        if (rim != null) {
            for (a in floatArrayOf(len * 0.32f, -len * 0.32f))
                for (s in floatArrayOf(-1f, 1f)) {
                    val side = s * (wid * 0.5f + 0.015f)
                    fun p(along: Float, h: Float) =
                        floatArrayOf(px(along, side), h, pz(along, side))
                    val rad = 0.30f; val hubH = 0.34f
                    val seg = 10
                    for (i in 0 until seg) {
                        val t0 = i / seg.toFloat() * PI.toFloat() * 2
                        val t1 = (i + 1) / seg.toFloat() * PI.toFloat() * 2
                        val p0 = p(a + cos(t0) * rad, hubH + sin(t0) * rad)
                        val p1 = p(a + cos(t1) * rad, hubH + sin(t1) * rad)
                        val c = p(a, hubH)
                        b.tri(c[0], c[1], c[2], p0[0], p0[1], p0[2],
                            p1[0], p1[1], p1[2], rim[0], rim[1], rim[2], 1f)
                        b.tri(c[0], c[1], c[2], p1[0], p1[1], p1[2],
                            p0[0], p0[1], p0[2], rim[0], rim[1], rim[2], 1f)
                    }
                }
        }
        if (b.idx.isNotEmpty()) drawDynamic(b, 0f, 0f, 0f, 0f, env, 0.55f)
    }

    /**
     * Headlight beams: two additive ground strips per car, widening and
     * fading with distance, overlapping in the middle so the centre of
     * the road reads brightest. No per-pixel lights or extra shadow
     * casters — a handful of triangles per car, sized for Mali-G57.
     * Full strength at night, softer/shorter at sunset, off by day;
     * LOW quality shortens the beam and uses fewer segments. A wet
     * road reflects a little more, like the real pool of light.
     */
    private fun drawHeadlightBeams(
        car: CarSnapshot, env: Env, snap: RaceSnapshot, spec: CarSpec,
    ) {
        val strength = when (snap.timeOfDay) {
            TimeOfDay.NIGHT -> 1f
            TimeOfDay.SUNSET -> 0.45f
            TimeOfDay.DAY -> return
        }
        val low = env.gs.quality == RenderQuality.LOW
        val beamLen = (if (low) 16f else 24f) *
            if (snap.timeOfDay == TimeOfDay.SUNSET) 0.75f else 1f
        val segments = if (low) 3 else 5
        val peak = 0.20f * strength * (1f + 0.35f * env.wetness)
        val fwdX = cos(car.heading); val fwdZ = -sin(car.heading)
        val sideX = -sin(car.heading); val sideZ = -cos(car.heading)
        val nose = spec.lengthMeters * 0.5f
        val verts = ArrayList<Float>(segments * 2 * 6 * 8)
        fun v(x: Float, z: Float, a: Float) {
            verts.addAll(listOf(x, 0.045f, z, 1f, 0.90f, 0.68f, a, 1f))
        }
        for (side in floatArrayOf(-1f, 1f)) {
            val lampOff = side * spec.widthMeters * 0.32f
            for (i in 0 until segments) {
                val t0 = i / segments.toFloat()
                val t1 = (i + 1) / segments.toFloat()
                fun corner(t: Float, edge: Float): Pair<Float, Float> {
                    val along = nose + t * beamLen
                    val halfW = 0.30f + t * 1.35f
                    val off = lampOff + edge * halfW
                    return (car.position.x + fwdX * along + sideX * off) to
                        (-car.position.y + fwdZ * along + sideZ * off)
                }
                val a0 = peak * (1f - t0).pow(1.6f)
                val a1 = peak * (1f - t1).pow(1.6f)
                val l0 = corner(t0, -1f); val r0 = corner(t0, 1f)
                val l1 = corner(t1, -1f); val r1 = corner(t1, 1f)
                v(l0.first, l0.second, a0); v(r0.first, r0.second, a0)
                v(l1.first, l1.second, a1)
                v(r0.first, r0.second, a0); v(r1.first, r1.second, a1)
                v(l1.first, l1.second, a1)
            }
        }
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        drawPointBuffer(verts.toFloatArray(), GLES20.GL_TRIANGLES,
            soft = false, rawAlpha = true)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /**
     * Wet-road reflection streaks: every bright source (lamp posts,
     * brake/tail/head lamps, nitro flame, boost pads) smears a soft
     * additive streak across the asphalt toward the camera — the way
     * a soaked road actually reads at night, for a few dozen triangles
     * total. Strength scales with wetness and vanishes when dry; the
     * road shader adds the matching sky sheen. LOW drops the lamp and
     * pad streaks, shortens the car ones and dims everything.
     */
    private fun drawWetReflections(snap: RaceSnapshot, env: Env) {
        if (env.wetness < 0.08f) return
        val low = env.gs.quality == RenderQuality.LOW
        val w01 = ((env.wetness - 0.08f) / 0.92f).coerceIn(0f, 1f).pow(1.25f)
        val nightF = when (snap.timeOfDay) {
            TimeOfDay.NIGHT -> 1f
            TimeOfDay.SUNSET -> 0.65f
            TimeOfDay.DAY -> 0.35f
        }
        val dim = if (low) 0.6f else 1f
        val segments = if (low) 2 else 3
        val time = env.raceTimeMs / 1000f
        val verts = ArrayList<Float>(1536)
        fun streak(
            x: Float, z: Float, r: Float, g: Float, b: Float,
            peak: Float, len: Float, wid: Float,
        ) {
            if (peak < 0.004f) return
            var dx = env.eyeX - x; var dz = env.eyeZ - z
            val dist = hypot(dx, dz)
            if (dist < 2.5f) return
            dx /= dist; dz /= dist
            val px = -dz; val pz = dx
            val rows = ArrayList<FloatArray>(segments + 1)
            for (i in 0..segments) {
                val t = i / segments.toFloat()
                val along = 0.3f + t * len
                val cx = x + dx * along; val cz = z + dz * along
                val halfW = wid * (0.35f + 0.65f * t)
                val a = peak * (1f - t).pow(1.5f)
                rows.add(floatArrayOf(
                    cx - px * halfW, cz - pz * halfW, 0f,
                    cx, cz, a,
                    cx + px * halfW, cz + pz * halfW, 0f))
            }
            fun v(row: FloatArray, k: Int) {
                verts.addAll(listOf(row[k * 3], 0.055f, row[k * 3 + 1],
                    r, g, b, row[k * 3 + 2], 1f))
            }
            for (i in 0 until segments) {
                val r0 = rows[i]; val r1 = rows[i + 1]
                v(r0, 0); v(r0, 1); v(r1, 0)
                v(r0, 1); v(r1, 1); v(r1, 0)
                v(r0, 1); v(r0, 2); v(r1, 1)
                v(r0, 2); v(r1, 2); v(r1, 1)
            }
        }
        // Lamp posts: warm smears with a faint water shimmer.
        if (!low && snap.timeOfDay != TimeOfDay.DAY) {
            for ((idx, lamp) in lampPositions.withIndex()) {
                val dx = lamp[0] - env.eyeX; val dz = lamp[2] - env.eyeZ
                val d2 = dx * dx + dz * dz
                if (d2 > 95f * 95f) continue
                val fade = 1f - sqrt(d2) / 95f
                val shimmer = 0.85f + 0.15f * sin(time * 7f + idx * 2.39f)
                streak(lamp[0], lamp[2], 1f, 0.72f, 0.38f,
                    0.34f * w01 * nightF * fade * shimmer, 13f, 0.55f)
            }
        }
        // Cars: brake/tail red behind, headlamp warm ahead, flame colour
        // while boosting. The streak runs toward the camera, so the
        // player's own brake light pools on the road in chase view.
        val carRange = if (low) 70f else 130f
        for (car in snap.cars) {
            val dx = car.position.x - env.eyeX
            val dz = -car.position.y - env.eyeZ
            val d2 = dx * dx + dz * dz
            if (d2 > carRange * carRange) continue
            val fade = (1f - sqrt(d2) / carRange).coerceIn(0.15f, 1f)
            val spec = CarCatalog.byId(car.specId) ?: CarCatalog.STARTER
            val rearX = car.position.x - cos(car.heading) * spec.lengthMeters * 0.52f
            val rearZ = -car.position.y + sin(car.heading) * spec.lengthMeters * 0.52f
            val tail = if (snap.timeOfDay == TimeOfDay.DAY) 0f else 0.12f
            val brake = tail + car.brakeLight01 * 0.38f
            streak(rearX, rearZ, 1f, 0.14f, 0.08f,
                brake * w01 * dim * fade, 6f + car.brakeLight01 * 6f, 0.85f)
            if (snap.timeOfDay != TimeOfDay.DAY) {
                val fx = car.position.x + cos(car.heading) * spec.lengthMeters * 0.55f
                val fz = -car.position.y - sin(car.heading) * spec.lengthMeters * 0.55f
                streak(fx, fz, 1f, 0.88f, 0.62f,
                    0.26f * w01 * nightF * dim * fade, 10f, 1.05f)
            }
            if (car.nitroActive || car.boostPadActive) {
                if (car.boostPadActive)
                    streak(rearX, rearZ, 1f, 0.5f, 0.12f,
                        0.42f * w01 * dim * fade, 9f, 0.75f)
                else
                    streak(rearX, rearZ, 0.25f, 0.7f, 1f,
                        0.42f * w01 * dim * fade, 9f, 0.75f)
            }
        }
        // Boost pads / nitro pickups glow on the wet surface too.
        if (!low) for (el in snap.trackElements) {
            if (!el.active) continue
            val dx = el.position.x - env.eyeX
            val dz = -el.position.y - env.eyeZ
            if (dx * dx + dz * dz > 90f * 90f) continue
            val fade = 1f - hypot(dx, dz) / 90f
            streak(el.position.x, -el.position.y, 0.15f, 0.8f, 0.95f,
                0.28f * w01 * (0.45f + 0.55f * nightF) * fade, 8f, 1.4f)
        }
        if (verts.isEmpty()) return
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        drawPointBuffer(verts.toFloatArray(), GLES20.GL_TRIANGLES,
            soft = false, rawAlpha = true)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /**
     * Nitro / boost-pad exhaust flames: two crossed, tapered ribbons
     * per exhaust (vertical + horizontal, so it reads from chase and
     * side angles), each with a wide outer layer and a bright core,
     * colour-graded white-hot at the nozzle to transparent at the tip
     * and pulsing in length/width. Nitro burns blue-cyan, a boost pad
     * burns orange and longer. Additive, a few dozen triangles per
     * car; LOW keeps one plane and the core layer only.
     */
    private fun drawExhaustFlames(car: CarSnapshot, env: Env, spec: CarSpec) {
        val low = env.gs.quality == RenderQuality.LOW
        val boost = car.boostPadActive
        val time = env.raceTimeMs / 1000f
        val pulse = 1f + 0.16f * sin(time * 38f + car.id * 1.7f) +
            0.08f * sin(time * 61f + car.id * 0.9f)
        val widthPulse = 1f + 0.12f * sin(time * 47f + car.id * 2.3f)
        val speedStretch = 1f + (abs(car.forwardSpeed) / 70f).coerceIn(0f, 1f) * 0.45f
        val len = (if (boost) 2.3f else 1.65f) * pulse * speedStretch
        // core colour at nozzle -> tip colour (alpha fades separately)
        val core = if (boost) floatArrayOf(1f, 0.95f, 0.80f)
            else floatArrayOf(0.85f, 0.97f, 1f)
        val mid = if (boost) floatArrayOf(1f, 0.55f, 0.12f)
            else floatArrayOf(0.25f, 0.75f, 1f)
        val tip = if (boost) floatArrayOf(1f, 0.25f, 0.05f)
            else floatArrayOf(0.10f, 0.30f, 1f)
        val fwdX = cos(car.heading); val fwdZ = -sin(car.heading)
        val sideX = -sin(car.heading); val sideZ = -cos(car.heading)
        val rearX = car.position.x - fwdX * spec.lengthMeters * 0.52f
        val rearZ = -car.position.y - fwdZ * spec.lengthMeters * 0.52f
        val segments = if (low) 3 else 4
        val verts = ArrayList<Float>(segments * 12 * 8 * 4)
        // layer: 0 = outer (wide, dimmer), 1 = core (narrow, bright)
        val layers = if (low) intArrayOf(1) else intArrayOf(0, 1)
        val planes = if (low) intArrayOf(0) else intArrayOf(0, 1)
        for (side in floatArrayOf(-0.45f, 0.45f)) {
            val baseX = rearX + sideX * side - fwdX * 0.08f
            val baseZ = rearZ + sideZ * side - fwdZ * 0.08f
            for (layer in layers) {
                val layerW = (if (layer == 0) 0.30f else 0.17f) * widthPulse
                val layerA = if (layer == 0) 0.38f else 0.85f
                for (plane in planes) {
                    val rows = ArrayList<FloatArray>(segments + 1)
                    for (i in 0..segments) {
                        val t = i / segments.toFloat()
                        val cx = baseX - fwdX * len * t
                        val cz = baseZ - fwdZ * len * t
                        val halfW = layerW *
                            sin(PI.toFloat() * (0.15f + 0.85f * t)).pow(0.7f)
                        val col = if (t < 0.45f) {
                            val k = t / 0.45f
                            floatArrayOf(
                                core[0] + (mid[0] - core[0]) * k,
                                core[1] + (mid[1] - core[1]) * k,
                                core[2] + (mid[2] - core[2]) * k)
                        } else {
                            val k = (t - 0.45f) / 0.55f
                            floatArrayOf(
                                mid[0] + (tip[0] - mid[0]) * k,
                                mid[1] + (tip[1] - mid[1]) * k,
                                mid[2] + (tip[2] - mid[2]) * k)
                        }
                        val a = layerA * (1f - t).pow(1.25f) *
                            (0.55f + 0.45f * min(t * 5f, 1f))
                        // row: 3 verts (edge, centre, edge) x,y,z,a + colour
                        val row = FloatArray(3 * 4 + 3)
                        for (k in -1..1) {
                            val o = (k + 1) * 4
                            if (plane == 0) { // vertical ribbon
                                row[o] = cx; row[o + 1] = 0.38f + k * halfW
                                row[o + 2] = cz
                            } else {          // horizontal ribbon
                                row[o] = cx + sideX * k * halfW
                                row[o + 1] = 0.38f
                                row[o + 2] = cz + sideZ * k * halfW
                            }
                            row[o + 3] = if (k == 0) a else 0f
                        }
                        row[12] = col[0]; row[13] = col[1]; row[14] = col[2]
                        rows.add(row)
                    }
                    fun v(row: FloatArray, k: Int) {
                        val o = k * 4
                        verts.addAll(listOf(row[o], row[o + 1], row[o + 2],
                            row[12], row[13], row[14], row[o + 3], 1f))
                    }
                    for (i in 0 until segments) {
                        val r0 = rows[i]; val r1 = rows[i + 1]
                        v(r0, 0); v(r0, 1); v(r1, 0)
                        v(r0, 1); v(r1, 1); v(r1, 0)
                        v(r0, 1); v(r0, 2); v(r1, 1)
                        v(r0, 2); v(r1, 2); v(r1, 1)
                    }
                }
            }
        }
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        drawPointBuffer(verts.toFloatArray(), GLES20.GL_TRIANGLES,
            soft = false, rawAlpha = true)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /**
     * Speed feel without post-processing: faint wind streaks rush
     * outward near the screen edges plus a soft edge vignette, both
     * in NDC with the point program. Fades in only at real speed
     * (~130 km/h+) or under nitro/boost, never covers the centre or
     * the HUD area for long; LOW halves the streak count and alpha.
     */
    private fun drawSpeedLines(
        snap: RaceSnapshot, env: Env, player: CarSnapshot?, speed: Float,
    ) {
        if (player == null || snap.paused ||
            snap.phase != RacePhase.RACING) return
        var inten = ((speed - 36f) / 32f).coerceIn(0f, 1f)
        inten = inten * inten * (3f - 2f * inten)
        if (player.nitroActive || player.boostPadActive)
            inten = (inten + 0.35f).coerceIn(0f, 1f)
        if (inten < 0.03f) return
        val low = env.gs.quality == RenderQuality.LOW
        val time = env.raceTimeMs / 1000f
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, IDENTITY, 0)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        // Edge vignette: four gradient strips, normal blending.
        val va = (if (low) 0.12f else 0.20f) * inten
        val vig = ArrayList<Float>(4 * 6 * 8)
        fun strip(
            x0: Float, y0: Float, x1: Float, y1: Float,
            x2: Float, y2: Float, x3: Float, y3: Float,
        ) {
            // (x0,y0)-(x1,y1) outer edge alpha va, (x2,y2)-(x3,y3) inner 0
            val pts = arrayOf(
                floatArrayOf(x0, y0, va), floatArrayOf(x1, y1, va),
                floatArrayOf(x2, y2, 0f), floatArrayOf(x1, y1, va),
                floatArrayOf(x3, y3, 0f), floatArrayOf(x2, y2, 0f))
            for (p in pts) vig.addAll(listOf(p[0], p[1], 0f,
                0.01f, 0.02f, 0.05f, p[2], 1f))
        }
        strip(-1f, -1f, -1f, 1f, -0.76f, -1f, -0.76f, 1f)
        strip(1f, 1f, 1f, -1f, 0.76f, 1f, 0.76f, -1f)
        strip(-1f, 1f, 1f, 1f, -1f, 0.72f, 1f, 0.72f)
        strip(1f, -1f, -1f, -1f, 1f, -0.72f, -1f, -0.72f)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        drawPointBuffer(vig.toFloatArray(), GLES20.GL_TRIANGLES,
            soft = false, rawAlpha = true)
        // Wind streaks rushing outward, additive.
        val count = if (low) 12 else 26
        val peakA = (if (low) 0.16f else 0.28f) * inten
        val verts = ArrayList<Float>(count * 6 * 8)
        for (i in 0 until count) {
            val ang = i / count.toFloat() * PI.toFloat() * 2f +
                hash01(i * 17 + 3) * 0.35f
            val rate = (0.55f + 0.85f * inten) * (0.8f + 0.4f * hash01(i * 13 + 5))
            val phase = (hash01(i * 29 + 7) + time * rate) % 1f
            val r0 = 0.72f + phase * 0.70f
            val r1 = r0 + 0.10f + 0.24f * phase * inten
            val a = peakA * sin(PI.toFloat() * phase)
            if (a < 0.004f) continue
            val dx = cos(ang); val dy = sin(ang) * 1.12f
            val px = -sin(ang) * 0.004f; val py = cos(ang) * 0.004f
            val pts = arrayOf(
                floatArrayOf(dx * r0 - px, dy * r0 - py, 0f),
                floatArrayOf(dx * r0 + px, dy * r0 + py, 0f),
                floatArrayOf(dx * r1 - px, dy * r1 - py, a),
                floatArrayOf(dx * r0 + px, dy * r0 + py, 0f),
                floatArrayOf(dx * r1 + px, dy * r1 + py, a),
                floatArrayOf(dx * r1 - px, dy * r1 - py, a))
            for (p in pts) verts.addAll(listOf(p[0], p[1], 0f,
                0.85f, 0.92f, 1f, p[2], 1f))
        }
        if (verts.isNotEmpty()) {
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
            drawPointBuffer(verts.toFloatArray(), GLES20.GL_TRIANGLES,
                soft = false, rawAlpha = true)
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private var blobMesh: GpuMesh? = null
    private fun drawBlobShadow(car: CarSnapshot, env: Env, spec: CarSpec) {
        var mesh = blobMesh
        if (mesh == null) {
            val b = MeshBuilder()
            val seg = 20
            for (i in 0 until seg) {
                val a0 = i / seg.toFloat() * PI.toFloat() * 2
                val a1 = (i + 1) / seg.toFloat() * PI.toFloat() * 2
                b.tri(0f, 0f, 0f, cos(a0), 0f, sin(a0), cos(a1), 0f, sin(a1),
                    0f, 0f, 0f, 0.42f)
            }
            mesh = b.build(0f, 1f); blobMesh = mesh
        }
        val yaw = atan2(cos(car.heading), -sin(car.heading))
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, car.position.x, 0.03f, -car.position.y)
        Matrix.rotateM(m, 0, Math.toDegrees(yaw.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.scaleM(m, 0, spec.widthMeters * 0.72f, 1f, spec.lengthMeters * 0.58f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawMesh(mesh, m, env, 1f, 1f, 1f)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawElement(el: TrackElementSnapshot, env: Env, snap: RaceSnapshot) {
        val x = el.position.x; val z = -el.position.y
        val yaw = atan2(cos(el.heading), -sin(el.heading))
        when (el.kind) {
            TrackElementKind.BOOST_PAD -> {
                val b = MeshBuilder()
                b.quad(-2.2f, 0.04f, -1.6f, 2.2f, 0.04f, -1.6f,
                    2.2f, 0.04f, 1.6f, -2.2f, 0.04f, 1.6f,
                    0.05f, 0.75f, 0.95f, 0.85f)
                drawDynamic(b, x, 0f, z, yaw, env, emissive = 0.9f)
            }
            TrackElementKind.NITRO_PICKUP -> {
                val bob = 0.9f + sin(snap.raceTimeMs / 280f + el.id) * 0.18f
                val b = MeshBuilder()
                b.box(0f, bob, 0f, 0.55f, 1.0f, 0.55f, yaw,
                    0.1f, 0.8f, 1f, 1f)
                drawDynamic(b, x, 0f, z, 0f, env, emissive = 1.2f)
            }
            TrackElementKind.EXPLOSIVE_BARREL -> {
                val b = MeshBuilder()
                b.cylinder(0f, 0f, 0f, 0.55f, 1.15f, 10,
                    0.78f, 0.16f, 0.08f, 1f)
                b.cylinder(0f, 0.45f, 0f, 0.57f, 0.22f, 10,
                    0.95f, 0.72f, 0.05f, 1f)
                drawDynamic(b, x, 0f, z, 0f, env, emissive = 0f)
            }
        }
    }

    private fun drawDynamic(
        b: MeshBuilder, x: Float, y: Float, z: Float, yaw: Float,
        env: Env, emissive: Float,
    ) {
        val mesh = b.build(0.2f, 0.5f, emissive)
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, x, y, z)
        Matrix.rotateM(m, 0, Math.toDegrees(yaw.toDouble()).toFloat(), 0f, 1f, 0f)
        if (emissive > 0f) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
        drawMesh(mesh, m, env, 1f, 1f, 1f)
        if (emissive > 0f) GLES20.glDisable(GLES20.GL_BLEND)
        deleteMesh(mesh)
    }

    // ---------- particles / rain / skids ----------
    private fun updateParticles(snap: RaceSnapshot, gs: GraphicsSettings, dt: Float) {
        if (gs.particles && snap.phase == RacePhase.RACING) {
            for (car in snap.cars) {
                val rearX = car.position.x - cos(car.heading) * 1.7f
                val rearZ = -car.position.y + sin(car.heading) * 1.7f
                val sideX = -sin(car.heading); val sideZ = -cos(car.heading)
                if (car.driftIntensity > 0.18f && !car.offTrack &&
                    particles.size < 850) {
                    val wear = car.tireWear01
                    for (s in floatArrayOf(-0.75f, 0.75f)) {
                        particles.add(Particle(
                            rearX + sideX * s, 0.25f, rearZ + sideZ * s,
                            -car.velocity.x * 0.12f, 0.9f, car.velocity.y * 0.12f,
                            0f, 0.85f,
                            0.88f - wear * 0.4f, 0.88f - wear * 0.4f,
                            0.88f - wear * 0.4f,
                            0.32f * car.driftIntensity, 30f, 0.6f))
                    }
                }
                if (snap.wetness01 > 0.25f && abs(car.forwardSpeed) > 14f &&
                    !car.offTrack && particles.size < 850) {
                    particles.add(Particle(
                        rearX, 0.3f, rearZ,
                        -car.velocity.x * 0.25f, 2.2f, car.velocity.y * 0.25f,
                        0f, 0.55f, 0.78f, 0.86f, 0.94f,
                        0.35f * snap.wetness01, 20f, -4f))
                }
                if (car.offTrack && abs(car.forwardSpeed) > 6f &&
                    particles.size < 850) {
                    particles.add(Particle(
                        rearX, 0.35f, rearZ,
                        -car.velocity.x * 0.15f, 1.4f, car.velocity.y * 0.15f,
                        0f, 0.8f, 0.62f, 0.5f, 0.34f, 0.4f, 34f, 0.4f))
                }
                if ((car.nitroActive || car.boostPadActive) &&
                    particles.size < 850 &&
                    ((snap.raceTimeMs / 16 + car.id) % 2L == 0L)) {
                    // Flame trail shedding off the exhausts (blue nitro,
                    // orange boost pad), blown backward past the car.
                    val boost = car.boostPadActive
                    val sp = 7f + abs(car.forwardSpeed) * 0.35f
                    particles.add(Particle(
                        rearX, 0.38f, rearZ,
                        -cos(car.heading) * sp, 0.6f, sin(car.heading) * sp,
                        0f, 0.38f,
                        if (boost) 1f else 0.3f,
                        if (boost) 0.5f else 0.75f,
                        if (boost) 0.12f else 1f,
                        0.55f, 20f, 1.2f))
                }
                if (car.damage > 0.55f && particles.size < 850) {
                    particles.add(Particle(
                        car.position.x + cos(car.heading) * 1.6f, 0.8f,
                        -car.position.y - sin(car.heading) * 1.6f,
                        0f, 1.8f, 0f, 0f, 1.1f,
                        0.22f, 0.22f, 0.22f, 0.4f * car.damage, 36f, 0.8f))
                }
            }
        }
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life += dt
            if (p.life >= p.maxLife) { it.remove(); continue }
            p.vy += p.gravity * dt
            p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt
            if (p.y < 0.05f) p.y = 0.05f
        }
    }

    private fun drawParticles(env: Env, snap: RaceSnapshot, gs: GraphicsSettings) {
        if (particles.isEmpty()) return
        val verts = FloatArray(particles.size * 8)
        particles.forEachIndexed { i, p ->
            val t = p.life / p.maxLife
            val o = i * 8
            verts[o] = p.x; verts[o + 1] = p.y; verts[o + 2] = p.z
            verts[o + 3] = p.r; verts[o + 4] = p.g; verts[o + 5] = p.b
            verts[o + 6] = p.a * (1f - t)
            verts[o + 7] = p.size * (0.6f + t * 1.5f)
        }
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawPointBuffer(verts, GLES20.GL_POINTS, true)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawRain(env: Env, snap: RaceSnapshot) {
        val n = 260
        val verts = FloatArray(n * 8)
        val t = snap.raceTimeMs / 1000f
        for (i in 0 until n) {
            val hx = ((i * 137) % 1000) / 1000f - 0.5f
            val hz = ((i * 271) % 1000) / 1000f - 0.5f
            val fall = ((i * 89) % 1000) / 1000f
            val y = 14f - ((fall + t * 1.4f) % 1f) * 14f
            val o = i * 8
            verts[o] = env.eyeX + hx * 55f
            verts[o + 1] = y
            verts[o + 2] = env.eyeZ + hz * 55f
            verts[o + 3] = 0.75f; verts[o + 4] = 0.85f; verts[o + 5] = 1f
            verts[o + 6] = 0.4f; verts[o + 7] = 5f
        }
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawPointBuffer(verts, GLES20.GL_POINTS, false)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /**
     * Podium confetti around the player's car once they finish in the
     * top three (GRAPHICS.md). Deterministic like the rain: every
     * piece is a pure function of race time, so no particle state,
     * no allocation beyond one vertex buffer, and it loops while the
     * result is on screen. Count follows quality (LOW halved).
     */
    private fun drawPodiumConfetti(
        env: Env, snap: RaceSnapshot, gs: GraphicsSettings,
        player: CarSnapshot,
    ) {
        val n = if (gs.quality == RenderQuality.LOW) 90 else 220
        val colors = arrayOf(
            floatArrayOf(1f, 0.78f, 0.15f), floatArrayOf(0.15f, 0.75f, 1f),
            floatArrayOf(1f, 0.30f, 0.45f), floatArrayOf(0.35f, 0.95f, 0.45f),
            floatArrayOf(0.75f, 0.45f, 1f), floatArrayOf(1f, 0.55f, 0.15f))
        val verts = FloatArray(n * 8)
        val t = snap.raceTimeMs / 1000f
        for (i in 0 until n) {
            val cycle = (hash01(i * 31 + 7) + t / 3.4f) % 1f
            val sway = sin(t * 2.1f + hash01(i * 17 + 3) * 6.28f) * 0.9f
            val o = i * 8
            verts[o] = player.position.x +
                (hash01(i * 13 + 1) - 0.5f) * 17f + sway
            verts[o + 1] = 9.5f - cycle * 9.5f
            verts[o + 2] = -player.position.y +
                (hash01(i * 19 + 5) - 0.5f) * 17f +
                cos(t * 1.7f + hash01(i * 23 + 11) * 6.28f) * 0.7f
            val c = colors[i % colors.size]
            verts[o + 3] = c[0]; verts[o + 4] = c[1]; verts[o + 5] = c[2]
            // Fade in at the top and out at the ground, never pop.
            verts[o + 6] = 0.95f * sin(PI.toFloat() * cycle)
            verts[o + 7] = 6.5f + hash01(i * 29 + 2) * 4f
        }
        GLES20.glUseProgram(pointProgram)
        val loc = GLES20.glGetUniformLocation(pointProgram, "uMvp")
        GLES20.glUniformMatrix4fv(loc, 1, false, env.vp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawPointBuffer(verts, GLES20.GL_POINTS, false)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun updateSkids(snap: RaceSnapshot, gs: GraphicsSettings) {
        if (!gs.particles || snap.phase != RacePhase.RACING) return
        for (car in snap.cars) {
            val rearX = car.position.x - cos(car.heading) * 1.5f
            val rearY = car.position.y - sin(car.heading) * 1.5f
            val sideX = -sin(car.heading) * 0.8f
            val sideY = cos(car.heading) * 0.8f
            val wheels = floatArrayOf(rearX + sideX, rearY + sideY) to
                floatArrayOf(rearX - sideX, rearY - sideY)
            val prev = lastRear.put(car.id, wheels)
            if (prev != null && car.driftIntensity > 0.25f && !car.offTrack) {
                skidSegments.addLast(floatArrayOf(
                    prev.first[0], -prev.first[1], wheels.first[0], -wheels.first[1],
                    car.driftIntensity))
                skidSegments.addLast(floatArrayOf(
                    prev.second[0], -prev.second[1], wheels.second[0], -wheels.second[1],
                    car.driftIntensity))
                while (skidSegments.size > 700) skidSegments.removeFirst()
            }
        }
    }

    private fun drawSkids(env: Env) {
        if (skidSegments.isEmpty()) return
        val b = MeshBuilder()
        for (s in skidSegments) {
            val dx = s[2] - s[0]; val dz = s[3] - s[1]
            val len = max(0.01f, hypot(dx, dz))
            val nx = -dz / len * 0.16f; val nz = dx / len * 0.16f
            b.quad(s[0] - nx, 0.035f, s[1] - nz, s[0] + nx, 0.035f, s[1] + nz,
                s[2] + nx, 0.035f, s[3] + nz, s[2] - nx, 0.035f, s[3] - nz,
                0.03f, 0.03f, 0.03f, 0.55f * s[4])
        }
        val mesh = b.build(0f, 0.9f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawMesh(mesh, IDENTITY, env, 1f, 1f, 1f)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        deleteMesh(mesh)
    }

    // ---------- track construction ----------
    private fun ensureTrack(snap: RaceSnapshot) {
        val key = snap.trackCenterline.hashCode() * 31 +
            snap.roadHalfWidth.hashCode() + snap.surface.ordinal * 7 +
            snap.timeOfDay.ordinal * 13
        if (key == trackKey && trackMeshes.isNotEmpty()) return
        trackKey = key
        for (m in trackMeshes) deleteMesh(m)
        val pts = snap.trackCenterline
        val hw = snap.roadHalfWidth
        val night = snap.timeOfDay == TimeOfDay.NIGHT
        val ground = MeshBuilder()
        val road = MeshBuilder()
        val props = MeshBuilder()       // barriers, curbs, lamps, signs, stands
        val buildings = MeshBuilder()   // procedural city blocks w/ windows
        // Ground plane (big, fog fades the edge)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (p in pts) {
            minX = min(minX, p.x); maxX = max(maxX, p.x)
            minY = min(minY, p.y); maxY = max(maxY, p.y)
        }
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        val ext = max(maxX - minX, maxY - minY) * 1.6f + 500f
        val gCol = when (snap.surface) {
            SurfaceType.DIRT -> floatArrayOf(0.42f, 0.30f, 0.18f)
            SurfaceType.GRAVEL -> floatArrayOf(0.36f, 0.34f, 0.28f)
            SurfaceType.ASPHALT -> floatArrayOf(0.13f, 0.34f, 0.19f)
        }
        ground.quad(cx - ext, -0.08f, -(cy - ext), cx + ext, -0.08f, -(cy - ext),
            cx + ext, -0.08f, -(cy + ext), cx - ext, -0.08f, -(cy + ext),
            gCol[0], gCol[1], gCol[2], 1f, uvScale = ext / 14f)
        // Distant mountain ring
        for (i in 0 until 28) {
            val a0 = i / 28f * PI.toFloat() * 2
            val a1 = (i + 1) / 28f * PI.toFloat() * 2
            val r = ext * 0.82f
            val h0 = 60f + hash01(i * 7) * 110f
            val h1 = 60f + hash01((i + 1) * 7) * 110f
            val shade = 0.16f + hash01(i * 13) * 0.12f
            ground.quad(
                cx + cos(a0) * r, -1f, -(cy + sin(a0) * r),
                cx + cos(a1) * r, -1f, -(cy + sin(a1) * r),
                cx + cos(a1) * r, h1, -(cy + sin(a1) * r),
                cx + cos(a0) * r, h0, -(cy + sin(a0) * r),
                shade * 0.7f, shade, shade * 1.5f, 1f)
        }

        val placements = ArrayList<Prop>()
        val lamps = ArrayList<FloatArray>()
        var distAcc = 0f
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            val dir = (b - a).normalized()
            val n = Vec2(-dir.y, dir.x)
            val segLen = a.distanceTo(b)
            distAcc += segLen
            // Road ribbon (uv.x across, uv.y along for shader markings)
            road.roadQuad(
                a + n * hw, a - n * hw, b - n * hw, b + n * hw,
                distAcc - segLen, distAcc, snap.surface)
            // Curbs red/white
            val curbCol = if ((distAcc / 6f).toInt() % 2 == 0)
                floatArrayOf(0.85f, 0.12f, 0.10f) else floatArrayOf(0.92f, 0.92f, 0.92f)
            for (side in floatArrayOf(1f, -1f)) {
                val inner = hw; val outer = hw + 0.9f
                props.quad(
                    (a + n * inner * side).x, 0.02f, -(a + n * inner * side).y,
                    (a + n * outer * side).x, 0.02f, -(a + n * outer * side).y,
                    (b + n * outer * side).x, 0.02f, -(b + n * outer * side).y,
                    (b + n * inner * side).x, 0.02f, -(b + n * inner * side).y,
                    curbCol[0], curbCol[1], curbCol[2], 1f)
                // Barrier wall with red/white banding
                val bp = hw + 1.6f
                val p0 = a + n * bp * side; val p1 = b + n * bp * side
                val band = if ((distAcc / 9f).toInt() % 2 == 0)
                    floatArrayOf(0.80f, 0.14f, 0.12f) else floatArrayOf(0.88f, 0.88f, 0.90f)
                props.quad(p0.x, 0f, -p0.y, p1.x, 0f, -p1.y,
                    p1.x, 0.55f, -p1.y, p0.x, 0.55f, -p0.y,
                    0.55f, 0.57f, 0.60f, 1f)
                props.quad(p0.x, 0.55f, -p0.y, p1.x, 0.55f, -p1.y,
                    p1.x, 1.0f, -p1.y, p0.x, 1.0f, -p0.y,
                    band[0], band[1], band[2], 1f)
            }
            // Environment dressing every ~22m
            if (i % 3 == 0) {
                for (side in floatArrayOf(1f, -1f)) {
                    val h1 = hash01(i * 31 + if (side > 0) 7 else 13)
                    val off = hw + 9f + h1 * 26f
                    val pos = a + n * off * side
                    val yaw = atan2(dir.x, -dir.y) + if (side > 0) PI.toFloat() else 0f
                    when {
                        h1 < 0.34f -> placements.add(Prop(
                            AssetCatalog.ENV_TREE, pos.x, -pos.y,
                            h1 * 6.28f, 7f + h1 * 9f, 300f))
                        h1 < 0.52f -> {
                            // Procedural building with lit windows
                            val bh = 14f + hash01(i * 17) * 42f
                            val bw = 12f + hash01(i * 19) * 16f
                            buildings.building(pos.x, -pos.y, yaw, bw, bh,
                                night, i * 3 + if (side > 0) 1 else 2)
                        }
                        h1 < 0.62f -> placements.add(Prop(
                            AssetCatalog.ENV_OFFICE, pos.x, -pos.y, yaw,
                            26f + h1 * 22f, 340f))
                        h1 < 0.70f -> placements.add(Prop(
                            AssetCatalog.ENV_NIGHT_CITY, pos.x, -pos.y, yaw,
                            30f + h1 * 26f, 380f))
                        h1 < 0.78f -> placements.add(Prop(
                            when ((i / 3) % 4) {
                                0 -> AssetCatalog.ENV_GAS
                                1 -> AssetCatalog.ENV_POLICE
                                2 -> AssetCatalog.ENV_STOREFRONT
                                else -> AssetCatalog.ENV_SIGNS
                            }, pos.x, -pos.y, yaw, 8f + h1 * 6f, 300f))
                        h1 < 0.88f -> {
                            // Lamp post + glow point
                            val lp = a + n * (hw + 2.6f) * side
                            props.cylinder(lp.x, 0f, -lp.y, 0.09f, 6.2f, 6,
                                0.25f, 0.27f, 0.30f, 1f)
                            val armEnd = a + n * (hw + 0.6f) * side
                            props.box((lp.x + armEnd.x) / 2, 6.15f,
                                -(lp.y + armEnd.y) / 2, 2.2f, 0.12f, 0.12f,
                                atan2(dir.x, -dir.y), 0.25f, 0.27f, 0.30f, 1f)
                            lamps.add(floatArrayOf(armEnd.x, 6.05f, -armEnd.y))
                        }
                        else -> {
                            // Advertising board
                            val bp = a + n * (hw + 4.5f) * side
                            val boardYaw = atan2(dir.x, -dir.y) +
                                if (side > 0) PI.toFloat() else 0f
                            props.box(bp.x, 1.7f, -bp.y, 7f, 2.2f, 0.25f,
                                boardYaw,
                                0.15f + h1 * 0.7f, 0.25f, 0.85f - h1 * 0.5f, 1f)
                            props.cylinder(bp.x, 0f, -bp.y, 0.12f, 1.2f, 6,
                                0.3f, 0.3f, 0.32f, 1f)
                        }
                    }
                }
            }
        }
        // Start gantry + grandstand with crowd near start line
        val s0 = pts[0]; val s1 = pts[1 % pts.size]
        val sDir = (s1 - s0).normalized(); val sN = Vec2(-sDir.y, sDir.x)
        for (side in floatArrayOf(1f, -1f)) {
            val p = s0 + sN * (hw + 2f) * side
            props.cylinder(p.x, 0f, -p.y, 0.35f, 7.5f, 8,
                0.2f, 0.22f, 0.26f, 1f)
        }
        val gYaw = atan2(sDir.x, -sDir.y)
        props.box(s0.x, 7.2f, -s0.y, (hw + 2f) * 2, 1.6f, 0.6f,
            gYaw + PI.toFloat() / 2, 0.08f, 0.10f, 0.16f, 1f)
        props.box(s0.x, 7.2f, -s0.y, (hw + 2f) * 2, 0.5f, 0.66f,
            gYaw + PI.toFloat() / 2, 0.95f, 0.75f, 0.2f, 1f)
        // Checkered start line
        for (c in 0 until 10) {
            val t0 = -hw + c * (2 * hw / 10f)
            val t1 = -hw + (c + 1) * (2 * hw / 10f)
            val col = if (c % 2 == 0) 0.95f else 0.05f
            val q0 = s0 + sN * t0; val q1 = s0 + sN * t1
            val q2 = q1 + sDir * 2.4f; val q3 = q0 + sDir * 2.4f
            props.quad(q0.x, 0.045f, -q0.y, q1.x, 0.045f, -q1.y,
                q2.x, 0.045f, -q2.y, q3.x, 0.045f, -q3.y,
                col, col, col, 1f)
        }
        // Grandstand: stepped bleachers + crowd dots (vertex colors)
        val standBase = s0 + sN * (hw + 16f)
        for (row in 0 until 6) {
            val p = standBase + sN * (row * 1.6f)
            props.box(p.x, 1f + row * 0.85f, -p.y, 34f, 0.8f, 1.7f,
                gYaw + PI.toFloat() / 2, 0.32f, 0.35f, 0.42f, 1f)
            for (seat in 0 until 26) {
                val along = -16f + seat * 1.28f
                val sp = p + sDir * along
                val hsh = hash01(row * 101 + seat * 7)
                props.box(sp.x, 1.75f + row * 0.85f, -sp.y,
                    0.55f, 0.85f, 0.45f, gYaw,
                    0.25f + hsh * 0.7f, 0.2f + hash01(seat * 3 + row) * 0.65f,
                    0.25f + hash01(seat * 11) * 0.7f, 1f)
            }
        }
        // Tunnel + bridge landmark props on two straights
        val mid = pts[pts.size / 2]
        val midDir = (pts[(pts.size / 2 + 1) % pts.size] - mid).normalized()
        placements.add(Prop(AssetCatalog.ENV_TUNNEL, mid.x, -mid.y,
            atan2(midDir.x, -midDir.y), 11f, 360f))
        val quarter = pts[pts.size / 4]
        val qDir = (pts[(pts.size / 4 + 1) % pts.size] - quarter).normalized()
        val qN = Vec2(-qDir.y, qDir.x)
        val bridgePos = quarter + qN * (hw + 55f)
        placements.add(Prop(AssetCatalog.ENV_BRIDGE, bridgePos.x, -bridgePos.y,
            atan2(qDir.x, -qDir.y), 26f, 520f))
        placements.add(Prop(AssetCatalog.ENV_CITY_LIGHTS,
            cx + ext * 0.3f, -(cy + ext * 0.3f), 0f, 40f, 700f))

        trackMeshes = listOf(
            ground.build(0f, 0.95f),
            road.build(0.05f, 0.55f, roadShader = true),
            props.build(0.25f, 0.6f),
            buildings.build(0.1f, 0.8f, buildingShader = true),
        )
        propPlacements = placements
        lampPositions = lamps
    }

    private fun hash01(n: Int): Float {
        var x = n * 2654435761L
        x = x xor (x shr 13); x *= 1274126177L; x = x xor (x shr 16)
        return ((x and 0xFFFFFF) / 16777216f)
    }

    // ---------- shadow map ----------
    private fun createShadowMap() {
        val fbos = IntArray(1); val texs = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        GLES20.glGenTextures(1, texs, 0)
        shadowFbo = fbos[0]; shadowTex = texs[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, shadowTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_DEPTH_COMPONENT,
            shadowSize, shadowSize, 0, GLES20.GL_DEPTH_COMPONENT,
            GLES20.GL_UNSIGNED_SHORT, null)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,
            GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_TEXTURE_2D, shadowTex, 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) shadowFbo = 0
    }

    private fun renderShadowMap(
        snap: RaceSnapshot, sunDir: FloatArray, player: CarSnapshot?,
    ): FloatArray? {
        if (shadowFbo == 0 || player == null) return null
        val cx = player.position.x; val cz = -player.position.y
        val lightPos = floatArrayOf(
            cx - sunDir[0] * 140f, -sunDir[1] * 140f, cz - sunDir[2] * 140f)
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, lightPos[0], lightPos[1], lightPos[2],
            cx, 0f, cz, 0f, 1f, 0f)
        val proj = FloatArray(16)
        Matrix.orthoM(proj, 0, -75f, 75f, -75f, 75f, 10f, 320f)
        val lightVp = FloatArray(16)
        Matrix.multiplyMM(lightVp, 0, proj, 0, view, 0)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        GLES20.glViewport(0, 0, shadowSize, shadowSize)
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(depthProgram)
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glPolygonOffset(2f, 4f)
        fun depthDraw(mesh: GpuMesh, model: FloatArray) {
            val mvp = FloatArray(16)
            Matrix.multiplyMM(mvp, 0, lightVp, 0, model, 0)
            val loc = GLES20.glGetUniformLocation(depthProgram, "uMvp")
            GLES20.glUniformMatrix4fv(loc, 1, false, mvp, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vbo)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.ibo)
            val aPos = GLES20.glGetAttribLocation(depthProgram, "aPos")
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 48, 0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indexCount,
                GLES20.GL_UNSIGNED_INT, 0)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        }
        for (car in snap.cars) {
            val spec = CarCatalog.byId(car.specId) ?: CarCatalog.STARTER
            val path = AssetCatalog.carAssetFor(car.specId)
            val gm = gpuModel(path) ?: continue
            val scale = spec.lengthMeters / gm.model.length
            val yaw = atan2(cos(car.heading), -sin(car.heading)) +
                AssetCatalog.carYawOffset(path)
            val m = modelMatrix(gm.model, car.position.x, 0.02f,
                -car.position.y, yaw, scale)
            for (mesh in gm.meshes) depthDraw(mesh, m)
        }
        for (p in propPlacements) {
            val dx = p.x - cx; val dz = p.z - cz
            if (dx * dx + dz * dz > 110f * 110f) continue
            val gm = gpuModel(p.asset) ?: continue
            val scale = p.targetHeight / max(0.01f, gm.model.sizeY)
            val m = modelMatrix(gm.model, p.x, 0f, p.z, p.yaw, scale)
            for (mesh in gm.meshes) depthDraw(mesh, m)
        }
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return lightVp
    }

    // ---------- model loading / GPU upload ----------
    private fun gpuModel(path: String): GpuModel? {
        if (modelCache.containsKey(path)) return modelCache[path]
        val model = GlbModelLoader.loadFromAssets(context.assets, path)
        val gpu = model?.let { m ->
            val meshes = m.primitives.map { prim ->
                val verts = FloatArray(prim.indices.size / 3 * 3 * 12)
                // Expand to non-indexed with per-vertex color=white so the
                // same shader serves GLB and procedural geometry. Index
                // buffer becomes sequential.
                var o = 0
                for (idx in prim.indices) {
                    val s = idx * 8
                    verts[o++] = prim.vertices[s]; verts[o++] = prim.vertices[s + 1]
                    verts[o++] = prim.vertices[s + 2]
                    verts[o++] = prim.vertices[s + 3]; verts[o++] = prim.vertices[s + 4]
                    verts[o++] = prim.vertices[s + 5]
                    verts[o++] = prim.vertices[s + 6]; verts[o++] = prim.vertices[s + 7]
                    verts[o++] = 1f; verts[o++] = 1f; verts[o++] = 1f; verts[o++] = 1f
                }
                val seq = IntArray(prim.indices.size) { it }
                val (vbo, ibo) = uploadBuffers(verts, seq)
                val tex = if (prim.textureIndex >= 0)
                    uploadTexture(m.textures[prim.textureIndex]) else 0
                GpuMesh(vbo, ibo, seq.size, prim.baseColor, prim.emissive,
                    prim.metallic, prim.roughness, tex,
                    prim.alphaBlend, prim.doubleSided)
            }
            GpuModel(meshes, m)
        }
        modelCache[path] = gpu
        return gpu
    }

    private fun uploadTexture(bmp: Bitmap?): Int {
        if (bmp == null) return 0
        textureCache[bmp]?.let { return it }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        textureCache[bmp] = ids[0]
        return ids[0]
    }

    private fun uploadBuffers(verts: FloatArray, idx: IntArray): Pair<Int, Int> {
        val ids = IntArray(2)
        GLES20.glGenBuffers(2, ids, 0)
        val vb = ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        vb.put(verts); vb.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.size * 4, vb,
            GLES20.GL_STATIC_DRAW)
        val ib = ByteBuffer.allocateDirect(idx.size * 4)
            .order(ByteOrder.nativeOrder()).asIntBuffer()
        ib.put(idx); ib.position(0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, idx.size * 4, ib,
            GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        return ids[0] to ids[1]
    }

    private fun deleteMesh(mesh: GpuMesh) {
        GLES20.glDeleteBuffers(2, intArrayOf(mesh.vbo, mesh.ibo), 0)
    }

    /** Model matrix: center XZ, ground at minY, yaw, uniform scale, roll/pitch. */
    private fun modelMatrix(
        model: GlbModel, x: Float, y: Float, z: Float, yaw: Float,
        scale: Float, roll: Float = 0f, pitch: Float = 0f,
    ): FloatArray {
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, x, y, z)
        Matrix.rotateM(m, 0, Math.toDegrees(yaw.toDouble()).toFloat(), 0f, 1f, 0f)
        if (roll != 0f)
            Matrix.rotateM(m, 0, Math.toDegrees(roll.toDouble()).toFloat(), 0f, 0f, 1f)
        if (pitch != 0f)
            Matrix.rotateM(m, 0, Math.toDegrees(pitch.toDouble()).toFloat(), 1f, 0f, 0f)
        Matrix.scaleM(m, 0, scale, scale, scale)
        Matrix.translateM(m, 0, -model.centerX, -model.minY, -model.centerZ)
        return m
    }

    private fun paintTint(argb: Int): FloatArray {
        // Gentle tint so textured paint keeps detail.
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return floatArrayOf(0.55f + r * 0.75f, 0.55f + g * 0.75f, 0.55f + b * 0.75f)
    }

    // ---------- procedural geometry builder ----------
    private inner class MeshBuilder {
        val verts = ArrayList<Float>()
        val idx = ArrayList<Int>()
        private var roadMode = false
        private var buildingMode = false

        private fun vert(
            x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float,
            u: Float, v: Float, r: Float, g: Float, b: Float, a: Float,
        ) {
            verts.addAll(listOf(x, y, z, nx, ny, nz, u, v, r, g, b, a))
        }
        fun tri(
            ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            r: Float, g: Float, b: Float, a: Float,
        ) {
            val ux = bx - ax; val uy = by - ay; val uz = bz - az
            val vx = cx - ax; val vy = cy - ay; val vz = cz - az
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz
            var nz = ux * vy - uy * vx
            val il = 1f / max(1e-6f, sqrt(nx * nx + ny * ny + nz * nz))
            nx *= il; ny *= il; nz *= il
            val base = verts.size / 12
            vert(ax, ay, az, nx, ny, nz, 0f, 0f, r, g, b, a)
            vert(bx, by, bz, nx, ny, nz, 1f, 0f, r, g, b, a)
            vert(cx, cy, cz, nx, ny, nz, 0f, 1f, r, g, b, a)
            idx.addAll(listOf(base, base + 1, base + 2))
        }
        fun quad(
            ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float,
            r: Float, g: Float, b: Float, a: Float, uvScale: Float = 1f,
        ) {
            tri(ax, ay, az, bx, by, bz, cx, cy, cz, r, g, b, a)
            tri(ax, ay, az, cx, cy, cz, dx, dy, dz, r, g, b, a)
            // patch uvs for ground tiling
            if (uvScale != 1f) {
                val n = verts.size
                // last 6 verts: set uv from world xz / uvScale
                for (k in 0 until 6) {
                    val o = n - (6 - k) * 12
                    verts[o + 6] = verts[o] / uvScale
                    verts[o + 7] = verts[o + 2] / uvScale
                }
            }
        }
        fun roadQuad(
            a: Vec2, b: Vec2, c: Vec2, d: Vec2,
            dist0: Float, dist1: Float, surface: SurfaceType,
        ) {
            val col = when (surface) {
                SurfaceType.ASPHALT -> floatArrayOf(0.16f, 0.17f, 0.19f)
                SurfaceType.DIRT -> floatArrayOf(0.45f, 0.33f, 0.20f)
                SurfaceType.GRAVEL -> floatArrayOf(0.38f, 0.36f, 0.32f)
            }
            val base = verts.size / 12
            // a(+hw) b(-hw) c(next -hw) d(next +hw); uv.x 0..1 across
            vert(a.x, 0f, -a.y, 0f, 1f, 0f, 0f, dist0, col[0], col[1], col[2], 1f)
            vert(b.x, 0f, -b.y, 0f, 1f, 0f, 1f, dist0, col[0], col[1], col[2], 1f)
            vert(c.x, 0f, -c.y, 0f, 1f, 0f, 1f, dist1, col[0], col[1], col[2], 1f)
            vert(d.x, 0f, -d.y, 0f, 1f, 0f, 0f, dist1, col[0], col[1], col[2], 1f)
            idx.addAll(listOf(base, base + 1, base + 2, base, base + 2, base + 3))
        }
        fun box(
            cx: Float, cy: Float, cz: Float,
            sx: Float, sy: Float, sz: Float, yaw: Float,
            r: Float, g: Float, b: Float, a: Float,
        ) {
            val c = cos(yaw); val s = sin(yaw)
            fun p(x: Float, y: Float, z: Float): FloatArray {
                val lx = x * sx / 2; val lz = z * sz / 2
                return floatArrayOf(cx + lx * c + lz * s, cy + y * sy / 2,
                    cz - lx * s + lz * c)
            }
            val faces = arrayOf(
                // each: 4 corners (x,y,z signs), shade factor
                floatArrayOf(-1f,1f,-1f, 1f,1f,-1f, 1f,1f,1f, -1f,1f,1f, 1f),
                floatArrayOf(-1f,-1f,1f, 1f,-1f,1f, 1f,-1f,-1f, -1f,-1f,-1f, 0.5f),
                floatArrayOf(-1f,-1f,1f, -1f,1f,1f, 1f,1f,1f, 1f,-1f,1f, 0.85f),
                floatArrayOf(1f,-1f,-1f, 1f,1f,-1f, -1f,1f,-1f, -1f,-1f,-1f, 0.7f),
                floatArrayOf(1f,-1f,1f, 1f,1f,1f, 1f,1f,-1f, 1f,-1f,-1f, 0.78f),
                floatArrayOf(-1f,-1f,-1f, -1f,1f,-1f, -1f,1f,1f, -1f,-1f,1f, 0.62f),
            )
            for (f in faces) {
                val shade = f[12]
                val p0 = p(f[0], f[1], f[2]); val p1 = p(f[3], f[4], f[5])
                val p2 = p(f[6], f[7], f[8]); val p3 = p(f[9], f[10], f[11])
                quad(p0[0], p0[1], p0[2], p1[0], p1[1], p1[2],
                    p2[0], p2[1], p2[2], p3[0], p3[1], p3[2],
                    r * shade, g * shade, b * shade, a)
            }
        }
        fun cylinder(
            cx: Float, cy: Float, cz: Float, radius: Float, height: Float,
            seg: Int, r: Float, g: Float, b: Float, a: Float,
        ) {
            for (i in 0 until seg) {
                val a0 = i / seg.toFloat() * PI.toFloat() * 2
                val a1 = (i + 1) / seg.toFloat() * PI.toFloat() * 2
                val shade = 0.75f + 0.25f * cos(a0)
                quad(
                    cx + cos(a0) * radius, cy, cz + sin(a0) * radius,
                    cx + cos(a1) * radius, cy, cz + sin(a1) * radius,
                    cx + cos(a1) * radius, cy + height, cz + sin(a1) * radius,
                    cx + cos(a0) * radius, cy + height, cz + sin(a0) * radius,
                    r * shade, g * shade, b * shade, a)
                tri(cx, cy + height, cz,
                    cx + cos(a0) * radius, cy + height, cz + sin(a0) * radius,
                    cx + cos(a1) * radius, cy + height, cz + sin(a1) * radius,
                    r, g, b, a)
            }
        }
        fun building(
            cx: Float, cz: Float, yaw: Float, w: Float, h: Float,
            night: Boolean, seed: Int,
        ) {
            val tone = 0.16f + hash01(seed * 7) * 0.22f
            val warm = hash01(seed * 11) * 0.08f
            // Box with window-grid uv on sides: encode via uv in shader
            // (buildingMode flag switches fragment to window pattern).
            val depth = w * 0.8f
            val c = cos(yaw); val s = sin(yaw)
            fun p(x: Float, y: Float, z: Float): FloatArray {
                val lx = x * w / 2; val lz = z * depth / 2
                return floatArrayOf(cx + lx * c + lz * s, y,
                    cz - lx * s + lz * c)
            }
            val sides = arrayOf(
                floatArrayOf(-1f,0f,1f, 1f,0f,1f, 1f,1f,1f, -1f,1f,1f),
                floatArrayOf(1f,0f,-1f, -1f,0f,-1f, -1f,1f,-1f, 1f,1f,-1f),
                floatArrayOf(1f,0f,1f, 1f,0f,-1f, 1f,1f,-1f, 1f,1f,1f),
                floatArrayOf(-1f,0f,-1f, -1f,0f,1f, -1f,1f,1f, -1f,1f,-1f),
            )
            for (f in sides) {
                val base = verts.size / 12
                val corners = (0 until 4).map { k ->
                    p(f[k * 3], f[k * 3 + 1] * h, f[k * 3 + 2])
                }
                val uvs = arrayOf(
                    floatArrayOf(0f, 0f), floatArrayOf(w / 3f, 0f),
                    floatArrayOf(w / 3f, h / 3.2f), floatArrayOf(0f, h / 3.2f))
                // normal from first tri
                val ux = corners[1][0] - corners[0][0]
                val uy = corners[1][1] - corners[0][1]
                val uz = corners[1][2] - corners[0][2]
                val vx = corners[3][0] - corners[0][0]
                val vy = corners[3][1] - corners[0][1]
                val vz = corners[3][2] - corners[0][2]
                var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz
                var nz = ux * vy - uy * vx
                val il = 1f / max(1e-6f, sqrt(nx * nx + ny * ny + nz * nz))
                nx *= il; ny *= il; nz *= il
                for (k in 0 until 4) {
                    vert(corners[k][0], corners[k][1], corners[k][2],
                        nx, ny, nz, uvs[k][0], uvs[k][1],
                        tone + warm, tone, tone + 0.06f, 1f)
                }
                idx.addAll(listOf(base, base + 1, base + 2, base, base + 2, base + 3))
            }
            // roof
            val r0 = p(-1f, h, -1f); val r1 = p(1f, h, -1f)
            val r2 = p(1f, h, 1f); val r3 = p(-1f, h, 1f)
            quad(r0[0], r0[1], r0[2], r1[0], r1[1], r1[2],
                r2[0], r2[1], r2[2], r3[0], r3[1], r3[2],
                tone * 0.7f, tone * 0.7f, tone * 0.8f, 1f)
        }
        fun build(
            metallic: Float, roughness: Float, emissive: Float = 0f,
            roadShader: Boolean = false, buildingShader: Boolean = false,
        ): GpuMesh {
            val v = verts.toFloatArray()
            val idxArr = idx.toIntArray()
            val (vbo, ibo) = uploadBuffers(v, idxArr)
            // Encode shader mode in metallic sign conventions:
            // road = metallic -1, building = metallic -2 (shader branches).
            val met = when {
                roadShader -> -1f
                buildingShader -> -2f
                else -> metallic
            }
            return GpuMesh(vbo, ibo, idxArr.size,
                floatArrayOf(1f, 1f, 1f, 1f),
                floatArrayOf(emissive, emissive, emissive),
                met, roughness, 0, false, false)
        }
    }

    private fun buildProgram(vert: String, frag: String): Int {
        fun shader(type: Int, src: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, src)
            GLES20.glCompileShader(id)
            return id
        }
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, vert))
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, frag))
        GLES20.glLinkProgram(prog)
        return prog
    }

    companion object {
        private val IDENTITY = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        private val AI_TINTS = arrayOf(
            floatArrayOf(0.75f, 0.85f, 1.25f), floatArrayOf(1.25f, 1.05f, 0.55f),
            floatArrayOf(0.6f, 1.2f, 0.75f), floatArrayOf(1.1f, 0.7f, 1.25f),
            floatArrayOf(1.2f, 1.2f, 1.2f), floatArrayOf(0.65f, 0.75f, 0.9f),
        )

        private const val VERT = """
            attribute vec3 aPos; attribute vec3 aNormal;
            attribute vec2 aUv; attribute vec4 aColor;
            uniform mat4 uMvp; uniform mat4 uModel; uniform mat4 uLightMvp;
            varying vec3 vWorld; varying vec3 vNormal;
            varying vec2 vUv; varying vec4 vColor; varying vec4 vLightPos;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorld = wp.xyz;
                vNormal = normalize(mat3(uModel) * aNormal);
                vUv = aUv; vColor = aColor;
                vLightPos = uLightMvp * vec4(aPos, 1.0);
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """
        private const val FRAG = """
            precision mediump float;
            varying vec3 vWorld; varying vec3 vNormal;
            varying vec2 vUv; varying vec4 vColor; varying vec4 vLightPos;
            uniform vec3 uEye; uniform vec3 uSunDir; uniform vec3 uSunColor;
            uniform vec3 uAmbient; uniform vec3 uFogColor;
            uniform vec3 uSkyTop; uniform vec3 uSkyBottom;
            uniform float uFogDensity; uniform float uWetness;
            uniform float uNight; uniform float uTime;
            uniform vec4 uBaseColor; uniform vec3 uEmissive;
            uniform float uMetallic; uniform float uRoughness;
            uniform float uReflect; uniform float uHasTex;
            uniform sampler2D uTex;
            uniform float uShadowOn; uniform sampler2D uShadowMap;
            float hash(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }
            float shadowFactor() {
                if (uShadowOn < 0.5) return 1.0;
                vec3 proj = vLightPos.xyz / vLightPos.w;
                proj = proj * 0.5 + 0.5;
                if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 ||
                    proj.y > 1.0 || proj.z > 1.0) return 1.0;
                float bias = 0.0018;
                float shadow = 0.0;
                float texel = 1.0 / 1024.0;
                for (int x = -1; x <= 1; x++)
                for (int y = -1; y <= 1; y++) {
                    float depth = texture2D(uShadowMap,
                        proj.xy + vec2(float(x), float(y)) * texel).r;
                    shadow += (proj.z - bias > depth) ? 0.0 : 1.0;
                }
                return shadow / 9.0;
            }
            void main() {
                vec3 albedo = uBaseColor.rgb * vColor.rgb;
                float alpha = uBaseColor.a * vColor.a;
                if (uHasTex > 0.5) {
                    vec4 tex = texture2D(uTex, vUv);
                    albedo *= tex.rgb;
                    alpha *= tex.a;
                }
                vec3 N = normalize(vNormal);
                if (!gl_FrontFacing) N = -N;
                vec3 V = normalize(uEye - vWorld);
                float rough = uRoughness;
                float metal = max(uMetallic, 0.0);
                float wetRoad = 0.0;
                float roadStreak = 1.0;
                // Procedural road markings (uMetallic == -1)
                if (uMetallic < -0.5 && uMetallic > -1.5) {
                    float across = vUv.x;
                    float along = vUv.y;
                    float noise = hash(floor(vec2(across * 90.0, along * 2.2)));
                    albedo *= 0.88 + noise * 0.24;
                    float edge = smoothstep(0.012, 0.02, across) *
                        smoothstep(0.988, 0.98, across);
                    float edgeLine = 1.0 - edge;
                    albedo = mix(albedo, vec3(0.92), edgeLine * 0.9);
                    float dash = step(0.55, fract(along / 9.0));
                    float center = smoothstep(0.012, 0.004, abs(across - 0.5));
                    albedo = mix(albedo, vec3(0.95, 0.85, 0.3),
                        center * dash * 0.85);
                    float lane = smoothstep(0.006, 0.002,
                        min(abs(across - 0.25), abs(across - 0.75)));
                    albedo = mix(albedo, vec3(0.85), lane * dash * 0.5);
                    rough = mix(rough, 0.12, uWetness);
                    albedo *= 1.0 - uWetness * 0.38;
                    wetRoad = uWetness;
                    // Anisotropic breakup: fine across the road, stretched
                    // along it, so the wet sheen smears into streaks
                    // instead of a flat mirror sheet.
                    float sFine = hash(vec2(floor(across * 160.0),
                        floor(along * 0.9)));
                    float sWide = hash(vec2(floor(across * 48.0) + 31.0,
                        floor(along * 0.35)));
                    roadStreak = 0.40 + 0.60 * sFine * (0.55 + 0.45 * sWide);
                }
                // Procedural building windows (uMetallic == -2)
                vec3 windowGlow = vec3(0.0);
                if (uMetallic < -1.5) {
                    vec2 cell = floor(vUv);
                    vec2 f = fract(vUv);
                    float win = step(0.22, f.x) * step(f.x, 0.78) *
                        step(0.25, f.y) * step(f.y, 0.80);
                    float lit = step(0.45, hash(cell));
                    vec3 glass = mix(vec3(0.10, 0.14, 0.20),
                        vec3(1.0, 0.78, 0.45), lit * uNight);
                    albedo = mix(albedo, glass, win * 0.92);
                    windowGlow = vec3(1.0, 0.72, 0.38) * win * lit * uNight * 0.85;
                    rough = mix(rough, 0.25, win);
                }
                vec3 L = normalize(-uSunDir);
                float ndl = max(dot(N, L), 0.0);
                float shadow = shadowFactor();
                vec3 diffuse = albedo * (uAmbient + uSunColor * ndl * shadow);
                // Specular (Blinn) + fresnel sky reflection
                vec3 H = normalize(L + V);
                float specPow = mix(90.0, 8.0, rough);
                float spec = pow(max(dot(N, H), 0.0), specPow) *
                    mix(0.25, 1.0, metal) * shadow;
                vec3 R = reflect(-V, N);
                float fres = pow(1.0 - max(dot(N, V), 0.0), 3.0);
                vec3 skyRef = mix(uSkyBottom, uSkyTop,
                    clamp(R.y * 0.5 + 0.5, 0.0, 1.0));
                float sunGlint = pow(max(dot(R, L), 0.0), 180.0) * 1.6;
                vec3 reflection = (skyRef * fres * mix(0.35, 1.0, metal) +
                    uSunColor * sunGlint) * uReflect *
                    (1.0 - rough * 0.75);
                // Wet road mirror sheen: strong at grazing angles (the
                // far road mirrors the sky), a hint up close, broken
                // into streaks; sun/moon glints smear the same way.
                // Geometry streaks from lamps/cars layer on top.
                if (wetRoad > 0.001) {
                    float graze = pow(1.0 - max(dot(N, V), 0.0), 2.0);
                    reflection += skyRef * wetRoad *
                        (0.16 + 0.90 * graze) * roadStreak;
                    reflection += uSunColor *
                        pow(max(dot(R, L), 0.0), 60.0) *
                        wetRoad * roadStreak * 0.9;
                }
                vec3 color = diffuse + uSunColor * spec + reflection +
                    uEmissive + windowGlow;
                float dist = length(uEye - vWorld);
                float fog = 1.0 - exp(-uFogDensity * dist);
                color = mix(color, uFogColor, clamp(fog, 0.0, 1.0));
                gl_FragColor = vec4(color, alpha);
            }
        """
        private const val SKY_VERT = """
            attribute vec3 aPos;
            uniform mat4 uMvp; uniform mat4 uModel;
            varying vec3 vDir;
            void main() {
                vDir = aPos;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """
        private const val SKY_FRAG = """
            precision mediump float;
            varying vec3 vDir;
            uniform vec3 uTop; uniform vec3 uBottom;
            uniform vec3 uSunDir; uniform vec3 uSunColor;
            uniform float uNight; uniform float uTime;
            uniform vec3 uCloudColor;
            uniform float uCloudCover; uniform float uCloudDetail;
            float hash(vec3 p) {
                return fract(sin(dot(p, vec3(12.9898, 78.233, 37.719))) *
                    43758.5453);
            }
            float hash2(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) *
                    43758.5453);
            }
            float noise2(vec2 p) {
                vec2 i = floor(p); vec2 f = fract(p);
                vec2 u = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash2(i), hash2(i + vec2(1.0, 0.0)), u.x),
                    mix(hash2(i + vec2(0.0, 1.0)),
                        hash2(i + vec2(1.0, 1.0)), u.x), u.y);
            }
            void main() {
                vec3 d = normalize(vDir);
                float t = clamp(d.y * 0.5 + 0.5, 0.0, 1.0);
                vec3 col = mix(uBottom, uTop, pow(t, 0.75));
                vec3 L = normalize(-uSunDir);
                float sunAmt = max(dot(d, L), 0.0);
                col += uSunColor * (pow(sunAmt, 350.0) * 2.2 +
                    pow(sunAmt, 18.0) * 0.35);
                if (uNight > 0.5 && d.y > 0.02) {
                    vec3 cell = floor(d * 220.0);
                    float star = step(0.997, hash(cell));
                    col += vec3(star) * (0.55 + 0.45 *
                        sin(uTime * 2.0 + hash(cell + 1.0) * 40.0));
                    float moon = smoothstep(0.9993, 0.9997, sunAmt);
                    col += vec3(0.9, 0.93, 1.0) * moon * 1.4;
                }
                // Drifting procedural clouds (GRAPHICS.md): value-noise
                // fbm on a ground-plane projection of the view ray, so
                // clouds stretch toward the horizon like a real deck.
                // Drawn over sun/stars/moon, so overcast hides them.
                if (d.y > 0.01 && uCloudCover > 0.01) {
                    vec2 uv = d.xz / (d.y + 0.22) * 1.35;
                    uv += vec2(uTime * 0.008, uTime * 0.003);
                    float n = 0.55 * noise2(uv) +
                        0.30 * noise2(uv * 2.13 + vec2(5.2, 1.3));
                    if (uCloudDetail > 0.5) {
                        n += 0.15 * noise2(uv * 4.7 + vec2(9.1, 3.7));
                    } else {
                        n /= 0.85;
                    }
                    float thresh = 1.0 - uCloudCover * 0.78;
                    float cloud = smoothstep(thresh, thresh + 0.30, n);
                    cloud *= smoothstep(0.01, 0.20, d.y) * 0.88;
                    // Denser cores darker, thin edges lit; silver
                    // lining toward the sun (warm at sunset for free).
                    vec3 cloudCol = uCloudColor *
                        mix(1.06, 0.80, smoothstep(thresh, 1.0, n));
                    cloudCol += uSunColor * pow(sunAmt, 6.0) * 0.22 *
                        (1.0 - uNight * 0.7);
                    col = mix(col, cloudCol, cloud);
                }
                gl_FragColor = vec4(col, 1.0);
            }
        """
        private const val POINT_VERT = """
            attribute vec3 aPos; attribute vec4 aColor; attribute float aSize;
            uniform mat4 uMvp;
            varying vec4 vColor;
            void main() {
                vColor = aColor;
                vec4 mv = uMvp * vec4(aPos, 1.0);
                gl_Position = mv;
                gl_PointSize = aSize * 14.0 / max(1.0, mv.w);
            }
        """
        private const val POINT_FRAG = """
            precision mediump float;
            varying vec4 vColor;
            uniform float uSoft;
            void main() {
                vec2 c = gl_PointCoord - 0.5;
                float d = length(c) * 2.0;
                float a = vColor.a;
                if (uSoft > 1.5) { /* plain triangles: alpha as authored */ }
                else if (uSoft > 0.5) a *= smoothstep(1.0, 0.15, d);
                else if (d > 1.0) discard;
                gl_FragColor = vec4(vColor.rgb, a);
            }
        """
        private const val DEPTH_VERT = """
            attribute vec3 aPos;
            uniform mat4 uMvp;
            void main() { gl_Position = uMvp * vec4(aPos, 1.0); }
        """
        private const val DEPTH_FRAG = """
            precision mediump float;
            void main() { gl_FragColor = vec4(1.0); }
        """
    }
}
