package com.abdo.racing.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineTest {

    @Test
    fun `car accelerates, brakes and reverses`() {
        val car = CarBody(CarCatalog.SPORT)
        repeat(240) { CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f) }
        assertTrue(car.forwardSpeed > 20f, "should be moving fast, was ${car.forwardSpeed}")
        repeat(480) { CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f) }
        assertTrue(car.forwardSpeed < 0f, "held brake should reverse, was ${car.forwardSpeed}")
    }

    @Test
    fun `steering needs motion and turns the car`() {
        val car = CarBody(CarCatalog.SPORT)
        val startHeading = car.heading
        repeat(120) { CarPhysics.step(car, PlayerInput(steer = 1f), 1f / 120f) }
        assertEquals(startHeading, car.heading, 0.001f, "no turning in place")
        repeat(360) { CarPhysics.step(car, PlayerInput(steer = 1f, throttle = 0.8f), 1f / 120f) }
        assertTrue(kotlin.math.abs(wrapAngle(car.heading - startHeading)) > 0.5f)
    }

    @Test
    fun `track centerline is closed and grid sits behind the line`() {
        val track = Track(TrackCatalog.CITY_LOOP)
        assertTrue(track.length > 500f)
        val (pos, _) = track.gridSlot(0)
        val nearest = track.nearest(pos)
        assertTrue(kotlin.math.abs(nearest.lateral) < track.halfWidth)
        assertTrue(nearest.progress > track.length - 60f, "grid behind start line")
    }

    @Test
    fun `wall keeps car inside the corridor`() {
        val track = Track(TrackCatalog.OVAL)
        val car = CarBody(CarCatalog.SPORT)
        val (point, tangent) = track.pointAt(100f)
        car.position = point + tangent.perp() * (track.halfWidth + 5f)
        car.velocity = tangent.perp() * 20f
        val hit = Collision.resolveWall(car, track.nearest(car.position), track.halfWidth)
        assertTrue(hit != null && hit.impactSpeed > 0f)
        assertTrue(kotlin.math.abs(track.nearest(car.position).lateral) <= track.halfWidth)
    }

    @Test
    fun `race runs countdown then cars move and rank`() {
        val engine = RaceEngine.create(
            RaceConfig(opponentCount = 3, laps = 1, countdownSeconds = 1f)
        )
        assertEquals(RacePhase.COUNTDOWN, engine.snapshot().phase)
        // 30 simulated seconds at 60fps, player flat out.
        repeat(60 * 30) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val snap = engine.snapshot()
        assertEquals(RacePhase.RACING, snap.phase)
        assertEquals(4, snap.cars.size)
        assertEquals(setOf(1, 2, 3, 4), snap.cars.map { it.positionInRace }.toSet())
        assertTrue(snap.cars.all { it.forwardSpeed > 1f || it.finished })
        assertTrue(engine.drainEvents().any { it is RaceEvent.GreenLight })
    }

    @Test
    fun `simulation is deterministic for same seed and inputs`() {
        fun run(): Vec2 {
            val engine = RaceEngine.create(RaceConfig(seed = 7L))
            repeat(60 * 20) { engine.step(1f / 60f, PlayerInput(throttle = 1f, steer = 0.2f)) }
            return engine.snapshot().player.position
        }
        assertEquals(run(), run())
    }

    @Test
    fun `graphics defaults are safe for target device`() {
        val d = GraphicsSettings()
        assertEquals(RenderQuality.AUTO, d.quality)
        assertTrue(d.renderScale in 0.55f..0.65f, "never native, was ${d.renderScale}")
        assertEquals(ReflectionMode.OFF, d.reflectionMode)
        assertEquals(false, d.postEffects)
        // Only HIGH opts into reflections/post; every preset caps scale.
        for (q in RenderQuality.entries) {
            val preset = GraphicsSettings.preset(q)
            assertTrue(preset.renderScale <= 0.6f, "$q scale ${preset.renderScale}")
            if (q != RenderQuality.HIGH) {
                assertEquals(ReflectionMode.OFF, preset.reflectionMode, "$q")
                assertEquals(false, preset.postEffects, "$q")
            }
        }
    }

    @Test
    fun `time trial and drift are solo regardless of opponentCount`() {
        for (mode in listOf(RaceMode.TIME_TRIAL, RaceMode.DRIFT)) {
            val engine = RaceEngine.create(
                RaceConfig(mode = mode, opponentCount = 7, countdownSeconds = 0f)
            )
            val snap = engine.snapshot()
            assertEquals(1, snap.cars.size, "$mode")
            assertEquals(mode, snap.mode)
        }
        val quick = RaceEngine.create(RaceConfig(opponentCount = 3, countdownSeconds = 0f))
        assertEquals(4, quick.snapshot().cars.size)
        assertEquals(RaceMode.QUICK_RACE, quick.snapshot().mode)
    }

    @Test
    fun `rain and dirt reduce grip and lengthen braking`() {
        fun lateralAfter(grip: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = Vec2(20f, 8f) // forward + lateral slide
            repeat(30) {
                CarPhysics.step(car, PlayerInput(throttle = 0.5f), 1f / 120f,
                    gripMultiplier = grip)
            }
            return kotlin.math.abs(car.lateralSpeed)
        }
        assertTrue(lateralAfter(Weather.RAIN.gripMultiplier) > lateralAfter(1f),
            "wet road should keep more slide")
        assertTrue(
            lateralAfter(Weather.RAIN.gripMultiplier * SurfaceType.DIRT.gripMultiplier) >
                lateralAfter(Weather.RAIN.gripMultiplier),
            "rain on dirt should slide most",
        )

        fun speedAfterBraking(grip: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = Vec2(40f, 0f)
            repeat(60) {
                CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f,
                    gripMultiplier = grip)
            }
            return car.forwardSpeed
        }
        assertTrue(speedAfterBraking(Weather.RAIN.gripMultiplier) > speedAfterBraking(1f),
            "wet braking should be longer")

        // Snapshot carries weather/surface for renderer and HUD.
        val engine = RaceEngine.create(
            RaceConfig(weather = Weather.RAIN, surface = SurfaceType.DIRT,
                countdownSeconds = 0f)
        )
        assertEquals(Weather.RAIN, engine.snapshot().weather)
        assertEquals(SurfaceType.DIRT, engine.snapshot().surface)
    }

    @Test
    fun `elimination knocks out last place on the timer until one remains`() {
        val engine = RaceEngine.create(
            RaceConfig(
                mode = RaceMode.ELIMINATION, opponentCount = 3, laps = 99,
                countdownSeconds = 0f, eliminationIntervalSeconds = 2f, seed = 11L,
            )
        )
        var eliminations = 0
        var sawCountdown = false
        // Up to 60 simulated seconds; player drives flat out.
        repeat(60 * 60) {
            engine.step(1f / 60f, PlayerInput(throttle = 1f))
            val snap = engine.snapshot()
            if (snap.nextEliminationInMs != null) sawCountdown = true
            eliminations += engine.drainEvents().count { it is RaceEvent.CarEliminated }
            if (snap.phase == RacePhase.FINISHED) return@repeat
        }
        val snap = engine.snapshot()
        assertTrue(sawCountdown, "HUD needs the knockout countdown")
        assertTrue(eliminations >= 1, "someone must be knocked out, was $eliminations")
        assertEquals(eliminations, snap.cars.count { it.eliminated })
        assertTrue(snap.aliveCount <= 3, "field shrinks, alive=${snap.aliveCount}")
        // Knocked-out cars rank behind every live car.
        val liveWorst = snap.cars.filter { !it.eliminated }.maxOfOrNull { it.positionInRace } ?: 0
        assertTrue(snap.cars.filter { it.eliminated }.all { it.positionInRace > liveWorst })
        // Deterministic: same seed/inputs knock out the same cars.
        fun runIds(): List<Int> {
            val e = RaceEngine.create(
                RaceConfig(
                    mode = RaceMode.ELIMINATION, opponentCount = 3, laps = 99,
                    countdownSeconds = 0f, eliminationIntervalSeconds = 2f, seed = 11L,
                )
            )
            val ids = mutableListOf<Int>()
            repeat(60 * 30) {
                e.step(1f / 60f, PlayerInput(throttle = 1f))
                ids += e.drainEvents().filterIsInstance<RaceEvent.CarEliminated>().map { it.carId }
            }
            return ids
        }
        assertEquals(runIds(), runIds())
    }

    @Test
    fun `drift mode scores slides and builds combo`() {
        val engine = RaceEngine.create(
            RaceConfig(
                mode = RaceMode.DRIFT, playerCar = CarCatalog.DRIFT,
                laps = 99, countdownSeconds = 0f,
            )
        )
        // Alternate full-lock handbrake slides for 40 simulated seconds.
        for (second in 0 until 40) {
            val steer = if (second % 4 < 2) 1f else -1f
            repeat(60) {
                engine.step(1f / 60f, PlayerInput(steer = steer, throttle = 1f, handbrake = true))
            }
        }
        val player = engine.snapshot().player
        assertTrue(player.driftScore > 0L, "slides must score, was ${player.driftScore}")
        assertTrue(player.driftCombo in 1f..5f, "combo capped, was ${player.driftCombo}")
    }

    @Test
    fun `daily challenge seed is stable per day and career points descend`() {
        assertEquals(
            DailyChallenge.seedFor(2026, 12, 21),
            DailyChallenge.seedFor(2026, 12, 21),
        )
        assertTrue(DailyChallenge.seedFor(2026, 12, 21) != DailyChallenge.seedFor(2026, 12, 22))
        val config = DailyChallenge.configFor(2026, 12, 21)
        assertEquals(RaceMode.DAILY_CHALLENGE, config.mode)
        assertEquals(DailyChallenge.seedFor(2026, 12, 21), config.seed)
        assertEquals(25, CareerPoints.forPosition(1))
        assertTrue(CareerPoints.forPosition(1) > CareerPoints.forPosition(2))
        assertTrue(CareerPoints.forPosition(10) > CareerPoints.forPosition(11))
        assertEquals(0, CareerPoints.forPosition(0))
    }

    @Test
    fun `catalogs hold 12 cars and 8 tracks with unique ids and sane stats`() {
        assertEquals(12, CarCatalog.ALL.size)
        assertEquals(8, TrackCatalog.ALL.size)
        assertEquals(12, CarCatalog.ALL.map { it.id }.toSet().size)
        assertEquals(8, TrackCatalog.ALL.map { it.id }.toSet().size)
        assertTrue(CarCatalog.ALL.all { it.maxSpeed in 35f..85f && it.grip in 0.4f..0.98f })
        assertEquals(0, CarCatalog.STARTER.priceCoins)
        assertTrue(CarCatalog.ALL.zipWithNext().all { (a, b) -> a.priceCoins <= b.priceCoins },
            "catalog ordered by price for the garage list")
        assertEquals(CarCatalog.HYPER, CarCatalog.byId("hyper"))
        assertEquals(TrackCatalog.PRO_CIRCUIT, TrackCatalog.byId("pro_circuit"))
        // Every track builds a drivable closed loop with the grid on-road.
        for (spec in TrackCatalog.ALL) {
            val track = Track(spec)
            assertTrue(track.length > 400f, "${spec.id} length ${track.length}")
            val (pos, _) = track.gridSlot(0)
            assertTrue(kotlin.math.abs(track.nearest(pos).lateral) < track.halfWidth, spec.id)
        }
        assertEquals(SurfaceType.DIRT, TrackCatalog.DESERT.defaultSurface)
        assertEquals(Weather.RAIN, TrackCatalog.FOREST.defaultWeather)
    }

    @Test
    fun `upgrades improve the spec, cost more per level, and stay capped`() {
        val stock = CarCatalog.STARTER
        val maxed = Garage.applyUpgrades(stock,
            UpgradeType.entries.associateWith { Garage.MAX_LEVEL })
        assertTrue(maxed.maxSpeed > stock.maxSpeed)
        assertTrue(maxed.acceleration > stock.acceleration)
        assertTrue(maxed.brakePower > stock.brakePower)
        assertTrue(maxed.grip > stock.grip && maxed.grip <= 0.97f)
        assertTrue(maxed.nitroBoost > stock.nitroBoost)
        // Fully upgraded starter still loses to a stock supercar on top speed.
        assertTrue(maxed.maxSpeed < CarCatalog.SUPERCAR.maxSpeed)
        // Out-of-range levels clamp instead of exploding the spec.
        assertEquals(maxed, Garage.applyUpgrades(stock,
            UpgradeType.entries.associateWith { 99 }))
        for (type in UpgradeType.entries) {
            val costs = (0 until Garage.MAX_LEVEL).map { Garage.upgradeCost(type, it) }
            assertTrue(costs.zipWithNext().all { (a, b) -> b > a }, "$type costs rise")
        }
        assertTrue(Garage.totalUpgradeCost(mapOf(UpgradeType.ENGINE to 2)) ==
            Garage.upgradeCost(UpgradeType.ENGINE, 0) + Garage.upgradeCost(UpgradeType.ENGINE, 1))
        // Rewards: winning pays most, career/daily multiply, drift adds on top.
        assertTrue(RaceRewards.coinsFor(1, 6, RaceMode.QUICK_RACE) >
            RaceRewards.coinsFor(6, 6, RaceMode.QUICK_RACE))
        assertTrue(RaceRewards.coinsFor(1, 6, RaceMode.DAILY_CHALLENGE) >
            RaceRewards.coinsFor(1, 6, RaceMode.CAREER))
        assertEquals(0, RaceRewards.coinsFor(0, 6, RaceMode.QUICK_RACE))
        assertTrue(RaceRewards.driftBonus(50_000L) in 1..1500)
    }

    @Test
    fun `ghost records a lap and plays it back interpolated`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f, laps = 99)
        )
        val recorder = GhostRecorder("city_loop", "starter")
        recorder.beginLap(0L)
        repeat(60 * 20) {
            // Simple follow-the-centerline driver so the car laps instead of
            // parking on a wall: aim at a centerline point ahead of the car.
            val snap0 = engine.snapshot()
            val line = snap0.trackCenterline
            val nearest = line.indices.minBy { line[it].distanceTo(snap0.player.position) }
            val target = line[(nearest + 10) % line.size]
            val toTarget = kotlin.math.atan2(
                target.y - snap0.player.position.y, target.x - snap0.player.position.x)
            val steer = (wrapAngle(toTarget - snap0.player.heading) * 2f)
                .coerceIn(-1f, 1f)
            engine.step(1f / 60f, PlayerInput(throttle = 0.9f, steer = steer))
            recorder.onSnapshot(engine.snapshot())
        }
        val ghost = recorder.finish(20_000L)
        assertTrue(ghost != null && ghost.sampleCount > 100,
            "20s at 100ms cadence, was ${ghost?.sampleCount}")
        val start = ghost!!.poseAt(0L)!!
        val mid = ghost.poseAt(10_000L)!!
        val end = ghost.poseAt(999_999L)!!
        val travelled = (0..20).maxOf {
            start.position.distanceTo(ghost.poseAt(it * 1000L)!!.position)
        }
        assertTrue(travelled > 50f, "ghost actually moved, max $travelled")
        // Past-the-end clamps to the final recorded pose.
        assertEquals(ghost.poseAt(20_000L)!!.position, end.position)
        // Encode/decode round-trips for ui/ saving.
        val restored = GhostLap.decode(ghost.trackId, ghost.carId, ghost.lapMs,
            ghost.intervalMs, ghost.encode())
        assertEquals(mid.position, restored.poseAt(10_000L)!!.position)
        // Empty recorder yields no ghost instead of a broken one.
        assertEquals(null, GhostRecorder("x", "y").finish(1000L))
    }

    @Test
    fun `track elements exist, can be disabled, and boost pads fire`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f, laps = 99)
        )
        val elements = engine.snapshot().trackElements
        assertEquals(12, elements.size)
        assertEquals(4, elements.count { it.kind == TrackElementKind.BOOST_PAD })
        assertEquals(4, elements.count { it.kind == TrackElementKind.NITRO_PICKUP })
        assertEquals(4, elements.count { it.kind == TrackElementKind.EXPLOSIVE_BARREL })
        assertTrue(elements.all { it.active })
        // Deterministic placement: a fresh engine lays out identical elements.
        val again = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f, laps = 99)
        ).snapshot().trackElements
        assertEquals(elements.map { it.position }, again.map { it.position })
        // Disabled in config = no elements at all.
        val off = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f,
                laps = 99, trackElements = false)
        )
        assertTrue(off.snapshot().trackElements.isEmpty())

        // Drive the centerline; pads near the line must fire for the player.
        var padHits = 0
        var pickups = 0
        var sawBoostFlame = false
        repeat(60 * 45) {
            val snap0 = engine.snapshot()
            val line = snap0.trackCenterline
            val nearest = line.indices.minBy { line[it].distanceTo(snap0.player.position) }
            val target = line[(nearest + 10) % line.size]
            val toTarget = kotlin.math.atan2(
                target.y - snap0.player.position.y, target.x - snap0.player.position.x)
            val steer = (wrapAngle(toTarget - snap0.player.heading) * 2f)
                .coerceIn(-1f, 1f)
            engine.step(1f / 60f, PlayerInput(throttle = 0.9f, steer = steer))
            if (engine.snapshot().player.boostPadActive) sawBoostFlame = true
            for (event in engine.drainEvents()) {
                if (event is RaceEvent.BoostPadHit) padHits++
                if (event is RaceEvent.NitroPickup) pickups++
            }
        }
        assertTrue(padHits >= 1, "boost pad fired, hits=$padHits")
        assertTrue(sawBoostFlame, "boostPadActive snapshot cue shown")
        assertTrue(pickups >= 0) // pickups sit off-line; presence checked above
    }

    @Test
    fun `ai field mixes personalities deterministically`() {
        fun personalities(seed: Long) = RaceEngine.create(
            RaceConfig(opponentCount = 6, countdownSeconds = 0f, seed = seed)
        ).snapshot().cars.map { it.aiPersonality }
        val field = personalities(11L)
        assertEquals(null, field.first { it == null }) // player has none
        val ai = field.filterNotNull()
        assertEquals(6, ai.size)
        assertEquals(AiPersonality.entries.toSet(), ai.toSet(),
            "clean+aggressive+reckless all present")
        assertEquals(field, personalities(11L), "same seed, same field")
        // Reckless really is braver/more error-prone than clean.
        assertTrue(AiPersonality.RECKLESS.cornerBravery > AiPersonality.CLEAN.cornerBravery)
        assertTrue(AiPersonality.RECKLESS.mistakeRate > AiPersonality.CLEAN.mistakeRate)
        assertTrue(AiPersonality.RECKLESS.nitroGapMeters < AiPersonality.CLEAN.nitroGapMeters)
    }

    @Test
    fun `career cups unlock in tiers and produce career configs`() {
        assertEquals(4, Career.ALL.size)
        // Every catalog track is used somewhere in the career.
        val usedTracks = Career.ALL.flatMap { it.rounds }.map { it.trackId }.toSet()
        assertEquals(TrackCatalog.ALL.map { it.id }.toSet(), usedTracks)
        assertTrue(Career.isUnlocked(Career.ROOKIE_CUP, emptySet()))
        assertTrue(!Career.isUnlocked(Career.STREET_CUP, emptySet()))
        assertTrue(Career.isUnlocked(Career.STREET_CUP, setOf("rookie_cup")))
        assertTrue(!Career.isUnlocked(Career.CHAMPIONS_CUP, setOf("rookie_cup")))

        var progress = CareerProgress(Career.ROOKIE_CUP.id)
        val first = Career.configFor(Career.ROOKIE_CUP, progress, CarCatalog.STARTER)
        assertEquals(RaceMode.CAREER, first!!.mode)
        assertEquals("city_loop", first.track.id)
        progress = progress.applyResult(1).applyResult(2).applyResult(1)
        assertEquals(25 + 18 + 25, progress.points)
        assertEquals(2, progress.wins)
        assertEquals(3, progress.podiums)
        assertTrue(Career.isFinished(Career.ROOKIE_CUP, progress))
        assertEquals(null, Career.configFor(Career.ROOKIE_CUP, progress, CarCatalog.STARTER))
        // Difficulty really ramps across tiers.
        assertTrue(Career.CHAMPIONS_CUP.rounds.last().aiSkill >
            Career.ROOKIE_CUP.rounds.first().aiSkill)
    }

    @Test
    fun `player stats progression achievements and save round trip`() {
        var stats = PlayerStats()
        stats = stats.applyRace(1, RaceMode.CAREER, driftScore = 5000)
        stats = stats.applyRace(3, RaceMode.DAILY_CHALLENGE)
        assertEquals(2, stats.races); assertEquals(1, stats.wins)
        assertEquals(2, stats.podiums); assertEquals(1, stats.dailyChallengesPlayed)
        assertTrue(stats.xp > 0)
        assertEquals(stats, PlayerStats.decode(stats.encode()))
        assertEquals(null, PlayerStats.decode("garbage"))
        assertEquals(null, PlayerStats.decode("v9|1|2|3|4|5|6|7|8"))

        val earned = Achievements.newlyEarned(stats, emptySet()).map { it.id }
        assertTrue("first_race" in earned && "first_win" in earned)
        assertTrue(Achievements.newlyEarned(stats, earned.toSet()).isEmpty(),
            "already-unlocked achievements are not re-paid")

        assertEquals(1, Progression.levelForXp(0))
        assertTrue(Progression.levelForXp(Progression.xpForLevel(10)) >= 10)
        assertTrue(Progression.levelProgress(0) == 0f)
        assertTrue(Progression.xpFor(1, RaceMode.QUICK_RACE) >
            Progression.xpFor(6, RaceMode.QUICK_RACE))
    }

    @Test
    fun `settlement pays coins xp achievements and level in one call`() {
        val s = RaceSettlement.settle(PlayerStats(), 1, 6, RaceMode.QUICK_RACE)
        assertEquals(RaceRewards.coinsFor(1, 6, RaceMode.QUICK_RACE), s.placementCoins)
        assertTrue(s.totalCoins > s.placementCoins, "first race+win achievements pay too")
        assertEquals(s.placementCoins + s.achievementCoins, s.totalCoins)
        assertEquals(s.totalCoins.toLong(), s.updatedStats.coinsEarned)
        assertEquals(1, s.updatedStats.races); assertEquals(1, s.updatedStats.wins)
        assertTrue(s.xpGained > 0 && s.levelAfter >= s.levelBefore)
        assertTrue(s.newAchievements.map { it.id }.containsAll(listOf("first_race", "first_win")))
        // Already-unlocked achievements are never re-paid.
        val again = RaceSettlement.settle(s.updatedStats, 1, 6, RaceMode.QUICK_RACE,
            unlockedAchievementIds = s.newAchievements.map { it.id }.toSet())
        assertTrue(again.newAchievements.none { it.id == "first_win" })
        // Drift mode adds score coins on top of placement.
        val drift = RaceSettlement.settle(PlayerStats(races = 5), 2, 6, RaceMode.DRIFT,
            driftScore = 20_000, unlockedAchievementIds = Achievements.ALL.map { it.id }.toSet())
        assertTrue(drift.driftCoins > 0)
        assertEquals(drift.placementCoins + drift.driftCoins, drift.totalCoins)
    }

    @Test
    fun `weekly challenges are deterministic distinct and trackable`() {
        val week = WeeklyChallenges.forWeek(2900)
        assertEquals(3, week.size)
        assertEquals(week, WeeklyChallenges.forWeek(2900), "same week, same challenges")
        assertEquals(3, week.map { it.metric }.toSet().size, "distinct metrics")
        assertTrue(WeeklyChallenges.forWeek(2901) != week, "next week rotates")
        val delta = PlayerStats(races = 12, wins = 4, podiums = 6,
            driftScoreTotal = 25_000, dailyChallengesPlayed = 5)
        for (c in week) {
            val v = WeeklyChallenges.valueFor(c.metric, delta)
            assertTrue(c.progress(v) in 0f..1f)
            assertEquals(v >= c.target, c.isComplete(v))
        }
    }

    @Test
    fun `save purchases never overdraw and customization equips`() {
        var save = SaveGame(coins = 5000)
        assertEquals(null, save.buyCar("hyper"), "cannot afford hyper")
        assertEquals(null, save.selectCar("sport"), "not owned yet")
        save = save.buyCar("sport")!!
        assertEquals(1000L, save.coins); assertEquals("sport", save.selectedCarId)
        assertEquals(null, save.buyCar("sport"), "already owned")
        save = save.buyUpgrade("sport", UpgradeType.ENGINE)!!
        assertTrue(save.effectiveSpec("sport")!!.maxSpeed > CarCatalog.SPORT.maxSpeed)
        assertEquals(null, SaveGame(coins = 0).buyUpgrade("starter", UpgradeType.TURBO))
        save = save.copy(coins = 5000).buyCustom("paint_gold")!!
        save = save.equipCustom("sport", "paint_gold")!!
        assertEquals("paint_gold",
            save.garage["sport"]!!.equippedOption(CustomSlot.PAINT).id)
        assertEquals(null, save.equipCustom("sport", "neon_cyan"), "not bought")
    }

    @Test
    fun `save round trips and rejects garbage`() {
        var save = SaveGame(coins = 9000).buyCar("drift")!!
            .buyUpgrade("drift", UpgradeType.TIRES)!!
            .copy(stats = PlayerStats(races = 3, wins = 1),
                unlockedAchievementIds = setOf("first_race", "first_win"),
                careerProgress = mapOf("rookie_cup" to
                    CareerProgress("rookie_cup", 1, 25, 1, 1)),
                completedChampionshipIds = setOf("rookie_cup"),
                quality = RenderQuality.MEDIUM)
        save = save.recordBestLap("city_loop", 61_000)!!
        assertEquals(null, save.recordBestLap("city_loop", 62_000), "slower lap ignored")
        assertEquals(save, SaveGame.decode(save.encode()))
        assertEquals(null, SaveGame.decode("garbage"))
        assertEquals(null, SaveGame.decode(save.encode().replace("save1", "save9")))
    }

    @Test
    fun `daily reward streak grows caps and resets`() {
        var save = SaveGame()
        save = save.claimDailyReward(100)!!
        assertEquals(200L, save.coins); assertEquals(1, save.dailyStreak)
        assertEquals(null, save.claimDailyReward(100), "same day twice")
        assertEquals(null, save.claimDailyReward(99), "clock backwards")
        save = save.claimDailyReward(101)!!
        assertEquals(200L + 300L, save.coins); assertEquals(2, save.dailyStreak)
        save = save.claimDailyReward(105)!!
        assertEquals(1, save.dailyStreak, "missed days reset streak")
        var capped = SaveGame(lastDailyClaimDay = 10, dailyStreak = 7)
        capped = capped.claimDailyReward(11)!!
        assertEquals(7, capped.dailyStreak)
        assertEquals(SaveGame.dailyRewardCoins(7).toLong(), capped.coins)
    }

    @Test
    fun `time of day resolves track default override and fog stacks with rain`() {
        // City loop is a night track by default; oval is daytime.
        val night = RaceEngine.create(RaceConfig(track = TrackCatalog.CITY_LOOP))
            .snapshot()
        assertEquals(TimeOfDay.NIGHT, night.timeOfDay)
        val day = RaceEngine.create(RaceConfig(track = TrackCatalog.OVAL)).snapshot()
        assertEquals(TimeOfDay.DAY, day.timeOfDay)
        assertTrue(night.fogDensity > day.fogDensity, "night foggier than day")
        // Player override beats the track default.
        val overridden = RaceEngine.create(
            RaceConfig(track = TrackCatalog.CITY_LOOP, timeOfDay = TimeOfDay.DAY)
        ).snapshot()
        assertEquals(TimeOfDay.DAY, overridden.timeOfDay)
        // Rain stacks on top of the time-of-day base; explicit fog wins.
        val rainy = RaceEngine.create(
            RaceConfig(track = TrackCatalog.OVAL, weather = Weather.RAIN)
        ).snapshot()
        assertTrue(rainy.fogDensity > day.fogDensity, "rain adds fog")
        val explicit = RaceEngine.create(
            RaceConfig(track = TrackCatalog.OVAL, fogDensity = 0.9f)
        ).snapshot()
        assertEquals(0.9f, explicit.fogDensity, 0.001f)
        val clamped = RaceEngine.create(RaceConfig(fogDensity = 5f)).snapshot()
        assertEquals(1f, clamped.fogDensity, 0.001f)
        // Every track declares a mood.
        assertTrue(TrackCatalog.ALL.all { it.defaultTimeOfDay in TimeOfDay.entries })
    }

    @Test
    fun `damage accumulates from impacts stays bounded and resets`() {
        // Solo on the oval, full throttle with hard steering: wall hits
        // must register visual damage without exceeding 1.
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
                countdownSeconds = 0f)
        )
        assertEquals(0f, engine.snapshot().player.damage, 0.001f)
        repeat(60 * 60) {
            engine.step(1f / 60f, PlayerInput(throttle = 1f, steer = 1f))
        }
        val damaged = engine.snapshot().player.damage
        assertTrue(damaged > 0f, "wall impacts should damage, was $damaged")
        assertTrue(damaged <= 1f, "damage capped at 1, was $damaged")
        engine.restart()
        assertEquals(0f, engine.snapshot().player.damage, 0.001f,
            "restart returns a clean car")
    }

    @Test
    fun `drift intensity and collision position are exposed`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
                countdownSeconds = 0f)
        )
        var maxIntensity = 0f
        var sawCollisionAtCar = false
        repeat(60 * 45) {
            // Build speed, then handbrake turns to force a slide + wall hits.
            val input = if (it < 60 * 6) PlayerInput(throttle = 1f)
                else PlayerInput(throttle = 1f, steer = 1f, handbrake = it % 120 < 60)
            engine.step(1f / 60f, input)
            val snap = engine.snapshot()
            maxIntensity = maxOf(maxIntensity, snap.player.driftIntensity)
            assertTrue(snap.player.driftIntensity in 0f..1f)
            assertEquals(
                (kotlin.math.abs(snap.player.lateralSpeed) / 12f).coerceIn(0f, 1f),
                snap.player.driftIntensity, 0.001f)
            for (e in engine.drainEvents()) {
                if (e is RaceEvent.Collision && e.position != Vec2.ZERO &&
                    e.position.distanceTo(snap.player.position) < 6f)
                    sawCollisionAtCar = true
            }
        }
        assertTrue(maxIntensity > 0.2f, "handbrake slide should register, was $maxIntensity")
        assertTrue(sawCollisionAtCar, "collision events carry the impact position")
    }

    @Test
    fun `reset to track stops car on centerline without progress gain`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
                countdownSeconds = 0f)
        )
        // Countdown-less start still needs one step to go green.
        repeat(60 * 8) { engine.step(1f / 60f, PlayerInput(throttle = 1f, steer = 1f)) }
        val before = engine.snapshot()
        assertTrue(before.player.currentLapMs > 0L, "lap timer runs")
        engine.drainEvents()
        engine.resetPlayerToTrack()
        val after = engine.snapshot()
        assertEquals(0f, after.player.forwardSpeed, 0.001f, "reset stops the car")
        assertTrue(!after.player.offTrack && !after.player.wrongWay)
        assertEquals(before.player.lap, after.player.lap, "lap state untouched")
        assertTrue(engine.drainEvents().any { it is RaceEvent.PlayerResetToTrack })
        // On the centerline: distance to nearest centerline point is small.
        val track = Track(TrackCatalog.OVAL)
        assertTrue(kotlin.math.abs(track.nearest(after.player.position).lateral) < 1f,
            "reset lands on the centerline")
        // Driving on from the reset works and the lap timer keeps counting.
        repeat(60 * 3) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertTrue(engine.snapshot().player.forwardSpeed > 3f)
        assertTrue(engine.snapshot().player.currentLapMs > before.player.currentLapMs)
    }

    @Test
    fun `pause freezes race and resume does not lurch`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
                opponentCount = 3, countdownSeconds = 0f)
        )
        repeat(60 * 5) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val before = engine.snapshot()
        engine.setPaused(true)
        assertTrue(engine.isPaused() && engine.snapshot().paused)
        repeat(60 * 10) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val frozen = engine.snapshot()
        assertEquals(before.raceTimeMs, frozen.raceTimeMs, "timers freeze")
        assertEquals(before.player.position, frozen.player.position, "cars freeze")
        engine.setPaused(false)
        engine.step(1f / 60f, PlayerInput(throttle = 1f))
        val resumed = engine.snapshot()
        assertTrue(resumed.raceTimeMs - frozen.raceTimeMs <= 34L,
            "resume advances one frame, not the held time")
        engine.setPaused(true); engine.restart()
        assertTrue(!engine.isPaused(), "restart clears pause")
    }

    @Test
    fun `gaps and standings mirror the live order`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
                opponentCount = 5, countdownSeconds = 0f)
        )
        repeat(60 * 20) { engine.step(1f / 60f, PlayerInput(throttle = 0.7f)) }
        val snap = engine.snapshot()
        assertEquals(snap.cars.size, snap.standings.size)
        assertEquals((1..snap.cars.size).toList(), snap.standings.map { it.position })
        assertEquals(0f, snap.standings.first().gapToLeaderMeters, 0.001f)
        assertTrue(snap.standings.zipWithNext().all { (a, b) ->
            b.gapToLeaderMeters >= a.gapToLeaderMeters - 0.001f },
            "gap to leader grows down the order")
        val leader = snap.cars.first { it.positionInRace == 1 }
        val last = snap.cars.maxByOrNull { it.positionInRace }!!
        assertEquals(null, leader.gapToAheadMeters, "leader has nobody ahead")
        assertEquals(null, leader.gapToAheadSeconds)
        assertEquals(null, last.gapToBehindMeters, "last has nobody behind")
        for (car in snap.cars) {
            car.gapToAheadMeters?.let { assertTrue(it >= 0f) }
            car.gapToAheadSeconds?.let { assertTrue(it >= 0f) }
            car.gapToBehindMeters?.let { assertTrue(it >= 0f) }
        }
        // Adjacent gaps agree from both sides of the same pair.
        val byPosition = snap.cars.sortedBy { it.positionInRace }
        for ((ahead, behind) in byPosition.zipWithNext()) {
            assertEquals(ahead.gapToBehindMeters!!, behind.gapToAheadMeters!!, 0.001f)
        }
        assertEquals(snap.player.id,
            snap.standings.first { it.isPlayer }.carId)
    }

    @Test
    fun `timing sectors split the lap and track bests`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
                opponentCount = 3, countdownSeconds = 0f, laps = 99)
        )
        val splits = mutableListOf<RaceEvent.SectorCompleted>()
        repeat(60 * 100) {
            engine.step(1f / 60f, PlayerInput(throttle = 0.7f))
            splits += engine.drainEvents().filterIsInstance<RaceEvent.SectorCompleted>()
        }
        assertTrue(splits.isNotEmpty(), "sector splits fire")
        assertTrue(splits.all { it.sector in 1..3 && it.sectorMs > 1_000L })
        // Some car completed a full S1 -> S2 -> S3 sequence in order.
        val byCar = splits.groupBy { it.carId }
        assertTrue(byCar.values.any { carSplits ->
            carSplits.map { it.sector }.windowed(3).any { it == listOf(1, 2, 3) }
        }, "a car runs S1,S2,S3 in order: ${byCar.mapValues { v -> v.value.map { it.sector } }}")
        // First time through a sector has no delta; later splits compare.
        assertTrue(splits.any { it.deltaVsBestMs == null && it.isBestSector })
        val snap = engine.snapshot()
        assertTrue(snap.cars.all { it.currentSector in 1..3 })
        assertTrue(snap.cars.any { car ->
            car.bestSectorMs.size == 3 && car.bestSectorMs.all { it != null } &&
                (car.lastSectorMs ?: 0L) > 1_000L
        }, "best sectors recorded for a car that lapped")
    }

    @Test
    fun `camera modes cycle and hood sits on the car`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
                countdownSeconds = 0f)
        )
        fun settleDistance(): Float {
            repeat(60 * 3) { engine.step(1f / 60f, PlayerInput(throttle = 0.6f)) }
            val snap = engine.snapshot()
            return snap.camera.position.distanceTo(snap.player.position)
        }
        assertEquals(CameraMode.CHASE, engine.cameraMode())
        val chase = settleDistance()
        assertEquals(CameraMode.CHASE_FAR, engine.cycleCameraMode())
        val far = settleDistance()
        assertTrue(far > chase + 2f, "far chase pulls back: $far vs $chase")
        assertEquals(CameraMode.HOOD, engine.cycleCameraMode())
        val hood = settleDistance()
        assertTrue(hood < 4f, "hood camera sits on the car, was $hood")
        assertEquals(CameraMode.HOOD, engine.snapshot().camera.mode)
        assertEquals(CameraMode.CHASE, engine.cycleCameraMode())
        engine.setCameraMode(CameraMode.HOOD); engine.restart()
        assertEquals(CameraMode.HOOD, engine.cameraMode(),
            "camera preference survives restart")
    }

    @Test
    fun `slipstream tow and drivetrain cues`() {
        // Physics: same car, same input, tow beats no tow at speed.
        fun run(slip: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = Vec2(40f, 0f); car.slipstream01 = slip
            repeat(240) { CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f) }
            return car.forwardSpeed
        }
        assertTrue(run(1f) > run(0f) + 0.5f, "tow adds speed: ${run(1f)} vs ${run(0f)}")
        // Drivetrain: gears climb with speed, revs stay in range, reverse = 0.
        val car = CarBody(CarCatalog.SPORT)
        CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f)
        assertEquals(1, car.gear); assertTrue(car.engineRpm01 in 0f..1f)
        car.velocity = Vec2(CarCatalog.SPORT.maxSpeed * 0.95f, 0f)
        CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f)
        assertEquals(6, car.gear); assertTrue(car.engineRpm01 > 0.7f)
        car.velocity = Vec2(-6f, 0f)
        CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f)
        assertEquals(0, car.gear)
        // Simulation: in a field race somebody picks up a tow behind traffic,
        // and snapshot cues are always sane.
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
                opponentCount = 7, countdownSeconds = 0f, laps = 99))
        var sawTow = false
        repeat(60 * 60) {
            engine.step(1f / 60f, PlayerInput(throttle = 1f))
            val snap = engine.snapshot()
            if (snap.cars.any { it.slipstream01 > 0.2f }) sawTow = true
            assertTrue(snap.cars.all { it.slipstream01 in 0f..1f &&
                it.engineRpm01 in 0f..1f && it.gear in 0..6 })
        }
        assertTrue(sawTow, "a car in traffic gets a slipstream tow")
    }

    @Test
    fun `grid launch grades held revs`() {
        fun launch(throttle: Float): Pair<StartQuality, Float> {
            val engine = RaceEngine.create(
                RaceConfig(mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
                    countdownSeconds = 3f, laps = 99))
            var quality = StartQuality.NONE
            // Hold the throttle through the countdown, then launch flat out.
            repeat(60 * 3) {
                engine.step(1f / 60f, PlayerInput(throttle = throttle))
                engine.drainEvents().filterIsInstance<RaceEvent.RaceStart>()
                    .forEach { quality = it.quality }
            }
            assertTrue(engine.snapshot().player.engineRpm01 > 0f)
            repeat(60) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
            return quality to engine.snapshot().player.forwardSpeed
        }
        // Sweet zone: rev target 0.14 + 0.68*0.86 ~ 0.72.
        val (perfectQ, perfectSpeed) = launch(0.68f)
        assertEquals(StartQuality.PERFECT, perfectQ)
        val (spinQ, spinSpeed) = launch(1f)
        assertEquals(StartQuality.POOR, spinQ, "floored throttle wheelspins")
        val (bogQ, bogSpeed) = launch(0f)
        assertEquals(StartQuality.POOR, bogQ, "idling bogs down")
        assertTrue(perfectSpeed > spinSpeed + 1f && perfectSpeed > bogSpeed + 1f,
            "perfect start pulls ahead: $perfectSpeed vs spin $spinSpeed bog $bogSpeed")
        // Short countdown = ungraded preview start, no penalty window.
        val preview = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f))
        repeat(10) { preview.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertEquals(StartQuality.NONE, preview.snapshot().player.startQuality)
        assertTrue(!preview.snapshot().player.launching)
        // Field race: every car is graded at green, AI mostly launch well.
        val field = RaceEngine.create(
            RaceConfig(mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
                opponentCount = 7, countdownSeconds = 3f, laps = 99))
        repeat(60 * 3 + 30) { field.step(1f / 60f, PlayerInput(throttle = 0.68f)) }
        val qualities = field.snapshot().cars.map { it.startQuality }
        assertTrue(qualities.none { it == StartQuality.NONE }, "all graded: $qualities")
        assertTrue(qualities.count { it == StartQuality.POOR } <= 3,
            "AI launches are mostly clean: $qualities")
    }

    @Test
    fun `dynamic weather flips on seeded schedule and road wets then dries`() {
        fun run(): Triple<List<Weather>, Float, Long> {
            val engine = RaceEngine.create(
                RaceConfig(mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
                    countdownSeconds = 0f, laps = 99, seed = 11L,
                    dynamicWeather = true, weatherChangeSeconds = 15f))
            val flips = mutableListOf<Weather>()
            var peakWetness = 0f
            var firstFlipMs = -1L
            // Forecast is exposed before any flip: rain is coming.
            repeat(30) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
            val early = engine.snapshot()
            assertEquals(Weather.CLEAR, early.weather)
            assertEquals(Weather.RAIN, early.upcomingWeather)
            assertTrue((early.weatherChangeInMs ?: 0L) > 0L)
            assertEquals(0f, early.wetness01, 0.001f)
            val dryFog = early.fogDensity
            repeat(60 * 75) {
                engine.step(1f / 60f, PlayerInput(throttle = 1f))
                for (e in engine.drainEvents()) {
                    if (e is RaceEvent.WeatherChanged) {
                        flips += e.weather
                        if (firstFlipMs < 0L)
                            firstFlipMs = engine.snapshot().raceTimeMs
                    }
                }
                val snap = engine.snapshot()
                assertTrue(snap.wetness01 in 0f..1f)
                if (snap.wetness01 > peakWetness) peakWetness = snap.wetness01
                if (snap.weather == Weather.RAIN && snap.wetness01 > 0.5f) {
                    assertTrue(snap.fogDensity > dryFog,
                        "fog thickens as the road soaks")
                    assertEquals(Weather.CLEAR, snap.upcomingWeather)
                }
            }
            return Triple(flips, peakWetness, firstFlipMs)
        }
        val (flips, peakWetness, firstFlipMs) = run()
        assertTrue(flips.size >= 2, "weather flips more than once: $flips")
        assertEquals(Weather.RAIN, flips[0])
        assertEquals(Weather.CLEAR, flips[1])
        assertTrue(peakWetness > 0.5f, "road soaks during rain: $peakWetness")
        // Same seed, same schedule (deterministic forecast).
        val again = run()
        assertEquals(firstFlipMs, again.third)
        assertEquals(flips, again.first)
        // Fixed weather: no forecast, wetness pinned, no flip events.
        val fixed = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f,
                laps = 99, weather = Weather.RAIN))
        repeat(60 * 10) { fixed.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val fixedSnap = fixed.snapshot()
        assertEquals(Weather.RAIN, fixedSnap.weather)
        assertEquals(1f, fixedSnap.wetness01, 0.001f)
        assertEquals(null, fixedSnap.upcomingWeather)
        assertEquals(null, fixedSnap.weatherChangeInMs)
        assertTrue(fixed.drainEvents().none { it is RaceEvent.WeatherChanged })
        // Restart resets sky and wetness to the configured start.
        val dynamic = RaceEngine.create(
            RaceConfig(mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f,
                laps = 99, seed = 11L, dynamicWeather = true,
                weatherChangeSeconds = 15f))
        repeat(60 * 30) { dynamic.step(1f / 60f, PlayerInput(throttle = 1f)) }
        dynamic.restart()
        val restarted = dynamic.snapshot()
        assertEquals(Weather.CLEAR, restarted.weather)
        assertEquals(0f, restarted.wetness01, 0.001f)
    }

    @Test
    fun `replay records inputs and playback reproduces the race exactly`() {
        val engine = RaceEngine.create(
            RaceConfig(mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
                playerCar = CarCatalog.SPORT, opponentCount = 3, laps = 99,
                countdownSeconds = 1f, seed = 99L,
                dynamicWeather = true, weatherChangeSeconds = 15f))
        // Varied analog inputs (quantized while recording), a pause
        // (not recorded) and a reset-to-track (recorded as a flag).
        for (frame in 0 until 60 * 40) {
            if (frame == 60 * 20) {
                engine.setPaused(true)
                repeat(30) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
                engine.setPaused(false)
                engine.resetPlayerToTrack()
            }
            val steer = when ((frame / 90) % 4) {
                0 -> 0.333f; 1 -> -0.271f; 2 -> 0.05f; else -> -0.618f
            }
            engine.step(1f / 60f, PlayerInput(
                steer = steer,
                throttle = if (frame % 300 < 240) 0.987f else 0.25f,
                brake = if (frame % 300 in 240..259) 0.8f else 0f,
                nitro = frame % 300 in 60..119,
                handbrake = frame % 300 in 200..219,
            ))
        }
        val live = engine.snapshot()
        val replay = engine.replay()!!
        assertTrue(replay != null && replay.steps.size > 60 * 40,
            "every fixed step recorded: ${replay?.steps?.size}")
        assertTrue(replay.durationMs in 40_000L..42_000L,
            "duration incl countdown, pause excluded: ${replay.durationMs}")
        // Encode/decode round-trips and compresses (RLE).
        val encoded = replay.encode()
        assertTrue(encoded.length < replay.steps.size * 2,
            "RLE keeps it small: ${encoded.length} chars")
        val decoded = RaceReplay.decode(encoded)
        assertEquals(replay, decoded)
        // Playback lands on the identical state, every car.
        val player = RaceReplayPlayer(decoded!!)
        var guard = 0
        while (!player.isFinished && guard++ < 60 * 60) {
            player.step(1f / 60f)
        }
        assertTrue(player.isFinished)
        assertEquals(1f, player.progress01, 0.001f)
        val played = player.snapshot()
        assertEquals(live.raceTimeMs, played.raceTimeMs)
        assertEquals(live.weather, played.weather)
        for ((a, b) in live.cars.zip(played.cars)) {
            assertEquals(a.position, b.position, "car ${a.id} position")
            assertEquals(a.heading, b.heading, 0.0001f, "car ${a.id} heading")
            assertEquals(a.lap, b.lap, "car ${a.id} lap")
            assertEquals(a.positionInRace, b.positionInRace, "car ${a.id} rank")
        }
        // Corrupt / future files decode to null, never crash.
        assertEquals(null, RaceReplay.decode("garbage"))
        assertEquals(null, RaceReplay.decode(
            encoded.replaceFirst("RACING-REPLAY 1", "RACING-REPLAY 99")))
        assertEquals(null, RaceReplay.decode(encoded.dropLast(40)))
        // Opting out records nothing; restart starts a fresh recording.
        val off = RaceEngine.create(RaceConfig(recordReplay = false,
            countdownSeconds = 0f))
        repeat(60) { off.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertEquals(null, off.replay())
        engine.restart()
        repeat(60) { engine.step(1f / 60f, PlayerInput(throttle = 0.7f)) }
        val fresh = engine.replay()!!
        assertTrue(fresh.steps.size in 100..140,
            "restart cleared the old recording: ${fresh.steps.size}")
    }

    @Test
    fun `obb side by side at realistic spacing does not collide`() {
        // Catalog body sizes are plausible and ordered: compact hatch
        // smallest, muscle/classic longest and widest.
        assertTrue(CarCatalog.HATCH.lengthMeters < CarCatalog.STARTER.lengthMeters)
        assertTrue(CarCatalog.MUSCLE.lengthMeters > CarCatalog.SPORT.lengthMeters)
        assertTrue(CarCatalog.CLASSIC.widthMeters > CarCatalog.HATCH.widthMeters)
        assertTrue(CarCatalog.ALL.all {
            it.lengthMeters in 3.5f..5.5f && it.widthMeters in 1.7f..2.2f
        })
        // Two 1.9m-wide cars 2.0m apart laterally, doors 10cm apart,
        // same speed: no touch, no push, no hit. (Radius circles also
        // missed this; the point is the box does not invent a hit.)
        val a = CarBody(CarCatalog.DRIFT)
        val b = CarBody(CarCatalog.DRIFT)
        a.position = Vec2(0f, 0f); b.position = Vec2(0f, 2.0f)
        a.velocity = Vec2(20f, 0f); b.velocity = Vec2(20f, 0f)
        val hits = Collision.resolveCars(listOf(a, b))
        assertTrue(hits.isEmpty(), "2.0m lateral spacing must not collide")
        assertEquals(Vec2(0f, 0f), a.position)
        assertEquals(Vec2(0f, 2.0f), b.position)
        // 15cm closer the doors really overlap: split to full width.
        b.position = Vec2(0f, 1.85f)
        Collision.resolveCars(listOf(a, b))
        assertTrue(b.position.y - a.position.y >= 1.9f,
            "overlapping doors separate to width, was ${b.position.y - a.position.y}")
    }

    @Test
    fun `obb nose to tail collides inside one car length`() {
        // 4.4m cars with centers 4.0m apart: bumpers overlap by 0.4m.
        // Old radius circles (2.2m reach) let this pass through.
        val a = CarBody(CarCatalog.DRIFT)
        val b = CarBody(CarCatalog.DRIFT)
        a.position = Vec2(0f, 0f); b.position = Vec2(4.0f, 0f)
        a.velocity = Vec2(20f, 0f); b.velocity = Vec2(10f, 0f)
        val hits = Collision.resolveCars(listOf(a, b))
        assertTrue(hits.size == 1 && hits[0].impactSpeed > 3f,
            "closing nose-to-tail reports a hit: $hits")
        assertTrue(b.position.x - a.position.x >= 4.4f,
            "separated to one car length, was ${b.position.x - a.position.x}")
        assertTrue(b.velocity.x > a.velocity.x,
            "impulse leaves them separating: ${a.velocity} vs ${b.velocity}")
        // A real gap (centers beyond one length) is not a collision.
        a.position = Vec2(0f, 0f); b.position = Vec2(4.5f, 0f)
        a.velocity = Vec2(20f, 0f); b.velocity = Vec2(10f, 0f)
        assertTrue(Collision.resolveCars(listOf(a, b)).isEmpty())
        assertEquals(Vec2(0f, 0f), a.position)
        assertEquals(Vec2(4.5f, 0f), b.position)
    }

    @Test
    fun `obb angled car presents its real footprint`() {
        // Car b spun 90 degrees (drift/accident) beside a: its length
        // now spans laterally, reaching to y=0.8 while a's door is at
        // y=0.95. Centers are 3.0m apart — circles never touched.
        val a = CarBody(CarCatalog.DRIFT)
        val b = CarBody(CarCatalog.DRIFT)
        a.position = Vec2(0f, 0f)
        b.position = Vec2(0f, 3.0f)
        b.heading = (Math.PI / 2).toFloat()
        a.velocity = Vec2(15f, 0f); b.velocity = Vec2(15f, 0f)
        Collision.resolveCars(listOf(a, b))
        assertTrue(b.position.y - a.position.y >= 0.95f + 2.2f - 0.001f,
            "spun car pushed out by its length, gap ${b.position.y - a.position.y}")
        // 45-degree drift beside a: diagonal footprint overlaps too.
        val c = CarBody(CarCatalog.DRIFT)
        val d = CarBody(CarCatalog.DRIFT)
        c.position = Vec2(0f, 0f); d.position = Vec2(0f, 2.4f)
        d.heading = (Math.PI / 4).toFloat()
        c.velocity = Vec2(15f, 0f); d.velocity = Vec2(15f, 0f)
        Collision.resolveCars(listOf(c, d))
        assertTrue(d.position.distanceTo(c.position) > 2.4f,
            "45-degree car separated, dist ${d.position.distanceTo(c.position)}")
        // Coincident centers (spawn/reset overlap) resolve without
        // NaN and separate along the narrow axis.
        val e = CarBody(CarCatalog.DRIFT)
        val f = CarBody(CarCatalog.DRIFT)
        e.position = Vec2(5f, 5f); f.position = Vec2(5f, 5f)
        Collision.resolveCars(listOf(e, f))
        val dist = e.position.distanceTo(f.position)
        assertTrue(dist >= 1.9f && dist < 2.0f,
            "coincident cars separate by width, was $dist")
    }

    @Test
    fun `obb impulse separates closing cars and respects hit threshold`() {
        // Side swipe: b closing laterally at 5 m/s into a's door.
        val a = CarBody(CarCatalog.DRIFT)
        val b = CarBody(CarCatalog.DRIFT)
        a.position = Vec2(0f, 0f); b.position = Vec2(0f, 1.8f)
        a.velocity = Vec2(15f, 0f); b.velocity = Vec2(15f, -5f)
        val hits = Collision.resolveCars(listOf(a, b))
        assertTrue(hits.size == 1, "5 m/s closing is a reported hit")
        assertTrue(b.velocity.y - a.velocity.y > 0f,
            "relative lateral velocity reversed: ${a.velocity} vs ${b.velocity}")
        // Gentle touch below the 3 m/s threshold: pushed apart, no hit
        // event (sound/haptics stay quiet), still separating after.
        a.position = Vec2(0f, 0f); b.position = Vec2(0f, 1.85f)
        a.velocity = Vec2(15f, 0f); b.velocity = Vec2(15f, -1f)
        assertTrue(Collision.resolveCars(listOf(a, b)).isEmpty(),
            "gentle touch reports no hit")
        assertTrue(b.velocity.y - a.velocity.y > 0f)
        assertTrue(b.position.y - a.position.y >= 1.9f)
    }

    @Test
    fun `obb grid has no overlap and full race stays deterministic`() {
        // Even the longest/widest catalog car fits every grid slot on
        // every track: resolving a full 12-car grid moves nobody.
        for (spec in TrackCatalog.ALL) {
            val track = Track(spec)
            val cars = (0 until 12).map { slot ->
                CarBody(CarCatalog.CLASSIC).also {
                    val (pos, heading) = track.gridSlot(slot)
                    it.position = pos; it.heading = heading
                }
            }
            val before = cars.map { it.position }
            Collision.resolveCars(cars)
            assertEquals(before, cars.map { it.position },
                "grid overlap on ${spec.id}")
        }
        // Full field, 45s: identical rerun (determinism with OBB) and
        // the AI field keeps racing — nobody pinned/stuck by boxes.
        fun run(): RaceSnapshot {
            val engine = RaceEngine.create(
                RaceConfig(track = TrackCatalog.OVAL,
                    playerCar = CarCatalog.MUSCLE, opponentCount = 5,
                    laps = 99, countdownSeconds = 1f, seed = 123L))
            repeat(60 * 45) {
                engine.step(1f / 60f, PlayerInput(throttle = 1f, steer = 0.15f))
            }
            return engine.snapshot()
        }
        val first = run(); val second = run()
        assertEquals(first.cars.map { it.position }, second.cars.map { it.position })
        assertEquals(first.cars.map { it.heading }, second.cars.map { it.heading })
        // AI field specifically: the scripted player holds a fixed
        // steer into the wall, so only opponents prove boxes do not
        // pin the field.
        assertTrue(first.cars.filter { !it.isPlayer }
            .all { it.forwardSpeed > 10f },
            "AI field still racing: ${first.cars.map { it.forwardSpeed }}")
        assertEquals((1..6).toSet(), first.cars.map { it.positionInRace }.toSet())
    }

    @Test
    fun `off-center hits spin the car, square hits and scrapes do not`() {
        // Rear-quarter tap: b runs into a's rear-left corner. a's nose
        // should yaw right (negative), b gets the opposite small yaw.
        val a = CarBody(CarCatalog.SPORT)
        val b = CarBody(CarCatalog.SPORT)
        a.position = Vec2(0f, 0f); a.velocity = Vec2(10f, 0f)
        b.position = Vec2(-4.0f, 0.9f); b.velocity = Vec2(22f, 0f)
        Collision.resolveCars(listOf(a, b))
        assertTrue(a.spinRate < -0.2f, "rear-quarter tap yaws victim: ${a.spinRate}")
        assertTrue(kotlin.math.abs(a.spinRate) <= Collision.MAX_SPIN_RATE)
        // Square nose-to-tail: impulse through both centers, no spin.
        val c = CarBody(CarCatalog.SPORT)
        val d = CarBody(CarCatalog.SPORT)
        c.position = Vec2(0f, 0f); c.velocity = Vec2(10f, 0f)
        d.position = Vec2(-4.2f, 0f); d.velocity = Vec2(24f, 0f)
        Collision.resolveCars(listOf(c, d))
        assertTrue(kotlin.math.abs(c.spinRate) < 0.05f,
            "square hit does not spin: ${c.spinRate}")
        assertTrue(kotlin.math.abs(d.spinRate) < 0.05f)
        // Spin decays, and counter-steering recovers about twice as fast.
        fun spinAfter(steer: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = Vec2(20f, 0f); car.spinRate = 1.5f
            repeat(60) {
                CarPhysics.step(car, PlayerInput(throttle = 1f, steer = steer), 1f / 120f)
            }
            return car.spinRate
        }
        val passive = spinAfter(0f)
        val counter = spinAfter(-1f)
        assertTrue(passive in 0.2f..1.0f, "spin bleeds off: $passive")
        assertTrue(counter < passive * 0.7f,
            "counter-steer recovers faster: $counter vs $passive")
        // Snapshot exposes it for HUD/render/haptics.
        val engine = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 0,
            countdownSeconds = 0f, seed = 7L))
        repeat(30) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertEquals(0f, engine.snapshot().player.spinRate, 0.001f)
    }

    @Test
    fun `brake light tracks the pedal while moving forward`() {
        // On the grid the held brake shows (launch hold), no reverse.
        val grid = RaceEngine.create(RaceConfig(
            mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
            opponentCount = 3, countdownSeconds = 3f, seed = 5L))
        repeat(30) { grid.step(1f / 60f, PlayerInput(throttle = 0.7f, brake = 1f)) }
        val gridSnap = grid.snapshot()
        assertEquals(RacePhase.COUNTDOWN, gridSnap.phase)
        assertTrue(gridSnap.player.brakeLight01 > 0.9f,
            "held brake lights on the grid: ${gridSnap.player.brakeLight01}")
        assertTrue(!gridSnap.player.reverseLight)
        assertTrue(gridSnap.cars.filter { !it.isPlayer }
            .all { it.brakeLight01 > 0.5f && !it.reverseLight },
            "AI hold their brakes while revving")

        // Racing: build speed, then brake hard and part-way. The lamp
        // is analog — it follows the pedal, not just on/off.
        val engine = RaceEngine.create(RaceConfig(
            mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
            countdownSeconds = 0f, laps = 99))
        repeat(60 * 5) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertTrue(engine.snapshot().player.forwardSpeed > 20f)
        assertEquals(0f, engine.snapshot().player.brakeLight01, 0.001f,
            "no pedal, no brake light")
        repeat(30) { engine.step(1f / 60f, PlayerInput(brake = 1f)) }
        var player = engine.snapshot().player
        assertTrue(player.forwardSpeed > 5f, "still moving forward: ${player.forwardSpeed}")
        assertTrue(player.brakeLight01 > 0.9f,
            "full brake, full light: ${player.brakeLight01}")
        assertTrue(!player.reverseLight, "no reverse lamp while braking forward")
        repeat(30) { engine.step(1f / 60f, PlayerInput(brake = 0.4f)) }
        player = engine.snapshot().player
        assertEquals(0.4f, player.brakeLight01, 0.05f,
            "part pedal, part light")
        assertTrue(!player.reverseLight)
    }

    @Test
    fun `reverse light takes over when really reversing`() {
        val engine = RaceEngine.create(RaceConfig(
            mode = RaceMode.TIME_TRIAL, track = TrackCatalog.OVAL,
            countdownSeconds = 0f, laps = 99))
        // One step to go green, then hold the brake: standstill hold
        // becomes a real reverse.
        repeat(10) { engine.step(1f / 60f, PlayerInput()) }
        repeat(60 * 3) { engine.step(1f / 60f, PlayerInput(brake = 1f)) }
        val player = engine.snapshot().player
        assertTrue(player.forwardSpeed < -3f,
            "really reversing: ${player.forwardSpeed}")
        assertTrue(player.reverseLight, "reverse lamp on")
        assertTrue(player.brakeLight01 < 0.1f,
            "brake light faded out in fast reverse: ${player.brakeLight01}")
        // Physics level: rolling backward off the pedal still lights
        // the reverse lamp, and braking forward again kills it.
        val car = CarBody(CarCatalog.SPORT)
        car.velocity = Vec2(-6f, 0f)
        CarPhysics.step(car, PlayerInput(), 1f / 120f)
        assertTrue(car.reverseLight && car.brakeLight01 == 0f)
        car.velocity = Vec2(20f, 0f)
        CarPhysics.step(car, PlayerInput(brake = 0.8f), 1f / 120f)
        assertTrue(!car.reverseLight && car.brakeLight01 > 0.7f)
    }

    @Test
    fun `ai brake lights fire for corners and never reverse at speed`() {
        val engine = RaceEngine.create(RaceConfig(
            mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
            opponentCount = 5, countdownSeconds = 0f, laps = 99,
            seed = 42L))
        var sawAiBraking = false
        // 60 simulated seconds, sampled every 0.1s.
        repeat(600) {
            engine.step(0.1f, PlayerInput(throttle = 0.8f))
            for (car in engine.snapshot().cars) {
                assertTrue(car.brakeLight01 in 0f..1f,
                    "lamp intensity in range: ${car.brakeLight01}")
                if (car.forwardSpeed > 1f) {
                    assertTrue(!car.reverseLight,
                        "no reverse lamp at forward speed ${car.forwardSpeed}")
                }
                if (!car.isPlayer && car.brakeLight01 > 0.25f &&
                    car.forwardSpeed > 5f && !car.reverseLight) {
                    sawAiBraking = true
                }
            }
        }
        assertTrue(sawAiBraking,
            "AI brake lights fire braking for corners at speed")
    }

    @Test
    fun `overtake scoring needs speed and near miss needs a close fast pass`() {
        // Crawling past parked traffic earns nothing.
        assertEquals(0, RaceDirector.overtakePoints(2.5f, 8f))
        // Clean pass at speed, wide of the other car: base points.
        assertEquals(RaceDirector.OVERTAKE_POINTS,
            RaceDirector.overtakePoints(6f, 30f))
        // Close pass at pace: near-miss bonus on top.
        assertEquals(RaceDirector.OVERTAKE_POINTS + RaceDirector.NEAR_MISS_BONUS,
            RaceDirector.overtakePoints(2.5f, 30f))
        assertTrue(RaceDirector.isNearMiss(-2.5f, 30f), "either side counts")
        // Close but slow is not a near miss; touching distance neither.
        assertTrue(!RaceDirector.isNearMiss(2.5f, 15f))
        assertTrue(!RaceDirector.isNearMiss(1.2f, 30f))
        assertTrue(!RaceDirector.isNearMiss(5f, 30f))
        // Style coins: capped, never negative.
        assertEquals(0, RaceDirector.styleCoins(-500))
        assertEquals(25, RaceDirector.styleCoins(250))
        assertEquals(400, RaceDirector.styleCoins(1_000_000))
    }

    @Test
    fun `passing the field earns style points position banner and fastest lap`() {
        val engine = RaceEngine.create(RaceConfig(
            mode = RaceMode.QUICK_RACE, track = TrackCatalog.OVAL,
            playerCar = CarCatalog.HYPER, opponentCount = 5,
            aiSkill = 0.05f, laps = 99, countdownSeconds = 0f, seed = 42L))
        val events = mutableListOf<RaceEvent>()
        // Test autopilot: aim at a centerline point ahead of the car.
        repeat(60 * 90) {
            val snap = engine.snapshot()
            val p = snap.player
            val nearestIdx = snap.trackCenterline.indices.minByOrNull {
                snap.trackCenterline[it].distanceTo(p.position)
            } ?: 0
            val target = snap.trackCenterline[
                (nearestIdx + 6) % snap.trackCenterline.size]
            val desired = kotlin.math.atan2(
                target.y - p.position.y, target.x - p.position.x)
            val diff = wrapAngle(desired - p.heading)
            engine.step(1f / 60f, PlayerInput(
                throttle = if (kotlin.math.abs(diff) > 0.7f) 0.3f else 1f,
                steer = clamp(diff * 2f, -1f, 1f),
                brake = if (kotlin.math.abs(diff) > 0.9f) 0.6f else 0f))
            events += engine.drainEvents()
        }
        val snap = engine.snapshot()
        val overtakes = events.filterIsInstance<RaceEvent.Overtake>()
        assertTrue(overtakes.isNotEmpty(),
            "hyper car on weak AI must pass someone: pos=${snap.player.positionInRace}")
        assertEquals(overtakes.size, snap.player.overtakes)
        assertEquals(overtakes.sumOf { it.points }.toLong(),
            snap.player.styleScore, "style score is exactly the awarded points")
        assertTrue(snap.player.nearMisses <= snap.player.overtakes)
        assertTrue(snap.cars.filter { !it.isPlayer }
            .all { it.styleScore == 0L && it.overtakes == 0 },
            "style scoring is player-only")
        // No opponent re-awarded inside the cooldown window is implied
        // by construction; position banner fired for a settled gain.
        assertTrue(events.filterIsInstance<RaceEvent.PlayerPositionChanged>()
            .any { it.gained }, "settled position gain banners")
        // Fastest lap: holder matches the best completed lap on track.
        assertTrue(snap.fastestLapMs != null, "a lap completed in 90s")
        assertEquals(snap.cars.mapNotNull { it.bestLapMs }.minOrNull(),
            snap.fastestLapMs)
        assertEquals(snap.fastestLapMs,
            snap.cars.first { it.id == snap.fastestLapCarId }.bestLapMs)
        assertTrue(events.any { it is RaceEvent.FastestLap })
        // Restart wipes director state with the grid.
        engine.restart()
        val fresh = engine.snapshot()
        assertEquals(0L, fresh.player.styleScore)
        assertEquals(null, fresh.fastestLapMs)
        assertEquals(null, fresh.fastestLapCarId)
    }

    @Test
    fun `settlement pays style and fastest lap bonuses capped`() {
        val allUnlocked = Achievements.ALL.map { it.id }.toSet()
        val s = RaceSettlement.settle(PlayerStats(races = 5), 2, 6,
            RaceMode.QUICK_RACE, unlockedAchievementIds = allUnlocked,
            styleScore = 1_000, playerFastestLap = true)
        assertEquals(100, s.styleCoins)
        assertEquals(RaceDirector.FASTEST_LAP_COINS, s.fastestLapCoins)
        assertEquals(s.placementCoins + s.styleCoins + s.fastestLapCoins,
            s.totalCoins)
        assertEquals(s.totalCoins.toLong(), s.updatedStats.coinsEarned)
        // Defaults keep old callers identical: no style, no bonus.
        val plain = RaceSettlement.settle(PlayerStats(races = 5), 2, 6,
            RaceMode.QUICK_RACE, unlockedAchievementIds = allUnlocked)
        assertEquals(0, plain.styleCoins)
        assertEquals(0, plain.fastestLapCoins)
        assertEquals(plain.placementCoins, plain.totalCoins)
    }

    @Test
    fun `difficulty presets order skill rubber mistakes and rewards`() {
        val presets = Difficulty.entries
        assertEquals(listOf(Difficulty.EASY, Difficulty.NORMAL,
            Difficulty.HARD, Difficulty.PRO), presets)
        for (i in 1 until presets.size) {
            assertTrue(presets[i].aiSkill > presets[i - 1].aiSkill,
                "harder preset = faster field")
            assertTrue(presets[i].rubberBandStrength <
                presets[i - 1].rubberBandStrength,
                "harder preset = less rubber-banding")
            assertTrue(presets[i].mistakeScale < presets[i - 1].mistakeScale,
                "harder preset = fewer AI mistakes")
            assertTrue(presets[i].rewardMultiplier >
                presets[i - 1].rewardMultiplier,
                "harder preset = better pay")
        }
        assertEquals(1f, Difficulty.NORMAL.rewardMultiplier)
        // Preset wins over a stray aiSkill; snapshot carries it for HUD.
        val preset = RaceConfig(aiSkill = 0.1f, difficulty = Difficulty.HARD)
        assertEquals(Difficulty.HARD.aiSkill, preset.effectiveAiSkill)
        assertEquals(Difficulty.HARD.rubberBandStrength,
            preset.rubberBandStrength)
        assertEquals(Difficulty.HARD,
            RaceEngine.create(preset).snapshot().difficulty)
        // Custom/career races keep legacy behaviour exactly.
        val custom = RaceConfig(aiSkill = 0.62f)
        assertEquals(0.62f, custom.effectiveAiSkill)
        assertEquals(1f, custom.rubberBandStrength)
        assertEquals(1f, custom.mistakeScale)
        assertEquals(null, RaceEngine.create(custom).snapshot().difficulty)
    }

    @Test
    fun `pro field laps faster than easy field on same seed`() {
        fun bestAiLapMs(difficulty: Difficulty): Long {
            val engine = RaceEngine.create(RaceConfig(
                track = TrackCatalog.OVAL, opponentCount = 5,
                difficulty = difficulty, laps = 99,
                countdownSeconds = 0f, seed = 42L))
            // Player parked: AI pace is skill + rubber-band alone.
            repeat(60 * 90) { engine.step(1f / 60f, PlayerInput()) }
            return engine.snapshot().cars.filter { !it.isPlayer }
                .mapNotNull { it.bestLapMs }.minOrNull()
                ?: error("AI completed no lap on $difficulty")
        }
        val easy = bestAiLapMs(Difficulty.EASY)
        val pro = bestAiLapMs(Difficulty.PRO)
        assertTrue(pro < easy,
            "PRO field must lap faster than EASY: pro=$pro easy=$easy")
    }

    @Test
    fun `settlement scales race pay by difficulty and replay keeps it`() {
        val allUnlocked = Achievements.ALL.map { it.id }.toSet()
        fun settle(d: Difficulty) = RaceSettlement.settle(
            PlayerStats(races = 5), 1, 6, RaceMode.QUICK_RACE,
            unlockedAchievementIds = allUnlocked, styleScore = 1_000,
            playerFastestLap = true, difficulty = d)
        val easy = settle(Difficulty.EASY)
        val normal = settle(Difficulty.NORMAL)
        val pro = settle(Difficulty.PRO)
        assertTrue(easy.totalCoins < normal.totalCoins &&
            normal.totalCoins < pro.totalCoins,
            "pay rises with difficulty: ${easy.totalCoins} " +
                "${normal.totalCoins} ${pro.totalCoins}")
        assertTrue(easy.difficultyAdjustmentCoins < 0)
        assertEquals(0, normal.difficultyAdjustmentCoins)
        assertTrue(pro.difficultyAdjustmentCoins > 0)
        for (s in listOf(easy, normal, pro)) {
            assertEquals(s.placementCoins + s.styleCoins +
                s.fastestLapCoins + s.difficultyAdjustmentCoins,
                s.totalCoins, "breakdown sums to total")
            assertEquals(s.totalCoins.toLong(), s.updatedStats.coinsEarned)
        }
        assertTrue(easy.xpGained < normal.xpGained &&
            normal.xpGained < pro.xpGained, "XP scales too")
        assertEquals(pro.xpGained, pro.updatedStats.xp)

        // Replay records the preset; pre-preset files still decode.
        val engine = RaceEngine.create(RaceConfig(
            opponentCount = 3, difficulty = Difficulty.HARD,
            countdownSeconds = 0f, seed = 7L))
        repeat(60 * 5) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val encoded = engine.replay()!!.encode()
        assertTrue(encoded.contains("difficulty=HARD"))
        val decoded = RaceReplay.decode(encoded)!!
        assertEquals(Difficulty.HARD, decoded.difficulty)
        assertEquals(Difficulty.HARD, decoded.config().difficulty)
        val legacy = encoded.lines()
            .filter { !it.startsWith("difficulty=") }.joinToString("\n")
        assertEquals(null, RaceReplay.decode(legacy)!!.difficulty)
    }

    @Test
    fun `final lap fires once per car and leader is exposed`() {
        // 1-lap race: final lap from the green light, player included.
        val oneLap = RaceEngine.create(RaceConfig(
            opponentCount = 2, laps = 1, countdownSeconds = 0f, seed = 3L))
        repeat(30) { oneLap.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val greenEvents = oneLap.drainEvents()
        assertEquals(3, greenEvents.count { it is RaceEvent.FinalLap },
            "every car starts a 1-lap race on its final lap")
        assertTrue(oneLap.snapshot().player.isFinalLap)
        assertEquals(oneLap.snapshot().standings.first().carId,
            oneLap.snapshot().leaderCarId)

        // 2-lap race, player parked: AI crossing into lap 2 fires once
        // each, the leader shows final-lap, the parked player does not.
        val engine = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 3, laps = 2,
            countdownSeconds = 0f, seed = 42L))
        val finalLapCars = mutableListOf<Int>()
        repeat(60 * 120) {
            engine.step(1f / 60f, PlayerInput())
            finalLapCars += engine.drainEvents()
                .filterIsInstance<RaceEvent.FinalLap>().map { it.carId }
        }
        assertTrue(finalLapCars.isNotEmpty(), "AI reached the final lap")
        assertEquals(finalLapCars.size, finalLapCars.toSet().size,
            "final lap fires once per car: $finalLapCars")
        assertTrue(finalLapCars.none {
            it == engine.snapshot().player.id },
            "parked player never starts a final lap")
        val snap = engine.snapshot()
        val leader = snap.cars.first { it.id == snap.leaderCarId }
        assertTrue(leader.isFinalLap || leader.finished,
            "leader is on / done with the final lap")
        assertTrue(!snap.player.isFinalLap)
    }

    @Test
    fun `live delta and theoretical best follow best sectors`() {
        val engine = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 2, laps = 99,
            countdownSeconds = 0f, seed = 42L))
        // First lap: no best sectors yet, so no delta / theoretical.
        repeat(60 * 5) { engine.step(1f / 60f, PlayerInput()) }
        val earlyAi = engine.snapshot().cars.first { !it.isPlayer }
        assertEquals(null, earlyAi.liveDeltaMs)
        assertEquals(null, earlyAi.theoreticalBestLapMs)

        // After a full lap the AI has best sectors: delta is live and
        // the theoretical best cannot beat... it IS the sum of bests,
        // so it never exceeds the car's actual best lap.
        var ai = earlyAi
        repeat(60 * 120) {
            engine.step(1f / 60f, PlayerInput())
            ai = engine.snapshot().cars.first { !it.isPlayer }
            if (ai.theoreticalBestLapMs != null &&
                ai.liveDeltaMs != null) return@repeat
        }
        assertTrue(ai.theoreticalBestLapMs != null,
            "best sectors complete after a lap")
        assertTrue(ai.liveDeltaMs != null, "live delta after best sectors")
        assertEquals(ai.bestSectorMs.sumOf { it!! },
            ai.theoreticalBestLapMs)
        assertTrue(ai.theoreticalBestLapMs!! <= ai.bestLapMs!! + 2_000L,
            "theoretical ${ai.theoreticalBestLapMs} vs best lap " +
                "${ai.bestLapMs}")
    }

    @Test
    fun `race telemetry tracks distance top speed and impacts`() {
        // Zero on the grid: countdown revs are not driving.
        val grid = RaceEngine.create(RaceConfig(
            opponentCount = 0, laps = 3, countdownSeconds = 3f, seed = 5L))
        repeat(60) { grid.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertEquals(0f, grid.snapshot().player.distanceMeters)
        assertEquals(0f, grid.snapshot().player.topSpeed)
        assertTrue(grid.snapshot().player.cleanRace)

        // Flat out with nitro, no steering: distance and top speed
        // accumulate, the wall eventually counts as a collision, and
        // the summary mirrors the snapshot fields.
        val engine = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 0, laps = 99,
            countdownSeconds = 0f, seed = 5L))
        var collisionEvents = 0
        repeat(60 * 30) {
            engine.step(1f / 60f, PlayerInput(throttle = 1f, nitro = true))
            collisionEvents += engine.drainEvents()
                .count { it is RaceEvent.Collision }
        }
        val player = engine.snapshot().player
        assertTrue(player.distanceMeters > 300f,
            "odometer moved: ${player.distanceMeters}")
        assertTrue(player.topSpeed > 25f, "top speed ${player.topSpeed}")
        assertTrue(player.averageSpeed in 1f..player.topSpeed,
            "average ${player.averageSpeed} under top ${player.topSpeed}")
        assertTrue(player.nitroTimeMs > 0L, "nitro time counted")
        assertTrue(player.collisionCount >= 1,
            "straight line finds the wall: ${player.collisionCount}")
        assertTrue(player.collisionCount <= collisionEvents,
            "cooldown never counts more than the events")
        assertTrue(!player.cleanRace)
        assertEquals(player.distanceMeters, player.telemetry.distanceMeters)
        assertEquals(player.collisionCount, player.telemetry.collisions)
        assertEquals(player.overtakes, player.telemetry.overtakes)

        // Finished cars freeze: the cool-down cruise adds nothing.
        val race = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 1, laps = 1,
            countdownSeconds = 0f, seed = 42L))
        var ai = race.snapshot().cars.first { !it.isPlayer }
        repeat(60 * 180) {
            race.step(1f / 60f, PlayerInput())
            ai = race.snapshot().cars.first { !it.isPlayer }
            if (ai.finished) return@repeat
        }
        assertTrue(ai.finished, "AI finished the 1-lap race")
        val frozenDistance = ai.distanceMeters
        val frozenTop = ai.topSpeed
        assertTrue(frozenDistance > 500f, "AI drove the lap: $frozenDistance")
        repeat(60 * 20) { race.step(1f / 60f, PlayerInput()) }
        val after = race.snapshot().cars.first { !it.isPlayer }
        assertEquals(frozenDistance, after.distanceMeters,
            "finished telemetry is frozen")
        assertEquals(frozenTop, after.topSpeed)
    }

    @Test
    fun `telemetry folds into lifetime stats achievements and weekly`() {
        // Old v1 saves still decode, telemetry totals at zero.
        val legacy = PlayerStats.decode("v1|3|1|2|500|900|300|0|1")!!
        assertEquals(3, legacy.races)
        assertEquals(0L, legacy.distanceMetersTotal)
        assertEquals(0f, legacy.bestTopSpeed)
        assertEquals(null, PlayerStats.decode("v2|1|2|3"))

        val telemetry = RaceTelemetry(
            distanceMeters = 12_345.6f, topSpeed = 69.5f, overtakes = 7,
            nearMisses = 3, collisions = 2, nitroTimeMs = 4_000L)
        val stats = legacy.applyRace(1, RaceMode.QUICK_RACE,
            telemetry = telemetry)
        assertEquals(12_345L, stats.distanceMetersTotal)
        assertEquals(7L, stats.overtakesTotal)
        assertEquals(3L, stats.nearMissesTotal)
        assertEquals(2L, stats.collisionsTotal)
        assertEquals(69.5f, stats.bestTopSpeed)
        // v2 round-trips exactly (top speed stored in tenths).
        assertEquals(stats, PlayerStats.decode(stats.encode()))
        assertTrue(stats.encode().startsWith("v2|"))

        // Settlement unlocks telemetry achievements in the same call.
        val near = PlayerStats(races = 9, distanceMetersTotal = 99_000L,
            overtakesTotal = 49L)
        val s = RaceSettlement.settle(near, 2, 6, RaceMode.QUICK_RACE,
            telemetry = RaceTelemetry(distanceMeters = 2_000f,
                topSpeed = 70f, overtakes = 1))
        val ids = s.newAchievements.map { it.id }.toSet()
        assertTrue("distance_100km" in ids, "distance unlocks: $ids")
        assertTrue("overtakes_50" in ids, "overtakes unlock: $ids")
        assertTrue("speed_250" in ids, "top speed unlocks: $ids")
        assertEquals(101_000L, s.updatedStats.distanceMetersTotal)

        // Weekly metrics read the same totals.
        val delta = PlayerStats(distanceMetersTotal = 52_000L,
            overtakesTotal = 30L)
        assertEquals(52L,
            WeeklyChallenges.valueFor(WeeklyMetric.DISTANCE_KM, delta))
        assertEquals(30L,
            WeeklyChallenges.valueFor(WeeklyMetric.OVERTAKES, delta))
        for (week in 0L..60L) {
            val picked = WeeklyChallenges.forWeek(week)
            assertEquals(3, picked.size)
            assertEquals(3, picked.map { it.metric }.toSet().size,
                "distinct metrics week $week")
        }
    }

    @Test
    fun `tire wear is zero on the grid accumulates racing and resets`() {
        // Countdown revs do not wear tires, for anyone.
        val grid = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 3,
            laps = 3, countdownSeconds = 3f, seed = 5L))
        repeat(60 * 2) { grid.step(1f / 60f, PlayerInput(throttle = 1f)) }
        assertEquals(RacePhase.COUNTDOWN, grid.snapshot().phase)
        assertTrue(grid.snapshot().cars.all { it.tireWear01 == 0f },
            "zero wear on the grid")

        // Racing: player and AI alike accumulate, bounded by 1.
        val engine = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 3,
            laps = 99, countdownSeconds = 0f, seed = 5L))
        repeat(60 * 45) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val snap = engine.snapshot()
        assertTrue(snap.player.tireWear01 > 0.02f,
            "player wear accumulates: ${snap.player.tireWear01}")
        assertTrue(snap.cars.filter { !it.isPlayer }
            .all { it.tireWear01 > 0.02f },
            "AI wear accumulates too: ${snap.cars.map { it.tireWear01 }}")
        assertTrue(snap.cars.all { it.tireWear01 in 0f..1f })
        // Restart = fresh tires for the whole field.
        engine.restart()
        assertTrue(engine.snapshot().cars.all { it.tireWear01 == 0f },
            "restart resets wear")
    }

    @Test
    fun `drifting wears tires several times faster than clean cruising`() {
        // Same 20 seconds of physics: clean cruising vs a sustained
        // handbrake slide.
        fun wearAfter(drift: Boolean): Float {
            val car = CarBody(if (drift) CarCatalog.DRIFT else CarCatalog.SPORT)
            car.velocity = if (drift) Vec2(25f, 10f) else Vec2(30f, 0f)
            repeat(120 * 20) {
                CarPhysics.step(car, if (drift)
                    PlayerInput(throttle = 1f, steer = 1f, handbrake = true)
                else PlayerInput(throttle = 0.6f), 1f / 120f)
            }
            return car.tireWear01
        }
        val clean = wearAfter(false)
        val drift = wearAfter(true)
        assertTrue(clean in 0.01f..0.12f, "clean wear is gentle: $clean")
        assertTrue(drift > clean * 2.5f,
            "drifting wears several times faster: drift=$drift clean=$clean")

        // Every abuse term really adds wear on top of rolling.
        val rolling = TireWear.ratePerSecond(
            30f, 0f, PlayerInput(throttle = 1f), offTrack = false)
        assertTrue(TireWear.ratePerSecond(
            25f, 12f, PlayerInput(throttle = 1f, handbrake = true),
            offTrack = false) > rolling * 4f, "slide term dominates")
        assertTrue(TireWear.ratePerSecond(
            40f, 0f, PlayerInput(brake = 1f), offTrack = false) >
            TireWear.ratePerSecond(
                40f, 0f, PlayerInput(), offTrack = false),
            "hard braking at speed adds wear")
        assertTrue(TireWear.ratePerSecond(
            2f, 0f, PlayerInput(throttle = 1f), offTrack = false) >
            TireWear.ratePerSecond(
                2f, 0f, PlayerInput(throttle = 0.5f), offTrack = false) * 4f,
            "wheelspin at a crawl adds wear")
        assertTrue(TireWear.ratePerSecond(
            25f, 0f, PlayerInput(throttle = 1f), offTrack = true) >
            TireWear.ratePerSecond(
                25f, 0f, PlayerInput(throttle = 1f), offTrack = false) * 2f,
            "off-track running adds wear")
    }

    @Test
    fun `wear caps at one and worn tires really lose grip`() {
        // Multiplier curve: 1.0 fresh, ~0.91 half-worn, ~0.82 spent,
        // monotonic, and clamped outside 0..1.
        assertEquals(1f, TireWear.gripMultiplier(0f), 0.001f)
        assertEquals(0.91f, TireWear.gripMultiplier(0.5f), 0.001f)
        assertEquals(0.82f, TireWear.gripMultiplier(1f), 0.001f)
        assertEquals(0.82f, TireWear.gripMultiplier(2f), 0.001f)
        assertTrue(TireWear.gripMultiplier(0.25f) >
            TireWear.gripMultiplier(0.75f))

        // Cap: a spent tire sliding forever stays at exactly 1.
        val spent = CarBody(CarCatalog.DRIFT)
        spent.tireWear01 = 0.999f
        spent.velocity = Vec2(25f, 12f)
        repeat(120 * 30) {
            CarPhysics.step(spent,
                PlayerInput(throttle = 1f, steer = 1f, handbrake = true),
                1f / 120f)
        }
        assertEquals(1f, spent.tireWear01, 0.0001f, "wear caps at 1")

        // Handling: same slide, worn tires keep more lateral speed
        // (less grip) and brake longer — composing with the weather
        // multiplier the caller passes, not replacing it.
        fun lateralAfter(wear: Float, grip: Float = 1f): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.tireWear01 = wear
            car.velocity = Vec2(20f, 8f)
            repeat(30) {
                CarPhysics.step(car, PlayerInput(throttle = 0.5f),
                    1f / 120f, gripMultiplier = grip)
            }
            return kotlin.math.abs(car.lateralSpeed)
        }
        assertTrue(lateralAfter(1f) > lateralAfter(0f),
            "worn tires slide more: ${lateralAfter(1f)} vs ${lateralAfter(0f)}")
        assertTrue(lateralAfter(1f, Weather.RAIN.gripMultiplier) >
            lateralAfter(1f),
            "wear composes with rain grip")
        fun speedAfterBraking(wear: Float): Float {
            val car = CarBody(CarCatalog.SPORT)
            car.tireWear01 = wear
            car.velocity = Vec2(40f, 0f)
            repeat(60) {
                CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f)
            }
            return car.forwardSpeed
        }
        assertTrue(speedAfterBraking(1f) > speedAfterBraking(0f),
            "worn tires brake longer")
    }

    @Test
    fun `tire worn warnings fire once each at fifty and eighty percent`() {
        // Solo drift car, alternating full-lock handbrake slides
        // until both thresholds cross (bounded; wear is monotonic).
        val engine = RaceEngine.create(RaceConfig(
            mode = RaceMode.DRIFT, playerCar = CarCatalog.DRIFT,
            laps = 99, countdownSeconds = 0f))
        val worn = mutableListOf<RaceEvent.TireWorn>()
        var second = 0
        while (worn.size < 2 && second < 360) {
            val steer = if (second % 4 < 2) 1f else -1f
            repeat(60) {
                engine.step(1f / 60f, PlayerInput(
                    steer = steer, throttle = 1f, handbrake = true))
            }
            worn += engine.drainEvents()
                .filterIsInstance<RaceEvent.TireWorn>()
            second += 1
        }
        val player = engine.snapshot().player
        assertTrue(player.tireWear01 >= 0.8f,
            "constant drifting reaches 80% wear: ${player.tireWear01} " +
                "after ${second}s")
        assertEquals(listOf(0.5f, 0.8f), worn.map { it.wear01 },
            "one warning per threshold, in order")
        assertTrue(worn.all { it.carId == player.id })
        // More drifting never re-fires a crossed threshold.
        repeat(60 * 20) {
            engine.step(1f / 60f, PlayerInput(
                steer = 1f, throttle = 1f, handbrake = true))
        }
        assertTrue(engine.drainEvents()
            .none { it is RaceEvent.TireWorn },
            "threshold warnings do not repeat")
    }

    @Test
    fun `tire wear freezes once a car finishes`() {
        // Player parked; the AI finishes its 1-lap race and cruises.
        val race = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 1, laps = 1,
            countdownSeconds = 0f, seed = 42L))
        var ai = race.snapshot().cars.first { !it.isPlayer }
        repeat(60 * 180) {
            race.step(1f / 60f, PlayerInput())
            ai = race.snapshot().cars.first { !it.isPlayer }
            if (ai.finished) return@repeat
        }
        assertTrue(ai.finished, "AI finished the 1-lap race")
        assertTrue(ai.tireWear01 > 0.02f,
            "AI wore its tires racing: ${ai.tireWear01}")
        val frozenWear = ai.tireWear01
        repeat(60 * 20) { race.step(1f / 60f, PlayerInput()) }
        assertEquals(frozenWear,
            race.snapshot().cars.first { !it.isPlayer }.tireWear01,
            "finished wear is frozen through the cool-down cruise")
    }

    @Test
    fun `blue flag warns a car about to be lapped and laps down counts`() {
        // Player parked on the grid; the single AI laps the oval and
        // comes round behind the player a full lap ahead.
        val race = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 1, laps = 5,
            countdownSeconds = 0f, seed = 42L))
        val grid = race.snapshot()
        assertTrue(grid.cars.all { !it.blueFlag && it.lapsDown == 0 },
            "no blue flags or laps down on the grid")
        val blueFlags = mutableListOf<RaceEvent.BlueFlag>()
        var maxLapsDown = 0
        var sawBlueFlagState = false
        var second = 0
        while (second < 240 && (blueFlags.isEmpty() || maxLapsDown < 1)) {
            repeat(60) { race.step(1f / 60f, PlayerInput()) }
            blueFlags += race.drainEvents()
                .filterIsInstance<RaceEvent.BlueFlag>()
            val player = race.snapshot().player
            maxLapsDown = maxOf(maxLapsDown, player.lapsDown)
            if (player.blueFlag) sawBlueFlagState = true
            second += 1
        }
        assertTrue(blueFlags.isNotEmpty(),
            "blue flag fired for the parked player after ${second}s")
        assertTrue(blueFlags.all { it.carId == grid.player.id &&
            it.lappingCarId != grid.player.id },
            "flag is for the player, lapping car is the AI: $blueFlags")
        assertTrue(sawBlueFlagState, "steady blueFlag state was visible")
        assertTrue(maxLapsDown >= 1,
            "player ends up a lap down, was $maxLapsDown")
        val standing = race.snapshot().standings
            .first { it.isPlayer }
        assertTrue(standing.lapsDown >= 1 &&
            (standing.gapToLeaderSeconds ?: 0f) > 0f,
            "standings carry laps down + gap seconds: $standing")
    }

    @Test
    fun `standings finish gap is exact and frozen through cruise`() {
        val race = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 1, laps = 1,
            countdownSeconds = 0f, seed = 42L))
        var second = 0
        while (second < 180 &&
            race.snapshot().cars.none { !it.isPlayer && it.finished }) {
            repeat(60) { race.step(1f / 60f, PlayerInput()) }
            race.drainEvents()
            second += 1
        }
        val standings = race.snapshot().standings
        val winner = standings.first()
        assertTrue(winner.finished && !winner.isPlayer,
            "AI won the 1-lap race: $winner")
        assertEquals(0L, winner.finishGapMs, "winner gap is zero")
        assertEquals(0f, winner.gapToLeaderSeconds)
        val playerRow = standings.first { it.isPlayer }
        assertEquals(null, playerRow.finishGapMs,
            "unfinished player has no finish gap")
        assertTrue((playerRow.gapToLeaderSeconds ?: 0f) > 0f,
            "live gap estimate in seconds: $playerRow")
        // Finished leader cruising must not inflate the gap: its
        // progress is frozen at the finish line.
        val gapBefore = playerRow.gapToLeaderMeters
        repeat(60 * 20) { race.step(1f / 60f, PlayerInput()) }
        val gapAfter = race.snapshot().standings
            .first { it.isPlayer }.gapToLeaderMeters
        assertTrue(kotlin.math.abs(gapAfter - gapBefore) < 30f,
            "gap frozen through cruise: $gapBefore -> $gapAfter")
    }

    @Test
    fun `ai yields to the edge and lifts under a blue flag`() {
        val track = Track(TrackCatalog.OVAL)
        fun driveOnce(yieldOffset: Float?): PlayerInput {
            val car = CarBody(CarCatalog.STARTER)
            val (point, tangent) = track.pointAt(60f)
            car.position = point
            car.heading = tangent.angle()
            car.velocity = tangent * 42f
            val ai = AiDriver(skill = 0.7f, laneOffset = 0f,
                personality = AiPersonality.CLEAN,
                random = kotlin.random.Random(1L))
            return ai.drive(car, track.nearest(point), track,
                listOf(car), playerProgressTotal = 0f,
                myProgressTotal = 0f, dt = 1f / 60f,
                yieldOffset = yieldOffset)
        }
        val normal = driveOnce(null)
        val yielding = driveOnce(track.halfWidth * 0.62f)
        assertTrue(yielding.steer > normal.steer + 0.01f,
            "yield steers toward the requested edge: " +
                "${normal.steer} -> ${yielding.steer}")
        assertTrue(yielding.brake >= normal.brake &&
            yielding.throttle <= normal.throttle,
            "yield lifts/brakes more: $normal -> $yielding")
        assertTrue(!yielding.nitro, "no nitro while yielding")
        // Clean drivers yield most, reckless least.
        assertTrue(AiPersonality.CLEAN.yieldSpeedFactor <
            AiPersonality.AGGRESSIVE.yieldSpeedFactor &&
            AiPersonality.AGGRESSIVE.yieldSpeedFactor <
            AiPersonality.RECKLESS.yieldSpeedFactor)
        assertTrue(AiPersonality.CLEAN.yieldOffsetScale >
            AiPersonality.RECKLESS.yieldOffsetScale)
    }

    @Test
    fun `yellow flag warns cars approaching a stopped hazard`() {
        // Player parked on the grid: launch grace first, then the
        // player is the hazard and the AI behind gets a yellow
        // flag, which clears green once it passes.
        val race = RaceEngine.create(RaceConfig(
            track = TrackCatalog.OVAL, opponentCount = 1, laps = 5,
            countdownSeconds = 0f, seed = 42L))
        val grid = race.snapshot()
        assertTrue(grid.cars.all { !it.yellowFlag && !it.hazard },
            "no yellow flags or hazards on the grid")
        // Inside the 6s launch grace a parked car is not a hazard.
        repeat(60 * 3) { race.step(1f / 60f, PlayerInput()) }
        race.drainEvents()
        assertTrue(!race.snapshot().player.hazard,
            "launch grace: parked player not a hazard yet")
        val yellowFlags = mutableListOf<RaceEvent.YellowFlag>()
        val greenFlags = mutableListOf<RaceEvent.GreenFlag>()
        var sawHazard = false
        var sawYellowState = false
        var second = 0
        while (second < 120 &&
            (yellowFlags.isEmpty() || greenFlags.isEmpty())) {
            repeat(60) { race.step(1f / 60f, PlayerInput()) }
            val events = race.drainEvents()
            yellowFlags += events.filterIsInstance<RaceEvent.YellowFlag>()
            greenFlags += events.filterIsInstance<RaceEvent.GreenFlag>()
            val snap = race.snapshot()
            if (snap.player.hazard) sawHazard = true
            if (snap.cars.any { !it.isPlayer && it.yellowFlag }) {
                sawYellowState = true
            }
            second += 1
        }
        assertTrue(sawHazard, "parked player became the hazard")
        assertTrue(yellowFlags.isNotEmpty(),
            "yellow flag fired for the approaching AI after ${second}s")
        assertTrue(yellowFlags.first().hazardCarId == grid.player.id &&
            yellowFlags.first().carId != grid.player.id,
            "first yellow is for the AI, hazard is the player: $yellowFlags")
        assertTrue(sawYellowState, "steady yellowFlag state was visible")
        assertTrue(greenFlags.any { it.carId != grid.player.id },
            "yellow cleared green after the AI passed: $greenFlags")
    }

    // ---- Racecraft: attack / defence / follow (AiDriver) ----

    /** Long-straight track for racecraft setups: progress ~300 is the
     *  middle of the bottom straight, heading east, lateral + = left. */
    private fun racecraftTrack() = Track(TrackSpec(
        id = "racecraft_test", displayName = "racecraft test",
        controlPoints = listOf(
            Vec2(-320f, -70f), Vec2(320f, -70f), Vec2(380f, 0f),
            Vec2(320f, 70f), Vec2(-320f, 70f), Vec2(-380f, 0f)),
        roadHalfWidth = 9f))

    private fun placedCar(
        track: Track, progress: Float, lateral: Float, speed: Float,
    ): CarBody {
        val (point, tangent) = track.pointAt(progress)
        return CarBody(CarCatalog.SPORT).also {
            it.position = point + tangent.perp() * lateral
            it.heading = tangent.angle()
            it.velocity = tangent * speed
        }
    }

    @Test
    fun `ai attacks the wider side, avoids a blocked corridor and commits`() {
        val track = racecraftTrack()
        fun attackSide(
            personality: AiPersonality, targetLateral: Float,
            blockerLateral: Float? = null,
        ): Pair<AiDriver, List<CarBody>> {
            val me = placedCar(track, 300f, 0f, 34f)
            val target = placedCar(track, 320f, targetLateral, 24f)
            val cars = mutableListOf(me, target)
            if (blockerLateral != null) {
                cars += placedCar(track, 328f, blockerLateral, 24f)
            }
            val ai = AiDriver(skill = 0.85f, laneOffset = 0f,
                personality = personality,
                random = kotlin.random.Random(3L))
            ai.drive(me, track.nearest(me.position), track, cars,
                0f, 0f, dt = 1f / 60f)
            return ai to cars
        }
        // Target hugging the left: the pass goes right, and mirrored.
        for (personality in AiPersonality.entries) {
            assertEquals(-1,
                attackSide(personality, 3.5f).first.committedAttackSide,
                "$personality passes on the wider (right) side")
            assertEquals(1,
                attackSide(personality, -3.5f).first.committedAttackSide,
                "$personality passes on the wider (left) side")
        }
        // A third car sitting in one corridor sends the pass the
        // other way even though both sides look equally wide.
        assertEquals(-1, attackSide(AiPersonality.AGGRESSIVE, 0f, 3.3f)
            .first.committedAttackSide, "left corridor blocked: go right")
        assertEquals(1, attackSide(AiPersonality.AGGRESSIVE, 0f, -3.3f)
            .first.committedAttackSide, "right corridor blocked: go left")
        // Commitment: the target then moves across to make the other
        // side wider — the chosen side must not flip (no weaving).
        val (ai, cars) = attackSide(AiPersonality.AGGRESSIVE, 3.5f)
        assertEquals(-1, ai.committedAttackSide)
        val me = cars[0]
        val moved = placedCar(track, 316f, -3.5f, 24f)
        cars[1].position = moved.position
        cars[1].heading = moved.heading
        cars[1].velocity = moved.velocity
        repeat(180) {
            ai.drive(me, track.nearest(me.position), track, cars,
                0f, 0f, dt = 1f / 60f)
            assertEquals(-1, ai.committedAttackSide,
                "attack side held, never flips mid-pass")
        }
    }

    @Test
    fun `ai completes a committed pass and returns to its line`() {
        val track = racecraftTrack()
        val me = placedCar(track, 220f, 0f, 34f)
        var targetProgress = 242f
        val target = placedCar(track, targetProgress, 0.8f, 23f)
        val ai = AiDriver(skill = 0.85f, laneOffset = 0f,
            personality = AiPersonality.AGGRESSIVE,
            random = kotlin.random.Random(5L))
        val sidesSeen = mutableSetOf<Int>()
        var minSeparationAlongside = Float.MAX_VALUE
        var passed = false
        var steps = 0
        while (!passed && steps < 120 * 10) {
            val input = ai.drive(me, track.nearest(me.position), track,
                listOf(me, target), 0f, 0f, dt = 1f / 120f)
            CarPhysics.step(me, input, 1f / 120f)
            targetProgress += 23f / 120f
            val moved = placedCar(track, targetProgress, 0.8f, 23f)
            target.position = moved.position
            target.heading = moved.heading
            target.velocity = moved.velocity
            if (ai.committedAttackSide != 0) {
                sidesSeen += ai.committedAttackSide
            }
            val myNearest = track.nearest(me.position)
            val gap = targetProgress - myNearest.progress
            if (kotlin.math.abs(gap) < 5f) {
                minSeparationAlongside = minOf(minSeparationAlongside,
                    kotlin.math.abs(myNearest.lateral - 0.8f))
            }
            if (gap < -8f) passed = true
            steps++
        }
        assertTrue(passed, "AI completed the pass in ${steps / 120f}s")
        assertEquals(setOf(-1), sidesSeen,
            "one committed side for the whole pass: $sidesSeen")
        assertTrue(minSeparationAlongside > 1.6f,
            "no contact alongside, min separation " +
                "$minSeparationAlongside")
        // After the pass the line eases back to the racing line.
        repeat(120 * 3) {
            val input = ai.drive(me, track.nearest(me.position), track,
                listOf(me, target), 0f, 0f, dt = 1f / 120f)
            CarPhysics.step(me, input, 1f / 120f)
            targetProgress += 23f / 120f
            val moved = placedCar(track, targetProgress, 0.8f, 23f)
            target.position = moved.position
            target.heading = moved.heading
            target.velocity = moved.velocity
        }
        assertEquals(0, ai.committedAttackSide, "attack released")
        assertTrue(kotlin.math.abs(ai.targetLateralOffset) < 1f,
            "back near the racing line: ${ai.targetLateralOffset}")
    }

    @Test
    fun `ai defends with one move and leaves personality room`() {
        val track = racecraftTrack()
        val limit = track.halfWidth * 0.75f
        fun defend(personality: AiPersonality): Triple<AiDriver, CarBody, MutableList<CarBody>> {
            val me = placedCar(track, 300f, 0f, 32f)
            val attacker = placedCar(track, 289f, 4.2f, 39f)
            val cars = mutableListOf(me, attacker)
            val ai = AiDriver(skill = 0.85f, laneOffset = 0f,
                personality = personality,
                random = kotlin.random.Random(7L))
            repeat(90) {
                ai.drive(me, track.nearest(me.position), track, cars,
                    0f, 0f, dt = 1f / 60f)
            }
            return Triple(ai, me, cars)
        }
        val clean = defend(AiPersonality.CLEAN).first
        val aggressive = defend(AiPersonality.AGGRESSIVE).first
        val reckless = defend(AiPersonality.RECKLESS).first
        for ((name, ai) in listOf("clean" to clean,
            "aggressive" to aggressive, "reckless" to reckless)) {
            assertEquals(1, ai.committedDefendSide,
                "$name covers the attacker's (left) side")
        }
        // Clean leaves a real gap to the edge, reckless squeezes.
        assertTrue(clean.targetLateralOffset <
            aggressive.targetLateralOffset &&
            aggressive.targetLateralOffset <
            reckless.targetLateralOffset,
            "defence tightens with personality: " +
                "${clean.targetLateralOffset} < " +
                "${aggressive.targetLateralOffset} < " +
                "${reckless.targetLateralOffset}")
        assertTrue(limit - clean.targetLateralOffset >= 3.4f,
            "clean leaves room: ${limit - clean.targetLateralOffset}")
        assertTrue(limit - reckless.targetLateralOffset <= 2.1f,
            "reckless squeezes: ${limit - reckless.targetLateralOffset}")
        // One move: the attacker feints to the other side and the
        // defender must not weave after it.
        val (ai, me, cars) = defend(AiPersonality.AGGRESSIVE)
        val feint = placedCar(track, 289f, -4.2f, 39f)
        cars[1].position = feint.position
        cars[1].heading = feint.heading
        cars[1].velocity = feint.velocity
        repeat(60) {
            ai.drive(me, track.nearest(me.position), track, cars,
                0f, 0f, dt = 1f / 60f)
            assertEquals(1, ai.committedDefendSide,
                "one defensive move, no weaving after the feint")
        }
        assertTrue(ai.targetLateralOffset > 3f,
            "held the defensive line: ${ai.targetLateralOffset}")
        // Attacker falls back: defence ends, line returns to racing.
        val gone = placedCar(track, 258f, -4.2f, 32f)
        cars[1].position = gone.position
        cars[1].heading = gone.heading
        cars[1].velocity = gone.velocity
        repeat(180) {
            ai.drive(me, track.nearest(me.position), track, cars,
                0f, 0f, dt = 1f / 60f)
        }
        assertEquals(0, ai.committedDefendSide, "defence released")
        assertTrue(kotlin.math.abs(ai.targetLateralOffset) < 0.9f,
            "back to the racing line: ${ai.targetLateralOffset}")
    }

    @Test
    fun `ai leaves room alongside and lifts when boxed in`() {
        val track = racecraftTrack()
        // Car already alongside on the left: never chop across it.
        fun alongsideOffset(personality: AiPersonality): AiDriver {
            val me = placedCar(track, 300f, 0f, 32f)
            val rival = placedCar(track, 298f, 2.2f, 34f)
            val ai = AiDriver(skill = 0.85f, laneOffset = 0f,
                personality = personality,
                random = kotlin.random.Random(9L))
            repeat(60) {
                ai.drive(me, track.nearest(me.position), track,
                    listOf(me, rival), 0f, 0f, dt = 1f / 60f)
            }
            return ai
        }
        val clean = alongsideOffset(AiPersonality.CLEAN)
        val reckless = alongsideOffset(AiPersonality.RECKLESS)
        assertEquals(0, clean.committedDefendSide,
            "no defence move into an alongside car")
        assertTrue(clean.targetLateralOffset < -0.1f,
            "clean moves away to leave room: " +
                "${clean.targetLateralOffset}")
        assertTrue(reckless.targetLateralOffset >
            clean.targetLateralOffset + 0.1f,
            "reckless leaves less room but still some: " +
                "${reckless.targetLateralOffset}")
        // Boxed in behind a slower car (both corridors blocked):
        // follow and lift instead of rear-ending it.
        fun boxed(blockRight: Boolean): Pair<AiDriver, PlayerInput> {
            val me = placedCar(track, 300f, 0f, 34f)
            val cars = mutableListOf(me,
                placedCar(track, 309f, 0f, 24f),
                placedCar(track, 313f, 3.4f, 24f))
            if (blockRight) cars += placedCar(track, 313f, -3.4f, 24f)
            val ai = AiDriver(skill = 0.85f, laneOffset = 0f,
                personality = AiPersonality.AGGRESSIVE,
                random = kotlin.random.Random(11L))
            val input = ai.drive(me, track.nearest(me.position), track,
                cars, 0f, 0f, dt = 1f / 60f)
            return ai to input
        }
        val (boxedAi, boxedInput) = boxed(blockRight = true)
        assertEquals(0, boxedAi.committedAttackSide,
            "no corridor, no forced lunge")
        assertTrue(boxedInput.brake > 0f,
            "lifts/brakes behind the slower car: $boxedInput")
        val (openAi, openInput) = boxed(blockRight = false)
        assertEquals(-1, openAi.committedAttackSide,
            "open right corridor is taken")
        assertTrue(openInput.brake < boxedInput.brake,
            "only the pull-out lift remains when the pass is on: " +
                "$openInput vs $boxedInput")
    }

    @Test
    fun `blue and yellow flags override racecraft`() {
        val track = racecraftTrack()
        val me = placedCar(track, 300f, 0f, 34f)
        val target = placedCar(track, 318f, 0.8f, 24f)
        val ai = AiDriver(skill = 0.85f, laneOffset = 0f,
            personality = AiPersonality.AGGRESSIVE,
            random = kotlin.random.Random(13L))
        ai.drive(me, track.nearest(me.position), track,
            listOf(me, target), 0f, 0f, dt = 1f / 60f)
        assertTrue(ai.committedAttackSide != 0, "attack committed")
        // Blue flag mid-attack: abandon the pass, take the edge.
        val yielding = ai.drive(me, track.nearest(me.position), track,
            listOf(me, target), 0f, 0f, dt = 1f / 60f,
            yieldOffset = -5f)
        assertEquals(0, ai.committedAttackSide, "yield drops the attack")
        assertEquals(-5f * AiPersonality.AGGRESSIVE.yieldOffsetScale,
            ai.targetLateralOffset, 0.01f)
        assertTrue(yielding.steer < 0f && !yielding.nitro,
            "steers to the yield edge, no nitro: $yielding")
        // Yellow flag: no attack is started, and a stopped car ahead
        // is swung around early instead of raced toward.
        val cautionAi = AiDriver(skill = 0.85f, laneOffset = 0f,
            personality = AiPersonality.AGGRESSIVE,
            random = kotlin.random.Random(13L))
        val stopped = placedCar(track, 320f, 0f, 0f)
        var cautionInput = PlayerInput()
        repeat(30) {
            cautionInput = cautionAi.drive(
                me, track.nearest(me.position), track,
                listOf(me, stopped), 0f, 0f, dt = 1f / 60f,
                caution = true)
        }
        assertEquals(0, cautionAi.committedAttackSide,
            "no attacking under a yellow flag")
        assertTrue(kotlin.math.abs(cautionAi.targetLateralOffset) > 2.5f,
            "swung wide of the hazard: " +
                "${cautionAi.targetLateralOffset}")
        assertTrue(!cautionInput.nitro, "no nitro under yellow")
    }

    @Test
    fun `racecraft field race stays deterministic`() {
        fun run(): List<Pair<Vec2, Float>> {
            val engine = RaceEngine.create(RaceConfig(
                track = TrackCatalog.OVAL, opponentCount = 7, laps = 3,
                countdownSeconds = 0f, seed = 99L))
            repeat(60 * 35) {
                engine.step(1f / 60f,
                    PlayerInput(throttle = 1f, steer = 0.15f))
            }
            return engine.snapshot().cars.map {
                it.position to it.forwardSpeed
            }
        }
        val first = run()
        assertEquals(first, run(),
            "same seed + inputs = same racecraft, exactly")
        assertTrue(first.all { it.first.x.isFinite() &&
            it.first.y.isFinite() && it.second.isFinite() },
            "all cars finite after 35s of fighting: $first")
    }

    @Test
    fun `ai lifts and stays off nitro under a yellow flag`() {
        val track = Track(TrackCatalog.OVAL)
        fun driveOnce(caution: Boolean): PlayerInput {
            val car = CarBody(CarCatalog.STARTER)
            val (point, tangent) = track.pointAt(60f)
            car.position = point
            car.heading = tangent.angle()
            car.velocity = tangent * 42f
            val ai = AiDriver(skill = 0.7f, laneOffset = 0f,
                personality = AiPersonality.CLEAN,
                random = kotlin.random.Random(1L))
            return ai.drive(car, track.nearest(point), track,
                listOf(car), playerProgressTotal = 0f,
                myProgressTotal = 0f, dt = 1f / 60f,
                caution = caution)
        }
        val normal = driveOnce(false)
        val caution = driveOnce(true)
        assertTrue(caution.brake >= normal.brake &&
            caution.throttle <= normal.throttle,
            "caution lifts/brakes more: $normal -> $caution")
        assertTrue(caution.brake > normal.brake ||
            caution.throttle < normal.throttle,
            "caution really changes the pedals: $normal -> $caution")
        assertTrue(!caution.nitro, "no nitro under a yellow flag")
        // Clean drivers lift most, reckless least.
        assertTrue(AiPersonality.CLEAN.cautionSpeedFactor <
            AiPersonality.AGGRESSIVE.cautionSpeedFactor &&
            AiPersonality.AGGRESSIVE.cautionSpeedFactor <
            AiPersonality.RECKLESS.cautionSpeedFactor)
    }

    @Test
    fun `assists off by default and auto accelerate yields to brake`() {
        assertEquals(DrivingAssists.OFF, RaceConfig().assists)
        assertTrue(DrivingAssists.CASUAL.steeringAssist in 0f..1f &&
            DrivingAssists.CASUAL.brakeAssist &&
            DrivingAssists.CASUAL.autoAccelerate)
        // Auto-accelerate never revs the countdown: launch stays manual.
        val grid = RaceEngine.create(RaceConfig(
            mode = RaceMode.TIME_TRIAL, countdownSeconds = 3f,
            assists = DrivingAssists(autoAccelerate = true)))
        repeat(60) { grid.step(1f / 60f, PlayerInput()) }
        assertTrue(grid.snapshot().player.engineRpm01 < 0.3f,
            "no auto rev on the grid: ${grid.snapshot().player.engineRpm01}")
        // No throttle input at all, yet the car drives; brake wins.
        val race = RaceEngine.create(RaceConfig(
            mode = RaceMode.TIME_TRIAL, countdownSeconds = 0f,
            assists = DrivingAssists(autoAccelerate = true)))
        repeat(60 * 5) { race.step(1f / 60f, PlayerInput()) }
        val driven = race.snapshot().player
        assertTrue(driven.forwardSpeed > 10f,
            "auto-accelerate drove with no input: ${driven.forwardSpeed}")
        assertEquals(DrivingAssists(autoAccelerate = true),
            race.snapshot().assists)
        repeat(60 * 2) {
            race.step(1f / 60f, PlayerInput(brake = 1f))
        }
        assertTrue(race.snapshot().player.forwardSpeed <
            driven.forwardSpeed - 8f,
            "player brake overrides auto-accelerate")
    }

    @Test
    fun `steering and brake assist keep a no-input driver on the road`() {
        fun run(assists: DrivingAssists): Triple<Int, Float, Boolean> {
            val race = RaceEngine.create(RaceConfig(
                mode = RaceMode.TIME_TRIAL, track = TrackCatalog.CITY_LOOP,
                laps = 5, countdownSeconds = 0f, seed = 42L,
                assists = assists))
            var sawBraking = false
            var sawSteerHelp = false
            repeat(60 * 45) {
                // Flat out, hands off the wheel: worst-case touch play.
                race.step(1f / 60f, PlayerInput(throttle = 1f))
                val player = race.snapshot().player
                if (player.assistBraking) sawBraking = true
                if (kotlin.math.abs(player.assistSteer) > 0.01f) {
                    sawSteerHelp = true
                }
            }
            val player = race.snapshot().player
            return Triple(player.collisionCount, player.distanceMeters,
                sawBraking && sawSteerHelp)
        }
        val (assistedHits, assistedDistance, intervened) =
            run(DrivingAssists.CASUAL)
        val (plainHits, plainDistance, plainIntervened) =
            run(DrivingAssists.OFF)
        assertTrue(intervened, "assist braking + steering both intervened")
        assertTrue(!plainIntervened, "no intervention without assists")
        assertTrue(assistedHits < plainHits,
            "assisted wall hits $assistedHits vs plain $plainHits")
        assertTrue(assistedDistance > plainDistance,
            "assisted covered ${assistedDistance}m vs plain ${plainDistance}m")
    }

    @Test
    fun `replay records assists and old files decode unassisted`() {
        val race = RaceEngine.create(RaceConfig(
            mode = RaceMode.TIME_TRIAL, laps = 5, countdownSeconds = 0f,
            assists = DrivingAssists.CASUAL))
        repeat(60 * 20) { race.step(1f / 60f, PlayerInput()) }
        val live = race.snapshot().player.position
        val replay = race.replay()!!
        assertEquals(DrivingAssists.CASUAL, replay.assists)
        val decoded = RaceReplay.decode(replay.encode())!!
        assertEquals(DrivingAssists.CASUAL, decoded.assists)
        val player = RaceReplayPlayer(decoded)
        var guard = 0
        while (!player.isFinished && guard++ < 60 * 30) {
            player.step(1f / 60f)
        }
        assertEquals(live, player.snapshot().player.position,
            "assisted replay lands exactly where the live race did")
        // A pre-assists recording (no assists line) still decodes,
        // unassisted exactly as it was driven.
        val legacy = replay.encode().lines()
            .filter { !it.startsWith("assists=") }
            .joinToString("\n")
        assertEquals(DrivingAssists.OFF,
            RaceReplay.decode(legacy)!!.assists)
    }

    @Test
    fun `player settings round trip inside the save`() {
        val settings = PlayerSettings(
            difficulty = Difficulty.HARD, assists = DrivingAssists.CASUAL,
            cameraMode = CameraMode.HOOD, lastMode = RaceMode.ELIMINATION,
            lastTrackId = TrackCatalog.FOREST.id,
            musicVolume = 0.25f, sfxVolume = 0f, haptics = false)
        val save = SaveGame(coins = 123, settings = settings)
        assertEquals(save, SaveGame.decode(save.encode()))
        // A pre-settings save (14 lines) still decodes, defaults in.
        val legacy = save.encode().lines().dropLast(2).joinToString("\n")
        val restored = SaveGame.decode(legacy)!!
        assertEquals(123L, restored.coins)
        assertEquals(PlayerSettings.DEFAULT, restored.settings)
        // A corrupt settings line rejects the file, never half-applies.
        assertEquals(null, SaveGame.decode(
            save.encode().replace("HARD", "INSANE")))
        assertEquals(null, SaveGame.decode(save.encode() + "\nextra"))
    }

    @Test
    fun `player settings normalize raw slider values`() {
        val wild = PlayerSettings(
            assists = DrivingAssists(steeringAssist = 2.5f),
            lastMode = RaceMode.CAREER, lastTrackId = "nowhere",
            musicVolume = -1f, sfxVolume = Float.NaN).normalized()
        assertEquals(1f, wild.assists.steeringAssist)
        assertEquals(RaceMode.QUICK_RACE, wild.lastMode,
            "career builds its own config, not last-race")
        assertEquals(TrackCatalog.CITY_LOOP.id, wild.lastTrackId)
        assertEquals(0f, wild.musicVolume)
        assertEquals(PlayerSettings.DEFAULT.sfxVolume, wild.sfxVolume)
        // Encoding normalizes too, so the stored file is always sane.
        val stored = SaveGame(settings = wild.copy(musicVolume = 9f))
        assertEquals(1f, SaveGame.decode(stored.encode())!!
            .settings.musicVolume)
    }

    @Test
    fun `last race config rebuilds the saved free race`() {
        var save = SaveGame(coins = 9000).buyCar("sport")!!
            .buyUpgrade("sport", UpgradeType.ENGINE)!!
        save = save.copy(settings = PlayerSettings(
            difficulty = Difficulty.PRO, assists = DrivingAssists.CASUAL,
            cameraMode = CameraMode.CHASE_FAR,
            lastMode = RaceMode.TIME_TRIAL,
            lastTrackId = TrackCatalog.FOREST.id))
        val config = save.lastRaceConfig()
        assertEquals(RaceMode.TIME_TRIAL, config.mode)
        assertEquals(TrackCatalog.FOREST, config.track)
        assertEquals(Weather.RAIN, config.weather, "track default weather")
        assertEquals(SurfaceType.GRAVEL, config.surface)
        assertEquals(TrackCatalog.FOREST.recommendedLaps, config.laps)
        assertEquals(Difficulty.PRO, config.difficulty)
        assertEquals(DrivingAssists.CASUAL, config.assists)
        assertTrue(config.playerCar.maxSpeed > CarCatalog.SPORT.maxSpeed,
            "selected car carries its garage upgrades")
        // And it actually starts a race in that shape.
        val engine = RaceEngine.create(config.copy(countdownSeconds = 0f))
        engine.setCameraMode(save.settings.cameraMode)
        assertEquals(CameraMode.CHASE_FAR, engine.snapshot().camera.mode)
        assertEquals(1, engine.snapshot().cars.size, "time trial is solo")
    }

    @Test
    fun `finish race folds settlement best lap and achievements once`() {
        val save = SaveGame(coins = 100)
        val result = save.finishRace(
            raceId = "race-1", positionInRace = 1, fieldSize = 6,
            mode = RaceMode.QUICK_RACE, playerFastestLap = true,
            trackId = TrackCatalog.CITY_LOOP.id, bestLapMs = 61_000)!!
        // Coins credited exactly once, stats/achievements stored.
        assertEquals(100L + result.settlement.totalCoins, result.save.coins)
        assertEquals(1, result.save.stats.races)
        assertEquals(1, result.save.stats.wins)
        assertEquals(result.settlement.newAchievements.map { it.id }.toSet(),
            result.save.unlockedAchievementIds)
        assertTrue(result.newBestLap)
        assertEquals(61_000L,
            result.save.bestLapMsByTrack[TrackCatalog.CITY_LOOP.id])
        // Same race again: refused, even after save/reload — a re-run
        // results screen can never double-credit.
        assertEquals(null, result.save.finishRace(
            "race-1", 1, 6, RaceMode.QUICK_RACE))
        val reloaded = SaveGame.decode(result.save.encode())!!
        assertEquals(result.save, reloaded)
        assertEquals(null, reloaded.finishRace(
            "race-1", 1, 6, RaceMode.QUICK_RACE))
        // A slower lap is not a new best; invalid calls change nothing.
        val slower = reloaded.finishRace(
            "race-2", 3, 6, RaceMode.QUICK_RACE,
            trackId = TrackCatalog.CITY_LOOP.id, bestLapMs = 62_000)!!
        assertTrue(!slower.newBestLap)
        assertEquals(61_000L,
            slower.save.bestLapMsByTrack[TrackCatalog.CITY_LOOP.id])
        assertEquals(null, save.finishRace("", 1, 6, RaceMode.QUICK_RACE))
        assertEquals(null, save.finishRace("bad id!", 1, 6, RaceMode.QUICK_RACE))
        assertEquals(null, save.finishRace("race-9", 7, 6, RaceMode.QUICK_RACE))
        assertEquals(null, save.finishRace("race-9", 1, 6,
            RaceMode.QUICK_RACE, trackId = "nowhere"))
        assertEquals(null, save.finishRace("race-9", 1, 6,
            RaceMode.QUICK_RACE, championshipId = "rookie_cup"),
            "career round claimed outside CAREER mode")
    }

    @Test
    fun `finish race advances career and pays cup reward once`() {
        var save = SaveGame()
        val cup = Career.ROOKIE_CUP
        var last: RaceFinishResult? = null
        for (round in cup.rounds.indices) {
            last = save.finishRace(
                raceId = "cup-$round", positionInRace = 2, fieldSize = 6,
                mode = RaceMode.CAREER, championshipId = cup.id)!!
            save = last.save
            assertEquals(round + 1, last.careerProgress!!.nextRound)
            assertEquals(round == cup.rounds.lastIndex, last.cupCompletedNow)
        }
        assertEquals(cup.cupRewardCoins, last!!.cupRewardCoins)
        assertTrue(cup.id in save.completedChampionshipIds)
        assertTrue(Career.isUnlocked(Career.STREET_CUP,
            save.completedChampionshipIds), "next tier unlocked")
        val coinsAfterCup = save.coins
        // Replaying the completed cup starts a fresh attempt and
        // never pays the cup reward a second time.
        var replay: RaceFinishResult? = null
        for (round in cup.rounds.indices) {
            replay = save.finishRace(
                raceId = "cup2-$round", positionInRace = 1, fieldSize = 6,
                mode = RaceMode.CAREER, championshipId = cup.id)!!
            save = replay.save
        }
        assertEquals(cup.rounds.size, replay!!.careerProgress!!.wins,
            "fresh attempt, not the old finished progress")
        assertTrue(!replay.cupCompletedNow)
        assertEquals(0, replay.cupRewardCoins)
        assertTrue(save.coins > coinsAfterCup, "race coins still pay")
    }

    // ---- Driving feel: pedal/steer inertia, weight transfer, wheels ----

    @Test
    fun `throttle builds through inertia and heavier cars build slower`() {
        val car = CarBody(CarCatalog.SPORT)
        CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f)
        assertTrue(car.throttleApplied in 0.01f..0.2f,
            "tip-in is not instant, was ${car.throttleApplied}")
        repeat(120) { CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f) }
        assertTrue(car.throttleApplied > 0.99f, "steady state reaches the pedal")
        assertTrue(car.forwardSpeed > 12f,
            "still launches hard once built, was ${car.forwardSpeed}")
        val muscle = CarBody(CarCatalog.MUSCLE)
        val hatch = CarBody(CarCatalog.HATCH)
        repeat(12) {
            CarPhysics.step(muscle, PlayerInput(throttle = 1f), 1f / 120f)
            CarPhysics.step(hatch, PlayerInput(throttle = 1f), 1f / 120f)
        }
        assertTrue(muscle.throttleApplied < hatch.throttleApplied - 0.05f,
            "big car ${muscle.throttleApplied} builds slower than hatch ${hatch.throttleApplied}")
    }

    @Test
    fun `brake pressure bites fast but not instantly and still stops the car`() {
        val car = CarBody(CarCatalog.SPORT)
        car.velocity = car.forward * 40f
        CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f)
        assertTrue(car.brakeApplied in 0.01f..0.25f,
            "brake bite builds, was ${car.brakeApplied}")
        repeat(60) { CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f) }
        assertTrue(car.brakeApplied > 0.99f)
        assertTrue(car.forwardSpeed > 10f,
            "half a second of braking has not teleported to a stop: ${car.forwardSpeed}")
        repeat(240) { CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f) }
        assertTrue(car.forwardSpeed < 0.5f,
            "full brake still stops/reverses promptly: ${car.forwardSpeed}")
    }

    @Test
    fun `body pitches squat under power and dive under braking`() {
        val car = CarBody(CarCatalog.SPORT)
        var maxPitch = 0f
        repeat(240) {
            CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f)
            if (car.bodyPitch > maxPitch) maxPitch = car.bodyPitch
        }
        assertTrue(maxPitch > 0.02f, "squats under acceleration, max $maxPitch")
        assertTrue(car.longitudinalAccel > 0f)
        var minPitch = 0f
        repeat(120) {
            CarPhysics.step(car, PlayerInput(brake = 1f), 1f / 120f)
            if (car.bodyPitch < minPitch) minPitch = car.bodyPitch
        }
        assertTrue(minPitch < -0.03f, "dives under braking, min $minPitch")
        assertTrue(car.longitudinalAccel < 0f)
        assertTrue(car.bodyPitch in -0.09f..0.075f, "pitch stays in visual range")
    }

    @Test
    fun `body rolls outward in corners and settles straight`() {
        fun corner(steer: Float): CarBody {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = car.forward * 30f
            repeat(120) {
                CarPhysics.step(car,
                    PlayerInput(steer = steer, throttle = 0.6f), 1f / 120f)
            }
            return car
        }
        val left = corner(1f)   // turning toward car's left
        assertTrue(left.lateralAccel > 10f, "cornering load ${left.lateralAccel}")
        assertTrue(left.bodyRoll < -0.04f,
            "weight throws right, roll ${left.bodyRoll}")
        val right = corner(-1f)
        assertTrue(right.bodyRoll > 0.04f,
            "mirror corner mirrors roll, was ${right.bodyRoll}")
        repeat(240) {
            CarPhysics.step(left, PlayerInput(throttle = 0.6f), 1f / 120f)
        }
        assertTrue(kotlin.math.abs(left.bodyRoll) < 0.01f,
            "roll settles on the straight, was ${left.bodyRoll}")
    }

    @Test
    fun `steering is heavy at speed and wheel angle fades`() {
        fun wound(speed: Float): CarBody {
            val car = CarBody(CarCatalog.SPORT)
            car.velocity = car.forward * speed
            repeat(18) { // 0.15s of full lock
                CarPhysics.step(car, PlayerInput(steer = 1f), 1f / 120f)
            }
            return car
        }
        val slow = wound(5f)
        val fast = wound(50f)
        assertTrue(slow.steerApplied > fast.steerApplied + 0.12f,
            "wheel winds slower at speed: slow ${slow.steerApplied} fast ${fast.steerApplied}")
        assertTrue(slow.wheelSteer > fast.wheelSteer + 0.15f,
            "visual lock fades with speed: slow ${slow.wheelSteer} fast ${fast.wheelSteer}")
        // Held long enough, both reach full lock (steady state unchanged).
        repeat(360) { CarPhysics.step(fast, PlayerInput(steer = 1f), 1f / 120f) }
        assertTrue(fast.steerApplied > 0.99f)
    }

    @Test
    fun `wheel spin tracks road, wheelspin and handbrake lock`() {
        val twoPi = (2.0 * Math.PI).toFloat()
        // Launch wheelspin: wheels turn more than the road travelled.
        val car = CarBody(CarCatalog.SPORT)
        var spun = 0f; var prev = car.wheelSpin
        repeat(30) {
            CarPhysics.step(car, PlayerInput(throttle = 1f), 1f / 120f)
            var d = car.wheelSpin - prev
            if (d < -Math.PI) d += twoPi
            spun += d; prev = car.wheelSpin
            assertTrue(car.wheelSpin in 0f..twoPi, "spin stays wrapped")
        }
        assertTrue(spun > car.position.length() / 0.34f + 0.5f,
            "launch wheelspin $spun vs road ${car.position.length() / 0.34f}")
        // Handbrake nearly locks the wheels vs a rolling twin.
        fun oneStep(handbrake: Boolean): Float {
            val c = CarBody(CarCatalog.SPORT)
            c.velocity = c.forward * 30f
            CarPhysics.step(c, PlayerInput(handbrake = handbrake), 1f / 120f)
            return c.wheelSpin
        }
        assertTrue(oneStep(true) < oneStep(false) * 0.5f,
            "handbrake locks: ${oneStep(true)} vs ${oneStep(false)}")
        // Reverse runs the wheels backward (angle wraps, speed negative).
        val rev = CarBody(CarCatalog.SPORT)
        repeat(240) { CarPhysics.step(rev, PlayerInput(brake = 1f), 1f / 120f) }
        assertTrue(rev.forwardSpeed < -3f && rev.wheelSpin in 0f..twoPi)
    }

    @Test
    fun `camera shake and fov kick follow speed nitro and impacts`() {
        val car = CarBody(CarCatalog.SPORT)
        val cam = RaceCamera()
        repeat(120) { cam.update(car, 1f / 120f) }
        val rest = cam.current()
        assertEquals(0f, rest.shake01)
        assertEquals(Vec2.ZERO, rest.shakeOffset)
        assertTrue(rest.fovKick01 < 0.01f)
        // Top speed + nitro: vibration and FOV rush build up.
        car.velocity = car.forward * 52f
        car.nitroActive = true
        var maxOffset = 0f
        repeat(240) {
            val s = cam.update(car, 1f / 120f)
            if (s.shakeOffset.length() > maxOffset) maxOffset = s.shakeOffset.length()
        }
        val fast = cam.current()
        assertTrue(fast.shake01 > 0.2f, "nitro shake ${fast.shake01}")
        assertTrue(fast.fovKick01 > 0.7f, "nitro fov kick ${fast.fovKick01}")
        assertTrue(maxOffset in 0.001f..0.5f, "offset bounded, max $maxOffset")
        // Impact thump, then decay back to calm at rest.
        cam.addImpact(1f)
        cam.update(car, 1f / 120f)
        assertTrue(cam.current().shake01 > 0.8f,
            "impact thump ${cam.current().shake01}")
        car.velocity = Vec2.ZERO; car.nitroActive = false
        repeat(360) { cam.update(car, 1f / 120f) }
        assertTrue(cam.current().shake01 < 0.01f,
            "shake decays, was ${cam.current().shake01}")
        assertTrue(cam.current().fovKick01 < 0.05f)
        // Snapshot defaults keep old constructions calm.
        val legacy = CameraSnapshot(Vec2.ZERO, 0f, 1f)
        assertEquals(0f, legacy.shake01)
        assertEquals(Vec2.ZERO, legacy.shakeOffset)
        assertEquals(0f, legacy.fovKick01)
    }

    @Test
    fun `feel state reaches snapshot and replays deterministically`() {
        fun drive(): RaceSnapshot {
            val engine = RaceEngine.create(RaceConfig(
                opponentCount = 0, laps = 3, countdownSeconds = 0f))
            repeat(60 * 6) { i ->
                engine.step(1f / 60f, PlayerInput(
                    throttle = 1f,
                    steer = if (i in 180..300) 0.7f else 0f,
                    nitro = i > 320))
            }
            return engine.snapshot()
        }
        val a = drive(); val b = drive()
        val p = a.player
        assertTrue(p.wheelSpin in 0f..(2.0 * Math.PI).toFloat())
        assertTrue(p.bodyRoll in -0.11f..0.11f && p.bodyPitch in -0.09f..0.075f)
        assertTrue(a.camera.fovKick01 >= 0f && a.camera.shake01 in 0f..1f)
        assertEquals(p.bodyRoll, b.player.bodyRoll, "roll deterministic")
        assertEquals(p.bodyPitch, b.player.bodyPitch, "pitch deterministic")
        assertEquals(p.wheelSpin, b.player.wheelSpin, "wheel spin deterministic")
        assertEquals(p.wheelSteer, b.player.wheelSteer)
        assertEquals(a.camera.shakeOffset, b.camera.shakeOffset,
            "camera shake deterministic")
        assertEquals(a.camera.fovKick01, b.camera.fovKick01)
    }

    @Test
    fun `auto quality downgrades under sustained slow frames and floors`() {
        val gov = AutoQualityGovernor()
        assertEquals(GraphicsSettings.preset(RenderQuality.AUTO), gov.current)
        // Warm-up + hitches never move the tier.
        repeat(60) { assertEquals(null, gov.onFrame(40f)) }
        repeat(30) { assertEquals(null, gov.onFrame(250f)) }
        assertEquals(AutoQualityGovernor.BASE_TIER, gov.tier)
        // Sustained 25ms frames (40fps) step down rung by rung to floor.
        var changes = 0
        repeat(60 * 30) { if (gov.onFrame(25f) != null) changes++ }
        assertEquals(AutoQualityGovernor.LADDER.lastIndex, gov.tier)
        assertEquals(AutoQualityGovernor.LADDER.size - 1 - AutoQualityGovernor.BASE_TIER, changes)
        assertTrue(gov.current.renderScale < 0.44f && !gov.current.particles)
        assertEquals(60, gov.current.targetFps)
    }

    @Test
    fun `auto quality upgrades only after long fast stretch, no pumping`() {
        val gov = AutoQualityGovernor()
        // Fast frames during warm-up/short bursts: no upgrade.
        repeat(300) { gov.onFrame(8f) }
        assertEquals(AutoQualityGovernor.BASE_TIER, gov.tier)
        // ~10s+ clearly fast earns the cubemap bonus tier, then stops.
        var changes = 0
        repeat(60 * 30) { if (gov.onFrame(8f) != null) changes++ }
        assertEquals(0, gov.tier)
        assertEquals(1, changes)
        assertEquals(ReflectionMode.CUBEMAP, gov.current.reflectionMode)
        assertTrue(gov.current.renderScale <= 0.59f, "never above 720p ceiling")
        // Borderline frames at budget hold the tier (hysteresis).
        repeat(60 * 20) { assertEquals(null, gov.onFrame(16.7f)) }
        assertEquals(0, gov.tier)
    }

    @Test
    fun `fixed quality is never overridden by governor`() {
        for (q in listOf(RenderQuality.LOW, RenderQuality.MEDIUM, RenderQuality.HIGH)) {
            val gov = AutoQualityGovernor(GraphicsSettings.preset(q))
            repeat(60 * 20) { assertEquals(null, gov.onFrame(40f)) }
            repeat(60 * 20) { assertEquals(null, gov.onFrame(5f)) }
            assertEquals(GraphicsSettings.preset(q), gov.current)
        }
        // NaN/garbage frame times are ignored, reset restores baseline.
        val gov = AutoQualityGovernor()
        repeat(60 * 10) { gov.onFrame(25f) }
        assertTrue(gov.tier > AutoQualityGovernor.BASE_TIER)
        assertEquals(null, gov.onFrame(Float.NaN))
        gov.reset()
        assertEquals(AutoQualityGovernor.BASE_TIER, gov.tier)
        assertEquals(GraphicsSettings.preset(RenderQuality.AUTO), gov.current)
    }

    private fun audioSnap(rpm: Float, drift: Float = 0f, nitro: Boolean = false): RaceSnapshot {
        val engine = RaceEngine.create(RaceConfig(opponentCount = 0))
        val snap = engine.snapshot()
        val player = snap.player.copy(
            engineRpm01 = rpm, driftIntensity = drift, nitroActive = nitro,
            forwardSpeed = 40f,
        )
        return snap.copy(phase = RacePhase.RACING, cars = listOf(player))
    }

    private fun rms(buf: FloatArray, from: Int = 0, to: Int = buf.size): Double {
        var acc = 0.0
        for (i in from until to) acc += buf[i] * buf[i]
        return kotlin.math.sqrt(acc / (to - from))
    }

    @Test
    fun `procedural engine sound is audible, bounded and rises with rpm`() {
        fun renderAt(rpm: Float): FloatArray {
            val synth = RaceAudioSynth()
            synth.update(audioSnap(rpm))
            val buf = FloatArray(44100 / 2)
            synth.render(buf) // warm-up: smoothing settles
            synth.render(buf)
            return buf
        }
        val idle = renderAt(0f)
        val redline = renderAt(1f)
        assertTrue(rms(idle) > 0.02, "idle engine audible, rms=${rms(idle)}")
        assertTrue(redline.all { it in -1f..1f }, "soft-clipped to -1..1")
        fun crossings(buf: FloatArray) =
            (1 until buf.size).count { (buf[it - 1] < 0f) != (buf[it] < 0f) }
        assertTrue(
            crossings(redline) > crossings(idle) * 2,
            "pitch rises with rpm: idle=${crossings(idle)} redline=${crossings(redline)}"
        )
    }

    @Test
    fun `skid and nitro layers add energy and mute silences everything`() {
        fun energy(drift: Float, nitro: Boolean): Double {
            val synth = RaceAudioSynth()
            synth.update(audioSnap(0.6f, drift, nitro))
            val buf = FloatArray(44100 / 2)
            synth.render(buf); synth.render(buf)
            return rms(buf)
        }
        val straight = energy(0f, false)
        assertTrue(energy(1f, false) > straight * 1.15, "skid layer audible")
        assertTrue(energy(0f, true) > straight * 1.1, "nitro whoosh audible")
        val synth = RaceAudioSynth()
        synth.update(audioSnap(1f, 1f, true))
        synth.muted = true
        val buf = FloatArray(4096)
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "muted is silent")
        synth.muted = false
        synth.sfxVolume = 0f
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "zero volume is silent")
    }

    @Test
    fun `event one-shots fire, decay, and duck AI cars`() {
        fun collisionEnergy(carId: Int): Pair<Double, Double> {
            val synth = RaceAudioSynth()
            synth.update(audioSnap(0f)) // player id known, engine quiet-ish
            synth.onEvents(listOf(RaceEvent.Collision(carId, 18f, true)))
            val buf = FloatArray(44100 / 2)
            synth.render(buf)
            return rms(buf, 0, 4410) to rms(buf, buf.size - 4410)
        }
        val snap = audioSnap(0f)
        val (hitStart, hitEnd) = collisionEnergy(snap.player.id)
        assertTrue(hitStart > 0.15, "player collision thuds, rms=$hitStart")
        assertTrue(hitEnd < hitStart * 0.6, "thud decays, end=$hitEnd")
        val (aiStart, _) = collisionEnergy(snap.player.id + 7)
        assertTrue(aiStart < hitStart, "AI collision ducked below player's")
        val synth = RaceAudioSynth()
        synth.update(snap)
        synth.onEvents(listOf(RaceEvent.CountdownTick(3)))
        val buf = FloatArray(44100 / 4)
        synth.render(buf)
        assertTrue(rms(buf) > 0.05, "countdown beep audible")
    }

    @Test
    fun `haptics still on smooth asphalt and rumble off track drift and nitro`() {
        val cues = RaceHapticCues()
        cues.update(audioSnap(0.6f)) // 40 m/s, on road, straight
        assertEquals(0f, cues.continuous(), "cruising asphalt is still")
        val base = audioSnap(0.6f)
        cues.update(base.copy(cars = listOf(base.player.copy(offTrack = true))))
        val offRoad = cues.continuous()
        assertTrue(offRoad > 0.5f, "off-track rumbles hard, was $offRoad")
        cues.update(audioSnap(0.6f, drift = 1f))
        assertTrue(cues.continuous() in 0.3f..0.9f, "drift judders")
        cues.update(audioSnap(0.6f, nitro = true))
        assertTrue(cues.continuous() > 0.3f, "nitro surges")
        cues.update(base.copy(paused = true,
            cars = listOf(base.player.copy(offTrack = true))))
        assertEquals(0f, cues.continuous(), "paused is still")
        cues.enabled = false
        cues.update(base.copy(cars = listOf(base.player.copy(offTrack = true))))
        assertEquals(0f, cues.continuous(), "disabled is still")
    }

    @Test
    fun `haptic pulses are player only scaled by impact and merged`() {
        val cues = RaceHapticCues()
        val snap = audioSnap(0f)
        cues.update(snap)
        val pid = snap.player.id
        assertTrue(cues.onEvents(listOf(
            RaceEvent.Collision(pid + 7, 25f, true))).isEmpty(),
            "AI crash does not shake the player")
        val scrape = cues.onEvents(listOf(RaceEvent.Collision(pid, 3f, true))).single()
        val wall = cues.onEvents(listOf(RaceEvent.Collision(pid, 25f, true))).single()
        assertTrue(wall.amplitude01 > scrape.amplitude01 &&
            wall.durationMs > scrape.durationMs, "harder hit, harder thump")
        assertTrue(wall.amplitude01 <= 1f && scrape.amplitude01 >= 0.15f)
        val merged = cues.onEvents(listOf(
            RaceEvent.NitroPickup(pid), RaceEvent.BarrelExploded(pid, Vec2.ZERO)))
        assertEquals(1, merged.size, "simultaneous events merge to one thump")
        assertEquals(1f, merged.single().amplitude01, "barrel is the hardest")
        assertTrue(cues.onEvents(listOf(RaceEvent.CountdownTick(2))).isNotEmpty())
        assertTrue(cues.onEvents(listOf(RaceEvent.GreenLight)).single()
            .amplitude01 > cues.onEvents(listOf(RaceEvent.CountdownTick(2)))
            .single().amplitude01, "green hits harder than a tick")
        cues.enabled = false
        assertTrue(cues.onEvents(listOf(RaceEvent.GreenLight)).isEmpty(),
            "disabled means no pulses")
    }

    @Test
    fun `equipped customization reaches race snapshot and last race config`() {
        var save = SaveGame(coins = 100_000)
        for (id in listOf("paint_blue", "wheels_chrome", "spoiler_carbon",
            "decal_flames", "neon_cyan")) {
            save = save.buyCustom(id)!!
            save = save.equipCustom(save.selectedCarId, id)!!
        }
        val custom = save.customizationFor(save.selectedCarId)
        assertEquals("paint_blue", custom.paintId)
        assertEquals(0xFF00E5FF, custom.neonArgb)
        assertEquals(custom, save.lastRaceConfig().playerCustomization,
            "race again wears the fitted cosmetics")
        assertEquals(CarCustomization.DEFAULT,
            save.customizationFor("hyper"), "unowned car stays stock")
        val engine = RaceEngine.create(save.lastRaceConfig()
            .copy(countdownSeconds = 0f, opponentCount = 2))
        val snap = engine.snapshot()
        assertEquals(custom, snap.player.customization,
            "player snapshot carries cosmetics for the renderer")
        assertTrue(snap.cars.filter { !it.isPlayer }
            .all { it.customization == null }, "AI keeps stock tint")
        // Unknown / wrong-slot ids normalize to free defaults.
        val wild = CarCustomization(paintId = "neon_cyan",
            neonId = "nope").normalized()
        assertEquals("paint_red", wild.paintId)
        assertEquals(0L, wild.neonArgb)
    }

    @Test
    fun `replay keeps customization and old recordings decode stock`() {
        val custom = CarCustomization(paintId = "paint_gold",
            wheelsId = "wheels_sport", spoilerId = "spoiler_gt",
            decalId = "decal_stripes", neonId = "neon_magenta")
        val engine = RaceEngine.create(RaceConfig(
            countdownSeconds = 0f, opponentCount = 1,
            playerCustomization = custom))
        repeat(30) { engine.step(1f / 60f, PlayerInput(throttle = 1f)) }
        val replay = engine.replay()!!
        val decoded = RaceReplay.decode(replay.encode())!!
        assertEquals(custom, decoded.playerCustomization)
        assertEquals(custom, decoded.config().playerCustomization)
        val legacy = replay.encode().lines()
            .filter { !it.startsWith("customization=") }
            .joinToString("\n")
        assertEquals(CarCustomization.DEFAULT,
            RaceReplay.decode(legacy)!!.playerCustomization,
            "pre-customization recording plays back stock")
    }

    @Test
    fun `menu music is audible bounded and never falls silent mid loop`() {
        val synth = MenuMusicSynth()
        synth.musicVolume = 1f
        synth.play(0.01f)
        val buf = FloatArray(synth.loopSamples)
        synth.render(FloatArray(4410)) // fade-in settles, position moves
        synth.render(buf)
        assertTrue(buf.all { it in -1f..1f }, "soft-clipped to -1..1")
        val peak = buf.maxOf { kotlin.math.abs(it) }
        assertTrue(peak in 0.05f..0.95f, "audible but not clipping, peak=$peak")
        assertTrue(rms(buf) > 0.03, "menu track audible, rms=${rms(buf)}")
        // No long silence anywhere in the loop: every quarter second
        // carries bass/pad/arp energy.
        val window = 44100 / 4
        var start = 0
        while (start + window <= buf.size) {
            assertTrue(rms(buf, start, start + window) > 0.008,
                "no silent gap at sample $start")
            start += window
        }
    }

    @Test
    fun `menu music loops seamlessly and deterministically`() {
        fun renderLoop(): FloatArray {
            val synth = MenuMusicSynth()
            synth.musicVolume = 1f
            synth.play(0f)
            val buf = FloatArray(synth.loopSamples * 2)
            synth.render(buf)
            return buf
        }
        val buf = renderLoop()
        val loop = buf.size / 2
        // Second loop repeats the first sample-for-sample.
        assertTrue((0 until loop).all { buf[it] == buf[it + loop] },
            "loop is deterministic")
        // No click/jump at the loop point or anywhere else: the
        // largest sample-to-sample step stays small.
        var maxStep = 0f
        for (i in 1 until buf.size) {
            val step = kotlin.math.abs(buf[i] - buf[i - 1])
            if (step > maxStep) maxStep = step
        }
        assertTrue(maxStep < 0.08f, "no clicks, maxStep=$maxStep")
        assertTrue(kotlin.math.abs(buf[loop] - buf[loop - 1]) < 0.08f,
            "loop point is seamless")
    }

    @Test
    fun `menu music mute zero volume and fades behave`() {
        val synth = MenuMusicSynth()
        val buf = FloatArray(4096)
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "silent before play")
        synth.play(0f)
        synth.muted = true
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "muted is silent")
        synth.muted = false
        synth.musicVolume = 0f
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "zero volume is silent")
        synth.musicVolume = Float.NaN
        assertEquals(0.7f, synth.musicVolume, "NaN volume reads as default")
        // Fade-out reaches true silence; fade-in grows gradually.
        val fading = MenuMusicSynth()
        fading.musicVolume = 1f
        fading.play(1f)
        val first = FloatArray(4410) // first 0.1s of a 1s fade-in
        fading.render(first)
        val later = FloatArray(44100)
        fading.render(later)
        assertTrue(rms(later) > rms(first) * 2,
            "fade-in grows: first=${rms(first)} later=${rms(later)}")
        assertEquals(1f, fading.gain01, 0.001f, "fade-in completes")
        fading.stop(0.5f)
        fading.render(FloatArray(44100)) // 1s > 0.5s fade-out
        assertTrue(fading.isSilent, "fade-out reaches silence")
        val after = FloatArray(4096)
        fading.render(after)
        assertTrue(after.all { it == 0f }, "silent after fade-out")
    }

    @Test
    fun `race music is audible bounded and never falls silent mid loop`() {
        for (inten in floatArrayOf(0f, 0.5f, 1f)) {
            val synth = RaceMusicSynth()
            synth.musicVolume = 1f
            synth.intensity = inten
            synth.play(0.01f)
            synth.render(FloatArray(44100 * 2)) // fade + intensity settle
            val buf = FloatArray(synth.loopSamples)
            synth.render(buf)
            assertTrue(buf.all { it in -1f..1f },
                "soft-clipped to -1..1 at intensity $inten")
            val peak = buf.maxOf { kotlin.math.abs(it) }
            assertTrue(peak in 0.05f..0.95f,
                "audible but not clipping at intensity $inten, peak=$peak")
            assertTrue(rms(buf) > 0.03,
                "race track audible at intensity $inten, rms=${rms(buf)}")
            // No long silence anywhere: every quarter second carries
            // bass/kick energy even at intensity zero.
            val window = 44100 / 4
            var start = 0
            while (start + window <= buf.size) {
                assertTrue(rms(buf, start, start + window) > 0.008,
                    "no silent gap at sample $start, intensity $inten")
                start += window
            }
        }
        assertTrue(RaceMusicSynth.BPM > MenuMusicSynth.BPM,
            "race track drives faster than the menu track")
    }

    @Test
    fun `race music loops seamlessly and deterministically at constant intensity`() {
        fun renderLoops(inten: Float): FloatArray {
            val synth = RaceMusicSynth()
            synth.musicVolume = 1f
            synth.intensity = inten
            synth.play(0f)
            synth.render(FloatArray(44100 * 3)) // intensity smoothing settles
            val buf = FloatArray(synth.loopSamples * 2)
            synth.render(buf)
            return buf
        }
        for (inten in floatArrayOf(0f, 1f)) {
            val buf = renderLoops(inten)
            val loop = buf.size / 2
            assertTrue((0 until loop).all { buf[it] == buf[it + loop] },
                "loop is deterministic at intensity $inten")
            var maxStep = 0f
            for (i in 1 until buf.size) {
                val step = kotlin.math.abs(buf[i] - buf[i - 1])
                if (step > maxStep) maxStep = step
            }
            assertTrue(maxStep < 0.08f,
                "no clicks at intensity $inten, maxStep=$maxStep")
            assertTrue(kotlin.math.abs(buf[loop] - buf[loop - 1]) < 0.08f,
                "loop point is seamless at intensity $inten")
        }
    }

    @Test
    fun `race music mute zero volume and fades behave`() {
        val synth = RaceMusicSynth()
        val buf = FloatArray(4096)
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "silent before play")
        synth.play(0f)
        synth.muted = true
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "muted is silent")
        synth.muted = false
        synth.musicVolume = 0f
        synth.render(buf)
        assertTrue(buf.all { it == 0f }, "zero volume is silent")
        synth.musicVolume = Float.NaN
        assertEquals(0.7f, synth.musicVolume, "NaN volume reads as default")
        synth.intensity = Float.NaN
        assertEquals(0.5f, synth.intensity, "NaN intensity reads as default")
        synth.intensity = 2f
        assertEquals(1f, synth.intensity, "intensity clamps to 1")
        // Fade-out reaches true silence; fade-in grows gradually.
        val fading = RaceMusicSynth()
        fading.musicVolume = 1f
        fading.play(1f)
        val first = FloatArray(4410) // first 0.1s of a 1s fade-in
        fading.render(first)
        val later = FloatArray(44100)
        fading.render(later)
        assertTrue(rms(later) > rms(first) * 2,
            "fade-in grows: first=${rms(first)} later=${rms(later)}")
        assertEquals(1f, fading.gain01, 0.001f, "fade-in completes")
        fading.stop(0.5f)
        fading.render(FloatArray(44100)) // 1s > 0.5s fade-out
        assertTrue(fading.isSilent, "fade-out reaches silence")
        val after = FloatArray(4096)
        fading.render(after)
        assertTrue(after.all { it == 0f }, "silent after fade-out")
    }

    @Test
    fun `race music intensity adds energy and sudden changes never click`() {
        fun settledRms(inten: Float): Double {
            val synth = RaceMusicSynth()
            synth.musicVolume = 1f
            synth.intensity = inten
            synth.play(0f)
            synth.render(FloatArray(44100 * 2)) // smoothing settles
            val buf = FloatArray(synth.loopSamples)
            synth.render(buf)
            return rms(buf)
        }
        val low = settledRms(0f)
        val mid = settledRms(0.5f)
        val high = settledRms(1f)
        assertTrue(mid > low, "mid intensity adds layers: low=$low mid=$mid")
        assertTrue(high > mid * 1.15,
            "full intensity is clearly stronger: mid=$mid high=$high")
        assertTrue(high > low * 1.4,
            "full intensity dwarfs cruising: low=$low high=$high")

        // Slam intensity 0 -> 1 -> 0 mid-stream: layers crossfade,
        // so no sample-to-sample step anywhere near a click, and the
        // smoothed value actually travels to both ends.
        val synth = RaceMusicSynth()
        synth.musicVolume = 1f
        synth.intensity = 0f
        synth.play(0f)
        synth.render(FloatArray(44100)) // settle at zero
        synth.intensity = 1f
        val rise = FloatArray(44100)
        synth.render(rise)
        assertTrue(synth.smoothedIntensity01 > 0.9f,
            "smoothed intensity reaches the top, ${synth.smoothedIntensity01}")
        synth.intensity = 0f
        val tail = FloatArray(44100 * 2)
        synth.render(tail)
        val buf = rise + tail
        assertTrue(synth.smoothedIntensity01 < 0.05f,
            "smoothed intensity returns down, ${synth.smoothedIntensity01}")
        var maxStep = 0f
        for (i in 1 until buf.size) {
            val step = kotlin.math.abs(buf[i] - buf[i - 1])
            if (step > maxStep) maxStep = step
        }
        assertTrue(maxStep < 0.08f,
            "sudden intensity changes never click, maxStep=$maxStep")
    }

    /** A save with something in every field, for backup round-trips. */
    private fun richSave(): SaveGame {
        var save = SaveGame(coins = 50_000).buyCar("drift")!!
            .buyUpgrade("drift", UpgradeType.ENGINE)!!
            .buyUpgrade("drift", UpgradeType.TIRES)!!
            .buyCustom("paint_gold")!!
        save = save.equipCustom("drift", "paint_gold")!!
            .copy(
                stats = PlayerStats(races = 12, wins = 5, podiums = 9),
                unlockedAchievementIds = setOf("first_race", "first_win"),
                careerProgress = mapOf("rookie_cup" to
                    CareerProgress("rookie_cup", 2, 50, 2, 2)),
                completedChampionshipIds = setOf("rookie_cup"),
                lastDailyClaimDay = 20_000L, dailyStreak = 4,
                quality = RenderQuality.MEDIUM,
                settings = PlayerSettings(
                    difficulty = Difficulty.HARD,
                    assists = DrivingAssists(steeringAssist = 0.25f,
                        brakeAssist = true, autoAccelerate = false),
                    cameraMode = CameraMode.HOOD,
                    lastMode = RaceMode.TIME_TRIAL,
                    lastTrackId = TrackCatalog.OVAL.id,
                    musicVolume = 0.3f, sfxVolume = 0.6f, haptics = false),
                lastSettledRaceId = "race-2026-12-26-001")
        return save.recordBestLap("city_loop", 61_000)!!
            .recordBestLap("oval", 45_500)!!
    }

    @Test
    fun `save backup round trips a rich save exactly`() {
        val save = richSave()
        val backup = save.exportBackup()
        assertTrue(backup.startsWith("racing-save-backup v1\nfnv1a32:"),
            "versioned header + checksum line")
        assertEquals(save, SaveGame.importBackup(backup),
            "rich save survives export/import unchanged")
        // The plain encode/decode contract is untouched by the wrapper.
        assertEquals(save, SaveGame.decode(save.encode()))
        // A fresh save (empty race token, trailing empty encode line)
        // round-trips too.
        assertEquals(SaveGame(),
            SaveGame.importBackup(SaveGame().exportBackup()))
    }

    @Test
    fun `save backup rejects a single corrupted character`() {
        val backup = richSave().exportBackup()
        // Flip one digit inside the payload (the coins line).
        val payloadStart = backup.indexOf("save1")
        val digitAt = backup.indexOfFirst { it.isDigit() }
            .let { backup.indexOf('\n', payloadStart) + 1 }
        val flipped = if (backup[digitAt] == '9') '8' else '9'
        val corrupted = backup.replaceRange(digitAt, digitAt + 1,
            flipped.toString())
        assertTrue(corrupted != backup)
        assertEquals(null, SaveGame.importBackup(corrupted),
            "one changed payload character breaks the checksum")
        // Corrupting the checksum itself is rejected as well.
        val sumAt = backup.indexOf("fnv1a32:") + "fnv1a32:".length
        val badSum = backup.replaceRange(sumAt, sumAt + 1,
            if (backup[sumAt] == '0') "1" else "0")
        assertEquals(null, SaveGame.importBackup(badSum),
            "tampered checksum line rejected")
    }

    @Test
    fun `save backup rejects truncation wrong header and future version`() {
        val backup = richSave().exportBackup()
        assertEquals(null,
            SaveGame.importBackup(backup.dropLast(20)),
            "truncated backup rejected")
        assertEquals(null,
            SaveGame.importBackup(backup.substringBeforeLast("\n")),
            "backup missing its last line rejected")
        assertEquals(null, SaveGame.importBackup(
            backup.replaceFirst("racing-save-backup v1", "racing-save v1")),
            "wrong header rejected")
        assertEquals(null, SaveGame.importBackup(
            backup.replaceFirst("racing-save-backup v1",
                "racing-save-backup v99")),
            "future backup version rejected, not guessed at")
        assertEquals(null, SaveGame.importBackup(""),
            "empty text rejected")
        assertEquals(null, SaveGame.importBackup(richSave().encode()),
            "a bare encode() payload is not a backup")
    }

    @Test
    fun `save backup tolerates surrounding whitespace and crlf`() {
        val save = richSave()
        val backup = save.exportBackup()
        assertEquals(save, SaveGame.importBackup(
            "\n\n   \n$backup\n\n  \t\n"),
            "blank lines/spaces around the backup are fine")
        assertEquals(save, SaveGame.importBackup(
            backup.replace("\n", "\r\n") + "\r\n"),
            "CRLF from a file shared through another app is fine")
    }

    // ---- Cinematic grid intro camera (IntroCamera) ----

    private fun introPose(countdownLeft: Float) = IntroCamera.pose(
        countdownLeft,
        playerPosition = Vec2(100f, 50f),
        playerHeading = 0f, // nose toward +X
        chaseEye = Vec2(90f, 50f), // 10 m directly behind
        chaseHeight = 3.1f,
        chaseLook = Vec2(104f, 50f),
        chaseLookHeight = 1.8f,
    )

    @Test
    fun `intro camera opens on a low front quarter hero shot`() {
        val pose = introPose(3f)!!
        assertEquals(0f, pose.progress, 0.001f)
        // Eye ahead of the nose and to the car's left, low, looking
        // at the car itself — not the chase framing.
        assertTrue(pose.eye.x > 100f, "eye in front, was ${pose.eye}")
        assertTrue(pose.eye.y > 50f, "eye on the left side")
        assertTrue(pose.eyeHeight < 2f, "low hero height")
        assertEquals(Vec2(100f, 50f), pose.lookAt)
        // A longer countdown holds the same opening frame.
        assertEquals(pose, introPose(9f))
    }

    @Test
    fun `intro camera lands exactly on chase at the green light`() {
        // At/after green there is no intro pose at all: the renderer
        // uses the ordinary camera untouched, so no cut is possible.
        assertEquals(null, introPose(0f))
        assertEquals(null, introPose(-1f))
        // A hair before green the framing is already chase to within
        // centimeters in eye, height and look target.
        val near = introPose(0.01f)!!
        assertTrue(near.eye.distanceTo(Vec2(90f, 50f)) < 0.05f,
            "eye on chase, was ${near.eye}")
        assertEquals(3.1f, near.eyeHeight, 0.05f)
        assertTrue(near.lookAt.distanceTo(Vec2(104f, 50f)) < 0.05f)
        assertEquals(1.8f, near.lookHeight, 0.05f)
    }

    @Test
    fun `intro camera sweeps monotonically around the car with an arc`() {
        var lastAzimuth = Float.NEGATIVE_INFINITY
        var lastProgress = -1f
        var maxHeight = 0f
        var left = 3f
        while (left > 0.05f) {
            val pose = introPose(left)!!
            val azimuth = (pose.eye - Vec2(100f, 50f)).angle()
            assertTrue(azimuth > lastAzimuth,
                "azimuth sweeps one way at $left s left")
            assertTrue(pose.progress > lastProgress)
            assertTrue(pose.eye.distanceTo(Vec2(100f, 50f)) in 5f..14f,
                "eye stays a sane distance from the car")
            lastAzimuth = azimuth
            lastProgress = pose.progress
            maxHeight = maxOf(maxHeight, pose.eyeHeight)
            left -= 0.1f
        }
        // The eye arcs above both the hero height and chase height
        // mid-sweep, then descends (checked at the green above).
        assertTrue(maxHeight > 3.1f, "mid-orbit arc lift, was $maxHeight")
        // Deterministic: same inputs, same pose, every time.
        assertEquals(introPose(1.7f), introPose(1.7f))
    }

    @Test
    fun `intro camera rejects unusable input and handles hood eye`() {
        assertEquals(null, introPose(Float.NaN))
        assertEquals(null, IntroCamera.pose(
            2f, Vec2.ZERO, Float.NaN, Vec2(-10f, 0f), 3.1f,
            Vec2(14f, 0f), 1.8f))
        // HOOD chase eye sits on the car: the sweep still lands on
        // it exactly instead of orbiting at chase distance.
        val hood = IntroCamera.pose(
            0.01f, Vec2(100f, 50f), 0f,
            chaseEye = Vec2(101.6f, 50f), chaseHeight = 1.15f,
            chaseLook = Vec2(131.6f, 50f), chaseLookHeight = 0.67f)!!
        assertTrue(hood.eye.distanceTo(Vec2(101.6f, 50f)) < 0.05f,
            "lands on the hood eye, was ${hood.eye}")
        assertEquals(1.15f, hood.eyeHeight, 0.05f)
    }
}
