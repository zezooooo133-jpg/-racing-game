package com.abdo.racing.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.data.CarMeta
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.CarTuning
import com.abdo.racing.app.data.MAX_UPGRADE_LEVEL
import com.abdo.racing.app.data.Stat
import com.abdo.racing.app.data.UpgradePart
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.render.GarageRenderHost
import com.abdo.racing.app.ui.render.LocalCarPreview
import com.abdo.racing.app.ui.render.PreviewAngle
import com.abdo.racing.app.ui.render.RenderBridge
import com.abdo.racing.app.ui.render.RenderSurfaceSlot
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type

@Composable
fun GarageScreen(game: GameState) {
    val s = LocalStrings.current
    var selectedId by remember { mutableStateOf(game.save.garage.selectedCarId) }
    val owned = game.ownedCars()
    val meta = CarMetaCatalog.of(selectedId)
    val tuned = game.tunedSpec(selectedId)
    val upgrades = game.upgradesFor(selectedId)
    val preview = LocalCarPreview.current

    // The turntable is the renderer's job; the 2D preview is the fallback.
    val renderOwner = remember { Any() }
    val currentId = rememberUpdatedState(selectedId)
    DisposableEffect(renderOwner) {
        if (!RenderBridge.attachAllowed) return@DisposableEffect onDispose { }
        RenderBridge.attachView(renderOwner) { ctx ->
            GarageRenderHost(
                context = ctx,
                spec = { game.tunedSpec(currentId.value) },
                paint = { CarMetaCatalog.of(currentId.value).paint.toInt() },
                graphics = { game.settings.graphics },
            )
        }
        onDispose { RenderBridge.detach(renderOwner) }
    }

    ScreenBackground {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            ScreenHeader(
                title = s.garageTitle,
                subtitle = s.garageSubtitle,
                onBack = { game.go(Route.Menu) },
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                trailing = { Pill(Fmt.coins(game.profile.coins), Palette.Gold) },
            )
            Spacer(Modifier.height(10.dp))

            // Landscape is short and wide: the numbers and the car chooser share
            // one band instead of stacking two rows that leave half the width
            // empty, and the two halves of the job (look at it / spend on it)
            // sit side by side underneath.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    MiniStat(s.statSpeed, CarTuning.valueLabel(tuned, Stat.SPEED), Palette.Accent)
                    MiniStat(s.statAccel, CarTuning.valueLabel(tuned, Stat.ACCEL), Palette.Cyan)
                    MiniStat(s.statBrake, CarTuning.valueLabel(tuned, Stat.BRAKE), Palette.Hot)
                    MiniStat(s.statGrip, CarTuning.valueLabel(tuned, Stat.GRIP), Palette.Gold)
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    owned.forEach { car ->
                        GarageCarChip(
                            car = car,
                            active = car.specId == selectedId,
                            rating = CarTuning.rating(game.tunedSpec(car.specId)),
                            onClick = { selectedId = car.specId },
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(Modifier.weight(1f)) {
                // The car fills its half of the frame, so nothing is clipped by
                // a fixed height that the viewport cannot hold.
                AppCard(Modifier.weight(1f).fillMaxHeight()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF191E27), Color(0xFF0A0D12)))),
                    ) {
                        RenderSurfaceSlot(Modifier.fillMaxSize().padding(bottom = 44.dp)) {
                            preview.Preview(
                                car = tuned,
                                meta = meta,
                                angle = PreviewAngle.FRONT_THREE_QUARTER,
                                quality = game.settings.graphics,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        // The caption sits on its own scrim instead of over the
                        // car's body: a name drawn across a wheel reads as a bug.
                        Box(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(56.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color(0xFF0A0D12)),
                                    ),
                                ),
                        )
                        Pill(
                            text = "${s.rating} ${Fmt.int(CarTuning.rating(tuned))}",
                            color = Palette.Accent,
                            modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        )
                        if (game.save.garage.selectedCarId == selectedId) {
                            Pill(
                                text = s.currentCar,
                                color = Palette.Cyan,
                                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                            )
                        }
                        Column(
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(meta.nameAr, style = Type.headline, color = Palette.Text)
                            Text(meta.taglineAr, style = Type.caption, color = Palette.TextFaint)
                        }
                    }
                    if (game.save.garage.selectedCarId != selectedId) {
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(s.setAsCurrent, onClick = { game.selectCar(selectedId) })
                    }
                }

                Spacer(Modifier.width(12.dp))

                AppCard(Modifier.weight(1f).fillMaxHeight()) {
                    SectionTitle(s.upgrades)
                    Spacer(Modifier.height(4.dp))
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        UpgradeRow(game, selectedId, UpgradePart.ENGINE, s.upgradePartEngine, s.upgradePartEngineDesc, Stat.SPEED, compact = true)
                        Divider()
                        UpgradeRow(game, selectedId, UpgradePart.TURBO, s.upgradePartTurbo, s.upgradePartTurboDesc, Stat.ACCEL, compact = true)
                        Divider()
                        UpgradeRow(game, selectedId, UpgradePart.BRAKES, s.upgradePartBrakes, s.upgradePartBrakesDesc, Stat.BRAKE, compact = true)
                        Divider()
                        UpgradeRow(game, selectedId, UpgradePart.TIRES, s.upgradePartTires, s.upgradePartTiresDesc, Stat.GRIP, compact = true)
                        Divider()
                        UpgradeRow(game, selectedId, UpgradePart.NITRO, s.upgradePartNitro, s.upgradePartNitroDesc, Stat.NITRO, compact = true)
                        Divider()
                        UpgradeRow(game, selectedId, UpgradePart.WEIGHT, s.upgradePartWeight, s.upgradePartWeightDesc, Stat.BRAKE, compact = true)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color) {
    Column {
        Text(label, style = Type.label, color = Palette.TextFaint)
        Spacer(Modifier.height(2.dp))
        Text(value, style = Type.number, color = color)
    }
}

@Composable
private fun GarageCarChip(car: CarMeta, active: Boolean, rating: Int, onClick: () -> Unit) {
    val preview = LocalCarPreview.current

    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .width(132.dp)
            .clip(shape)
            .background(if (active) Palette.SurfaceHi else Palette.Surface)
            .border(1.dp, if (active) Palette.Accent.copy(alpha = 0.6f) else Palette.Stroke, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(52.dp)) {
            preview.Preview(
                car = com.abdo.racing.app.data.CarMetaCatalog.spec(car.specId),
                meta = car,
                angle = PreviewAngle.SIDE,
                quality = com.abdo.racing.engine.GraphicsSettings.preset(com.abdo.racing.engine.RenderQuality.LOW),
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(car.nameAr, style = Type.bodyStrong, color = Palette.Text)
        Text("${Fmt.int(rating)}", style = Type.caption, color = Palette.Accent)
    }
}

@Composable
private fun UpgradeRow(
    game: GameState,
    carId: String,
    part: UpgradePart,
    title: String,
    description: String,
    stat: Stat,
    /** Half-width panel: the description is dropped and the row tightens up,
     *  so three upgrades fit where one did. */
    compact: Boolean = false,
) {
    val s = LocalStrings.current
    val meta = CarMetaCatalog.of(carId)
    val current = game.upgradesFor(carId)
    val level = current.of(part)
    val maxed = level >= MAX_UPGRADE_LEVEL
    val cost = game.upgradeCost(carId, part)
    val affordable = game.canUpgrade(carId, part)

    val nowSpec = CarTuning.apply(CarMetaCatalog.spec(carId), current)
    val nextSpec = CarTuning.apply(CarMetaCatalog.spec(carId), current.with(part, level + 1))

    Row(
        Modifier.fillMaxWidth().padding(vertical = if (compact) 7.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = if (compact) Type.body else Type.bodyStrong, color = Palette.Text)
            if (!compact) Text(description, style = Type.caption, color = Palette.TextFaint)
            Spacer(Modifier.height(if (compact) 3.dp else 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                repeat(MAX_UPGRADE_LEVEL) { i ->
                    Box(
                        Modifier
                            .padding(end = 3.dp)
                            .width(16.dp)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(if (i < level) Palette.Accent else Palette.StrokeHi),
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (maxed) {
                    Text(s.maxed, style = Type.label, color = Palette.Accent)
                } else {
                    // In Arabic the current value belongs on the right and the new
                    // one on the left, so the row reads in the direction of travel.
                    // The new value is also in the accent colour, so the direction
                    // cannot be misread even at a glance.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(CarTuning.valueLabel(nowSpec, stat), style = Type.label, color = Palette.TextFaint)
                        Text("  ←  ", style = Type.label, color = Palette.TextFaint)
                        Text(CarTuning.valueLabel(nextSpec, stat), style = Type.label, color = Palette.Accent)
                    }
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        val shape = RoundedCornerShape(12.dp)
        Row(
            Modifier
                .clip(shape)
                .background(if (maxed) Palette.SurfaceHi else if (affordable) Palette.Accent.copy(alpha = 0.14f) else Palette.SurfaceHi)
                .border(1.dp, if (maxed) Palette.Stroke else if (affordable) Palette.Accent.copy(alpha = 0.5f) else Palette.Stroke, shape)
                .clickable(enabled = !maxed && affordable) {
                    if (!maxed && affordable) game.uiSounds.play()
                    game.buyUpgrade(carId, part)
                }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (maxed) {
                Icon(Icons.Filled.Check, null, tint = Palette.Accent, modifier = Modifier.size(16.dp))
            } else {
                Icon(
                    Icons.Filled.Add,
                    null,
                    tint = if (affordable) Palette.Accent else Palette.TextFaint,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    Fmt.coins(cost),
                    style = Type.number,
                    color = if (affordable) Palette.Accent else Palette.TextFaint,
                )
            }
        }
    }
}
