package com.abdo.racing.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.core.Fmt
import com.abdo.racing.app.core.GameState
import com.abdo.racing.app.core.Language
import com.abdo.racing.app.core.Route
import com.abdo.racing.app.core.SpeedUnit
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.comp.*
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type
import com.abdo.racing.engine.GraphicsSettings
import com.abdo.racing.engine.RenderQuality

@Composable
fun SettingsScreen(game: GameState) {
    val s = LocalStrings.current
    var confirmReset by remember { mutableStateOf(false) }
    val g = game.settings.graphics

    ScreenBackground {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            ScreenHeader(
                title = s.settingsTitle,
                onBack = { game.go(Route.Menu) },
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                trailing = { Pill(Fmt.coins(game.profile.coins), Palette.Gold) },
            )
            Spacer(Modifier.height(18.dp))

            SectionTitle(s.sectionGeneral)
            Spacer(Modifier.height(8.dp))
            AppCard(Modifier.fillMaxWidth()) {
                SettingRow(s.languageLabel, null, {
                    Segmented(
                        options = listOf(s.arabic, s.english),
                        selectedIndex = if (game.settings.language == Language.AR) 0 else 1,
                        onSelect = { i ->
                            game.updateSettings { it.copy(language = if (i == 0) Language.AR else Language.EN) }
                        },
                    )
                })
                Divider()
                SettingRow(s.speedUnit, null, {
                    Segmented(
                        options = listOf(s.unitKph, s.unitMph),
                        selectedIndex = if (game.settings.speedUnit == SpeedUnit.KPH) 0 else 1,
                        onSelect = { i ->
                            game.updateSettings { it.copy(speedUnit = if (i == 0) SpeedUnit.KPH else SpeedUnit.MPH) }
                        },
                    )
                })
                Divider()
                SettingRow(s.haptics, s.hapticsDesc, {
                    Toggle(game.settings.haptics) { v ->
                        game.updateSettings { it.copy(haptics = v) }
                    }
                })
                Divider()
                SettingRow(s.reducedMotion, s.reducedMotionDesc, {
                    Toggle(game.settings.reducedMotion) { v ->
                        game.updateSettings { it.copy(reducedMotion = v) }
                    }
                })
            }

            Spacer(Modifier.height(18.dp))
            SectionTitle(s.sectionGraphics)
            Spacer(Modifier.height(8.dp))
            AppCard(Modifier.fillMaxWidth()) {
                Text(s.quality, style = Type.bodyStrong, color = Palette.Text)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QualityChip(s.qualityAuto, g.quality == RenderQuality.AUTO) {
                        game.updateSettings { it.copy(graphics = GraphicsSettings.preset(RenderQuality.AUTO)) }
                    }
                    QualityChip(s.qualityLow, g.quality == RenderQuality.LOW) {
                        game.updateSettings { it.copy(graphics = GraphicsSettings.preset(RenderQuality.LOW)) }
                    }
                    QualityChip(s.qualityMedium, g.quality == RenderQuality.MEDIUM) {
                        game.updateSettings { it.copy(graphics = GraphicsSettings.preset(RenderQuality.MEDIUM)) }
                    }
                    QualityChip(s.qualityHigh, g.quality == RenderQuality.HIGH) {
                        game.updateSettings { it.copy(graphics = GraphicsSettings.preset(RenderQuality.HIGH)) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(qualityHint(g.quality, s.qualityAutoDesc, s.qualityLowDesc, s.qualityMediumDesc, s.qualityHighDesc), style = Type.caption, color = Palette.TextFaint)
                Spacer(Modifier.height(10.dp))
                Divider()
                SettingRow(s.particles, s.particlesDesc, {
                    Toggle(g.particles) { v -> game.updateSettings { it.copy(graphics = it.graphics.copy(particles = v)) } }
                })
                Divider()
                SettingRow(s.postFx, s.postFxDesc, {
                    Toggle(g.postEffects) { v -> game.updateSettings { it.copy(graphics = it.graphics.copy(postEffects = v)) } }
                })
            }

            Spacer(Modifier.height(18.dp))
            SectionTitle(s.sectionAudio)
            Spacer(Modifier.height(8.dp))
            AppCard(Modifier.fillMaxWidth()) {
                SettingRow(s.muteAll, s.muteAllDesc, {
                    Toggle(game.settings.muted) { v ->
                        game.updateSettings { it.copy(muted = v) }
                    }
                })
                Divider()
                VolumeRow(
                    label = s.masterVolume,
                    value = game.settings.masterVolume,
                    enabled = !game.settings.muted,
                    onChange = { v -> game.updateSettings { it.copy(masterVolume = v) } },
                )
                Divider()
                VolumeRow(
                    label = s.effectsVolume,
                    value = game.settings.effectsVolume,
                    enabled = !game.settings.muted,
                    onChange = { v -> game.updateSettings { it.copy(effectsVolume = v) } },
                )
            }

            // Debug builds only: the frame counter is how the renderer's real
            // cost gets measured on hardware. Compiled out of a release build,
            // so it can never be a player-facing setting that does nothing.
            if (com.abdo.racing.app.core.isDebuggable(androidx.compose.ui.platform.LocalContext.current)) {
                Spacer(Modifier.height(18.dp))
                SectionTitle(s.framesLabel)
                Spacer(Modifier.height(8.dp))
                AppCard(Modifier.fillMaxWidth()) {
                    SettingRow(s.framesLabel, s.framesDesc, {
                        Switch(
                            checked = game.showFrameStats,
                            onCheckedChange = { game.showFrameStats = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Palette.Accent,
                                checkedTrackColor = Palette.Accent.copy(alpha = 0.4f),
                            ),
                        )
                    })
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionTitle(s.sectionAbout)
            Spacer(Modifier.height(8.dp))
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${s.appName} · ${s.version} 0.1.0", style = Type.bodyStrong, color = Palette.Text)
                        Spacer(Modifier.height(2.dp))
                        Text(s.offlineNote, style = Type.caption, color = Palette.TextFaint)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Divider()
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { confirmReset = true }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.resetProgress, style = Type.bodyStrong, color = Palette.Danger)
                        Text(s.resetProgressDesc, style = Type.caption, color = Palette.TextFaint)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(s.resetConfirmTitle, style = Type.headline, color = Palette.Text) },
            text = { Text(s.resetConfirmBody, style = Type.body, color = Palette.TextDim) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    game.resetProgress()
                }) { Text(s.confirm, color = Palette.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(s.cancel, color = Palette.TextDim) }
            },
            containerColor = Palette.SurfaceHi,
        )
    }
}

private fun qualityHint(q: RenderQuality, auto: String, low: String, medium: String, high: String): String =
    when (q) {
        RenderQuality.AUTO -> auto
        RenderQuality.LOW -> low
        RenderQuality.MEDIUM -> medium
        RenderQuality.HIGH -> high
    }

@Composable
private fun VolumeRow(
    label: String,
    value: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.bodyStrong, color = if (enabled) Palette.Text else Palette.TextFaint)
            Spacer(Modifier.weight(1f))
            Text("${(value * 100).toInt()}%", style = Type.number, color = if (enabled) Palette.Accent else Palette.TextFaint)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = Palette.Accent,
                activeTrackColor = Palette.Accent,
                inactiveTrackColor = Palette.SurfaceHi,
                disabledThumbColor = Palette.TextFaint,
                disabledActiveTrackColor = Palette.Stroke,
                disabledInactiveTrackColor = Palette.SurfaceHi,
            ),
        )
    }
}

@Composable
private fun QualityChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Chip(text = label, selected = selected, onClick = onClick)
}

@Composable
private fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Palette.OnAccent,
            checkedTrackColor = Palette.Accent,
            uncheckedThumbColor = Palette.TextFaint,
            uncheckedTrackColor = Palette.SurfaceHi,
            uncheckedBorderColor = Palette.Stroke,
        ),
    )
}

@Composable
private fun Segmented(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.SurfaceHi)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { i, label ->
            val active = i == selectedIndex
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) Palette.Accent else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    label,
                    style = Type.caption,
                    color = if (active) Palette.OnAccent else Palette.TextDim,
                )
            }
        }
    }
}
