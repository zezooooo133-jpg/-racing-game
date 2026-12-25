package com.abdo.racing.engine

/**
 * AUTO quality governor: the contract promises AUTO "measures frame
 * stability and picks a tier per device" — this is that measurement,
 * as pure logic the renderer feeds one frame time at a time.
 *
 * Ladder (best first), all inside the target-device ceiling
 * (Infinix HOT 60 Pro+, Mali-G57 MC2): never above 720p internal,
 * cubemap reflections only as the proven-fast bonus tier.
 *   0 bonus : 720p + cubemap reflections (device proved it)
 *   1 base  : 720p, 1 shadow caster, particles (MEDIUM baseline)
 *   2       : ~640p, 1 shadow caster, particles
 *   3       : 540p, shadows off, particles
 *   4 floor : ~450p, shadows/particles off
 *
 * Behaviour: downgrade quickly when the smoothed frame time stays
 * over budget, upgrade only after a long clearly-fast stretch, with
 * a cooldown after every change — hysteresis so the picture never
 * pumps up/down. Single hitches (asset load, GC, >100ms) and the
 * warm-up frames are ignored. Fixed qualities (LOW/MEDIUM/HIGH)
 * are never touched: the player's explicit choice wins.
 */
class AutoQualityGovernor(base: GraphicsSettings = GraphicsSettings.preset(RenderQuality.AUTO)) {

    private val fixed: GraphicsSettings? =
        if (base.quality == RenderQuality.AUTO) null else base
    private val budgetMs: Float = 1000f / base.targetFps.coerceIn(24, 120)

    /** Current ladder rung; 1 = MEDIUM baseline. Meaningless when fixed. */
    var tier: Int = BASE_TIER
        private set

    /** Settings the renderer should use right now. */
    val current: GraphicsSettings
        get() = fixed ?: LADDER[tier]

    private var emaMs: Float = budgetMs
    private var framesSeen: Int = 0
    private var slowStreak: Int = 0
    private var fastStreak: Int = 0
    private var cooldownFrames: Int = 0

    /** Smoothed frame time (ms), for HUD/debug readouts. */
    val smoothedFrameMs: Float get() = emaMs

    fun reset() {
        tier = BASE_TIER
        emaMs = budgetMs
        framesSeen = 0
        slowStreak = 0
        fastStreak = 0
        cooldownFrames = 0
    }

    /**
     * Feed one rendered frame's duration. Returns the new settings
     * when the tier changes (renderer applies renderScale/effects),
     * or null when nothing changes.
     */
    fun onFrame(frameMs: Float): GraphicsSettings? {
        if (fixed != null) return null
        if (frameMs.isNaN() || frameMs <= 0f || frameMs > HITCH_MS) return null
        framesSeen++
        // EMA with a modest alpha: reacts in ~half a second, ignores jitter.
        emaMs += (frameMs - emaMs) * EMA_ALPHA
        if (framesSeen <= WARMUP_FRAMES) return null
        if (cooldownFrames > 0) {
            cooldownFrames--
            slowStreak = 0
            fastStreak = 0
            return null
        }
        when {
            emaMs > budgetMs * SLOW_FACTOR -> { slowStreak++; fastStreak = 0 }
            emaMs < budgetMs * FAST_FACTOR -> { fastStreak++; slowStreak = 0 }
            else -> { slowStreak = 0; fastStreak = 0 }
        }
        if (slowStreak >= SLOW_FRAMES && tier < LADDER.lastIndex) {
            tier++
            return changed()
        }
        if (fastStreak >= FAST_FRAMES && tier > 0) {
            tier--
            return changed()
        }
        return null
    }

    private fun changed(): GraphicsSettings {
        slowStreak = 0
        fastStreak = 0
        cooldownFrames = COOLDOWN_FRAMES
        // Re-centre the EMA on budget so the next decision measures
        // the new tier, not the old one's history.
        emaMs = budgetMs
        return current
    }

    companion object {
        const val BASE_TIER = 1
        private const val WARMUP_FRAMES = 60
        private const val HITCH_MS = 100f
        private const val EMA_ALPHA = 0.05f
        private const val SLOW_FACTOR = 1.15f
        private const val FAST_FACTOR = 0.62f
        private const val SLOW_FRAMES = 45    // ~0.75s over budget at 60fps
        private const val FAST_FRAMES = 600   // ~10s clearly fast before up
        private const val COOLDOWN_FRAMES = 180

        private fun auto(
            scale: Float, height: Int, shadows: Boolean, casters: Int,
            particles: Boolean, reflections: ReflectionMode,
        ) = GraphicsSettings(
            quality = RenderQuality.AUTO, renderScale = scale,
            internalRenderHeight = height, shadows = shadows,
            maxShadowCasters = casters, particles = particles,
            reflectionMode = reflections, postEffects = false, targetFps = 60,
        )

        /** Best first; index 1 is exactly the MEDIUM/AUTO preset. */
        val LADDER: List<GraphicsSettings> = listOf(
            auto(0.59f, 720, true, 1, true, ReflectionMode.CUBEMAP),
            GraphicsSettings.preset(RenderQuality.AUTO),
            auto(0.52f, 640, true, 1, true, ReflectionMode.OFF),
            auto(0.44f, 540, false, 0, true, ReflectionMode.OFF),
            auto(0.37f, 450, false, 0, false, ReflectionMode.OFF),
        )
    }
}
