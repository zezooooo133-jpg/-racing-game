package com.abdo.racing.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type
import com.abdo.racing.engine.Career
import com.abdo.racing.engine.Championship
import com.abdo.racing.engine.SurfaceType
import com.abdo.racing.engine.Weather

/**
 * Career: four cups, each a fixed list of rounds from the engine's own
 * [Career] data. Nothing here invents a rule; the screen reads the cup, the
 * saved [com.abdo.racing.engine.CareerProgress] and asks [GameState] to start
 * the next round. Points, wins and the cup reward are the engine's tables.
 */
@Composable
fun CareerScreen(game: GameState) {
    val s = LocalStrings.current
    ScreenBackground {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            ScreenHeader(
                title = s.careerTitle,
                subtitle = s.careerSubtitle,
                onBack = { game.go(Route.Menu) },
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                trailing = { Pill(Fmt.coins(game.profile.coins), Palette.Gold) },
            )
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Career.ALL.forEach { cup -> CupCard(game, cup) }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun CupCard(game: GameState, cup: Championship) {
    val s = LocalStrings.current
    val progress = game.careerProgress(cup.id)
    val unlocked = game.isChampionshipUnlocked(cup)
    val done = Career.isFinished(cup, progress)
    val canStart = unlocked && !done

    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    cup.displayName,
                    style = Type.cardTitle,
                    color = if (unlocked) Palette.Text else Palette.TextFaint,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "${Fmt.int(cup.rounds.size)} ${s.careerRounds} · ${s.careerPoints} ${Fmt.int(progress.points)}" +
                        if (progress.wins > 0) " · ${Fmt.int(progress.wins)} ★" else "",
                    style = Type.caption,
                    color = Palette.TextDim,
                )
            }
            Pill(
                text = when {
                    done -> s.careerCupDone
                    unlocked -> "${s.careerRound} ${Fmt.int((progress.nextRound + 1).coerceAtMost(cup.rounds.size))}/${Fmt.int(cup.rounds.size)}"
                    else -> s.careerLocked
                },
                color = when {
                    done -> Palette.Gold
                    unlocked -> Palette.Accent
                    else -> Palette.TextFaint
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        ProgressLine(
            fraction = if (done) 1f else progress.nextRound.toFloat() / cup.rounds.size,
            color = if (done) Palette.Gold else Palette.Accent,
        )
        Spacer(Modifier.height(10.dp))
        cup.rounds.forEachIndexed { index, round ->
            val raced = index < progress.nextRound
            val next = canStart && index == progress.nextRound
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(if (next) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                raced -> Palette.Accent
                                next -> Palette.Cyan
                                else -> Palette.Stroke
                            },
                        ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    Progression_trackName(round.trackId),
                    style = if (next) Type.bodyStrong else Type.body,
                    color = when {
                        next -> Palette.Text
                        raced -> Palette.TextDim
                        else -> Palette.TextFaint
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    roundFacts(round.laps, round.weather, round.surface),
                    style = Type.caption,
                    color = Palette.TextFaint,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (cup.cupRewardCoins > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.careerCupReward, style = Type.caption, color = Palette.TextFaint)
                Spacer(Modifier.weight(1f))
                Pill(Fmt.coins(cup.cupRewardCoins), if (done) Palette.TextFaint else Palette.Gold)
            }
            Spacer(Modifier.height(10.dp))
        }
        // Only a cup that can actually be raced gets a button. A finished or
        // locked cup says so in one line, which keeps two cups on screen.
        if (canStart) {
            PrimaryButton(
                text = if (progress.nextRound == 0) s.careerStartRound
                else "${s.careerNextRound} · ${s.careerRound} ${Fmt.int(progress.nextRound + 1)}",
                onClick = { game.startCareerRound(cup.id) },
                leading = Icons.Filled.PlayArrow,
            )
        } else {
            Text(
                if (done) s.careerCupDone else s.careerLocked,
                style = Type.caption,
                color = Palette.TextFaint,
            )
        }
    }
}

/** "3 laps · rain · off-road", with the plain case staying short. */
@Composable
private fun roundFacts(laps: Int, weather: Weather, surface: SurfaceType): String {
    val s = LocalStrings.current
    val parts = mutableListOf("${Fmt.int(laps)} ${s.lapsLabel}")
    if (weather == Weather.RAIN) parts += s.weatherRain
    if (surface != SurfaceType.ASPHALT) parts += s.careerOffroad
    return Fmt.ltr(parts.joinToString(" · "))
}
