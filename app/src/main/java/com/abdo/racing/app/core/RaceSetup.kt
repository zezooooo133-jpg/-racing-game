package com.abdo.racing.app.core

import com.abdo.racing.app.data.GameMode
import com.abdo.racing.engine.CarSpec
import com.abdo.racing.engine.GraphicsSettings
import com.abdo.racing.engine.RaceConfig
import com.abdo.racing.engine.TrackSpec
import com.abdo.racing.engine.Weather

/**
 * The single place that turns the app's choices into engine types.
 *
 * The shared contract is still moving (an explicit mode, weather and surface
 * type are being added to RaceConfig; GraphicsSettings defaults are changing).
 * Keeping every construction here means that when the new Contracts.kt lands,
 * this file is the only one that has to be revisited — no screen knows how a
 * RaceConfig is built.
 */
object RaceSetup {

    fun config(
        track: TrackSpec,
        car: CarSpec,
        mode: GameMode,
        weather: Weather,
        laps: Int,
        seed: Long = 42L,
        timeOfDay: com.abdo.racing.engine.TimeOfDay? = null,
    ): RaceConfig = RaceConfig(
        mode = mode.raceMode,
        track = track,
        playerCar = car,
        weather = weather,
        surface = mode.surface,
        opponentCount = mode.opponents,
        laps = laps,
        aiSkill = mode.aiSkill,
        countdownSeconds = 3f,
        seed = seed,
        // Stated here rather than inherited: the engine's default is true
        // today, and a default can be flipped without a line changing on our
        // side. Our races contain pads, canisters and barrels.
        trackElements = true,
        // null = the track's own default mood; a caller may override.
        timeOfDay = timeOfDay,
    )

    /** Seed that changes every race, so two races are not identical, while
     *  staying reproducible if it is logged. */
    fun nextSeed(): Long = System.currentTimeMillis() % 1_000_000L

    /** The graphics contract the renderer will read. Fields the UI does not own
     *  are passed through untouched. */
    fun graphicsFor(settings: GraphicsSettings, qualityOverride: com.abdo.racing.engine.RenderQuality? = null): GraphicsSettings =
        if (qualityOverride == null) settings else settings.copy(quality = qualityOverride)
}
