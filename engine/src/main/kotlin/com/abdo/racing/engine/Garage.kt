package com.abdo.racing.engine

/**
 * Garage upgrades + race economy numbers. Pure Kotlin: ui/ owns the wallet,
 * saving and screens; the engine owns what an upgrade does to [CarSpec], so
 * a bought upgrade is felt in the physics, never just a number on a screen.
 * Levels are 0..[MAX_LEVEL]; every effect is multiplicative and capped so a
 * fully upgraded starter stays below a stock supercar.
 */
enum class UpgradeType { ENGINE, TURBO, BRAKES, TIRES, NITRO, WEIGHT }

object Garage {
    const val MAX_LEVEL = 5

    /** Coin cost to go from [level] to level+1 (level in 0..MAX_LEVEL-1). */
    fun upgradeCost(type: UpgradeType, level: Int): Int {
        require(level in 0 until MAX_LEVEL) { "level $level" }
        val base = when (type) {
            UpgradeType.ENGINE -> 600
            UpgradeType.TURBO -> 900
            UpgradeType.BRAKES -> 400
            UpgradeType.TIRES -> 450
            UpgradeType.NITRO -> 500
            UpgradeType.WEIGHT -> 700
        }
        // ~1.9x per level: cheap early wins, real saving for the top level.
        var cost = base.toFloat()
        repeat(level) { cost *= 1.9f }
        return (cost / 10f).toInt() * 10
    }

    /**
     * Apply [levels] (missing type = 0) to [base], returning the spec the
     * race actually simulates. Unknown/out-of-range levels are clamped.
     */
    fun applyUpgrades(base: CarSpec, levels: Map<UpgradeType, Int>): CarSpec {
        fun lvl(t: UpgradeType) = (levels[t] ?: 0).coerceIn(0, MAX_LEVEL)
        val engine = lvl(UpgradeType.ENGINE)
        val turbo = lvl(UpgradeType.TURBO)
        val brakes = lvl(UpgradeType.BRAKES)
        val tires = lvl(UpgradeType.TIRES)
        val nitro = lvl(UpgradeType.NITRO)
        val weight = lvl(UpgradeType.WEIGHT)
        return base.copy(
            // +2.5% top speed / +4% acceleration per engine level.
            maxSpeed = base.maxSpeed * (1f + 0.025f * engine + 0.015f * turbo),
            acceleration = base.acceleration *
                (1f + 0.04f * engine + 0.05f * turbo + 0.02f * weight),
            brakePower = base.brakePower * (1f + 0.06f * brakes + 0.015f * weight),
            // Tires add grip but never erase a drift car's character (cap .97).
            grip = (base.grip + 0.02f * tires).coerceAtMost(0.97f),
            steerRate = base.steerRate * (1f + 0.02f * weight + 0.01f * tires),
            nitroBoost = base.nitroBoost + 0.05f * nitro,
        )
    }

    /** Total coins sunk into a build; ui/ shows it as garage value. */
    fun totalUpgradeCost(levels: Map<UpgradeType, Int>): Int =
        UpgradeType.entries.sumOf { type ->
            val level = (levels[type] ?: 0).coerceIn(0, MAX_LEVEL)
            (0 until level).sumOf { upgradeCost(type, it) }
        }
}

/**
 * Coin rewards. ui/ credits these after a race; keeping the table here means
 * career/quick/daily all pay by one rule and balance changes land in one file.
 */
object RaceRewards {
    /** Coins for finishing [positionInRace] in a field of [fieldSize]. */
    fun coinsFor(positionInRace: Int, fieldSize: Int, mode: RaceMode): Int {
        if (positionInRace < 1 || fieldSize < 1) return 0
        val base = when (positionInRace) {
            1 -> 1000; 2 -> 700; 3 -> 500; 4 -> 350; 5 -> 250
            else -> (160 - 15 * (positionInRace - 6)).coerceAtLeast(50)
        }
        val modeMultiplier = when (mode) {
            RaceMode.CAREER -> 1.5f
            RaceMode.DAILY_CHALLENGE -> 2f
            RaceMode.TIME_TRIAL, RaceMode.DRIFT -> 0.6f
            else -> 1f
        }
        return (base * modeMultiplier).toInt()
    }

    /** DRIFT mode pays by score on top of the placement table. */
    fun driftBonus(driftScore: Long): Int = (driftScore / 100L).toInt().coerceAtMost(1500)
}
