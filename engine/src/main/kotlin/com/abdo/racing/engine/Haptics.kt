package com.abdo.racing.engine

import kotlin.math.abs

/** One vibration pulse: play [amplitude01] for [durationMs]. */
data class HapticPulse(val durationMs: Long, val amplitude01: Float)

/**
 * Pure haptic cue logic (no Android): turns the real simulation state
 * into what the phone should feel, so ui/ only wires a Vibrator.
 * Boda owns the feel; the Android player is `RaceHapticsEngine` in
 * render/, mirroring how RaceAudioSynth / RaceAudioEngine split.
 *
 * Continuous rumble follows the player car only: off-track roughness
 * is the strongest layer, then drift slide, nitro/boost surge,
 * camera shake and a faint high-speed buzz. On smooth asphalt at
 * cruising speed it is exactly 0 — the phone stays still, so the
 * layers that do fire actually mean something.
 *
 * One-shot pulses come from [RaceEvent]s for the player only (an AI
 * car crashing across the track must not shake your hands), scaled
 * by impact where the event carries one. Pulses are merged per
 * [onEvents] call to the strongest one, so a barrel + collision in
 * the same frame is one thump, not a buzzsaw.
 */
class RaceHapticCues {

    /** Master switch; wire to `save.settings.haptics`. */
    var enabled: Boolean = true

    private var playerId: Int = -1
    private var continuous01: Float = 0f

    /** Feed every frame's snapshot (same one the renderer draws). */
    fun update(snap: RaceSnapshot) {
        val p = snap.cars.firstOrNull { it.isPlayer } ?: run {
            continuous01 = 0f; return
        }
        playerId = p.id
        if (!enabled || snap.paused || p.finished || p.eliminated) {
            continuous01 = 0f; return
        }
        val speed01 = (abs(p.forwardSpeed) / 70f).coerceIn(0f, 1f)
        var level = 0f
        // Off the road the surface itself shakes the car; worse fast.
        if (p.offTrack && speed01 > 0.05f) {
            level = maxOf(level, 0.35f + 0.55f * speed01)
        }
        // Sliding tires judder in proportion to the slide.
        if (p.driftIntensity > 0.15f && speed01 > 0.1f) {
            level = maxOf(level, 0.15f + 0.45f * p.driftIntensity)
        }
        // Nitro / boost surge through the seat.
        if (p.nitroActive || p.boostPadActive) {
            level = maxOf(level, 0.30f + 0.30f * speed01)
        }
        // Impact shake the camera already feels, in the hands too.
        level = maxOf(level, snap.camera.shake01 * 0.8f)
        // Spin recovery fight.
        if (abs(p.spinRate) > 0.4f) {
            level = maxOf(level, (abs(p.spinRate) / 2.5f).coerceIn(0f, 0.7f))
        }
        // Faint buzz only near top speed; cruising is silent.
        if (speed01 > 0.8f) level = maxOf(level, 0.12f)
        continuous01 = level.coerceIn(0f, 1f)
    }

    /** Current continuous rumble 0..1 (0 = phone still). */
    fun continuous(): Float = if (enabled) continuous01 else 0f

    /**
     * Pulses for this frame's events, strongest first, at most one:
     * simultaneous events merge into the single hardest thump.
     * Empty when disabled or nothing player-relevant happened.
     */
    fun onEvents(events: List<RaceEvent>): List<HapticPulse> {
        if (!enabled || events.isEmpty()) return emptyList()
        var best: HapticPulse? = null
        fun offer(durationMs: Long, amplitude01: Float) {
            val pulse = HapticPulse(durationMs, amplitude01.coerceIn(0f, 1f))
            if (best == null || pulse.amplitude01 > best!!.amplitude01) best = pulse
        }
        for (e in events) when (e) {
            is RaceEvent.Collision -> if (e.carId == playerId) {
                // impactSpeed m/s: a scrape taps, a wall at speed thumps.
                val a = (e.impactSpeed / 22f).coerceIn(0.15f, 1f)
                offer((40 + 160 * a).toLong(), a)
            }
            is RaceEvent.BarrelExploded -> if (e.carId == playerId) offer(260, 1f)
            is RaceEvent.CountdownTick -> offer(45, 0.45f)
            RaceEvent.GreenLight -> offer(140, 0.8f)
            is RaceEvent.BoostPadHit -> if (e.carId == playerId) offer(90, 0.55f)
            is RaceEvent.NitroPickup -> if (e.carId == playerId) offer(60, 0.4f)
            RaceEvent.PlayerWrongWay -> offer(120, 0.6f)
            RaceEvent.PlayerResetToTrack -> offer(80, 0.5f)
            is RaceEvent.LapCompleted -> if (e.carId == playerId) offer(70, 0.45f)
            is RaceEvent.CarFinished -> if (e.carId == playerId) offer(300, 0.85f)
            is RaceEvent.CarEliminated -> if (e.carId == playerId) offer(300, 0.9f)
            is RaceEvent.Overtake -> offer(35, if (e.nearMiss) 0.5f else 0.3f)
            else -> Unit // banners/flags/AI: eyes, not hands
        }
        return listOfNotNull(best)
    }
}
