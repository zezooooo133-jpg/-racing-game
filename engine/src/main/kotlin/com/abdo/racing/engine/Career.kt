package com.abdo.racing.engine

/**
 * Career championships: tiered cups over the track catalog, each round a
 * ready [RaceConfig]. Pure data + rules; ui/ owns screens and saving the
 * [CareerProgress] (ids are stable save keys). Finishing a championship
 * (any final standing) unlocks the next tier and pays the cup reward
 * once, on top of per-race coins (SaveGame.finishRace).
 */
data class CareerRound(
    val trackId: String,
    val laps: Int,
    val weather: Weather = Weather.CLEAR,
    val surface: SurfaceType = SurfaceType.ASPHALT,
    val aiSkill: Float = 0.6f,
    val opponentCount: Int = 5,
)

data class Championship(
    val id: String,
    val displayName: String,
    /** 1-based tier; tier N unlocks when tier N-1 is completed. */
    val tier: Int,
    val rounds: List<CareerRound>,
    /** Extra coins paid once when the cup is first completed. */
    val cupRewardCoins: Int,
    /** Car ids ui/ may offer at a discount / highlight after this cup. */
    val featuredCarIds: List<String> = emptyList(),
)

/** Saved career state for one championship attempt. */
data class CareerProgress(
    val championshipId: String,
    /** Next round to race, 0-based; == rounds.size when finished. */
    val nextRound: Int = 0,
    val points: Int = 0,
    val wins: Int = 0,
    val podiums: Int = 0,
) {
    /** Apply a finishing position; returns the updated progress. */
    fun applyResult(positionInRace: Int): CareerProgress = copy(
        nextRound = nextRound + 1,
        points = points + CareerPoints.forPosition(positionInRace),
        wins = wins + if (positionInRace == 1) 1 else 0,
        podiums = podiums + if (positionInRace in 1..3) 1 else 0,
    )
}

object Career {
    val ROOKIE_CUP = Championship(
        id = "rookie_cup", displayName = "كأس المبتدئين", tier = 1,
        rounds = listOf(
            CareerRound("city_loop", laps = 2, aiSkill = 0.45f),
            CareerRound("oval", laps = 3, aiSkill = 0.5f),
            CareerRound("coastal", laps = 2, aiSkill = 0.55f),
        ),
        cupRewardCoins = 3000, featuredCarIds = listOf("hatch", "sedan"),
    )
    val STREET_CUP = Championship(
        id = "street_cup", displayName = "كأس الشوارع", tier = 2,
        rounds = listOf(
            CareerRound("port", laps = 3, aiSkill = 0.62f),
            CareerRound("mountain", laps = 2, aiSkill = 0.66f),
            CareerRound("city_loop", laps = 3, weather = Weather.RAIN, aiSkill = 0.7f),
            CareerRound("coastal", laps = 3, aiSkill = 0.72f),
        ),
        cupRewardCoins = 8000, featuredCarIds = listOf("sport", "drift", "muscle"),
    )
    val OFFROAD_CUP = Championship(
        id = "offroad_cup", displayName = "كأس الطرق الوعرة", tier = 3,
        rounds = listOf(
            CareerRound("desert", laps = 2, surface = SurfaceType.DIRT, aiSkill = 0.72f),
            CareerRound("forest", laps = 3, surface = SurfaceType.GRAVEL,
                weather = Weather.RAIN, aiSkill = 0.76f),
            CareerRound("mountain", laps = 3, aiSkill = 0.8f),
            CareerRound("desert", laps = 3, surface = SurfaceType.DIRT, aiSkill = 0.84f),
        ),
        cupRewardCoins = 16000, featuredCarIds = listOf("rally", "classic", "gt"),
    )
    val CHAMPIONS_CUP = Championship(
        id = "champions_cup", displayName = "كأس الأبطال", tier = 4,
        rounds = listOf(
            CareerRound("pro_circuit", laps = 4, aiSkill = 0.85f, opponentCount = 7),
            CareerRound("forest", laps = 3, surface = SurfaceType.GRAVEL,
                weather = Weather.RAIN, aiSkill = 0.88f, opponentCount = 7),
            CareerRound("port", laps = 4, weather = Weather.RAIN, aiSkill = 0.9f,
                opponentCount = 7),
            CareerRound("coastal", laps = 4, aiSkill = 0.92f, opponentCount = 7),
            CareerRound("pro_circuit", laps = 5, aiSkill = 0.95f, opponentCount = 7),
        ),
        cupRewardCoins = 40000, featuredCarIds = listOf("drift_pro", "supercar", "hyper"),
    )

    /** All championships, tier order; every catalog track appears. */
    val ALL = listOf(ROOKIE_CUP, STREET_CUP, OFFROAD_CUP, CHAMPIONS_CUP)

    fun byId(id: String): Championship? = ALL.firstOrNull { it.id == id }

    /** Tier 1 is always open; later tiers need the previous cup completed. */
    fun isUnlocked(championship: Championship, completedIds: Set<String>): Boolean {
        if (championship.tier <= 1) return true
        val previous = ALL.firstOrNull { it.tier == championship.tier - 1 } ?: return false
        return previous.id in completedIds
    }

    fun isFinished(championship: Championship, progress: CareerProgress): Boolean =
        progress.nextRound >= championship.rounds.size

    /** Ready-to-run CAREER config for [progress]'s next round, or null if done. */
    fun configFor(
        championship: Championship,
        progress: CareerProgress,
        playerCar: CarSpec,
        seed: Long = 42L,
        playerCustomization: CarCustomization = CarCustomization.DEFAULT,
    ): RaceConfig? {
        val round = championship.rounds.getOrNull(progress.nextRound) ?: return null
        val track = TrackCatalog.byId(round.trackId) ?: return null
        return RaceConfig(
            mode = RaceMode.CAREER,
            track = track,
            playerCar = playerCar,
            weather = round.weather,
            surface = round.surface,
            opponentCount = round.opponentCount,
            laps = round.laps,
            aiSkill = round.aiSkill,
            seed = seed + progress.nextRound,
            playerCustomization = playerCustomization,
        )
    }
}
