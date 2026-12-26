package com.abdo.racing.app.data

import com.abdo.racing.engine.RaceMode
import com.abdo.racing.engine.SurfaceType
import com.abdo.racing.engine.Weather

/**
 * The engine's own [RaceMode] values, with the rules each one carries in the
 * app. A mode is not a flag: it decides opponents, laps, AI skill and rewards,
 * and it is passed to the engine as RaceConfig.mode — the same value the engine
 * switches its own rules on.
 *
 * Weather is deliberately NOT a mode. It is a separate axis (RaceConfig.weather)
 * that the physics multiplies grip by, so it gets its own row in the UI.
 */
enum class GameModeId(val key: String, val raceMode: RaceMode, val available: Boolean) {
    QUICK_RACE("quick", RaceMode.QUICK_RACE, true),
    TIME_TRIAL("trial", RaceMode.TIME_TRIAL, true),
    CAREER("career", RaceMode.CAREER, false),
    ELIMINATION("elimination", RaceMode.ELIMINATION, true),
    DRIFT("drift", RaceMode.DRIFT, true),
    DAILY_CHALLENGE("daily", RaceMode.DAILY_CHALLENGE, true),
    ;

    companion object {
        fun of(mode: RaceMode): GameModeId = entries.first { it.raceMode == mode }
    }
}

data class GameMode(
    val id: GameModeId,
    val surface: SurfaceType,
    val opponents: Int,
    val laps: Int,
    val unlockLevel: Int,
    val coinMultiplier: Float,
    val xpMultiplier: Float,
    val aiSkill: Float,
) {
    val raceMode: RaceMode get() = id.raceMode
}

object GameModes {

    /** One entry per RaceMode, so the menu can show the real set. */
    val all: List<GameMode> = listOf(
        GameMode(
            id = GameModeId.QUICK_RACE,
            surface = SurfaceType.ASPHALT,
            opponents = 5,
            laps = 3,
            unlockLevel = 1,
            coinMultiplier = 1f,
            xpMultiplier = 1f,
            aiSkill = 0.70f,
        ),
        GameMode(
            id = GameModeId.TIME_TRIAL,
            surface = SurfaceType.ASPHALT,
            opponents = 0,
            laps = 3,
            unlockLevel = 1,
            coinMultiplier = 0.80f,
            xpMultiplier = 0.85f,
            aiSkill = 0f,
        ),
        GameMode(
            id = GameModeId.CAREER,
            surface = SurfaceType.ASPHALT,
            opponents = 5,
            laps = 3,
            unlockLevel = 1,
            coinMultiplier = 1.2f,
            xpMultiplier = 1.2f,
            aiSkill = 0.75f,
        ),
        GameMode(
            id = GameModeId.ELIMINATION,
            surface = SurfaceType.ASPHALT,
            opponents = 5,
            laps = 5,
            // Level 3: about five races in. A mode nobody reaches is a mode
            // nobody sees.
            unlockLevel = 3,
            coinMultiplier = 1.25f,
            xpMultiplier = 1.2f,
            aiSkill = 0.8f,
        ),
        GameMode(
            id = GameModeId.DRIFT,
            surface = SurfaceType.ASPHALT,
            opponents = 0,
            laps = 3,
            // Level 2: the first thing a new player unlocks.
            unlockLevel = 2,
            coinMultiplier = 1f,
            xpMultiplier = 1f,
            aiSkill = 0f,
        ),
        GameMode(
            id = GameModeId.DAILY_CHALLENGE,
            surface = SurfaceType.ASPHALT,
            opponents = 3,
            laps = 2,
            // Open from the first launch: it is the reason to come back daily.
            unlockLevel = 1,
            coinMultiplier = 1.4f,
            xpMultiplier = 1.4f,
            aiSkill = 0.8f,
        ),
    )

    fun of(id: GameModeId): GameMode = all.first { it.id == id }

    fun of(mode: RaceMode): GameMode = all.first { it.id.raceMode == mode }

    val default: GameModeId = GameModeId.QUICK_RACE

    /** Weather is its own axis, passed to the engine as RaceConfig.weather. */
    val weathers: List<Weather> = listOf(Weather.CLEAR, Weather.RAIN)
}
