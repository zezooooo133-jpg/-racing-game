package com.abdo.racing.engine

/**
 * One-call race settlement + weekly challenges. Pure Kotlin: ui/ calls
 * [RaceSettlement.settle] once when a race finishes, then credits
 * [Settlement.totalCoins], saves [Settlement.updatedStats] and shows the
 * breakdown — so coins, XP, achievements and level-ups can never drift
 * apart across screens. Weekly challenges are seeded by week number, so
 * every player sees the same three without a server.
 */
data class Settlement(
    val placementCoins: Int,
    val driftCoins: Int,
    val achievementCoins: Int,
    val totalCoins: Int,
    val xpGained: Long,
    val levelBefore: Int,
    val levelAfter: Int,
    val newAchievements: List<Achievement>,
    val updatedStats: PlayerStats,
    /** Bonus coins from overtake/near-miss style points (capped). */
    val styleCoins: Int = 0,
    /** Bonus coins for holding the race's fastest lap. */
    val fastestLapCoins: Int = 0,
    /** Difficulty reward adjustment on race coins (placement +
     *  drift + style + fastest lap): positive on HARD/PRO,
     *  negative on EASY, 0 on NORMAL/custom. Achievement coins
     *  are one-time and never scaled. totalCoins already
     *  includes it; ui/ shows it as its own line. */
    val difficultyAdjustmentCoins: Int = 0,
) {
    val leveledUp: Boolean get() = levelAfter > levelBefore
}

object RaceSettlement {
    fun settle(
        stats: PlayerStats,
        positionInRace: Int,
        fieldSize: Int,
        mode: RaceMode,
        driftScore: Long = 0L,
        unlockedAchievementIds: Set<String> = emptySet(),
        /** Player style points (CarSnapshot.styleScore). */
        styleScore: Long = 0L,
        /** Player holds the race fastest lap at the finish. */
        playerFastestLap: Boolean = false,
        /** Difficulty preset the race ran; scales race coins + XP
         *  by its rewardMultiplier. NORMAL (default) = unscaled,
         *  so custom/career callers are unchanged. */
        difficulty: Difficulty = Difficulty.NORMAL,
        /** Player race summary (CarSnapshot.telemetry): folds into
         *  lifetime distance / overtakes / top speed and can unlock
         *  their achievements in this same settlement. */
        telemetry: RaceTelemetry = RaceTelemetry(),
    ): Settlement {
        val placement = RaceRewards.coinsFor(positionInRace, fieldSize, mode)
        val drift = if (mode == RaceMode.DRIFT) RaceRewards.driftBonus(driftScore) else 0
        val style = RaceDirector.styleCoins(styleScore)
        val fastest = if (playerFastestLap) RaceDirector.FASTEST_LAP_COINS else 0
        // Difficulty scales what the race itself paid (coins + XP),
        // never one-time achievement coins. NORMAL multiplies by 1.
        val raceCoins = placement + drift + style + fastest
        val scaledRaceCoins = kotlin.math.round(
            raceCoins * difficulty.rewardMultiplier).toInt()
        val difficultyAdjustment = scaledRaceCoins - raceCoins
        val xp = kotlin.math.round(
            Progression.xpFor(positionInRace, mode) *
                difficulty.rewardMultiplier).toLong()
        // Apply the race first (coins included) so coin/XP achievements
        // earned by THIS race unlock in the same settlement. XP is
        // overwritten with the scaled value so xpGained, level and
        // saved stats can never disagree.
        var updated = stats.applyRace(positionInRace, mode, driftScore, telemetry)
            .copy(xp = stats.xp + xp,
                coinsEarned = stats.coinsEarned + scaledRaceCoins)
        val fresh = Achievements.newlyEarned(updated, unlockedAchievementIds)
        val achievementCoins = fresh.sumOf { it.rewardCoins }
        if (achievementCoins > 0) {
            updated = updated.copy(coinsEarned = updated.coinsEarned + achievementCoins)
        }
        return Settlement(
            placementCoins = placement,
            driftCoins = drift,
            achievementCoins = achievementCoins,
            totalCoins = scaledRaceCoins + achievementCoins,
            xpGained = xp,
            levelBefore = Progression.levelForXp(stats.xp),
            levelAfter = Progression.levelForXp(updated.xp),
            newAchievements = fresh,
            updatedStats = updated,
            styleCoins = style,
            fastestLapCoins = fastest,
            difficultyAdjustmentCoins = difficultyAdjustment,
        )
    }
}

/** What a weekly challenge counts; ui/ feeds the week's deltas. */
enum class WeeklyMetric { RACES, WINS, PODIUMS, DRIFT_SCORE, DAILY_CHALLENGES, OVERTAKES, DISTANCE_KM }

data class WeeklyChallenge(
    val id: String,
    val displayName: String,
    val metric: WeeklyMetric,
    val target: Long,
    val rewardCoins: Int,
) {
    fun progress(value: Long): Float =
        if (target <= 0L) 1f else (value.toFloat() / target.toFloat()).coerceIn(0f, 1f)
    fun isComplete(value: Long): Boolean = value >= target
}

object WeeklyChallenges {
    private val POOL = listOf(
        WeeklyChallenge("w_races_10", "العب ١٠ سباقات", WeeklyMetric.RACES, 10, 1500),
        WeeklyChallenge("w_races_25", "العب ٢٥ سباقًا", WeeklyMetric.RACES, 25, 3500),
        WeeklyChallenge("w_wins_3", "اكسب ٣ سباقات", WeeklyMetric.WINS, 3, 2000),
        WeeklyChallenge("w_wins_8", "اكسب ٨ سباقات", WeeklyMetric.WINS, 8, 5000),
        WeeklyChallenge("w_podiums_6", "٦ منصات تتويج", WeeklyMetric.PODIUMS, 6, 2500),
        WeeklyChallenge("w_drift_20k", "٢٠ ألف نقطة دريفت", WeeklyMetric.DRIFT_SCORE, 20_000, 3000),
        WeeklyChallenge("w_drift_60k", "٦٠ ألف نقطة دريفت", WeeklyMetric.DRIFT_SCORE, 60_000, 7000),
        WeeklyChallenge("w_daily_5", "٥ تحديات يومية", WeeklyMetric.DAILY_CHALLENGES, 5, 2500),
        WeeklyChallenge("w_overtakes_25", "٢٥ تجاوزًا نظيفًا", WeeklyMetric.OVERTAKES, 25, 2500),
        WeeklyChallenge("w_overtakes_60", "٦٠ تجاوزًا نظيفًا", WeeklyMetric.OVERTAKES, 60, 5000),
        WeeklyChallenge("w_distance_50km", "٥٠ كم قيادة", WeeklyMetric.DISTANCE_KM, 50, 2500),
        WeeklyChallenge("w_distance_150km", "١٥٠ كم قيادة", WeeklyMetric.DISTANCE_KM, 150, 6000),
    )

    /**
     * The three challenges for [weekIndex] (e.g. epochDay / 7). Deterministic
     * rotation: consecutive weeks differ, same week always matches, and the
     * three metrics are always distinct.
     */
    fun forWeek(weekIndex: Long): List<WeeklyChallenge> {
        val start = ((weekIndex % POOL.size) + POOL.size).toInt() % POOL.size
        val picked = mutableListOf<WeeklyChallenge>()
        var i = 0
        while (picked.size < 3 && i < POOL.size) {
            val candidate = POOL[(start + i * 3) % POOL.size]
            if (picked.none { it.metric == candidate.metric }) picked += candidate
            i++
        }
        return picked
    }

    /** Metric value from stats gained since the week started. */
    fun valueFor(metric: WeeklyMetric, weekDelta: PlayerStats): Long = when (metric) {
        WeeklyMetric.RACES -> weekDelta.races.toLong()
        WeeklyMetric.WINS -> weekDelta.wins.toLong()
        WeeklyMetric.PODIUMS -> weekDelta.podiums.toLong()
        WeeklyMetric.DRIFT_SCORE -> weekDelta.driftScoreTotal
        WeeklyMetric.DAILY_CHALLENGES -> weekDelta.dailyChallengesPlayed.toLong()
        WeeklyMetric.OVERTAKES -> weekDelta.overtakesTotal
        WeeklyMetric.DISTANCE_KM -> weekDelta.distanceMetersTotal / 1000L
    }
}
