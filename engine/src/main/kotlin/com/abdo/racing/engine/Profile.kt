package com.abdo.racing.engine

/**
 * Player progression rules: XP/levels and achievements over lifetime
 * stats. Pure Kotlin; ui/ owns the wallet, the save file and the screens,
 * and stores [PlayerStats.encode] output (or its own JSON of the fields).
 * Achievement ids are stable save keys — never rename one.
 */
data class PlayerStats(
    val races: Int = 0,
    val wins: Int = 0,
    val podiums: Int = 0,
    val driftScoreTotal: Long = 0L,
    val coinsEarned: Long = 0L,
    val xp: Long = 0L,
    val championshipsCompleted: Int = 0,
    val dailyChallengesPlayed: Int = 0,
) {
    /** Fold one finished race into the lifetime stats. */
    fun applyRace(positionInRace: Int, mode: RaceMode, driftScore: Long = 0L): PlayerStats =
        copy(
            races = races + 1,
            wins = wins + if (positionInRace == 1) 1 else 0,
            podiums = podiums + if (positionInRace in 1..3) 1 else 0,
            driftScoreTotal = driftScoreTotal + driftScore.coerceAtLeast(0L),
            xp = xp + Progression.xpFor(positionInRace, mode),
            dailyChallengesPlayed = dailyChallengesPlayed +
                if (mode == RaceMode.DAILY_CHALLENGE) 1 else 0,
        )

    /** Compact versioned save string for ui/ (no JSON dependency in engine). */
    fun encode(): String = listOf(
        "v1", races, wins, podiums, driftScoreTotal, coinsEarned, xp,
        championshipsCompleted, dailyChallengesPlayed,
    ).joinToString("|")

    companion object {
        /** Null on any malformed/unknown-version input; ui/ falls back to fresh. */
        fun decode(text: String): PlayerStats? {
            val parts = text.split("|")
            if (parts.size != 9 || parts[0] != "v1") return null
            val nums = parts.drop(1).map { it.toLongOrNull() ?: return null }
            if (nums.any { it < 0 }) return null
            return PlayerStats(
                races = nums[0].toInt(), wins = nums[1].toInt(), podiums = nums[2].toInt(),
                driftScoreTotal = nums[3], coinsEarned = nums[4], xp = nums[5],
                championshipsCompleted = nums[6].toInt(),
                dailyChallengesPlayed = nums[7].toInt(),
            )
        }
    }
}

object Progression {
    /** XP for a finish; every finisher progresses, winners progress faster. */
    fun xpFor(positionInRace: Int, mode: RaceMode): Long {
        if (positionInRace < 1) return 0L
        val base = when (positionInRace) {
            1 -> 120L; 2 -> 90L; 3 -> 70L; 4 -> 55L; 5 -> 45L
            else -> 35L
        }
        return when (mode) {
            RaceMode.CAREER -> base * 3 / 2
            RaceMode.DAILY_CHALLENGE -> base * 2
            else -> base
        }
    }

    /** Total XP needed to reach [level] (level 1 = 0 XP). Quadratic curve. */
    fun xpForLevel(level: Int): Long {
        val l = (level - 1).coerceAtLeast(0).toLong()
        return 250L * l + 75L * l * l
    }

    /** Current level for [xp]; capped at 50 so ui/ badges stay sane. */
    fun levelForXp(xp: Long): Int {
        var level = 1
        while (level < 50 && xp >= xpForLevel(level + 1)) level++
        return level
    }

    /** 0..1 progress through the current level, for ui/ XP bars. */
    fun levelProgress(xp: Long): Float {
        val level = levelForXp(xp)
        if (level >= 50) return 1f
        val from = xpForLevel(level)
        val to = xpForLevel(level + 1)
        return ((xp - from).toFloat() / (to - from).toFloat()).coerceIn(0f, 1f)
    }
}

data class Achievement(
    val id: String,
    val displayName: String,
    val rewardCoins: Int,
    val isEarned: (PlayerStats) -> Boolean,
)

object Achievements {
    val ALL: List<Achievement> = listOf(
        Achievement("first_race", "أول سباق", 200) { it.races >= 1 },
        Achievement("first_win", "أول فوز", 500) { it.wins >= 1 },
        Achievement("podium_10", "١٠ منصات تتويج", 1000) { it.podiums >= 10 },
        Achievement("wins_10", "١٠ انتصارات", 2500) { it.wins >= 10 },
        Achievement("wins_50", "٥٠ انتصارًا", 10000) { it.wins >= 50 },
        Achievement("races_100", "١٠٠ سباق", 5000) { it.races >= 100 },
        Achievement("drift_10k", "ملك الدريفت", 1500) { it.driftScoreTotal >= 10_000L },
        Achievement("drift_100k", "أسطورة الانزلاق", 6000) { it.driftScoreTotal >= 100_000L },
        Achievement("rich_50k", "جامع العملات", 3000) { it.coinsEarned >= 50_000L },
        Achievement("cup_winner", "بطل بطولة", 4000) { it.championshipsCompleted >= 1 },
        Achievement("all_cups", "بطل كل البطولات", 20000) { it.championshipsCompleted >= 4 },
        Achievement("daily_7", "أسبوع التحدي اليومي", 2000) { it.dailyChallengesPlayed >= 7 },
        Achievement("level_10", "المستوى ١٠", 2500) { Progression.levelForXp(it.xp) >= 10 },
        Achievement("level_25", "المستوى ٢٥", 8000) { Progression.levelForXp(it.xp) >= 25 },
    )

    fun byId(id: String): Achievement? = ALL.firstOrNull { it.id == id }

    /** Newly earned achievements not in [alreadyUnlockedIds]; ui/ pays + saves. */
    fun newlyEarned(stats: PlayerStats, alreadyUnlockedIds: Set<String>): List<Achievement> =
        ALL.filter { it.id !in alreadyUnlockedIds && it.isEarned(stats) }
}
