package com.abdo.racing.app.data

import kotlin.math.roundToInt

data class Rewards(val coins: Int, val xp: Int)

data class UnlockItem(
    val kind: UnlockKind,
    val id: String,
    val nameAr: String,
    val nameEn: String,
)

enum class UnlockKind { CAR, TRACK }

/**
 * Money and levels. Deliberately separate from the engine: the engine reports
 * what happened on track, this decides what it was worth.
 */
object Progression {

    /** The XP curve is the engine's (Profile.kt). These are thin adapters so a
     *  screen keeps one call shape while the app has exactly one curve. */
    fun totalXpForLevel(level: Int): Int =
        com.abdo.racing.engine.Progression.xpForLevel(level).toInt()

    fun levelFor(totalXp: Int): Int =
        com.abdo.racing.engine.Progression.levelForXp(totalXp.toLong())

    fun levelProgress(totalXp: Int): Float =
        com.abdo.racing.engine.Progression.levelProgress(totalXp.toLong())

    fun xpIntoLevel(totalXp: Int): Int =
        (totalXp - totalXpForLevel(levelFor(totalXp))).coerceAtLeast(0)

    fun xpForLevelSpan(level: Int): Int =
        (totalXpForLevel(level + 1) - totalXpForLevel(level)).coerceAtLeast(1)

    fun rewards(
        mode: GameMode,
        position: Int,
        totalRacers: Int,
        laps: Int,
        beatBestLap: Boolean,
    ): Rewards {
        val base = 90 + 25 * laps
        val positionBonus = if (totalRacers <= 1) {
            40
        } else {
            when (position) {
                1 -> 150
                2 -> 85
                3 -> 45
                else -> 12
            }
        }
        val coins = ((base + positionBonus) * mode.coinMultiplier).roundToInt() +
            if (beatBestLap) 60 else 0

        val xpBase = 55 + 18 * laps + if (totalRacers <= 1) {
            25
        } else {
            when (position) {
                1 -> 80
                2 -> 50
                3 -> 25
                else -> 8
            }
        }
        val xp = (xpBase * mode.xpMultiplier).roundToInt()
        return Rewards(coins = coins.coerceAtLeast(0), xp = xp.coerceAtLeast(0))
    }

    /** Everything that became available between two levels. */
    fun unlocksBetween(levelBefore: Int, levelAfter: Int): List<UnlockItem> {
        if (levelAfter <= levelBefore) return emptyList()
        val out = mutableListOf<UnlockItem>()
        CarMetaCatalog.all.forEach { car ->
            if (car.price > 0 && car.unlockLevel in (levelBefore + 1)..levelAfter) {
                out += UnlockItem(UnlockKind.CAR, car.specId, car.nameAr, car.nameEn)
            }
        }
        TrackMetaCatalog.all.forEach { track ->
            if (track.unlockLevel in (levelBefore + 1)..levelAfter) {
                out += UnlockItem(UnlockKind.TRACK, track.id, trackNameAr(track.id), trackNameEn(track.id))
            }
        }
        return out
    }

    /** Names come from one catalogue, so a track added to the engine shows up
     *  named everywhere instead of as a raw id. */
    fun trackNameAr(id: String): String = TrackMetaCatalog.of(id).nameAr

    fun trackNameEn(id: String): String = TrackMetaCatalog.of(id).nameEn

    fun modeNameAr(id: GameModeId): String = when (id) {
        GameModeId.QUICK_RACE -> "سباق سريع"
        GameModeId.TIME_TRIAL -> "ضد الساعة"
        GameModeId.CAREER -> "المهنة"
        GameModeId.ELIMINATION -> "الإقصاء"
        GameModeId.DRIFT -> "دريفت"
        GameModeId.DAILY_CHALLENGE -> "تحدي اليوم"
    }

    fun modeNameEn(id: GameModeId): String = when (id) {
        GameModeId.QUICK_RACE -> "Quick race"
        GameModeId.TIME_TRIAL -> "Time trial"
        GameModeId.CAREER -> "Career"
        GameModeId.ELIMINATION -> "Elimination"
        GameModeId.DRIFT -> "Drift"
        GameModeId.DAILY_CHALLENGE -> "Daily challenge"
    }
}
