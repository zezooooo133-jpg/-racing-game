package com.abdo.racing.app.data

import com.abdo.racing.app.core.Language
import com.abdo.racing.app.core.SpeedUnit
import com.abdo.racing.engine.CareerProgress
import com.abdo.racing.engine.GraphicsSettings
import com.abdo.racing.engine.PlayerStats
import com.abdo.racing.engine.UpgradeType
import com.abdo.racing.engine.ReflectionMode
import com.abdo.racing.engine.RenderQuality
import com.abdo.racing.engine.Weather
import org.json.JSONObject

/** Player money and standing. */
data class Profile(
    val coins: Int = 900,
    val totalXp: Int = 0,
    val races: Int = 0,
    val wins: Int = 0,
)

/** What the player owns and how far each car is upgraded. */
data class Garage(
    val ownedCarIds: Set<String> = setOf(CarMetaCatalog.starterId),
    val upgrades: Map<String, CarUpgrades> = emptyMap(),
    val selectedCarId: String = CarMetaCatalog.starterId,
    val unlockedTrackIds: Set<String> = setOf("city_loop"),
)

data class SettingsState(
    val language: Language = Language.AR,
    val speedUnit: SpeedUnit = SpeedUnit.KPH,
    /** The engine's own graphics contract, stored whole so new fields the
     *  renderer adds survive a save round-trip untouched. */
    val graphics: GraphicsSettings = GraphicsSettings(),
    val haptics: Boolean = true,
    val reducedMotion: Boolean = false,
    /** Race weather: a separate axis from the mode, exactly as RaceConfig has it. */
    val weather: Weather = Weather.CLEAR,
    val masterVolume: Float = 0.8f,
    val effectsVolume: Float = 0.9f,
    val muted: Boolean = false,
)

/** Best results, keyed "trackId:modeKey". */
data class Records(
    val bestLapMs: Map<String, Long> = emptyMap(),
    val bestRaceMs: Map<String, Long> = emptyMap(),
) {
    fun key(trackId: String, mode: GameModeId) = "$trackId:${mode.key}"
}

data class SaveData(
    val schemaVersion: Int = SaveSchema.VERSION,
    val profile: Profile = Profile(),
    val garage: Garage = Garage(),
    val settings: SettingsState = SettingsState(),
    val records: Records = Records(),
    /**
     * The engine's own lifetime stats. The wallet stays in [profile] because
     * the engine's model deliberately has no wallet ("ui/ owns the wallet"),
     * so the save is our envelope with his state embedded, not a replacement.
     */
    val stats: PlayerStats = PlayerStats(),
    /** Career progress per championship id; empty until a cup is started. */
    val career: Map<String, CareerProgress> = emptyMap(),
    val achievements: Set<String> = emptySet(),
    /** Recorded ghost laps, key "trackId:modeKey" -> [GhostStore] payload. */
    val ghostLaps: Map<String, String> = emptyMap(),
    /** Local date (yyyy-MM-dd) of the daily challenge already raced. The
     *  engine never reads a clock, so the day lives in the save. */
    val dailyDay: String = "",
)

/**
 * Ghost laps are thousands of floats, which do not belong raw in JSON. The
 * payload is a one-character version tag plus base64 of the sample triples, so
 * the format can change without a save migration.
 */
object GhostStore {

    fun encode(samples: FloatArray): String {
        val bytes = ByteArray(samples.size * 4)
        var o = 0
        samples.forEach { f ->
            val bits = f.toRawBits()
            bytes[o++] = (bits ushr 24).toByte()
            bytes[o++] = (bits ushr 16).toByte()
            bytes[o++] = (bits ushr 8).toByte()
            bytes[o++] = bits.toByte()
        }
        return "1:" + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    fun decode(payload: String): FloatArray? {
        if (payload.substringBefore(':', "") != "1") return null
        val bytes = runCatching {
            android.util.Base64.decode(payload.substringAfter(':'), android.util.Base64.NO_WRAP)
        }.getOrNull() ?: return null
        if (bytes.size % 4 != 0) return null
        return FloatArray(bytes.size / 4) { i ->
            val o = i * 4
            Float.fromBits(
                ((bytes[o].toInt() and 0xFF) shl 24) or ((bytes[o + 1].toInt() and 0xFF) shl 16) or
                    ((bytes[o + 2].toInt() and 0xFF) shl 8) or (bytes[o + 3].toInt() and 0xFF),
            )
        }
    }
}

/**
 * Versioned save format.
 *
 * Rules that keep old saves alive:
 *  - every read uses opt* with a default, never get*
 *  - [VERSION] goes up only when a migration step is added below
 *  - a migration only ever adds or renames; it never drops player progress
 *
 * Adding a field in v2 looks like:
 *   if (v == 1) { obj.put("achievements", JSONArray()); v = 2 }
 */
object SaveSchema {

    const val VERSION = 5

    private const val K_VERSION = "schemaVersion"
    private const val K_PROFILE = "profile"
    private const val K_GARAGE = "garage"
    private const val K_SETTINGS = "settings"
    private const val K_RECORDS = "records"
    private const val K_STATS = "stats"
    private const val K_CAREER = "career"
    private const val K_ACHIEVEMENTS = "achievements"
    private const val K_GHOSTS = "ghosts"
    private const val K_DAILY = "dailyDay"

    fun encode(data: SaveData): String {
        val root = JSONObject()
        root.put(K_VERSION, VERSION)

        root.put(K_PROFILE, JSONObject().apply {
            put("coins", data.profile.coins)
            put("totalXp", data.profile.totalXp)
            put("races", data.profile.races)
            put("wins", data.profile.wins)
        })

        root.put(K_GARAGE, JSONObject().apply {
            put("owned", data.garage.ownedCarIds.joinToString(","))
            put("selected", data.garage.selectedCarId)
            put("tracks", data.garage.unlockedTrackIds.joinToString(","))
            put("upgrades", JSONObject().apply {
                data.garage.upgrades.forEach { (carId, u) ->
                    put(carId, JSONObject().apply {
                        // Keyed by the engine's part names, so a part added to
                        // UpgradeType lands in the file without a migration.
                        UpgradeType.entries.forEach { t -> put(t.name.lowercase(), u.of(t)) }
                    })
                }
            })
        })

        root.put(K_SETTINGS, JSONObject().apply {
            put("language", data.settings.language.name)
            put("speedUnit", data.settings.speedUnit.name)
            put("haptics", data.settings.haptics)
            put("reducedMotion", data.settings.reducedMotion)
            put("weather", data.settings.weather.name)
            put("masterVolume", data.settings.masterVolume.toDouble())
            put("effectsVolume", data.settings.effectsVolume.toDouble())
            put("muted", data.settings.muted)
            put("graphics", JSONObject().apply {
                val g = data.settings.graphics
                put("quality", g.quality.name)
                put("renderScale", g.renderScale.toDouble())
                put("internalRenderHeight", g.internalRenderHeight)
                put("shadows", g.shadows)
                put("maxShadowCasters", g.maxShadowCasters)
                put("particles", g.particles)
                put("reflectionMode", g.reflectionMode.name)
                put("simplePbr", g.simplePbr)
                put("postEffects", g.postEffects)
                put("targetFps", g.targetFps)
            })
        })

        root.put(K_RECORDS, JSONObject().apply {
            put("bestLap", JSONObject().apply {
                data.records.bestLapMs.forEach { (k, v) -> put(k, v) }
            })
            put("bestRace", JSONObject().apply {
                data.records.bestRaceMs.forEach { (k, v) -> put(k, v) }
            })
        })

        root.put(K_STATS, data.stats.encode())

        root.put(K_CAREER, JSONObject().apply {
            data.career.forEach { (id, p) ->
                put(id, JSONObject().apply {
                    put("nextRound", p.nextRound)
                    put("points", p.points)
                    put("wins", p.wins)
                    put("podiums", p.podiums)
                })
            }
        })

        root.put(K_ACHIEVEMENTS, org.json.JSONArray().apply {
            data.achievements.forEach { put(it) }
        })

        root.put(K_GHOSTS, JSONObject().apply {
            data.ghostLaps.forEach { (k, v) -> put(k, v) }
        })

        root.put(K_DAILY, data.dailyDay)

        return root.toString()
    }

    fun decode(json: String): SaveData {
        val root = JSONObject(json)
        migrate(root)

        val profileObj = root.optJSONObject(K_PROFILE) ?: JSONObject()
        val profile = Profile(
            coins = profileObj.optInt("coins", 900).coerceAtLeast(0),
            totalXp = profileObj.optInt("totalXp", 0).coerceAtLeast(0),
            races = profileObj.optInt("races", 0).coerceAtLeast(0),
            wins = profileObj.optInt("wins", 0).coerceAtLeast(0),
        )

        val garageObj = root.optJSONObject(K_GARAGE) ?: JSONObject()
        // An id we do not recognise is kept, never dropped: if a catalogue
        // later gains it back the player still owns the car.
        val owned = garageObj.optString("owned", CarMetaCatalog.starterId)
            .split(",").filter { it.isNotBlank() }
            .toMutableSet()
        if (owned.isEmpty()) owned += CarMetaCatalog.starterId

        val upgrades = mutableMapOf<String, CarUpgrades>()
        garageObj.optJSONObject("upgrades")?.let { up ->
            up.keys().forEach { carId ->
                val o = up.optJSONObject(carId) ?: return@forEach
                val levels = mutableMapOf<UpgradeType, Int>()
                UpgradeType.entries.forEach { t ->
                    val v = o.optInt(t.name.lowercase(), 0)
                    if (v > 0) levels[t] = v.coerceIn(0, MAX_UPGRADE_LEVEL)
                }
                if (levels.isNotEmpty()) upgrades[carId] = CarUpgrades(levels)
            }
        }

        val selected = garageObj.optString("selected", CarMetaCatalog.starterId)
            .takeIf { owned.contains(it) } ?: owned.first()

        val tracks = garageObj.optString("tracks", "city_loop")
            .split(",").filter { it.isNotBlank() }.toMutableSet()
        if (tracks.isEmpty()) tracks += "city_loop"

        val garage = Garage(
            ownedCarIds = owned,
            upgrades = upgrades,
            selectedCarId = selected,
            unlockedTrackIds = tracks,
        )

        val s = root.optJSONObject(K_SETTINGS) ?: JSONObject()
        val g = s.optJSONObject("graphics") ?: JSONObject()
        val defaults = GraphicsSettings()
        val graphics = GraphicsSettings(
            quality = runCatching { RenderQuality.valueOf(g.optString("quality", defaults.quality.name)) }
                .getOrDefault(defaults.quality),
            renderScale = g.optDouble("renderScale", defaults.renderScale.toDouble()).toFloat()
                .coerceIn(0.35f, 1f),
            internalRenderHeight = g.optInt("internalRenderHeight", defaults.internalRenderHeight)
                .coerceIn(360, 1440),
            shadows = g.optBoolean("shadows", defaults.shadows),
            maxShadowCasters = g.optInt("maxShadowCasters", defaults.maxShadowCasters).coerceIn(0, 4),
            particles = g.optBoolean("particles", defaults.particles),
            reflectionMode = runCatching {
                ReflectionMode.valueOf(g.optString("reflectionMode", defaults.reflectionMode.name))
            }.getOrDefault(defaults.reflectionMode),
            simplePbr = g.optBoolean("simplePbr", defaults.simplePbr),
            postEffects = g.optBoolean("postEffects", defaults.postEffects),
            targetFps = g.optInt("targetFps", defaults.targetFps).coerceIn(30, 144),
        )
        val settings = SettingsState(
            language = runCatching { Language.valueOf(s.optString("language", "AR")) }.getOrDefault(Language.AR),
            speedUnit = runCatching { SpeedUnit.valueOf(s.optString("speedUnit", "KPH")) }.getOrDefault(SpeedUnit.KPH),
            graphics = graphics,
            haptics = s.optBoolean("haptics", true),
            reducedMotion = s.optBoolean("reducedMotion", false),
            weather = runCatching { Weather.valueOf(s.optString("weather", "CLEAR")) }
                .getOrDefault(Weather.CLEAR),
            masterVolume = s.optDouble("masterVolume", 0.8).toFloat().coerceIn(0f, 1f),
            effectsVolume = s.optDouble("effectsVolume", 0.9).toFloat().coerceIn(0f, 1f),
            muted = s.optBoolean("muted", false),
        )

        val r = root.optJSONObject(K_RECORDS) ?: JSONObject()
        fun readMap(obj: JSONObject?): Map<String, Long> {
            if (obj == null) return emptyMap()
            val out = mutableMapOf<String, Long>()
            obj.keys().forEach { k ->
                val v = obj.optLong(k, 0L)
                if (v > 0L) out[k] = v
            }
            return out
        }
        val records = Records(
            bestLapMs = readMap(r.optJSONObject("bestLap")),
            bestRaceMs = readMap(r.optJSONObject("bestRace")),
        )

        // The engine's stats are authoritative when present; an older payload
        // that has none is lifted from our profile so nothing is lost.
        val stats = PlayerStats.decode(root.optString(K_STATS, ""))
            ?: PlayerStats(
                races = profile.races,
                wins = profile.wins,
                xp = profile.totalXp.toLong(),
            )

        val career = mutableMapOf<String, CareerProgress>()
        root.optJSONObject(K_CAREER)?.let { c ->
            c.keys().forEach { id ->
                val o = c.optJSONObject(id) ?: return@forEach
                career[id] = CareerProgress(
                    championshipId = id,
                    nextRound = o.optInt("nextRound", 0).coerceAtLeast(0),
                    points = o.optInt("points", 0).coerceAtLeast(0),
                    wins = o.optInt("wins", 0).coerceAtLeast(0),
                    podiums = o.optInt("podiums", 0).coerceAtLeast(0),
                )
            }
        }

        val achievements = mutableSetOf<String>()
        root.optJSONArray(K_ACHIEVEMENTS)?.let { a ->
            for (i in 0 until a.length()) {
                a.optString(i).takeIf { it.isNotBlank() }?.let(achievements::add)
            }
        }

        val ghosts = mutableMapOf<String, String>()
        root.optJSONObject(K_GHOSTS)?.let { g ->
            g.keys().forEach { k ->
                val v = g.optString(k, "")
                if (v.isNotBlank()) ghosts[k] = v
            }
        }

        return SaveData(
            VERSION, profile, garage, settings, records, stats, career, achievements, ghosts,
            dailyDay = root.optString(K_DAILY, ""),
        )
    }

    /** Bring any older payload up to [VERSION]. One `when` branch per version
     *  step; a payload already at VERSION passes straight through. */
    private fun migrate(root: JSONObject) {
        var version = root.optInt(K_VERSION, 1).coerceAtLeast(1)
        if (version > VERSION) {
            // Save from a newer build: keep it rather than wipe it.
            version = VERSION
        }
        while (version < VERSION) {
            when (version) {
                // 1 -> 2 example, kept as the pattern for the next change:
                // 1 -> {
                //     root.put("achievements", JSONArray())
                //     version = 2
                // }
                1 -> {
                    // v2 added settings.weather. Old saves get the default,
                    // which is what decode() already does for a missing key.
                    version = 2
                }
                2 -> {
                    // v3 added the audio levels; same rule, missing keys default.
                    version = 3
                }
                3 -> {
                    // v4 embeds the engine's PlayerStats/CareerProgress and the
                    // achievement set. A v3 payload has none of them, so decode
                    // lifts the counters out of profile; nothing to rewrite here.
                    version = 4
                }
                4 -> {
                    // v5 added the daily-challenge day. A missing key reads as
                    // "never played", which is the right answer for an old save.
                    version = 5
                }
                else -> version = VERSION
            }
        }
        root.put(K_VERSION, VERSION)
    }
}
