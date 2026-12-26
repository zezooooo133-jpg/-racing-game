package com.abdo.racing.engine

/**
 * Mode rules that live outside the simulation loop: the daily-challenge
 * seed and career championship points. Pure functions, no Android, so ui/
 * (menus, results, saving) and the engine agree on the same numbers.
 */

/**
 * Daily challenge: one fixed seed per calendar day, so every player gets
 * the same grid/AI that day. The date is passed in (ui/ owns the clock);
 * the engine never reads wall time, keeping replays deterministic.
 */
object DailyChallenge {

    /** SplitMix64-style mix of the date; stable across devices/versions. */
    fun seedFor(year: Int, month: Int, day: Int): Long {
        var z = (year.toLong() * 372L + month.toLong() * 31L + day.toLong()) +
            0x9E3779B97F4A7C15uL.toLong()
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
        return z xor (z ushr 31)
    }

    /** Ready-to-run config for [year]-[month]-[day]'s challenge. */
    fun configFor(
        year: Int, month: Int, day: Int,
        track: TrackSpec = TrackCatalog.CITY_LOOP,
        playerCar: CarSpec = CarCatalog.STARTER,
        opponentCount: Int = 5,
        laps: Int = 3,
        playerCustomization: CarCustomization = CarCustomization.DEFAULT,
    ): RaceConfig = RaceConfig(
        mode = RaceMode.DAILY_CHALLENGE,
        track = track,
        playerCar = playerCar,
        opponentCount = opponentCount,
        laps = laps,
        seed = seedFor(year, month, day),
        playerCustomization = playerCustomization,
    )
}

/**
 * Career championship points by finishing position (F1-style top 10).
 * ui/ adds these to the saved standings after a CAREER race; positions
 * beyond the table score 0, and a win always outscores any other result.
 */
object CareerPoints {
    private val TABLE = intArrayOf(25, 18, 15, 12, 10, 8, 6, 4, 2, 1)

    fun forPosition(positionInRace: Int): Int =
        if (positionInRace in 1..TABLE.size) TABLE[positionInRace - 1] else 0
}
