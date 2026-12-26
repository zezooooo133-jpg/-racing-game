package com.abdo.racing.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.data.Progression
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type

@Composable
fun ResultScreen(game: GameState) {
    val s = LocalStrings.current
    val r = game.result
    if (r == null) {
        LaunchedEffect(Unit) { game.go(Route.Menu) }
        return
    }

    val placeColor = when (r.position) {
        1 -> Palette.Gold
        2 -> Palette.Silver
        3 -> Palette.Bronze
        else -> Palette.TextDim
    }

    ScreenBackground {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            Text(s.resultTitle, style = Type.title, color = Palette.Text)
            Spacer(Modifier.height(4.dp))
            Text(
                "${if (s.isArabic) r.trackNameAr else r.trackNameEn} · ${if (s.isArabic) r.modeNameAr else r.modeNameEn} · ${if (s.isArabic) r.carNameAr else r.carNameEn}",
                style = Type.caption,
                color = Palette.TextDim,
            )
            Spacer(Modifier.height(12.dp))

            // Two columns, because landscape is wide and the result is two
            // different questions: how did I do (right), and what did it pay
            // (left). One long scroll answered neither without scrolling.
            Row(Modifier.weight(1f)) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                ) {
                    // The placing and the three numbers it was earned with live
                    // in one card: two words in a card of their own left the
                    // biggest block on the screen mostly empty.
                    AppCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    s.place(r.position),
                                    style = Type.hero.copy(fontSize = 44.sp, lineHeight = 52.sp),
                                    color = placeColor,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(s.positionOf(r.position, r.totalRacers), style = Type.body, color = Palette.TextDim)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                if (r.newBestRace) Badge(s.newRecord, Palette.Gold)
                                if (r.newBestLap) {
                                    Spacer(Modifier.height(6.dp))
                                    Badge(s.newBestLap, Palette.Accent)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Divider()
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatTile(s.totalTime, Fmt.ltr(Fmt.time(r.totalMs)), Modifier.weight(1f))
                            StatTile(s.bestLapLabel, Fmt.ltr(Fmt.shortTime(r.bestLapMs)), Modifier.weight(1f))
                            StatTile(s.topSpeedLabel, Fmt.int(r.topSpeedKph), Modifier.weight(1f))
                        }
                    }

                    if (r.lapTimesMs.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        SectionTitle(s.lapTimes)
                        Spacer(Modifier.height(8.dp))
                        AppCard(Modifier.fillMaxWidth()) {
                            r.lapTimesMs.forEachIndexed { i, ms ->
                                if (i > 0) Divider()
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(s.lapNumber(i + 1), style = Type.caption, color = Palette.TextDim)
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        Fmt.ltr(Fmt.time(ms)),
                                        style = Type.number,
                                        color = if (ms == r.bestLapMs) Palette.Accent else Palette.Text,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SectionTitle(s.rewardsTitle)
                    Spacer(Modifier.height(8.dp))
                    AppCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RewardTile("+${Fmt.coins(r.rewards.coins)}", s.coins, Palette.Gold, Modifier.weight(1f))
                            RewardTile("+${Fmt.int(r.rewards.xp)}", s.xp, Palette.Cyan, Modifier.weight(1f))
                        }
                        // Where the coins came from. The engine's settlement separates
                        // placement, drift and achievements, so show the split rather
                        // than one number a player cannot account for.
                        val split = buildList {
                            if (r.placementCoins > 0) add("${s.position} +${Fmt.int(r.placementCoins)}")
                            if (r.driftCoins > 0) add("${s.driftScore} +${Fmt.int(r.driftCoins)}")
                            if (r.achievementCoins > 0) add("${s.achievements} +${Fmt.int(r.achievementCoins)}")
                            if (r.cupCoins > 0) add("${s.careerCupReward} +${Fmt.int(r.cupCoins)}")
                        }
                        if (split.size > 1) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                Fmt.ltr(split.joinToString("  ·  ")),
                                style = Type.caption,
                                color = Palette.TextFaint,
                            )
                        }
                        // A cup completing is the biggest thing a career race can do,
                        // so it is named, not folded into a coin total.
                        if (r.cupCompleted && r.cupNameAr != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "${r.cupNameAr} · ${s.careerCupDone}",
                                style = Type.bodyStrong,
                                color = Palette.Gold,
                            )
                        }
                        if (r.levelAfter > r.levelBefore) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Palette.Accent.copy(alpha = 0.12f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Star, null, tint = Palette.Accent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("${s.levelUp} ${Fmt.int(r.levelAfter)}", style = Type.bodyStrong, color = Palette.Accent)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${s.level} ${Fmt.int(Progression.levelFor(r.xpAfter))}", style = Type.caption, color = Palette.TextDim)
                            Spacer(Modifier.weight(1f))
                            Text(
                                Fmt.ltr("${Fmt.int(Progression.xpIntoLevel(r.xpAfter))} / ${Fmt.int(Progression.xpForLevelSpan(Progression.levelFor(r.xpAfter)))}"),
                                style = Type.label,
                                color = Palette.TextFaint,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        ProgressLine(Progression.levelProgress(r.xpAfter))

                        if (r.unlocks.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Divider()
                            Spacer(Modifier.height(10.dp))
                            Text(s.unlockedTitle, style = Type.label, color = Palette.TextFaint)
                            Spacer(Modifier.height(6.dp))
                            r.unlocks.forEach { u ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Accent))
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (s.isArabic) u.nameAr else u.nameEn, style = Type.body, color = Palette.Text)
                                }
                            }
                        }
                    }

                }
            }

            // The two things a player does next are fixed under both columns,
            // side by side: the way out of a screen is never behind a scroll.
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    s.raceAgain,
                    onClick = { game.startRace() },
                    modifier = Modifier.weight(1f),
                    leading = Icons.Filled.Refresh,
                )
                SecondaryButton(s.backToMenu, onClick = { game.go(Route.Menu) }, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.4f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, style = Type.label, color = color)
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(14.dp))
            .padding(vertical = 8.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = Type.number, color = Palette.Text)
        Spacer(Modifier.height(2.dp))
        Text(label, style = Type.label, color = Palette.TextFaint)
    }
}

@Composable
private fun RewardTile(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = Type.numberAt(24, FontWeight.ExtraBold), color = color)
        Text(label, style = Type.label, color = Palette.TextFaint)
    }
}
