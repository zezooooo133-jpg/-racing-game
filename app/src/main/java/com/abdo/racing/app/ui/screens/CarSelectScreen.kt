package com.abdo.racing.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.data.CarMeta
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.CarTuning
import com.abdo.racing.app.data.Stat
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.render.LocalCarPreview
import com.abdo.racing.app.ui.render.PreviewAngle
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type

@Composable
fun CarSelectScreen(game: GameState) {
    val s = LocalStrings.current
    val cars = CarMetaCatalog.all
    val startIndex = cars.indexOfFirst { it.specId == game.save.garage.selectedCarId }.coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = startIndex) { cars.size }
    val current = cars[pagerState.currentPage]

    ScreenBackground() {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            ScreenHeader(
                title = s.carsTitle,
                subtitle = s.carsSubtitle,
                onBack = { game.go(Route.Menu) },
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                trailing = { Pill(Fmt.coins(game.profile.coins), Palette.Gold) },
            )
            HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { index ->
                CarPage(game, cars[index])
            }
            PagerDots(count = cars.size, index = pagerState.currentPage)
            Spacer(Modifier.height(12.dp))
            CarCta(game, current)
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun CarPage(game: GameState, car: CarMeta) {
    val s = LocalStrings.current
    val preview = LocalCarPreview.current
    val tuned = game.tunedSpec(car.specId)

    // Landscape: the picture gets one half and the facts get the other. Stacked,
    // the card ran past the bottom edge and the stat bars were cut in half.
    Row(Modifier.fillMaxSize().padding(top = 8.dp)) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF191E27), Color(0xFF0A0D12))))
                .border(1.dp, Palette.Stroke, RoundedCornerShape(22.dp)),
        ) {
            preview.Preview(
                car = tuned,
                meta = car,
                angle = PreviewAngle.FRONT_THREE_QUARTER,
                quality = game.settings.graphics,
                modifier = Modifier.fillMaxSize(),
            )
            Pill(
                text = "${s.rating} ${Fmt.int(CarTuning.rating(tuned))}",
                color = Palette.Accent,
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            )
            if (!game.isOwned(car.specId)) {
                Pill(
                    text = if (game.isLevelUnlocked(car.specId)) Fmt.coins(car.price)
                    else "${s.needsLevel} ${Fmt.int(car.unlockLevel)}",
                    color = if (game.isLevelUnlocked(car.specId)) Palette.Gold else Palette.TextFaint,
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
        ) {
        AppCard(Modifier.fillMaxWidth()) {
            // The rating sits with the car's name as one line of the car's own
            // numbers: under the bars it read as leftover text, and the badge on
            // the preview only says the score, not the scale.
            Row(verticalAlignment = Alignment.Bottom) {
                Text(car.nameAr, style = Type.headline, color = Palette.Text)
                Spacer(Modifier.width(10.dp))
                Text(
                    "${s.rating} ${Fmt.int(CarTuning.rating(tuned))} / 100",
                    style = Type.caption,
                    color = Palette.TextFaint,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            // Two columns of two: four full-width bars stacked need more height
            // than the panel has in landscape, and the fourth one was clipped.
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                StatBar(
                    s.statSpeed,
                    "${CarTuning.valueLabel(tuned, Stat.SPEED)} ${game.settings.speedUnit.label()}",
                    CarTuning.relativeFraction(tuned, Stat.SPEED),
                    modifier = Modifier.weight(1f),
                )
                StatBar(
                    s.statAccel,
                    CarTuning.valueLabel(tuned, Stat.ACCEL),
                    CarTuning.relativeFraction(tuned, Stat.ACCEL),
                    Palette.Cyan,
                    Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                StatBar(
                    s.statBrake,
                    CarTuning.valueLabel(tuned, Stat.BRAKE),
                    CarTuning.relativeFraction(tuned, Stat.BRAKE),
                    Palette.Hot,
                    Modifier.weight(1f),
                )
                StatBar(
                    s.statGrip,
                    CarTuning.valueLabel(tuned, Stat.GRIP),
                    CarTuning.relativeFraction(tuned, Stat.GRIP),
                    Palette.Gold,
                    Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val upgrades = game.upgradesFor(car.specId)
                Text(
                    if (game.isOwned(car.specId)) {
                        if (upgrades.isStock) s.owned else "${s.upgrades}: ${Fmt.int(upgrades.total)}"
                    } else {
                        Fmt.coins(car.price)
                    },
                    style = Type.bodyStrong,
                    color = if (game.isOwned(car.specId)) Palette.Accent else Palette.Gold,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun CarCta(game: GameState, car: CarMeta) {
    val s = LocalStrings.current
    val owned = game.isOwned(car.specId)
    val selected = game.save.garage.selectedCarId == car.specId
    when {
        // Nothing to do here is not a disabled button: a grey slab the width of
        // the screen reads as broken. Say it, in the accent colour, and stop.
        owned && selected -> Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Check, null, tint = Palette.Accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(s.chosen, style = Type.bodyStrong, color = Palette.Accent)
        }
        owned -> PrimaryButton(s.choose, onClick = { game.selectCar(car.specId) })
        !game.isLevelUnlocked(car.specId) -> PrimaryButton(
            "${s.needsLevel} ${Fmt.int(car.unlockLevel)}",
            onClick = {},
            enabled = false,
        )
        game.profile.coins < car.price -> PrimaryButton(s.notEnoughCoins, onClick = {}, enabled = false)
        else -> PrimaryButton(
            "${s.unlockFor} · ${Fmt.coins(car.price)}",
            onClick = { game.buyCar(car.specId) },
        )
    }
}

@Composable
private fun PagerDots(count: Int, index: Int) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .width(if (i == index) 22.dp else 7.dp)
                    .height(7.dp)
                    .clip(CircleShape)
                    .background(if (i == index) Palette.Accent else Palette.StrokeHi),
            )
        }
    }
}
