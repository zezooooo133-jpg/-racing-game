package com.abdo.racing.render

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.Matrix
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Full GLB model for the OpenGL renderer: node transforms applied,
 * per-primitive interleaved vertices (position, normal, uv), PBR-ish
 * material factors and decoded base-color textures. The older flat
 * [GlbMesh] path stays for the Canvas fallback.
 */
class GlbPrimitive(
    /** Interleaved: x,y,z, nx,ny,nz, u,v per vertex. */
    val vertices: FloatArray,
    val indices: IntArray,
    val baseColor: FloatArray,      // rgba linear-ish factors
    val emissive: FloatArray,       // rgb
    val metallic: Float,
    val roughness: Float,
    val textureIndex: Int,          // -1 = untextured
    val alphaBlend: Boolean,
    val doubleSided: Boolean,
)

class GlbModel(
    val primitives: List<GlbPrimitive>,
    val textures: List<Bitmap?>,
    val sourceName: String,
) {
    val minX: Float; val maxX: Float; val minY: Float; val maxY: Float
    val minZ: Float; val maxZ: Float
    val triangleCount: Int
    init {
        var a = Float.MAX_VALUE; var b = -Float.MAX_VALUE
        var c = Float.MAX_VALUE; var d = -Float.MAX_VALUE
        var e = Float.MAX_VALUE; var f = -Float.MAX_VALUE
        var tris = 0
        for (p in primitives) {
            tris += p.indices.size / 3
            var i = 0
            while (i < p.vertices.size) {
                a = min(a, p.vertices[i]); b = max(b, p.vertices[i])
                c = min(c, p.vertices[i + 1]); d = max(d, p.vertices[i + 1])
                e = min(e, p.vertices[i + 2]); f = max(f, p.vertices[i + 2])
                i += 8
            }
        }
        minX = a; maxX = b; minY = c; maxY = d; minZ = e; maxZ = f
        triangleCount = tris
    }
    val sizeX get() = maxX - minX
    val sizeY get() = maxY - minY
    val sizeZ get() = maxZ - minZ
    /** Longest horizontal extent — car length axis before orientation fix. */
    val length get() = max(sizeX, sizeZ).coerceAtLeast(0.001f)
    val centerX get() = (minX + maxX) / 2f
    val centerZ get() = (minZ + maxZ) / 2f
    /** True when the model's long axis is X (needs 90° yaw to face +Z). */
    val longAxisIsX get() = sizeX > sizeZ
}

object GlbModelLoader {
    private val cache = HashMap<String, GlbModel?>()

    fun loadFromAssets(assets: AssetManager, path: String): GlbModel? {
        synchronized(cache) {
            if (cache.containsKey(path)) return cache[path]
            val model = try {
                assets.open(path).use { parse(it.readBytes(), path) }
            } catch (e: Exception) { null }
            cache[path] = model
            return model
        }
    }

    fun parse(bytes: ByteArray, name: String): GlbModel? {
        if (bytes.size < 20) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.int != 0x46546C67) return null
        buf.int; buf.int
        var json: JSONObject? = null
        var bin: ByteBuffer? = null
        var binStart = 0
        while (buf.remaining() >= 8) {
            val chunkLen = buf.int; val chunkType = buf.int
            if (chunkLen < 0 || chunkLen > buf.remaining()) break
            val start = buf.position()
            when (chunkType) {
                0x4E4F534A -> json = JSONObject(String(bytes, start, chunkLen, Charsets.UTF_8))
                0x004E4942 -> {
                    binStart = start
                    bin = ByteBuffer.wrap(bytes, start, chunkLen).order(ByteOrder.LITTLE_ENDIAN)
                }
            }
            buf.position(start + chunkLen)
        }
        val root = json ?: return null
        val binBuf = bin ?: return null
        val accessors = root.optJSONArray("accessors") ?: return null
        val bufferViews = root.optJSONArray("bufferViews") ?: return null
        val materials = root.optJSONArray("materials")
        val texturesJson = root.optJSONArray("textures")
        val imagesJson = root.optJSONArray("images")

        fun floats(index: Int): FloatArray {
            val acc = accessors.getJSONObject(index)
            val view = bufferViews.getJSONObject(acc.getInt("bufferView"))
            val offset = binStart + view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val count = acc.getInt("count")
            val comps = when (acc.getString("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> 1
            }
            val stride = view.optInt("byteStride", comps * 4)
            val normalized = acc.optBoolean("normalized", false)
            val compType = acc.getInt("componentType")
            val out = FloatArray(count * comps)
            for (i in 0 until count) for (k in 0 until comps) {
                val p = offset + i * stride + k * when (compType) {
                    5126 -> 4; 5123, 5122 -> 2; else -> 1
                }
                out[i * comps + k] = when (compType) {
                    5126 -> binBuf.getFloat(p)
                    5123 -> (binBuf.getShort(p).toInt() and 0xFFFF) /
                        if (normalized) 65535f else 1f
                    5121 -> (binBuf.get(p).toInt() and 0xFF) /
                        if (normalized) 255f else 1f
                    5122 -> binBuf.getShort(p).toFloat() /
                        if (normalized) 32767f else 1f
                    5120 -> binBuf.get(p).toFloat() /
                        if (normalized) 127f else 1f
                    else -> 0f
                }
            }
            return out
        }
        fun indices(index: Int): IntArray {
            val acc = accessors.getJSONObject(index)
            val view = bufferViews.getJSONObject(acc.getInt("bufferView"))
            val offset = binStart + view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val count = acc.getInt("count")
            val type = acc.getInt("componentType")
            return IntArray(count) { i ->
                when (type) {
                    5121 -> binBuf.get(offset + i).toInt() and 0xFF
                    5123 -> binBuf.getShort(offset + i * 2).toInt() and 0xFFFF
                    5125 -> binBuf.getInt(offset + i * 4)
                    else -> 0
                }
            }
        }

        // Decode embedded images once (capped: optimizer already shrinks).
        val bitmaps = ArrayList<Bitmap?>()
        if (imagesJson != null) for (i in 0 until imagesJson.length()) {
            val img = imagesJson.getJSONObject(i)
            val bmp = try {
                if (img.has("bufferView")) {
                    val view = bufferViews.getJSONObject(img.getInt("bufferView"))
                    val off = binStart + view.optInt("byteOffset", 0)
                    val len = view.getInt("byteLength")
                    BitmapFactory.decodeByteArray(bytes, off, len)
                } else null
            } catch (e: Exception) { null }
            bitmaps.add(bmp)
        }
        fun textureBitmapIndex(texIndex: Int): Int {
            if (texturesJson == null || texIndex < 0 ||
                texIndex >= texturesJson.length()) return -1
            val src = texturesJson.getJSONObject(texIndex).optInt("source", -1)
            return if (src in bitmaps.indices && bitmaps[src] != null) src else -1
        }

        data class Mat(
            val base: FloatArray, val emissive: FloatArray,
            val metallic: Float, val roughness: Float,
            val tex: Int, val blend: Boolean, val doubleSided: Boolean,
        )
        fun material(index: Int): Mat {
            val def = Mat(floatArrayOf(0.72f, 0.74f, 0.78f, 1f),
                floatArrayOf(0f, 0f, 0f), 0.1f, 0.7f, -1, false, false)
            if (materials == null || index < 0 || index >= materials.length()) return def
            val m = materials.getJSONObject(index)
            val pbr = m.optJSONObject("pbrMetallicRoughness")
            val baseArr = pbr?.optJSONArray("baseColorFactor")
            val base = FloatArray(4) { k ->
                baseArr?.optDouble(k, if (k == 3) 1.0 else 0.72)?.toFloat()
                    ?: def.base[k]
            }
            val emArr = m.optJSONArray("emissiveFactor")
            val emissive = FloatArray(3) { k -> emArr?.optDouble(k, 0.0)?.toFloat() ?: 0f }
            val texObj = pbr?.optJSONObject("baseColorTexture")
            return Mat(
                base, emissive,
                pbr?.optDouble("metallicFactor", 0.1)?.toFloat() ?: 0.1f,
                pbr?.optDouble("roughnessFactor", 0.7)?.toFloat() ?: 0.7f,
                textureBitmapIndex(texObj?.optInt("index", -1) ?: -1),
                m.optString("alphaMode", "OPAQUE") == "BLEND",
                m.optBoolean("doubleSided", false),
            )
        }

        val meshes = root.optJSONArray("meshes") ?: return null
        val nodes = root.optJSONArray("nodes")
        val primitives = ArrayList<GlbPrimitive>()

        fun addMesh(meshIndex: Int, world: FloatArray) {
            if (meshIndex < 0 || meshIndex >= meshes.length()) return
            val prims = meshes.getJSONObject(meshIndex).optJSONArray("primitives") ?: return
            // Normal matrix = inverse-transpose upper 3x3 (approx via adjugate).
            val nm = normalMatrix(world)
            for (p in 0 until prims.length()) {
                val prim = prims.getJSONObject(p)
                if (prim.optInt("mode", 4) != 4) continue
                val attrs = prim.getJSONObject("attributes")
                if (!attrs.has("POSITION")) continue
                val pos = floats(attrs.getInt("POSITION"))
                val count = pos.size / 3
                val nor = if (attrs.has("NORMAL")) floats(attrs.getInt("NORMAL")) else null
                val uv = if (attrs.has("TEXCOORD_0")) floats(attrs.getInt("TEXCOORD_0")) else null
                val mat = material(prim.optInt("material", -1))
                val verts = FloatArray(count * 8)
                val tmp = FloatArray(4)
                for (i in 0 until count) {
                    tmp[0] = pos[i * 3]; tmp[1] = pos[i * 3 + 1]
                    tmp[2] = pos[i * 3 + 2]; tmp[3] = 1f
                    val o = i * 8
                    verts[o] = world[0] * tmp[0] + world[4] * tmp[1] +
                        world[8] * tmp[2] + world[12]
                    verts[o + 1] = world[1] * tmp[0] + world[5] * tmp[1] +
                        world[9] * tmp[2] + world[13]
                    verts[o + 2] = world[2] * tmp[0] + world[6] * tmp[1] +
                        world[10] * tmp[2] + world[14]
                    var nx = nor?.getOrElse(i * 3) { 0f } ?: 0f
                    var ny = nor?.getOrElse(i * 3 + 1) { 1f } ?: 1f
                    var nz = nor?.getOrElse(i * 3 + 2) { 0f } ?: 0f
                    val tx = nm[0] * nx + nm[3] * ny + nm[6] * nz
                    val ty = nm[1] * nx + nm[4] * ny + nm[7] * nz
                    val tz = nm[2] * nx + nm[5] * ny + nm[8] * nz
                    val il = 1f / max(1e-6f,
                        kotlin.math.sqrt(tx * tx + ty * ty + tz * tz))
                    verts[o + 3] = tx * il; verts[o + 4] = ty * il
                    verts[o + 5] = tz * il
                    verts[o + 6] = uv?.getOrElse(i * 2) { 0f } ?: 0f
                    verts[o + 7] = uv?.getOrElse(i * 2 + 1) { 0f } ?: 0f
                }
                val idx = if (prim.has("indices")) indices(prim.getInt("indices"))
                          else IntArray(count) { it }
                primitives.add(GlbPrimitive(verts, idx, mat.base, mat.emissive,
                    mat.metallic, mat.roughness, mat.tex, mat.blend,
                    mat.doubleSided))
            }
        }

        fun nodeMatrix(node: JSONObject): FloatArray {
            val m = FloatArray(16)
            val matArr = node.optJSONArray("matrix")
            if (matArr != null && matArr.length() == 16) {
                for (i in 0 until 16) m[i] = matArr.optDouble(i, 0.0).toFloat()
                return m
            }
            Matrix.setIdentityM(m, 0)
            val t = node.optJSONArray("translation")
            if (t != null) Matrix.translateM(m, 0,
                t.optDouble(0, 0.0).toFloat(), t.optDouble(1, 0.0).toFloat(),
                t.optDouble(2, 0.0).toFloat())
            val r = node.optJSONArray("rotation")
            if (r != null) {
                val q = FloatArray(16)
                quatToMatrix(q,
                    r.optDouble(0, 0.0).toFloat(), r.optDouble(1, 0.0).toFloat(),
                    r.optDouble(2, 0.0).toFloat(), r.optDouble(3, 1.0).toFloat())
                val out = FloatArray(16)
                Matrix.multiplyMM(out, 0, m, 0, q, 0)
                System.arraycopy(out, 0, m, 0, 16)
            }
            val s = node.optJSONArray("scale")
            if (s != null) Matrix.scaleM(m, 0,
                s.optDouble(0, 1.0).toFloat(), s.optDouble(1, 1.0).toFloat(),
                s.optDouble(2, 1.0).toFloat())
            return m
        }

        fun walk(nodeIndex: Int, parent: FloatArray) {
            if (nodes == null || nodeIndex < 0 || nodeIndex >= nodes.length()) return
            val node = nodes.getJSONObject(nodeIndex)
            val world = FloatArray(16)
            Matrix.multiplyMM(world, 0, parent, 0, nodeMatrix(node), 0)
            if (node.has("mesh")) addMesh(node.getInt("mesh"), world)
            val children = node.optJSONArray("children")
            if (children != null) for (i in 0 until children.length())
                walk(children.getInt(i), world)
        }

        val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        val scenes = root.optJSONArray("scenes")
        val sceneIndex = root.optInt("scene", 0)
        val roots: JSONArray? = if (scenes != null && sceneIndex < scenes.length())
            scenes.getJSONObject(sceneIndex).optJSONArray("nodes") else null
        if (roots != null && nodes != null) {
            for (i in 0 until roots.length()) walk(roots.getInt(i), identity)
        } else {
            for (m in 0 until meshes.length()) addMesh(m, identity)
        }
        if (primitives.isEmpty()) return null
        return GlbModel(primitives, bitmaps, name)
    }

    private fun quatToMatrix(m: FloatArray, x: Float, y: Float, z: Float, w: Float) {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        m[0] = 1 - 2 * (yy + zz); m[1] = 2 * (xy + wz); m[2] = 2 * (xz - wy); m[3] = 0f
        m[4] = 2 * (xy - wz); m[5] = 1 - 2 * (xx + zz); m[6] = 2 * (yz + wx); m[7] = 0f
        m[8] = 2 * (xz + wy); m[9] = 2 * (yz - wx); m[10] = 1 - 2 * (xx + yy); m[11] = 0f
        m[12] = 0f; m[13] = 0f; m[14] = 0f; m[15] = 1f
    }

    /** Inverse-transpose of upper 3x3, column-major 3x3. */
    private fun normalMatrix(m: FloatArray): FloatArray {
        val a = m[0]; val b = m[4]; val c = m[8]
        val d = m[1]; val e = m[5]; val f = m[9]
        val g = m[2]; val h = m[6]; val i = m[10]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-12f)
            return floatArrayOf(a, d, g, b, e, h, c, f, i)
        val id = 1f / det
        // adjugate = inverse-transpose * det; direction only, scale cancels.
        return floatArrayOf(
            (e * i - f * h) * id, (c * h - b * i) * id, (b * f - c * e) * id,
            (f * g - d * i) * id, (a * i - c * g) * id, (c * d - a * f) * id,
            (d * h - e * g) * id, (b * g - a * h) * id, (a * e - b * d) * id,
        )
    }
}
