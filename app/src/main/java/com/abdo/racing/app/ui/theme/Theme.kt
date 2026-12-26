package com.abdo.racing.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdo.racing.app.R
import com.abdo.racing.app.core.Language
import com.abdo.racing.app.ui.LocalStrings
import com.abdo.racing.app.ui.Strings

/** Dark, high-contrast racing palette: near-black asphalt, one acid accent,
 *  warm gold for money and hot red for danger. Everything else is grey so the
 *  accent keeps meaning. */
object Palette {
    val Bg = Color(0xFF06070A)
    val BgDeep = Color(0xFF030406)
    val Surface = Color(0xFF10131A)
    val SurfaceHi = Color(0xFF171B24)
    val SurfacePress = Color(0xFF1F242F)
    val Stroke = Color(0xFF262C38)
    val StrokeHi = Color(0xFF39414F)

    val Text = Color(0xFFF4F6FA)
    val TextDim = Color(0xFF9BA4B4)
    val TextFaint = Color(0xFF646D7C)

    val Accent = Color(0xFFC9FF3D)
    val AccentDark = Color(0xFF6FB800)
    val OnAccent = Color(0xFF070A03)

    val Gold = Color(0xFFFFC24B)
    val Hot = Color(0xFFFF4A2B)
    val Cyan = Color(0xFF35DEFF)
    val Danger = Color(0xFFFF3B57)

    val Silver = Color(0xFFC7CEDA)
    val Bronze = Color(0xFFD08A4E)
}

/** Changa carries the racing voice (display, big numbers, wordmark).
 *  Tajawal carries everything you actually read. */
val DisplayFont = FontFamily(
    Font(R.font.changa_extrabold, FontWeight.ExtraBold),
    Font(R.font.changa_bold, FontWeight.Bold),
)

val BodyFont = FontFamily(
    Font(R.font.tajawal_regular, FontWeight.Normal),
    Font(R.font.tajawal_medium, FontWeight.Medium),
    Font(R.font.tajawal_bold, FontWeight.Bold),
    Font(R.font.tajawal_extrabold, FontWeight.ExtraBold),
    Font(R.font.tajawal_black, FontWeight.Black),
)

/** Type scale. Arabic needs more line height than Latin at the same size or
 *  the descenders and dots collide with the next line, so every style below
 *  carries an explicit lineHeight. */
@OptIn(ExperimentalTextApi::class)
object Type {
    private fun style(
        size: Int,
        line: Int,
        weight: FontWeight = FontWeight.Normal,
        display: Boolean = false,
        letterSpacing: Float = 0f,
    ) = TextStyle(
        fontFamily = if (display) DisplayFont else BodyFont,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = line.sp,
        letterSpacing = letterSpacing.sp,
        textDirection = TextDirection.Content,
    )

    val hero = style(48, 58, FontWeight.ExtraBold, display = true)
    val title = style(30, 40, FontWeight.ExtraBold, display = true)
    val headline = style(23, 32, FontWeight.Bold, display = true)
    val cardTitle = style(19, 27, FontWeight.Bold)
    val body = style(15, 24, FontWeight.Normal)
    val bodyStrong = style(15, 24, FontWeight.Bold)
    val caption = style(13, 20, FontWeight.Medium)
    val label = style(12, 18, FontWeight.Bold, letterSpacing = 0.4f)
    /** The one numeric style in the app. Changa's zero is a dot, so it can
     *  never draw a time or a score; every digit the player reads comes from
     *  this token, in Tajawal, in Western digits. Scale it with [numberAt] and
     *  nothing else: there is no second numeric style to opt out to. */
    val number = style(17, 22, FontWeight.Bold, display = false)

    fun numberAt(size: Int, weight: FontWeight = FontWeight.Bold) =
        number.copy(
            fontSize = size.sp,
            lineHeight = (size * 1.26f).toInt().sp,
            fontWeight = weight,
        )

    val button = style(17, 24, FontWeight.Bold)
}

object Dimens {
    val gutter = 20.dp
    val screenPadding = 18.dp
    val cardRadius = 20.dp
    val chipRadius = 12.dp
    val buttonHeight = 58.dp
    val rowHeight = 62.dp
    val gap = 12.dp
    val gapL = 18.dp
    val hairline = 1.dp
}

private val RacingColorScheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Palette.OnAccent,
    secondary = Palette.Cyan,
    onSecondary = Palette.Bg,
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Surface,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHi,
    onSurfaceVariant = Palette.TextDim,
    error = Palette.Danger,
    onError = Palette.Text,
    outline = Palette.Stroke,
)

val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun RacingTheme(
    language: Language = Language.AR,
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val strings = androidx.compose.runtime.remember(language) { Strings(language) }
    val layoutDirection =
        if (language == Language.AR) LayoutDirection.Rtl else LayoutDirection.Ltr

    CompositionLocalProvider(
        LocalStrings provides strings,
        LocalLayoutDirection provides layoutDirection,
        LocalReducedMotion provides reducedMotion,
        androidx.compose.material3.LocalContentColor provides Palette.Text,
        androidx.compose.material3.LocalTextStyle provides Type.body,
    ) {
        MaterialTheme(
            colorScheme = RacingColorScheme,
            typography = Typography(),
            content = content,
        )
    }
}
