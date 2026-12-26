package com.abdo.racing.engine

/**
 * Unified local save + garage customization + daily reward. Pure Kotlin,
 * no JSON dependency: ui/ stores [SaveGame.encode] output in one file /
 * DataStore key and restores with [SaveGame.decode]; a malformed or
 * future-version string decodes to null so ui/ can keep the old file as a
 * backup instead of wiping progress. Ids are stable save keys.
 *
 * Every purchase returns the updated save or null (not enough coins /
 * already owned / max level) and never lets the wallet go negative, so
 * screens cannot invent their own economy rules.
 */

/** Cosmetic slots from the roadmap; render/ reads the chosen ids. */
enum class CustomSlot { PAINT, WHEELS, SPOILER, DECAL, NEON }

data class CustomOption(
    val id: String,
    val slot: CustomSlot,
    val displayName: String,
    /** ARGB color for PAINT/NEON; 0 for shape-only options. */
    val argb: Long = 0L,
    val priceCoins: Int = 0,
)

object CustomCatalog {
    val ALL: List<CustomOption> = listOf(
        CustomOption("paint_red", CustomSlot.PAINT, "أحمر ناري", 0xFFD32F2F),
        CustomOption("paint_blue", CustomSlot.PAINT, "أزرق ليلي", 0xFF1565C0, 300),
        CustomOption("paint_gold", CustomSlot.PAINT, "ذهبي ملكي", 0xFFFFB300, 1200),
        CustomOption("paint_black", CustomSlot.PAINT, "أسود مطفي", 0xFF212121, 600),
        CustomOption("paint_green", CustomSlot.PAINT, "أخضر زمردي", 0xFF00897B, 600),
        CustomOption("paint_purple", CustomSlot.PAINT, "بنفسجي نيون", 0xFF8E24AA, 900),
        CustomOption("wheels_stock", CustomSlot.WHEELS, "جنوط أساسية"),
        CustomOption("wheels_sport", CustomSlot.WHEELS, "جنوط رياضية", priceCoins = 800),
        CustomOption("wheels_chrome", CustomSlot.WHEELS, "جنوط كروم", priceCoins = 2000),
        CustomOption("spoiler_none", CustomSlot.SPOILER, "بدون سبويلر"),
        CustomOption("spoiler_gt", CustomSlot.SPOILER, "سبويلر GT", priceCoins = 1000),
        CustomOption("spoiler_carbon", CustomSlot.SPOILER, "سبويلر كربون", priceCoins = 2500),
        CustomOption("decal_none", CustomSlot.DECAL, "بدون ملصقات"),
        CustomOption("decal_stripes", CustomSlot.DECAL, "خطوط سباق", priceCoins = 500),
        CustomOption("decal_flames", CustomSlot.DECAL, "لهب", priceCoins = 900),
        CustomOption("neon_off", CustomSlot.NEON, "بدون نيون"),
        CustomOption("neon_cyan", CustomSlot.NEON, "نيون سماوي", 0xFF00E5FF, 700),
        CustomOption("neon_magenta", CustomSlot.NEON, "نيون وردي", 0xFFFF00E5, 700),
    )
    fun byId(id: String): CustomOption? = ALL.firstOrNull { it.id == id }
    fun forSlot(slot: CustomSlot): List<CustomOption> = ALL.filter { it.slot == slot }
    /** Free default equipped on a fresh car, per slot. */
    fun defaultFor(slot: CustomSlot): CustomOption =
        ALL.first { it.slot == slot && it.priceCoins == 0 }
}

/**
 * The cosmetics actually fitted to one car, ready for render/: one
 * catalog id per slot. This is what [RaceConfig.playerCustomization]
 * carries into a race and what GarageCarView previews, so a bought
 * paint/neon/spoiler/decal/wheel option is visible where the player
 * paid for it instead of only existing in the save file. Unknown or
 * wrong-slot ids fall back to the free default via [normalized], so
 * ui/ can hand over raw ids safely.
 */
data class CarCustomization(
    val paintId: String = "paint_red",
    val wheelsId: String = "wheels_stock",
    val spoilerId: String = "spoiler_none",
    val decalId: String = "decal_none",
    val neonId: String = "neon_off",
) {
    fun option(slot: CustomSlot): CustomOption {
        val id = when (slot) {
            CustomSlot.PAINT -> paintId
            CustomSlot.WHEELS -> wheelsId
            CustomSlot.SPOILER -> spoilerId
            CustomSlot.DECAL -> decalId
            CustomSlot.NEON -> neonId
        }
        return CustomCatalog.byId(id)?.takeIf { it.slot == slot }
            ?: CustomCatalog.defaultFor(slot)
    }

    /** ARGB body paint render/ tints the model with. */
    val paintArgb: Long get() = option(CustomSlot.PAINT).argb

    /** ARGB underglow colour; 0 = neon off. */
    val neonArgb: Long get() = option(CustomSlot.NEON).argb

    fun normalized(): CarCustomization = CarCustomization(
        paintId = option(CustomSlot.PAINT).id,
        wheelsId = option(CustomSlot.WHEELS).id,
        spoilerId = option(CustomSlot.SPOILER).id,
        decalId = option(CustomSlot.DECAL).id,
        neonId = option(CustomSlot.NEON).id,
    )

    companion object { val DEFAULT = CarCustomization() }
}

/** Per-car garage state: upgrade levels + equipped cosmetics (option ids). */
data class CarGarageState(
    val upgrades: Map<UpgradeType, Int> = emptyMap(),
    val equipped: Map<CustomSlot, String> = emptyMap(),
) {
    fun equippedOption(slot: CustomSlot): CustomOption =
        equipped[slot]?.let { CustomCatalog.byId(it) } ?: CustomCatalog.defaultFor(slot)

    /** Fitted cosmetics as one render-ready value (defaults filled in). */
    fun customization(): CarCustomization = CarCustomization(
        paintId = equippedOption(CustomSlot.PAINT).id,
        wheelsId = equippedOption(CustomSlot.WHEELS).id,
        spoilerId = equippedOption(CustomSlot.SPOILER).id,
        decalId = equippedOption(CustomSlot.DECAL).id,
        neonId = equippedOption(CustomSlot.NEON).id,
    )
}

/**
 * Player choices that must survive between sessions, stored inside
 * [SaveGame] so ui/ has exactly one file to keep: difficulty, driving
 * assists, camera view, the last free-race mode/track (the "race
 * again" button), and music/sfx/haptics for the settings screen.
 * Graphics quality stays [SaveGame.quality] beside it.
 *
 * Values are clamped by [normalized] (volumes and steering assist
 * 0..1, unknown track falls back to the city loop, CAREER /
 * DAILY_CHALLENGE fall back to QUICK_RACE because those modes build
 * their config from Career / DailyChallenge, not from last-race).
 * Encode/decode and [SaveGame.lastRaceConfig] normalize first, so a
 * settings screen can hand over raw slider values safely.
 */
data class PlayerSettings(
    val difficulty: Difficulty = Difficulty.NORMAL,
    val assists: DrivingAssists = DrivingAssists.OFF,
    val cameraMode: CameraMode = CameraMode.CHASE,
    val lastMode: RaceMode = RaceMode.QUICK_RACE,
    val lastTrackId: String = TrackCatalog.CITY_LOOP.id,
    /** 0..1 music volume for ui/ audio. */
    val musicVolume: Float = 0.7f,
    /** 0..1 effects volume for ui/ audio. */
    val sfxVolume: Float = 0.9f,
    val haptics: Boolean = true,
) {
    fun normalized(): PlayerSettings = copy(
        assists = assists.copy(
            steeringAssist = assists.steeringAssist
                .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f),
        lastMode = when (lastMode) {
            RaceMode.CAREER, RaceMode.DAILY_CHALLENGE -> RaceMode.QUICK_RACE
            else -> lastMode
        },
        lastTrackId = TrackCatalog.byId(lastTrackId)?.id
            ?: TrackCatalog.CITY_LOOP.id,
        musicVolume = musicVolume.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f) ?: DEFAULT.musicVolume,
        sfxVolume = sfxVolume.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f) ?: DEFAULT.sfxVolume,
    )

    companion object { val DEFAULT = PlayerSettings() }
}

data class SaveGame(
    val coins: Long = 0L,
    val ownedCarIds: Set<String> = setOf(CarCatalog.STARTER.id),
    val selectedCarId: String = CarCatalog.STARTER.id,
    val garage: Map<String, CarGarageState> = emptyMap(),
    /** Cosmetic option ids bought once, equippable on any owned car. */
    val ownedCustomIds: Set<String> =
        CustomCatalog.ALL.filter { it.priceCoins == 0 }.map { it.id }.toSet(),
    val stats: PlayerStats = PlayerStats(),
    val unlockedAchievementIds: Set<String> = emptySet(),
    val careerProgress: Map<String, CareerProgress> = emptyMap(),
    val completedChampionshipIds: Set<String> = emptySet(),
    /** Best lap per track id, ms (TIME_TRIAL / HUD records). */
    val bestLapMsByTrack: Map<String, Long> = emptyMap(),
    /** Epoch day of last daily-reward claim; -1 = never. */
    val lastDailyClaimDay: Long = -1L,
    val dailyStreak: Int = 0,
    val quality: RenderQuality = RenderQuality.AUTO,
    /** Difficulty/assists/camera/last race/audio choices; old saves
     *  without the settings line decode with [PlayerSettings.DEFAULT]. */
    val settings: PlayerSettings = PlayerSettings.DEFAULT,
    /** Token of the last race folded in by [finishRace]; "" = none.
     *  Persisted so a results screen that re-runs (recomposition,
     *  process death, back-and-return) can never credit a race twice. */
    val lastSettledRaceId: String = "",
) {
    /**
     * The free race the player last set up, ready to hand to
     * [RaceEngine.create]: selected car with its garage upgrades,
     * last mode/track (track defaults for weather, surface, laps and
     * time of day), saved difficulty and assists. ui/ applies
     * [PlayerSettings.cameraMode] via `engine.setCameraMode` and
     * [quality] via `GraphicsSettings.preset`. Career rounds and the
     * daily challenge keep their own config builders.
     */
    fun lastRaceConfig(): RaceConfig {
        val s = settings.normalized()
        val track = TrackCatalog.byId(s.lastTrackId) ?: TrackCatalog.CITY_LOOP
        return RaceConfig(
            mode = s.lastMode,
            track = track,
            playerCar = effectiveSpec(selectedCarId) ?: CarCatalog.STARTER,
            weather = track.defaultWeather,
            surface = track.defaultSurface,
            laps = track.recommendedLaps,
            difficulty = s.difficulty,
            assists = s.assists,
            playerCustomization = customizationFor(selectedCarId),
        )
    }

    /**
     * Cosmetics fitted to [carId] for the garage preview and the race
     * config; a car the player does not own shows stock defaults.
     */
    fun customizationFor(carId: String): CarCustomization =
        if (carId in ownedCarIds)
            (garage[carId] ?: CarGarageState()).customization()
        else CarCustomization.DEFAULT

    /** Spec the race actually simulates for [carId] (base + its upgrades). */
    fun effectiveSpec(carId: String): CarSpec? {
        val base = CarCatalog.byId(carId) ?: return null
        return Garage.applyUpgrades(base, garage[carId]?.upgrades ?: emptyMap())
    }

    fun buyCar(carId: String): SaveGame? {
        val car = CarCatalog.byId(carId) ?: return null
        if (carId in ownedCarIds || coins < car.priceCoins) return null
        return copy(coins = coins - car.priceCoins,
            ownedCarIds = ownedCarIds + carId, selectedCarId = carId)
    }

    /** Only owned cars can be selected; null keeps the current selection. */
    fun selectCar(carId: String): SaveGame? =
        if (carId in ownedCarIds) copy(selectedCarId = carId) else null

    fun buyUpgrade(carId: String, type: UpgradeType): SaveGame? {
        if (carId !in ownedCarIds) return null
        val state = garage[carId] ?: CarGarageState()
        val level = (state.upgrades[type] ?: 0).coerceIn(0, Garage.MAX_LEVEL)
        if (level >= Garage.MAX_LEVEL) return null
        val cost = Garage.upgradeCost(type, level)
        if (coins < cost) return null
        return copy(coins = coins - cost, garage = garage + (carId to
            state.copy(upgrades = state.upgrades + (type to level + 1))))
    }

    fun buyCustom(optionId: String): SaveGame? {
        val option = CustomCatalog.byId(optionId) ?: return null
        if (optionId in ownedCustomIds || coins < option.priceCoins) return null
        return copy(coins = coins - option.priceCoins,
            ownedCustomIds = ownedCustomIds + optionId)
    }

    fun equipCustom(carId: String, optionId: String): SaveGame? {
        val option = CustomCatalog.byId(optionId) ?: return null
        if (carId !in ownedCarIds || optionId !in ownedCustomIds) return null
        val state = garage[carId] ?: CarGarageState()
        return copy(garage = garage + (carId to
            state.copy(equipped = state.equipped + (option.slot to optionId))))
    }

    /** Record a lap; returns save only when it beats the stored best. */
    fun recordBestLap(trackId: String, lapMs: Long): SaveGame? {
        if (lapMs <= 0 || TrackCatalog.byId(trackId) == null) return null
        val best = bestLapMsByTrack[trackId]
        if (best != null && lapMs >= best) return null
        return copy(bestLapMsByTrack = bestLapMsByTrack + (trackId to lapMs))
    }

    /**
     * Daily reward for epoch [day]: null if already claimed today (or the
     * clock went backwards). Consecutive days grow the streak (cap 7);
     * a missed day resets it. Returns updated save to its new coin total.
     */
    fun claimDailyReward(day: Long): SaveGame? {
        if (day <= lastDailyClaimDay) return null
        val streak = if (day == lastDailyClaimDay + 1) (dailyStreak + 1).coerceAtMost(7) else 1
        return copy(coins = coins + dailyRewardCoins(streak),
            lastDailyClaimDay = day, dailyStreak = streak)
    }

    /**
     * Fold a finished race into the save in ONE call: settlement coins
     * credited, stats + newly unlocked achievements stored, best lap
     * recorded, career round advanced (cup completion unlocks the
     * next tier and pays [Championship.cupRewardCoins] once ever).
     * ui/ previously had to do each of those by hand from
     * [RaceSettlement.settle] output, where a re-run results screen
     * double-credited coins and the cup reward was never paid at all.
     *
     * [raceId] is ui/'s unique token for this race instance
     * (letters/digits/`-`/`_`, 1..64 chars, e.g. a UUID). Returns
     * null — changing nothing — when the token is invalid or equals
     * [lastSettledRaceId] (already settled, even after save/reload),
     * the position/field is impossible, the track/championship id is
     * unknown, or a career round is claimed outside CAREER mode.
     * A finished, already-completed cup starts a fresh attempt on
     * its next career race, without a second cup reward.
     */
    fun finishRace(
        raceId: String,
        positionInRace: Int,
        fieldSize: Int,
        mode: RaceMode,
        driftScore: Long = 0L,
        styleScore: Long = 0L,
        playerFastestLap: Boolean = false,
        difficulty: Difficulty = Difficulty.NORMAL,
        telemetry: RaceTelemetry = RaceTelemetry(),
        trackId: String? = null,
        bestLapMs: Long? = null,
        championshipId: String? = null,
    ): RaceFinishResult? {
        if (!RACE_ID.matches(raceId) || raceId == lastSettledRaceId) return null
        if (fieldSize < 1 || positionInRace !in 1..fieldSize) return null
        if (trackId != null && TrackCatalog.byId(trackId) == null) return null
        val cup = championshipId?.let { Career.byId(it) ?: return null }
        if (cup != null && mode != RaceMode.CAREER) return null

        val settlement = RaceSettlement.settle(
            stats, positionInRace, fieldSize, mode, driftScore,
            unlockedAchievementIds, styleScore, playerFastestLap,
            difficulty, telemetry)
        var updated = copy(
            coins = coins + settlement.totalCoins,
            stats = settlement.updatedStats,
            unlockedAchievementIds = unlockedAchievementIds +
                settlement.newAchievements.map { it.id },
            lastSettledRaceId = raceId)
        var newBestLap = false
        if (trackId != null && bestLapMs != null) {
            updated.recordBestLap(trackId, bestLapMs)?.let {
                updated = it; newBestLap = true
            }
        }
        var career: CareerProgress? = null
        var cupCompletedNow = false
        var cupReward = 0
        if (cup != null) {
            val before = careerProgress[cup.id]
                ?.takeUnless { Career.isFinished(cup, it) }
                ?: CareerProgress(cup.id)
            career = before.applyResult(positionInRace)
            if (Career.isFinished(cup, career) &&
                cup.id !in completedChampionshipIds) {
                cupCompletedNow = true
                cupReward = cup.cupRewardCoins
            }
            updated = updated.copy(
                coins = updated.coins + cupReward,
                careerProgress = updated.careerProgress + (cup.id to career),
                completedChampionshipIds =
                    if (cupCompletedNow)
                        updated.completedChampionshipIds + cup.id
                    else updated.completedChampionshipIds)
        }
        return RaceFinishResult(updated, settlement, newBestLap,
            career, cupCompletedNow, cupReward)
    }


    fun encode(): String {
        fun set(s: Set<String>) = s.sorted().joinToString(",")
        val garageText = garage.entries.sortedBy { it.key }.joinToString(";") { (car, st) ->
            val up = UpgradeType.entries.joinToString(",") { (st.upgrades[it] ?: 0).toString() }
            val eq = CustomSlot.entries.joinToString(",") { st.equipped[it] ?: "-" }
            "$car:$up:$eq"
        }
        val careerText = careerProgress.entries.sortedBy { it.key }.joinToString(";") { (_, p) ->
            "${p.championshipId},${p.nextRound},${p.points},${p.wins},${p.podiums}"
        }
        val lapsText = bestLapMsByTrack.entries.sortedBy { it.key }
            .joinToString(";") { "${it.key},${it.value}" }
        val s = settings.normalized()
        val settingsText = listOf(
            s.difficulty.name, s.assists.steeringAssist,
            if (s.assists.brakeAssist) 1 else 0,
            if (s.assists.autoAccelerate) 1 else 0,
            s.cameraMode.name, s.lastMode.name, s.lastTrackId,
            s.musicVolume, s.sfxVolume, if (s.haptics) 1 else 0,
        ).joinToString(",")
        return listOf(
            "save1", coins, set(ownedCarIds), selectedCarId, garageText,
            set(ownedCustomIds), stats.encode(), set(unlockedAchievementIds),
            careerText, set(completedChampionshipIds), lapsText,
            lastDailyClaimDay, dailyStreak, quality.name, settingsText,
            lastSettledRaceId,
        ).joinToString("\n")
    }

    /**
     * Safe text backup of this save for ui/ to write to a file or share
     * (roadmap: «نسخ احتياطي آمن للحفظ»). Additive only: the payload is
     * the unchanged [encode] output, wrapped in a versioned header and
     * an FNV-1a 32-bit checksum line so [importBackup] can tell a whole,
     * untampered backup from a truncated or hand-edited one:
     *
     * ```
     * racing-save-backup v1
     * fnv1a32:<8 lowercase hex digits, checksum of the payload below>
     * <encode() payload, unchanged>
     * ```
     *
     * The checksum guards against corruption/truncation, not against a
     * deliberate forger who recomputes it; it is not a signature.
     */
    fun exportBackup(): String {
        // Checksum the payload without trailing newlines: encode() ends
        // with an empty last line when no race token is stored, and
        // importBackup trims surrounding whitespace, so both sides must
        // checksum the same canonical payload. decode() reads the
        // trimmed payload identically (missing token line = "").
        val payload = encode().trimEnd('\n')
        return "racing-save-backup v$BACKUP_VERSION\n" +
            "fnv1a32:${backupChecksumHex(payload)}\n" + payload
    }

    companion object {
        private val RACE_ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** Backup wrapper version written by [exportBackup]. */
        const val BACKUP_VERSION = 1

        private val BACKUP_HEADER =
            Regex("racing-save-backup v(\\d+)")
        private val BACKUP_CHECKSUM_LINE =
            Regex("fnv1a32:([0-9a-f]{8})")

        /** FNV-1a 32-bit over the payload's UTF-8 bytes, 8 hex digits. */
        private fun backupChecksumHex(payload: String): String {
            var hash = 2166136261u // FNV offset basis
            for (byte in payload.encodeToByteArray()) {
                hash = hash xor (byte.toUInt() and 0xFFu)
                hash *= 16777619u // FNV prime
            }
            return hash.toString(16).padStart(8, '0')
        }

        /**
         * Restore a backup written by [exportBackup]. Returns null —
         * changing nothing, so ui/ keeps the current save — when the
         * header is missing/wrong, the wrapper version is newer than
         * [BACKUP_VERSION] (future backup this build cannot read), the
         * checksum line is malformed or does not match the payload
         * (any single-character corruption, edit or truncation), or the
         * payload itself fails [decode]. Surrounding whitespace and
         * blank lines, and CRLF line endings from a file that travelled
         * through another app, are tolerated.
         */
        fun importBackup(text: String): SaveGame? {
            val lines = text.replace("\r\n", "\n").replace('\r', '\n')
                .trim().split("\n")
            if (lines.size < 3) return null
            val version = BACKUP_HEADER.matchEntire(lines[0].trim())
                ?.groupValues?.get(1)?.toIntOrNull() ?: return null
            if (version != BACKUP_VERSION) return null
            val expected = BACKUP_CHECKSUM_LINE
                .matchEntire(lines[1].trim())?.groupValues?.get(1)
                ?: return null
            val payload = lines.drop(2).joinToString("\n")
            if (backupChecksumHex(payload) != expected) return null
            return decode(payload)
        }

        fun dailyRewardCoins(streak: Int): Int =
            200 + 100 * (streak.coerceIn(1, 7) - 1)

        /** Null on malformed/unknown input; unknown ids inside are dropped. */
        fun decode(text: String): SaveGame? {
            val lines = text.split("\n")
            // 14 lines = pre-settings save; 15 adds settings,
            // 16 adds the last-settled race token.
            if (lines.size !in 14..16 || lines[0] != "save1") return null
            val coins = lines[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            fun idSet(s: String, valid: (String) -> Boolean): Set<String> =
                if (s.isEmpty()) emptySet() else s.split(",").filter(valid).toSet()
            val owned = idSet(lines[2]) { CarCatalog.byId(it) != null }
                .ifEmpty { setOf(CarCatalog.STARTER.id) }
            val selected = lines[3].takeIf { it in owned } ?: owned.first()
            val garage = mutableMapOf<String, CarGarageState>()
            if (lines[4].isNotEmpty()) for (entry in lines[4].split(";")) {
                val p = entry.split(":"); if (p.size != 3 || p[0] !in owned) continue
                val ups = p[1].split(",").map { it.toIntOrNull() ?: return null }
                if (ups.size != UpgradeType.entries.size) return null
                val eqs = p[2].split(","); if (eqs.size != CustomSlot.entries.size) return null
                garage[p[0]] = CarGarageState(
                    upgrades = UpgradeType.entries.zip(ups)
                        .filter { it.second > 0 }
                        .associate { it.first to it.second.coerceAtMost(Garage.MAX_LEVEL) },
                    equipped = CustomSlot.entries.zip(eqs)
                        .filter { it.second != "-" && CustomCatalog.byId(it.second)?.slot == it.first }
                        .toMap(),
                )
            }
            val stats = PlayerStats.decode(lines[6]) ?: return null
            val career = mutableMapOf<String, CareerProgress>()
            if (lines[8].isNotEmpty()) for (entry in lines[8].split(";")) {
                val p = entry.split(","); if (p.size != 5) return null
                if (Career.byId(p[0]) == null) continue
                val nums = p.drop(1).map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
                career[p[0]] = CareerProgress(p[0], nums[0], nums[1], nums[2], nums[3])
            }
            val laps = mutableMapOf<String, Long>()
            if (lines[10].isNotEmpty()) for (entry in lines[10].split(";")) {
                val p = entry.split(","); if (p.size != 2) return null
                val ms = p[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
                if (TrackCatalog.byId(p[0]) != null) laps[p[0]] = ms
            }
            val lastDay = lines[11].toLongOrNull() ?: return null
            val streak = lines[12].toIntOrNull()?.takeIf { it in 0..7 } ?: return null
            val quality = RenderQuality.entries.firstOrNull { it.name == lines[13] }
                ?: return null
            val settings = if (lines.size == 14) PlayerSettings.DEFAULT
            else {
                val p = lines[14].split(",")
                if (p.size != 10) return null
                fun flag(v: String): Boolean? = when (v) {
                    "0" -> false; "1" -> true; else -> null
                }
                PlayerSettings(
                    difficulty = Difficulty.entries
                        .firstOrNull { it.name == p[0] } ?: return null,
                    assists = DrivingAssists(
                        steeringAssist = p[1].toFloatOrNull() ?: return null,
                        brakeAssist = flag(p[2]) ?: return null,
                        autoAccelerate = flag(p[3]) ?: return null),
                    cameraMode = CameraMode.entries
                        .firstOrNull { it.name == p[4] } ?: return null,
                    lastMode = RaceMode.entries
                        .firstOrNull { it.name == p[5] } ?: return null,
                    lastTrackId = p[6],
                    musicVolume = p[7].toFloatOrNull() ?: return null,
                    sfxVolume = p[8].toFloatOrNull() ?: return null,
                    haptics = flag(p[9]) ?: return null,
                ).normalized()
            }
            return SaveGame(
                coins = coins, ownedCarIds = owned, selectedCarId = selected,
                garage = garage,
                ownedCustomIds = idSet(lines[5]) { CustomCatalog.byId(it) != null } +
                    CustomCatalog.ALL.filter { it.priceCoins == 0 }.map { it.id },
                stats = stats,
                unlockedAchievementIds = idSet(lines[7]) { Achievements.byId(it) != null },
                careerProgress = career,
                completedChampionshipIds = idSet(lines[9]) { Career.byId(it) != null },
                bestLapMsByTrack = laps, lastDailyClaimDay = lastDay,
                dailyStreak = streak, quality = quality,
                settings = settings,
                lastSettledRaceId = when {
                    lines.size < 16 || lines[15].isEmpty() -> ""
                    RACE_ID.matches(lines[15]) -> lines[15]
                    else -> return null
                },
            )
        }
    }
}

/** Result of [SaveGame.finishRace]: the save to persist plus the
 *  breakdown ui/ shows. [cupRewardCoins] is already inside
 *  [save].coins, on top of [settlement].totalCoins. */
data class RaceFinishResult(
    val save: SaveGame,
    val settlement: Settlement,
    val newBestLap: Boolean = false,
    val careerProgress: CareerProgress? = null,
    val cupCompletedNow: Boolean = false,
    val cupRewardCoins: Int = 0,
)
