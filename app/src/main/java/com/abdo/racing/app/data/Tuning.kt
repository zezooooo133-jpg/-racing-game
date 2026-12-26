package com.abdo.racing.app.data

import com.abdo.racing.engine.CarCatalog
import com.abdo.racing.engine.CarSpec
import com.abdo.racing.engine.Garage
import com.abdo.racing.engine.UpgradeType
import kotlin.math.roundToInt

/** The six things money can buy, and they are the engine's six, not ours: the
 *  garage screen and the race simulation must never disagree about what an
 *  upgrade is. [UpgradePart] stays as the name the UI uses. */
typealias UpgradePart = UpgradeType

const val MAX_UPGRADE_LEVEL = Garage.MAX_LEVEL

/** One car's upgrade levels. A part that is absent is level 0, so a save
 *  written before a part existed still loads with that part stock. */
data class CarUpgrades(val levels: Map<UpgradeType, Int> = emptyMap()) {

    fun of(part: UpgradeType): Int = (levels[part] ?: 0).coerceIn(0, MAX_UPGRADE_LEVEL)

    fun with(part: UpgradeType, level: Int): CarUpgrades =
        copy(levels = levels + (part to level.coerceIn(0, MAX_UPGRADE_LEVEL)))

    val engine: Int get() = of(UpgradeType.ENGINE)
    val turbo: Int get() = of(UpgradeType.TURBO)
    val brakes: Int get() = of(UpgradeType.BRAKES)
    val tires: Int get() = of(UpgradeType.TIRES)
    val nitro: Int get() = of(UpgradeType.NITRO)
    val weight: Int get() = of(UpgradeType.WEIGHT)

    val total: Int get() = levels.values.sum()
    val isStock: Boolean get() = total == 0

    companion object {
        val NONE = CarUpgrades()
        val MAX = CarUpgrades(UpgradeType.entries.associateWith { MAX_UPGRADE_LEVEL })
    }
}

/** The stat a bar or a comparison refers to. */
enum class Stat { SPEED, ACCEL, BRAKE, GRIP, NITRO }

/**
 * Upgrade maths. This is the only place that turns money into performance, and
 * its output is a plain [CarSpec] that goes straight into RaceConfig — which is
 * what keeps the engine ignorant of the garage.
 *
 * Percentages are deliberately small per level (5 levels ≈ +11% top speed) so a
 * fully upgraded starter is still slower than a stock supercar.
 */
object CarTuning {

    /** The spec the race actually simulates. The maths lives in the engine's
     *  Garage so the garage screen and the simulation cannot drift apart. */
    fun apply(spec: CarSpec, upgrades: CarUpgrades): CarSpec =
        Garage.applyUpgrades(spec, upgrades.levels)

    /** Coins for the next level of [part]. The curve is the engine's. */
    fun cost(meta: CarMeta, part: UpgradePart, nextLevel: Int): Int =
        Garage.upgradeCost(part, (nextLevel - 1).coerceIn(0, MAX_UPGRADE_LEVEL - 1))

    /** 0..100, for comparing cars at a glance. Normalised against the fastest
     *  numbers the engine's catalog can reach. */
    fun rating(spec: CarSpec): Int {
        val speed = (spec.maxSpeed / 70f).coerceIn(0f, 1f)
        val accel = (spec.acceleration / 26f).coerceIn(0f, 1f)
        val brake = (spec.brakePower / 42f).coerceIn(0f, 1f)
        val grip = spec.grip.coerceIn(0f, 1f)
        return ((speed * 0.34f + accel * 0.26f + brake * 0.16f + grip * 0.24f) * 100f).roundToInt()
    }

    /** 0..1 for a stat bar. */
    fun fraction(spec: CarSpec, stat: Stat): Float = when (stat) {
        Stat.SPEED -> (spec.maxSpeed / 70f).coerceIn(0f, 1f)
        Stat.ACCEL -> (spec.acceleration / 26f).coerceIn(0f, 1f)
        Stat.BRAKE -> (spec.brakePower / 42f).coerceIn(0f, 1f)
        Stat.GRIP -> spec.grip.coerceIn(0f, 1f)
        // Nitro has no 0..1 scale of its own; it is shown as a multiplier.
        Stat.NITRO -> ((spec.nitroBoost - 1f) / 0.9f).coerceIn(0f, 1f)
    }

    /** One formatter for every place a stat is shown, so the garage row and the
     *  upgrade row can never disagree by a rounding step. */
    fun valueLabel(spec: CarSpec, stat: Stat): String = when (stat) {
        Stat.SPEED -> (spec.maxSpeed * 3.6f).roundToInt().toString()
        Stat.ACCEL -> String.format(java.util.Locale.US, "%.1f", spec.acceleration)
        Stat.BRAKE -> String.format(java.util.Locale.US, "%.0f", spec.brakePower)
        Stat.GRIP -> "${(spec.grip * 100f).roundToInt()}%"
        Stat.NITRO -> String.format(java.util.Locale.US, "×%.2f", spec.nitroBoost)
    }

    /** Bar fill relative to the best car in the catalogue, so the differences
     *  between cars are actually visible instead of all sitting near the top. */
    fun relativeFraction(spec: CarSpec, stat: Stat): Float {
        val best = when (stat) {
            Stat.SPEED -> CarCatalog.ALL.maxOf { it.maxSpeed }
            Stat.ACCEL -> CarCatalog.ALL.maxOf { it.acceleration }
            Stat.BRAKE -> CarCatalog.ALL.maxOf { it.brakePower }
            Stat.GRIP -> CarCatalog.ALL.maxOf { it.grip }
            Stat.NITRO -> CarCatalog.ALL.maxOf { it.nitroBoost }
        }
        val value = when (stat) {
            Stat.SPEED -> spec.maxSpeed
            Stat.ACCEL -> spec.acceleration
            Stat.BRAKE -> spec.brakePower
            Stat.GRIP -> spec.grip
            Stat.NITRO -> spec.nitroBoost
        }
        return (value / best).coerceIn(0f, 1f)
    }
}
