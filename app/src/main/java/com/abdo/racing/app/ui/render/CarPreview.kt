package com.abdo.racing.app.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import com.abdo.racing.app.data.CarMeta
import com.abdo.racing.app.data.CarSilhouette
import com.abdo.racing.engine.CarSpec
import com.abdo.racing.engine.GraphicsSettings
import com.abdo.racing.engine.RenderQuality
import kotlin.math.min

/** Which way the renderer is asked to look at a car. */
enum class PreviewAngle { FRONT_THREE_QUARTER, SIDE, REAR_THREE_QUARTER }

/**
 * THE PERMANENT SEAM for the car display.
 *
 * The UI hands over a car (the engine's own [CarSpec], already upgraded), its
 * paint metadata, a camera angle and the quality tier, and gets a composable
 * that fills the space it is given. Today [ComposeCarPreview] draws it; when
 * the render/ module lands it provides its own implementation and not one line
 * above this interface changes.
 */
interface CarPreviewRenderer {
    @Composable
    fun Preview(
        car: CarSpec,
        meta: CarMeta,
        angle: PreviewAngle,
        quality: GraphicsSettings,
        modifier: Modifier,
    )
}

val LocalCarPreview = staticCompositionLocalOf<CarPreviewRenderer> { ComposeCarPreview }

/**
 * Stand-in implementation: a lit side profile drawn with Compose paths.
 *
 * Everything is laid out in a fixed 1000x420 virtual space and scaled to fit,
 * so proportions hold whether the box is a small garage chip or a tall hero
 * card. A handful of fills and two strokes, no blur and no layers, because this
 * runs on a two-core GPU.
 */
object ComposeCarPreview : CarPreviewRenderer {

    private const val VW = 1000f
    private const val VH = 420f

    @Composable
    override fun Preview(
        car: CarSpec,
        meta: CarMeta,
        angle: PreviewAngle,
        quality: GraphicsSettings,
        modifier: Modifier,
    ) {
        Canvas(modifier) {
            val k = min(size.width / VW, size.height / VH)
            if (k <= 0f) return@Canvas
            val ox = (size.width - VW * k) / 2f
            val oy = (size.height - VH * k) / 2f
            val mirror = angle == PreviewAngle.REAR_THREE_QUARTER
            val detail = quality.quality != RenderQuality.LOW

            translate(ox, oy) {
                scale(k, k, pivot = Offset.Zero) {
                    drawCar(meta, mirror, detail)
                }
            }
        }
    }

    private fun DrawScope.drawCar(meta: CarMeta, mirror: Boolean, detail: Boolean) {
        val paint = Color(meta.paint)
        val paintDark = Color(meta.paintDark)
        val accent = Color(meta.accent)
        val shape = Profile.of(meta.silhouette)

        fun x(v: Float) = if (mirror) VW - v else v
        fun lx(v: Float, w: Float) = if (mirror) VW - v - w else v

        // Contact shadow on the ground.
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent),
                center = Offset(VW / 2f, 352f),
                radius = 430f,
            ),
            topLeft = Offset(70f, 322f),
            size = Size(860f, 74f),
        )

        // Wheels: tyre, rim, hub. Drawn first so the body covers their tops.
        listOf(252f, 758f).forEach { wx ->
            val c = Offset(x(wx), 330f)
            drawCircle(Color(0xFF08090B), 66f, c)
            drawCircle(Color(0xFF14181E), 52f, c)
            drawCircle(Color(0xFF2B313B), 36f, c)
            drawCircle(Color(0xFF454D5B), 13f, c)
            if (detail) {
                drawArc(
                    color = Color.White.copy(alpha = 0.10f),
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(c.x - 36f, c.y - 36f),
                    size = Size(72f, 72f),
                    style = Stroke(width = 4f),
                )
            }
        }

        val body = Path().apply {
            moveTo(x(58f), 336f)
            lineTo(x(38f), 302f)
            lineTo(x(52f), shape.noseY)
            lineTo(x(298f), shape.hoodY)
            lineTo(x(352f), shape.hoodY - 6f)
            lineTo(x(432f), shape.roofY)
            lineTo(x(596f), shape.roofY - 8f)
            lineTo(x(716f), shape.deckY)
            lineTo(x(898f), shape.deckY + 18f)
            lineTo(x(950f), shape.deckY + 44f)
            lineTo(x(956f), 312f)
            lineTo(x(936f), 336f)
            close()
        }

        // Lower body in the darker paint, then the lit upper body over it.
        drawPath(body, paintDark)
        val upper = Path().apply {
            moveTo(x(52f), shape.noseY)
            lineTo(x(298f), shape.hoodY)
            lineTo(x(352f), shape.hoodY - 6f)
            lineTo(x(432f), shape.roofY)
            lineTo(x(596f), shape.roofY - 8f)
            lineTo(x(716f), shape.deckY)
            lineTo(x(898f), shape.deckY + 18f)
            lineTo(x(950f), shape.deckY + 44f)
            lineTo(x(950f), 300f)
            lineTo(x(60f), 300f)
            close()
        }
        drawPath(
            path = upper,
            brush = Brush.verticalGradient(
                colors = listOf(paint, paint, paintDark.copy(alpha = 0.55f)),
                startY = shape.roofY - 10f,
                endY = 320f,
            ),
        )

        // Glasshouse: one dark shape with a pillar through it.
        val glass = Path().apply {
            moveTo(x(366f), shape.hoodY - 12f)
            lineTo(x(440f), shape.roofY + 4f)
            lineTo(x(590f), shape.roofY - 2f)
            lineTo(x(704f), shape.deckY - 6f)
            lineTo(x(380f), shape.hoodY + 2f)
            close()
        }
        drawPath(glass, Color(0xFF0B1219).copy(alpha = 0.95f))
        drawLine(
            color = Color(0xFF2C3644),
            start = Offset(x(500f), shape.roofY),
            end = Offset(x(492f), shape.hoodY + 6f),
            strokeWidth = 7f,
        )
        if (detail) {
            drawLine(
                color = Color.White.copy(alpha = 0.22f),
                start = Offset(x(392f), shape.hoodY - 4f),
                end = Offset(x(452f), shape.roofY + 12f),
                strokeWidth = 5f,
            )
        }

        // Accent belt line, headlight, tail light.
        drawLine(
            color = accent.copy(alpha = 0.9f),
            start = Offset(x(96f), shape.hoodY + 16f),
            end = Offset(x(898f), shape.deckY + 24f),
            strokeWidth = 5f,
        )
        drawRoundRect(
            color = accent,
            topLeft = Offset(lx(52f, 44f), shape.noseY + 4f),
            size = Size(44f, 16f),
            cornerRadius = CornerRadius(8f),
        )
        drawRoundRect(
            color = Color(0xFFFF3B30).copy(alpha = 0.9f),
            topLeft = Offset(lx(920f, 34f), shape.deckY + 40f),
            size = Size(34f, 14f),
            cornerRadius = CornerRadius(7f),
        )

        // Door shut line and mirror.
        drawLine(
            color = Color.Black.copy(alpha = 0.22f),
            start = Offset(x(560f), shape.deckY + 10f),
            end = Offset(x(556f), 306f),
            strokeWidth = 3f,
        )
        drawRoundRect(
            color = paintDark,
            topLeft = Offset(lx(410f, 26f), shape.hoodY - 18f),
            size = Size(26f, 12f),
            cornerRadius = CornerRadius(6f),
        )

        if (detail) {
            drawPath(body, Color.White.copy(alpha = 0.20f), style = Stroke(width = 3f))
            drawLine(
                color = Color.White.copy(alpha = 0.12f),
                start = Offset(x(300f), shape.hoodY + 2f),
                end = Offset(x(700f), shape.roofY + 26f),
                strokeWidth = 10f,
            )
        }
    }

    private class Profile(
        val noseY: Float,
        val hoodY: Float,
        val roofY: Float,
        val deckY: Float,
    ) {
        companion object {
            fun of(kind: CarSilhouette): Profile = when (kind) {
                CarSilhouette.HATCH -> Profile(246f, 232f, 150f, 224f)
                CarSilhouette.COUPE -> Profile(252f, 236f, 168f, 228f)
                CarSilhouette.MUSCLE -> Profile(248f, 230f, 172f, 226f)
                CarSilhouette.SUPERCAR -> Profile(258f, 240f, 196f, 240f)
            }
        }
    }
}
