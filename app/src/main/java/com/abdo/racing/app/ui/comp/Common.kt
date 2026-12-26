package com.abdo.racing.app.ui.comp

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdo.racing.app.audio.LocalUiSound
import com.abdo.racing.app.data.TrackMood
import com.abdo.racing.app.ui.theme.Dimens
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type

/**
 * The backdrop every screen sits on. One vertical gradient plus one very faint
 * diagonal streak pattern drawn in a single Canvas pass — no blur, no stacked
 * translucent layers, because this has to stay cheap on a two-core GPU.
 */
@Composable
fun ScreenBackground(
    mood: TrackMood = TrackMood.NIGHT,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val (top, bottom, glow) = when (mood) {
        TrackMood.NIGHT -> Triple(Color(0xFF0A0F18), Palette.BgDeep, Color(0xFF12233A))
        TrackMood.SUNSET -> Triple(Color(0xFF1A0F14), Palette.BgDeep, Color(0xFF3A1A16))
        TrackMood.DAY -> Triple(Color(0xFF0B1016), Palette.BgDeep, Color(0xFF14202A))
    }
    Box(
        modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(top, bottom))),
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            // A soft light pool at the top: a radial gradient is a single cheap
            // fill, unlike a blur.
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.06f),
                    radius = size.width * 1.05f,
                ),
            )
            drawStreaks()
        }
        content()
    }
}

private fun DrawScope.drawStreaks() {
    val step = size.height / 26f
    var y = 0f
    while (y < size.height) {
        drawLine(
            color = Color.White.copy(alpha = 0.012f),
            start = Offset(0f, y),
            end = Offset(size.width, y + step * 3f),
            strokeWidth = 1.5f,
        )
        y += step
    }
}

/** Press feedback: a tiny scale, no ripple, no elevation change. */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource, pressed: Boolean = true): Modifier {
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && pressed) 0.975f else 1f,
        animationSpec = tween(90),
        label = "press",
    )
    return this.scale(scale)
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: ImageVector? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val sound = LocalUiSound.current
    val shape = RoundedCornerShape(16.dp)
    val fill = if (enabled) {
        Brush.horizontalGradient(listOf(Palette.Accent, Color(0xFF9BE01F)))
    } else {
        Brush.horizontalGradient(listOf(Palette.SurfaceHi, Palette.SurfaceHi))
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(Dimens.buttonHeight)
            .pressScale(interaction)
            .clip(shape)
            .background(fill)
            .then(
                if (enabled) Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), shape)
                else Modifier.border(1.dp, Palette.Stroke, shape)
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = { sound(); onClick() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                Icon(leading, null, tint = if (enabled) Palette.OnAccent else Palette.TextFaint, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text,
                style = Type.button,
                color = if (enabled) Palette.OnAccent else Palette.TextFaint,
            )
        }
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val sound = LocalUiSound.current
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressScale(interaction)
            .clip(shape)
            .background(Palette.Surface)
            .border(1.dp, Palette.Stroke, shape)
            .clickable(interaction, null) { sound(); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                Icon(leading, null, tint = Palette.TextDim, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = Type.button, color = Palette.Text)
        }
    }
}

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    color: Color = Palette.Surface,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(Dimens.cardRadius))
            .background(color)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(Dimens.cardRadius))
            .padding(padding),
        content = content,
    )
}

@Composable
fun StatBar(
    label: String,
    valueLabel: String,
    fraction: Float,
    accent: Color = Palette.Accent,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.caption, color = Palette.TextDim)
            Spacer(Modifier.weight(1f))
            Text(valueLabel, style = Type.number, color = Palette.Text)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(Palette.SurfaceHi),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.75f), accent))),
            )
        }
    }
}

@Composable
fun Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Accent,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val sound = LocalUiSound.current
    val shape = RoundedCornerShape(Dimens.chipRadius)
    Box(
        modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.16f) else Palette.Surface)
            .border(1.dp, if (selected) accent.copy(alpha = 0.65f) else Palette.Stroke, shape)
            .clickable(enabled = enabled) { if (enabled) sound(); onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    icon,
                    null,
                    tint = if (selected) accent else Palette.TextFaint,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text,
                style = Type.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = if (selected) accent else Palette.TextDim,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun Pill(text: String, color: Color = Palette.Gold, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = Type.number, color = color)
    }
}

@Composable
fun ProgressLine(fraction: Float, color: Color = Palette.Accent, height: Dp = 6.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(Palette.SurfaceHi),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(height)
                .clip(CircleShape)
                .background(color),
        )
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Type.label, color = Palette.TextFaint, modifier = modifier)
}

@Composable
fun ScreenHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    backIcon: ImageVector? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null && backIcon != null) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Palette.Surface)
                    .border(1.dp, Palette.Stroke, CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(backIcon, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.headline, color = Palette.Text)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = Type.caption, color = Palette.TextDim)
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Palette.Stroke))
}

@Composable
fun SettingRow(
    title: String,
    description: String?,
    control: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.bodyStrong, color = Palette.Text)
            if (description != null) {
                Spacer(Modifier.height(2.dp))
                Text(description, style = Type.caption, color = Palette.TextFaint)
            }
        }
        Spacer(Modifier.width(12.dp))
        control()
    }
}
