package com.abdo.racing.app.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abdo.racing.app.data.CarMeta
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.CarTuning
import com.abdo.racing.app.data.CarUpgrades
import com.abdo.racing.app.data.GameMode
import com.abdo.racing.app.data.GameModeId
import com.abdo.racing.app.data.GameModes
import com.abdo.racing.app.data.Progression
import com.abdo.racing.app.data.Rewards
import com.abdo.racing.app.data.SaveData
import com.abdo.racing.app.data.SaveStore
import com.abdo.racing.app.data.SettingsState
import com.abdo.racing.app.data.TrackMetaCatalog
import com.abdo.racing.app.data.UnlockItem
import com.abdo.racing.app.data.UpgradePart
import com.abdo.racing.engine.CarSpec
import com.abdo.racing.engine.Career
import com.abdo.racing.engine.CareerProgress
import com.abdo.racing.engine.Championship
import com.abdo.racing.engine.TrackSpec
import com.abdo.racing.engine.Weather
import kotlin.math.roundToInt

sealed interface Route {
    data object Menu : Route
    data object CarSelect : Route
    data object Garage : Route
    data object Career : Route
    data object Settings : Route
    data object Race : Route
    data object Result : Route
}

/** Everything the result screen shows, already resolved to plain values. */
data class RaceResultView(
    val trackNameAr: String,
    val trackNameEn: String,
    val modeNameAr: String,
    val modeNameEn: String,
    val carNameAr: String,
    val carNameEn: String,
    val position: Int,
    val totalRacers: Int,
    val totalLaps: Int,
    val totalMs: Long,
    val bestLapMs: Long,
    val lapTimesMs: List<Long>,
    val topSpeedKph: Int,
    val finished: Boolean,
    val rewards: Rewards,
    val coinsBefore: Int,
    val coinsAfter: Int,
    val xpBefore: Int,
    val xpAfter: Int,
    val levelBefore: Int,
    val levelAfter: Int,
    val unlocks: List<UnlockItem>,
    val newBestLap: Boolean,
    val newBestRace: Boolean,
    /** Where the coins came from; the result screen shows the split so a big
     *  payout is explained instead of mysterious. */
    val placementCoins: Int = 0,
    val driftCoins: Int = 0,
    val achievementCoins: Int = 0,
    val newAchievements: List<String> = emptyList(),
    /** Career cup reward paid on this result, if the cup was just completed. */
    val cupCoins: Int = 0,
    val cupNameAr: String? = null,
    val cupCompleted: Boolean = false,
)

/**
 * The app's single state holder: saved progress, current choices, the live race
 * session and where the player is. Screens read it and call it; it owns the
 * save file and the engine seam, and nothing else does.
 */
class GameState(
    context: Context,
    private val runners: RaceRunnerFactory = RealRaceRunnerFactory,
) {
    private val store = SaveStore(context)
    val haptics = Haptics(context)
    val uiSounds = com.abdo.racing.app.audio.UiSounds(context)

    var save: SaveData by mutableStateOf(store.load())
    var route: Route by mutableStateOf<Route>(Route.Menu)
    var modeId: GameModeId by mutableStateOf(GameModes.default)
    var trackId: String by mutableStateOf(TrackMetaCatalog.defaultTrackId)
    var weather: Weather by mutableStateOf(Weather.CLEAR)
    var session: RaceSession? by mutableStateOf(null)
    var result: RaceResultView? by mutableStateOf(null)
    var toast: String? by mutableStateOf(null)

    /** Debug-only frame counter; not saved, and its switch is compiled out of a
     *  release build (see SettingsScreen). */
    var showFrameStats: Boolean by mutableStateOf(false)

    // ---------------------------------------------------------------- reading

    val settings: SettingsState get() = save.settings
    val profile get() = save.profile
    val level: Int get() = Progression.levelFor(save.profile.totalXp)
    val xpProgress: Float get() = Progression.levelProgress(save.profile.totalXp)

    fun mode(): GameMode = GameModes.of(modeId)

    fun trackSpec(): TrackSpec = TrackMetaCatalog.spec(trackId)

    fun selectedCarMeta(): CarMeta = CarMetaCatalog.of(save.garage.selectedCarId)

    fun ownedCars(): List<CarMeta> =
        CarMetaCatalog.all.filter { save.garage.ownedCarIds.contains(it.specId) }

    fun upgradesFor(carId: String): CarUpgrades =
        save.garage.upgrades[carId] ?: CarUpgrades.NONE

    /** The exact spec that goes to the engine: base spec + purchased upgrades. */
    fun tunedSpec(carId: String): CarSpec =
        CarTuning.apply(CarMetaCatalog.spec(carId), upgradesFor(carId))

    fun isOwned(carId: String): Boolean = save.garage.ownedCarIds.contains(carId)

    fun isLevelUnlocked(carId: String): Boolean = level >= CarMetaCatalog.of(carId).unlockLevel

    fun canBuy(carId: String): Boolean {
        val meta = CarMetaCatalog.of(carId)
        return !isOwned(carId) && isLevelUnlocked(carId) && save.profile.coins >= meta.price
    }

    fun isTrackUnlocked(id: String): Boolean =
        save.garage.unlockedTrackIds.contains(id) || level >= TrackMetaCatalog.of(id).unlockLevel

    fun upgradeCost(carId: String, part: UpgradePart): Int {
        val current = upgradesFor(carId).of(part)
        if (current >= com.abdo.racing.app.data.MAX_UPGRADE_LEVEL) return 0
        return CarTuning.cost(CarMetaCatalog.of(carId), part, current + 1)
    }

    fun canUpgrade(carId: String, part: UpgradePart): Boolean {
        val cost = upgradeCost(carId, part)
        return cost > 0 && save.profile.coins >= cost
    }

    fun recordBestLap(): Long =
        save.records.bestLapMs[save.records.key(trackId, modeId)] ?: 0L

    // ---------------------------------------------------------------- writing

    private fun persist() {
        store.save(save)
    }

    fun go(route: Route) {
        this.route = route
    }

    fun selectCar(carId: String) {
        if (!isOwned(carId)) return
        save = save.copy(garage = save.garage.copy(selectedCarId = carId))
        persist()
    }

    fun buyCar(carId: String) {
        if (!canBuy(carId)) return
        val meta = CarMetaCatalog.of(carId)
        save = save.copy(
            profile = save.profile.copy(coins = save.profile.coins - meta.price),
            garage = save.garage.copy(
                ownedCarIds = save.garage.ownedCarIds + carId,
                selectedCarId = carId,
            ),
        )
        persist()
        haptics.bump(settings.haptics)
    }

    fun buyUpgrade(carId: String, part: UpgradePart) {
        if (!isOwned(carId) || !canUpgrade(carId, part)) return
        val cost = upgradeCost(carId, part)
        val current = upgradesFor(carId)
        val next = current.with(part, current.of(part) + 1)
        save = save.copy(
            profile = save.profile.copy(coins = save.profile.coins - cost),
            garage = save.garage.copy(upgrades = save.garage.upgrades + (carId to next)),
        )
        persist()
        haptics.tick(settings.haptics)
    }

    fun selectTrack(id: String) {
        if (!isTrackUnlocked(id)) return
        trackId = id
    }

    fun setMode(id: GameModeId) {
        val mode = GameModes.of(id)
        if (!mode.id.available || level < mode.unlockLevel) return
        modeId = id
    }

    fun updateSettings(block: (SettingsState) -> SettingsState) {
        save = save.copy(settings = block(save.settings))
        persist()
    }

    fun resetProgress() {
        save = store.reset()
        result = null
        session = null
        route = Route.Menu
    }

    // ------------------------------------------------------------------ race

    /** The device's local date, which is the daily challenge's key. */
    fun todayKey(): String {
        val d = java.time.LocalDate.now()
        return "%04d-%02d-%02d".format(d.year, d.monthValue, d.dayOfMonth)
    }

    fun dailyDoneToday(): Boolean = save.dailyDay == todayKey()

    // ---------------------------------------------------------------- career

    /** Which championship the live race belongs to, if any. Cleared when the
     *  result is applied, so a quick race can never score career points. */
    var activeChampionshipId: String? by mutableStateOf(null)

    fun careerProgress(id: String): CareerProgress =
        save.career[id] ?: CareerProgress(championshipId = id)

    fun careerCompletedIds(): Set<String> = Career.ALL
        .filter { Career.isFinished(it, careerProgress(it.id)) }
        .map { it.id }
        .toSet()

    fun isChampionshipUnlocked(cup: Championship): Boolean =
        Career.isUnlocked(cup, careerCompletedIds())

    fun startCareerRound(id: String) {
        val cup = Career.byId(id) ?: return
        if (!isChampionshipUnlocked(cup)) return
        val progress = careerProgress(id)
        val carSpec = tunedSpec(save.garage.selectedCarId)
        val config = Career.configFor(cup, progress, carSpec) ?: return
        val mode = GameModes.of(GameModeId.CAREER)
        activeChampionshipId = id
        session = RaceSession(
            config = config,
            trackId = config.track.id,
            mode = mode,
            carId = carSpec.id,
            runner = runners.create(config),
        )
        route = Route.Race
    }

    fun startRace(timeOfDay: com.abdo.racing.engine.TimeOfDay? = null) {
        activeChampionshipId = null
        val mode = mode()
        if (modeId == GameModeId.DAILY_CHALLENGE && dailyDoneToday()) return
        val track = trackSpec()
        val carSpec = tunedSpec(save.garage.selectedCarId)
        // The daily challenge is the engine's own seeded config: one grid for
        // everyone that day, reproducible from the date alone.
        val config = if (modeId == GameModeId.DAILY_CHALLENGE) {
            val d = java.time.LocalDate.now()
            com.abdo.racing.engine.DailyChallenge.configFor(
                year = d.year, month = d.monthValue, day = d.dayOfMonth,
                track = track, playerCar = carSpec,
                opponentCount = mode.opponents, laps = mode.laps,
            )
        } else RaceSetup.config(
            track = track,
            car = carSpec,
            mode = mode,
            weather = save.settings.weather,
            laps = mode.laps,
            seed = RaceSetup.nextSeed(),
            timeOfDay = timeOfDay,
        )
        session = RaceSession(
            config = config,
            trackId = trackId,
            mode = mode,
            carId = carSpec.id,
            runner = runners.create(config),
        )
        route = Route.Race
    }

    fun restartRace() {
        session?.restart()
    }

    fun quitRace() {
        session = null
        route = Route.Menu
    }

    /** Called once, when the player's race ends. Applies rewards and records. */
    fun finishRace(outcome: RaceOutcome) {
        val key = save.records.key(outcome.trackId, outcome.modeId)
        val prevBestLap = save.records.bestLapMs[key] ?: Long.MAX_VALUE
        val prevBestRace = save.records.bestRaceMs[key] ?: Long.MAX_VALUE
        val newBestLap = outcome.bestLapMs > 0L && outcome.bestLapMs < prevBestLap
        val newBestRace = outcome.finished && outcome.totalMs > 0L && outcome.totalMs < prevBestRace

        val mode = GameModes.of(outcome.modeId)

        // Career: the round's points come from the engine's own table, and a
        // cup pays its reward once, when it is completed with a win.
        val cupId = activeChampionshipId
        val cup = if (outcome.modeId == GameModeId.CAREER) cupId?.let { Career.byId(it) } else null
        val cupBefore = cup?.let { careerProgress(it.id) }
        val cupAfter = cupBefore?.applyResult(outcome.position)
        val cupJustFinished = cup != null && cupAfter != null && cupBefore != null &&
            Career.isFinished(cup, cupAfter) && !Career.isFinished(cup, cupBefore)
        val cupCoins = if (cupJustFinished && outcome.position == 1) cup!!.cupRewardCoins else 0

        // One settlement call decides coins, XP, levels and achievements, and
        // it is the engine's maths — the app no longer has a second opinion.
        val settlement = com.abdo.racing.engine.RaceSettlement.settle(
            stats = save.stats,
            positionInRace = outcome.position,
            fieldSize = outcome.totalRacers,
            mode = mode.raceMode,
            driftScore = outcome.driftScore,
            unlockedAchievementIds = save.achievements,
        )
        val rewards = Rewards(coins = settlement.totalCoins, xp = settlement.xpGained.toInt())

        val coinsBefore = save.profile.coins
        val xpBefore = save.profile.totalXp
        val levelBefore = settlement.levelBefore
        val coinsAfter = coinsBefore + settlement.totalCoins + cupCoins
        val xpAfter = settlement.updatedStats.xp.toInt()
        val levelAfter = settlement.levelAfter

        val unlocks = Progression.unlocksBetween(levelBefore, levelAfter)
        val tracksNowUnlocked = TrackMetaCatalog.all
            .filter { it.unlockLevel <= levelAfter }
            .map { it.id }
            .toSet()

        save = save.copy(
            // A daily challenge is one attempt per day; the day is stamped
            // when it is raced, so a replay the same day is not offered.
            dailyDay = if (outcome.modeId == GameModeId.DAILY_CHALLENGE) todayKey() else save.dailyDay,
            profile = save.profile.copy(
                coins = coinsAfter,
                totalXp = xpAfter,
                races = save.profile.races + 1,
                wins = save.profile.wins + if (outcome.position == 1 && outcome.totalRacers > 1) 1 else 0,
            ),
            garage = save.garage.copy(
                unlockedTrackIds = save.garage.unlockedTrackIds + tracksNowUnlocked,
            ),
            career = if (cup != null && cupAfter != null) save.career + (cup.id to cupAfter) else save.career,
            stats = settlement.updatedStats,
            achievements = save.achievements + settlement.newAchievements.map { it.id },
            records = save.records.copy(
                bestLapMs = if (newBestLap) save.records.bestLapMs + (key to outcome.bestLapMs)
                else save.records.bestLapMs,
                bestRaceMs = if (newBestRace) save.records.bestRaceMs + (key to outcome.totalMs)
                else save.records.bestRaceMs,
            ),
        )
        persist()
        haptics.bump(settings.haptics)

        val meta = CarMetaCatalog.of(outcome.carId)
        result = RaceResultView(
            trackNameAr = Progression.trackNameAr(outcome.trackId),
            trackNameEn = Progression.trackNameEn(outcome.trackId),
            modeNameAr = Progression.modeNameAr(outcome.modeId),
            modeNameEn = Progression.modeNameEn(outcome.modeId),
            carNameAr = meta.nameAr,
            carNameEn = meta.nameEn,
            position = outcome.position,
            totalRacers = outcome.totalRacers,
            totalLaps = outcome.totalLaps,
            totalMs = outcome.totalMs,
            bestLapMs = outcome.bestLapMs,
            lapTimesMs = outcome.lapTimesMs,
            topSpeedKph = outcome.topSpeedKph.roundToInt(),
            finished = outcome.finished,
            rewards = rewards,
            placementCoins = settlement.placementCoins,
            driftCoins = settlement.driftCoins,
            achievementCoins = settlement.achievementCoins,
            cupCoins = cupCoins,
            cupNameAr = cup?.displayName,
            cupCompleted = cupJustFinished,
            newAchievements = settlement.newAchievements.map { it.displayName },
            coinsBefore = coinsBefore,
            coinsAfter = coinsAfter,
            xpBefore = xpBefore,
            xpAfter = xpAfter,
            levelBefore = levelBefore,
            levelAfter = levelAfter,
            unlocks = unlocks,
            newBestLap = newBestLap,
            newBestRace = newBestRace,
        )
        session = null
        activeChampionshipId = null
        route = Route.Result
    }
}
