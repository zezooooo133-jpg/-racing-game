package com.abdo.racing.render

import android.content.res.AssetManager
import org.json.JSONObject
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** One flat-shaded triangle in model space (Y up), color from glTF material. */
class GlbTriangle(val ax: Float, val ay: Float, val az: Float,
                  val bx: Float, val by: Float, val bz: Float,
                  val cx: Float, val cy: Float, val cz: Float,
                  val color: Int, val emissive: Boolean)

class GlbMesh(val triangles: List<GlbTriangle>, val sourceName: String) {
    val minX: Float; val maxX: Float; val minY: Float; val maxY: Float; val minZ: Float; val maxZ: Float
    init {
        var a = Float.MAX_VALUE; var b = -Float.MAX_VALUE
        var c = Float.MAX_VALUE; var d = -Float.MAX_VALUE
        var e = Float.MAX_VALUE; var f = -Float.MAX_VALUE
        for (t in triangles) {
            a = min(a, min(t.ax, min(t.bx, t.cx))); b = max(b, max(t.ax, max(t.bx, t.cx)))
            c = min(c, min(t.ay, min(t.by, t.cy))); d = max(d, max(t.ay, max(t.by, t.cy)))
            e = min(e, min(t.az, min(t.bz, t.cz))); f = max(f, max(t.az, max(t.bz, t.cz)))
        }
        minX = a; maxX = b; minY = c; maxY = d; minZ = e; maxZ = f
    }
    val centerX get() = (minX + maxX) / 2f
    val centerZ get() = (minZ + maxZ) / 2f
    val length get() = max(maxX - minX, maxZ - minZ).coerceAtLeast(0.001f)

    /** Vertex-clustering LOD: merge triangles whose centroid falls in same cell. */
    fun lod(maxTriangles: Int): GlbMesh {
        if (triangles.size <= maxTriangles) return this
        var cell = length / 24f
        var result = triangles
        while (result.size > maxTriangles && cell < length) {
            val seen = HashMap<Long, GlbTriangle>()
            for (t in result) {
                val gx = ((t.ax + t.bx + t.cx) / 3f / cell).toInt()
                val gy = ((t.ay + t.by + t.cy) / 3f / cell).toInt()
                val gz = ((t.az + t.bz + t.cz) / 3f / cell).toInt()
                val key = (gx.toLong() shl 42) xor (gy.toLong() shl 21) xor gz.toLong()
                if (!seen.containsKey(key)) seen[key] = t
            }
            result = seen.values.toList(); cell *= 1.6f
        }
        return GlbMesh(result, "$sourceName/lod${result.size}")
    }
}

/**
 * Minimal GLB (binary glTF 2.0) loader: positions + indices + material base
 * color/emissive. Textures are intentionally not decoded here — see
 * docs/ASSETS.md texture-compression plan (ETC2/WebP, capped dimensions);
 * flat material color + lighting carries the look on Mali-G57 MC2.
 */
object GlbLoader {
    private val cache = HashMap<String, GlbMesh?>()

    fun loadFromAssets(assets: AssetManager, path: String): GlbMesh? {
        if (cache.containsKey(path)) return cache[path]
        val mesh = try {
            assets.open(path).use { parse(it, path) }
        } catch (e: Exception) { null }
        cache[path] = mesh
        return mesh
    }

    fun parse(input: InputStream, name: String): GlbMesh? {
        val bytes = input.readBytes()
        if (bytes.size < 20) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.int != 0x46546C67) return null // "glTF"
        buf.int // version
        buf.int // length
        var json: JSONObject? = null
        var bin: ByteBuffer? = null
        while (buf.remaining() >= 8) {
            val chunkLen = buf.int; val chunkType = buf.int
            if (chunkLen < 0 || chunkLen > buf.remaining()) break
            val start = buf.position()
            when (chunkType) {
                0x4E4F534A -> json = JSONObject(String(bytes, start, chunkLen, Charsets.UTF_8)) // JSON
                0x004E4942 -> { // BIN\0
                    val slice = bytes.copyOfRange(start, start + chunkLen)
                    bin = ByteBuffer.wrap(slice).order(ByteOrder.LITTLE_ENDIAN)
                }
            }
            buf.position(start + chunkLen)
        }
        val root = json ?: return null
        val binBuf = bin ?: return null
        val accessors = root.optJSONArray("accessors") ?: return null
        val bufferViews = root.optJSONArray("bufferViews") ?: return null
        val materials = root.optJSONArray("materials")

        fun accessorFloats(index: Int): FloatArray {
            val acc = accessors.getJSONObject(index)
            val view = bufferViews.getJSONObject(acc.getInt("bufferView"))
            val offset = view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val count = acc.getInt("count")
            val comps = when (acc.getString("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> 1
            }
            val stride = view.optInt("byteStride", comps * 4)
            val out = FloatArray(count * comps)
            for (i in 0 until count) for (k in 0 until comps) {
                out[i * comps + k] = binBuf.getFloat(offset + i * stride + k * 4)
            }
            return out
        }
        fun accessorIndices(index: Int): IntArray {
            val acc = accessors.getJSONObject(index)
            val view = bufferViews.getJSONObject(acc.getInt("bufferView"))
            val offset = view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val count = acc.getInt("count")
            val type = acc.getInt("componentType")
            val out = IntArray(count)
            for (i in 0 until count) {
                out[i] = when (type) {
                    5121 -> binBuf.get(offset + i).toInt() and 0xFF
                    5123 -> binBuf.getShort(offset + i * 2).toInt() and 0xFFFF
                    5125 -> binBuf.getInt(offset + i * 4)
                    else -> 0
                }
            }
            return out
        }
        fun materialColor(index: Int): Pair<Int, Boolean> {
            if (materials == null || index < 0 || index >= materials.length())
                return 0xFFB0B8C4.toInt() to false
            val mat = materials.getJSONObject(index)
            val pbr = mat.optJSONObject("pbrMetallicRoughness")
            val base = pbr?.optJSONArray("baseColorFactor")
            val emissive = mat.optJSONArray("emissiveFactor")
            val isEmissive = emissive != null &&
                (emissive.optDouble(0, 0.0) + emissive.optDouble(1, 0.0) + emissive.optDouble(2, 0.0)) > 0.05
            val arr = if (isEmissive) emissive else base
            if (arr == null) return 0xFFB0B8C4.toInt() to isEmissive
            val r = (arr.optDouble(0, 0.7) * 255).toInt().coerceIn(0, 255)
            val g = (arr.optDouble(1, 0.72) * 255).toInt().coerceIn(0, 255)
            val b = (arr.optDouble(2, 0.77) * 255).toInt().coerceIn(0, 255)
            return (0xFF shl 24 or (r shl 16) or (g shl 8) or b) to isEmissive
        }

        val triangles = ArrayList<GlbTriangle>()
        val meshes = root.optJSONArray("meshes") ?: return null
        for (m in 0 until meshes.length()) {
            val prims = meshes.getJSONObject(m).optJSONArray("primitives") ?: continue
            for (p in 0 until prims.length()) {
                val prim = prims.getJSONObject(p)
                if (prim.optInt("mode", 4) != 4) continue
                val attrs = prim.getJSONObject("attributes")
                if (!attrs.has("POSITION")) continue
                val pos = accessorFloats(attrs.getInt("POSITION"))
                val (color, emissive) = materialColor(prim.optInt("material", -1))
                val idx = if (prim.has("indices")) accessorIndices(prim.getInt("indices"))
                          else IntArray(pos.size / 3) { it }
                var i = 0
                while (i + 2 < idx.size) {
                    val a = idx[i] * 3; val b = idx[i + 1] * 3; val c = idx[i + 2] * 3
                    if (c + 2 < pos.size) {
                        triangles.add(GlbTriangle(
                            pos[a], pos[a + 1], pos[a + 2],
                            pos[b], pos[b + 1], pos[b + 2],
                            pos[c], pos[c + 1], pos[c + 2], color, emissive))
                    }
                    i += 3
                }
            }
        }
        if (triangles.isEmpty()) return null
        return GlbMesh(triangles, name)
    }
}

/** Asset catalog: which GLB serves which role, with per-tier triangle budgets. */
object AssetCatalog {
    const val MODELS_DIR = "models"
    // Light cars for racing (see assets/MANIFEST.md for measured triangles).
    val RACE_CARS = listOf(
        "$MODELS_DIR/sports_car.glb",          // 4,289 tris
        "$MODELS_DIR/sports_car_lowpoly.glb",  // 5,042
        "$MODELS_DIR/sedan.glb",               // 6,346
        "$MODELS_DIR/audi_r8.glb",             // 33,062 — player/high tier only
    )
    const val GARAGE_HERO = "$MODELS_DIR/porsche_911.glb" // 652k — garage LOD only, never race
    const val ENV_TREE = "$MODELS_DIR/tree.glb"
    const val ENV_CITY_LIGHTS = "$MODELS_DIR/city_lights.glb"
    const val ENV_TUNNEL = "$MODELS_DIR/tunnel.glb"
    const val ENV_GAS = "$MODELS_DIR/gas_station.glb"
    const val ENV_POLICE = "$MODELS_DIR/police_station.glb"
    const val ENV_STOREFRONT = "$MODELS_DIR/storefront.glb"
    const val ENV_NIGHT_CITY = "$MODELS_DIR/night_city.glb"
    const val ENV_OFFICE = "$MODELS_DIR/office_building.glb"
    const val ENV_SIGNS = "$MODELS_DIR/road_signs.glb"
    const val ENV_BRIDGE = "$MODELS_DIR/bridge.glb"
    const val ENV_CITY_ROADS = "$MODELS_DIR/city_roads.glb"
    val ENVIRONMENT = listOf(
        ENV_CITY_ROADS, ENV_CITY_LIGHTS, ENV_TUNNEL, ENV_TREE,
        ENV_GAS, ENV_POLICE, ENV_STOREFRONT, ENV_NIGHT_CITY,
        ENV_OFFICE, ENV_SIGNS, ENV_BRIDGE,
    )

    /**
     * Every garage catalog car mapped to a real GLB model. Extracted
     * vehicles-pack cars fill the classes the hero models do not cover;
     * see assets/OPTIMIZED.md for provenance and triangle counts.
     */
    fun carAssetFor(specId: String): String = when (specId) {
        "starter" -> "$MODELS_DIR/hatchback.glb"
        "hatch" -> "$MODELS_DIR/sedan_pack.glb"
        "sedan" -> "$MODELS_DIR/sedan.glb"
        "sport" -> "$MODELS_DIR/sports_car.glb"
        "drift" -> "$MODELS_DIR/muscle_2.glb"
        "muscle" -> "$MODELS_DIR/phoenix.glb"
        "classic" -> "$MODELS_DIR/muscle.glb"
        "rally" -> "$MODELS_DIR/pickup.glb"
        "gt" -> "$MODELS_DIR/sports_car_lowpoly.glb"
        "drift_pro" -> "$MODELS_DIR/roadster.glb"
        "supercar" -> "$MODELS_DIR/audi_r8.glb"
        "hyper" -> "$MODELS_DIR/porsche_911.glb"
        else -> "$MODELS_DIR/sports_car.glb"
    }

    /**
     * Per-model forward-axis correction (radians added to heading yaw).
     * Models whose nose points -Z after centering get PI; long-axis-X
     * models get PI/2. Verified against asset bounds in OPTIMIZED.md;
     * device check by Abdo is the final word.
     */
    fun carYawOffset(assetPath: String): Float = when {
        assetPath.endsWith("audi_r8.glb") -> Math.PI.toFloat()
        assetPath.endsWith("phoenix.glb") -> Math.PI.toFloat()
        else -> 0f
    }
    /** Triangle budget per quality tier name (LOW/MEDIUM/HIGH/AUTO). */
    fun carTriangleBudget(qualityName: String, isPlayer: Boolean): Int = when (qualityName) {
        "LOW" -> 3_000
        "HIGH" -> if (isPlayer) 33_000 else 8_000
        else -> if (isPlayer) 12_000 else 6_000 // MEDIUM/AUTO: 60fps target
    }
    fun garageTriangleBudget(qualityName: String): Int =
        if (qualityName == "HIGH") 60_000 else 25_000
}
