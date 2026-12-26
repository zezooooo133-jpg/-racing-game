package com.abdo.racing.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Language
import com.abdo.racing.app.core.RaceRunnerFactory
import com.abdo.racing.app.core.ScriptedRaceRunner
import com.abdo.racing.app.core.SpeedUnit
import com.abdo.racing.app.data.GhostStore
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.SaveData
import com.abdo.racing.app.data.SaveSchema
import com.abdo.racing.app.data.SaveStore
import com.abdo.racing.app.data.UpgradePart
import com.abdo.racing.engine.CareerProgress
import com.abdo.racing.engine.PlayerStats
import com.abdo.racing.engine.RaceConfig
import com.abdo.racing.engine.RenderQuality
import com.abdo.racing.engine.Weather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The save has to survive the app being killed and reopened, and has to survive
 * its own schema changing. Both are checked here against the real store on disk,
 * not against an in-memory copy.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SaveRoundTripTest {

    private val scripted = RaceRunnerFactory { config: RaceConfig ->
        ScriptedRaceRunner(
            trackSpec = config.track,
            playerSpecId = config.playerCar.id,
            opponentCount = config.opponentCount,
        )
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun progressSurvivesAFreshInstance() {
        val first = GameState(context(), scripted)
        val starter = first.save.garage.selectedCarId

        first.buyUpgrade(starter, UpgradePart.ENGINE)
        first.buyUpgrade(starter, UpgradePart.ENGINE)
        first.buyUpgrade(starter, UpgradePart.TIRES)
        first.updateSettings {
            it.copy(
                language = Language.EN,
                speedUnit = SpeedUnit.MPH,
                weather = Weather.RAIN,
                haptics = false,
                graphics = com.abdo.racing.engine.GraphicsSettings.preset(RenderQuality.HIGH),
            )
        }
        first.selectTrack(first.trackId)

        val coins = first.profile.coins
        val xp = first.profile.totalXp
        val upgrades = first.upgradesFor(starter)

        // A brand-new GameState reads the file the old one wrote.
        val second = GameState(context(), scripted)

        assertEquals(coins, second.profile.coins)
        assertEquals(xp, second.profile.totalXp)
        assertEquals(upgrades, second.upgradesFor(starter))
        assertEquals(Language.EN, second.settings.language)
        assertEquals(SpeedUnit.MPH, second.settings.speedUnit)
        assertEquals(Weather.RAIN, second.settings.weather)
        assertEquals(false, second.settings.haptics)
        assertEquals(RenderQuality.HIGH, second.settings.graphics.quality)
        assertEquals(SaveSchema.VERSION, second.save.schemaVersion)
    }

    @Test
    fun aVersionOneSaveStillLoads() {
        // Hand-written v1 payload: no settings.weather key, schemaVersion 1.
        val v1 = """
            {"schemaVersion":1,
             "profile":{"coins":4321,"totalXp":900,"races":4,"wins":1},
             "garage":{"owned":"starter,sport","selected":"sport","tracks":"city_loop",
                       "upgrades":{"sport":{"engine":3,"turbo":1,"brakes":0,"tires":2}}},
             "settings":{"language":"AR","speedUnit":"KPH","haptics":true,"reducedMotion":false,
                         "graphics":{"quality":"MEDIUM","renderScale":0.59,"internalRenderHeight":720,
                                     "shadows":true,"maxShadowCasters":1,"particles":true,
                                     "reflectionMode":"OFF","simplePbr":true,"postEffects":false,
                                     "targetFps":60}},
             "records":{"bestLap":{"city_loop:quick":68940},"bestRace":{}}}
        """.trimIndent()

        val store = SaveStore(context())
        val file = java.io.File(context().filesDir, "progress.json")
        file.writeText(v1)

        val loaded = store.load()

        assertEquals(4321, loaded.profile.coins)
        assertEquals("sport", loaded.garage.selectedCarId)
        assertEquals(3, loaded.garage.upgrades["sport"]?.engine ?: 0)
        assertEquals(68940L, loaded.records.bestLapMs["city_loop:quick"])
        // The v1 -> v2 migration fills the new field with its default instead of
        // dropping the save or crashing on the missing key.
        assertEquals(Weather.CLEAR, loaded.settings.weather)
        // The v2 -> v3 step fills the audio levels the same way, so a save
        // written before sound existed loads with sound at its defaults.
        assertEquals(0.8f, loaded.settings.masterVolume, 0.001f)
        assertEquals(false, loaded.settings.muted)
        assertEquals(SaveSchema.VERSION, loaded.schemaVersion)

        // And it round-trips back out at the current version.
        val reDecoded = SaveSchema.decode(SaveSchema.encode(loaded))
        assertEquals(4321, reDecoded.profile.coins)
        assertEquals(Weather.CLEAR, reDecoded.settings.weather)
    }

    @Test
    fun aCorruptSaveDoesNotBrickTheGame() {
        val file = java.io.File(context().filesDir, "progress.json")
        file.writeText("{ this is not json")
        val loaded = SaveStore(context()).load()
        assertEquals(900, loaded.profile.coins)
        assertTrue(loaded.garage.ownedCarIds.contains(CarMetaCatalog.starterId))
        assertTrue(java.io.File(context().filesDir, "progress.corrupt.json").exists())
    }

    @Test
    fun aV4SaveCarriesTheEngineState() {
        val data = SaveSchema.decode(SaveSchema.encode(SaveData())).copy(
            stats = PlayerStats(races = 9, wins = 3, podiums = 5, driftScoreTotal = 1234L,
                coinsEarned = 7700L, xp = 4200L, championshipsCompleted = 1,
                dailyChallengesPlayed = 2),
            career = mapOf(
                "rookie_cup" to CareerProgress("rookie_cup", nextRound = 2, points = 34, wins = 1),
            ),
            achievements = setOf("first_win", "drift_1000"),
            ghostLaps = mapOf("city_loop:quick" to GhostStore.encode(floatArrayOf(1.5f, -2.25f, 0.75f))),
        )

        val back = SaveSchema.decode(SaveSchema.encode(data))

        assertEquals(SaveSchema.VERSION, back.schemaVersion)
        assertEquals(9, back.stats.races)
        assertEquals(3, back.stats.wins)
        assertEquals(1234L, back.stats.driftScoreTotal)
        assertEquals(4200L, back.stats.xp)
        assertEquals(2, back.stats.dailyChallengesPlayed)
        assertEquals(2, back.career["rookie_cup"]?.nextRound)
        assertEquals(34, back.career["rookie_cup"]?.points)
        assertEquals(setOf("first_win", "drift_1000"), back.achievements)
        val ghost = GhostStore.decode(back.ghostLaps.getValue("city_loop:quick"))!!
        assertEquals(3, ghost.size)
        assertEquals(1.5f, ghost[0], 0.0001f)
        assertEquals(-2.25f, ghost[1], 0.0001f)
    }

    @Test
    fun anIdWeDoNotRecogniseIsKeptNotDropped() {
        val payload = """
            {"schemaVersion":3,
             "profile":{"coins":100,"totalXp":50,"races":1,"wins":0},
             "garage":{"owned":"starter,ghost_car_9000","selected":"starter","tracks":"city_loop",
                       "upgrades":{"ghost_car_9000":{"engine":3,"nitro":2}}},
             "settings":{},"records":{}}
        """.trimIndent()

        val loaded = SaveSchema.decode(payload)

        assertTrue(loaded.garage.ownedCarIds.contains("ghost_car_9000"))
        assertEquals(3, loaded.garage.upgrades["ghost_car_9000"]?.engine)
        assertEquals(2, loaded.garage.upgrades["ghost_car_9000"]?.nitro)
        assertEquals(0, loaded.garage.upgrades["ghost_car_9000"]?.weight)
        assertEquals(50L, loaded.stats.xp)
        assertEquals(1, loaded.stats.races)
    }
}
