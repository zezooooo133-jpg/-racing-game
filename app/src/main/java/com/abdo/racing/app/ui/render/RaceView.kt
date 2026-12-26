package com.abdo.racing.app.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import com.abdo.racing.app.data.CarMetaCatalog
import com.abdo.racing.app.data.TrackMood
import com.abdo.racing.engine.GraphicsSettings
import com.abdo.racing.engine.RaceSnapshot
import com.abdo.racing.engine.TrackElementKind
import com.abdo.racing.engine.TrackSpec
import com.abdo.racing.engine.Vec2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * PLACEHOLDER race view: a top-down view drawn in Compose from the engine's own
 * snapshot (real positions, heading, camera and track centerline).
 *
 * It is a stand-in for the 3D renderer, but it is meant to be readable on its
 * own: kerbs mark both edges of the road, the start line is a visible chequer,
 * drifting cars leave tyre marks that fade, and the cars are drawn as cars so
 * you can tell where everyone is. When render/ registers a surface,
 * [RenderSurfaceSlot] swaps this out and nothing around it changes.
 */
@Composable
fun TopDownRaceView(
    snapshotProvider: () -> RaceSnapshot,
    track: TrackSpec,
    mood: TrackMood,
    graphics: GraphicsSettings,
    modifier: Modifier = Modifier,
) {
    val palette = RoadPalette.of(mood)
    // Tyre marks survive across frames, so they need to live outside the draw
    // pass. Capped: old marks fall off the front of the list.
    val marks = remember { ArrayDeque<SkidMark>() }

    Canvas(modifier) {
        val snap = snapshotProvider()
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        val cam = snap.camera
        val rot = -Math.PI.toFloat() / 2f - cam.heading
        val cosR = cos(rot)
        val sinR = sin(rot)
        // Close enough to read the corner ahead, far enough to see traffic.
        val visibleWidthMeters = 56f / cam.zoom.coerceIn(0.6f, 1.4f)
        val scale = size.width / visibleWidthMeters
        val cx = size.width / 2f
        val cy = size.height * 0.60f

        fun toScreen(v: Vec2): Offset {
            val dx = v.x - cam.position.x
            val dy = v.y - cam.position.y
            return Offset(cx + (dx * cosR - dy * sinR) * scale, cy + (dx * sinR + dy * cosR) * scale)
        }

        drawRect(palette.ground)

        val line = snap.trackCenterline
        if (line.size < 3) return@Canvas
        val half = snap.roadHalfWidth

        // Pre-compute the road edges once per frame.
        val left = ArrayList<Offset>(line.size)
        val right = ArrayList<Offset>(line.size)
        val leftWorld = ArrayList<Vec2>(line.size)
        val rightWorld = ArrayList<Vec2>(line.size)
        for (i in line.indices) {
            val a = line[i]
            val b = line[(i + 1) % line.size]
            val tx = b.x - a.x
            val ty = b.y - a.y
            val len = kotlin.math.hypot(tx, ty).coerceAtLeast(1e-4f)
            val nx = -ty / len
            val ny = tx / len
            val l = Vec2(a.x + nx * half, a.y + ny * half)
            val r = Vec2(a.x - nx * half, a.y - ny * half)
            leftWorld += l
            rightWorld += r
            left += toScreen(l)
            right += toScreen(r)
        }

        val road = Path().apply {
            moveTo(left[0].x, left[0].y)
            for (i in 1 until left.size) lineTo(left[i].x, left[i].y)
            for (i in right.indices.reversed()) lineTo(right[i].x, right[i].y)
            close()
        }
        drawPath(road, palette.asphalt)

        // Surface texture: faint transverse grain, clipped to the road so it
        // never spills onto the grass. One clip, ~90 lines.
        clipPath(road) {
            var y = 0f
            while (y < size.height) {
                drawLine(
                    color = Color.White.copy(alpha = 0.022f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.5f,
                )
                y += 26f
            }
        }

        // Kerbs: alternating blocks just outside each edge, so the edge of the
        // road is unmistakable at speed.
        var i = 0
        while (i < line.size) {
            val isRed = (i / 3) % 2 == 0
            val kerbColor = if (isRed) palette.kerbRed else palette.kerbWhite
            drawKerb(leftWorld, left, i, half, kerbColor, scale, toScreen = ::toScreen)
            drawKerb(rightWorld, right, i, half, kerbColor, scale, toScreen = ::toScreen)
            i += 3
        }

        // Centre dashes.
        i = 0
        while (i < line.size) {
            drawLine(
                Color.White.copy(alpha = 0.12f),
                toScreen(line[i]),
                toScreen(line[(i + 1) % line.size]),
                strokeWidth = 2f,
                cap = StrokeCap.Round,
            )
            i += 5
        }

        // Start / finish chequer, two rows deep, across the road.
        run {
            val a = line[0]
            val b = line[1]
            val tx = b.x - a.x
            val ty = b.y - a.y
            val len = kotlin.math.hypot(tx, ty).coerceAtLeast(1e-4f)
            val ux = tx / len
            val uy = ty / len
            val nx = -uy
            val ny = ux
            val cells = 8
            val depth = 2.2f
            fun world(lateral: Float, along: Float) =
                Vec2(a.x + nx * lateral + ux * along, a.y + ny * lateral + uy * along)
            for (row in 0 until 2) {
                for (c in 0 until cells) {
                    val l0 = -half + 2f * half * c / cells
                    val l1 = -half + 2f * half * (c + 1) / cells
                    val d0 = row * depth
                    val d1 = (row + 1) * depth
                    val q1 = toScreen(world(l0, d0))
                    val q2 = toScreen(world(l1, d0))
                    val q3 = toScreen(world(l1, d1))
                    val q4 = toScreen(world(l0, d1))
                    val cell = Path().apply {
                        moveTo(q1.x, q1.y)
                        lineTo(q2.x, q2.y)
                        lineTo(q3.x, q3.y)
                        lineTo(q4.x, q4.y)
                        close()
                    }
                    val shade = if ((row + c) % 2 == 0) Color.White.copy(alpha = 0.8f)
                    else Color.Black.copy(alpha = 0.55f)
                    drawPath(cell, shade)
                }
            }
        }

        // Track elements. These are collidable, so they have to be visible: a
        // barrel nobody can see at 126 km/h reads as the game being broken.
        for (el in snap.trackElements) {
            if (!el.active) continue
            val p = toScreen(el.position)
            if (p.x < -90f || p.y < -90f || p.x > size.width + 90f || p.y > size.height + 90f) continue
            val r = (el.radius * scale).coerceAtLeast(3f)
            val deg = Math.toDegrees((el.heading + rot).toDouble()).toFloat()
            when (el.kind) {
                // Boost pad: a cyan strip lying on the road with a white core,
                // so it reads as a direction rather than a stain.
                TrackElementKind.BOOST_PAD -> rotate(deg, p) {
                    drawRoundRect(
                        Color(0xCC22D3EE),
                        topLeft = Offset(p.x - r * 1.1f, p.y - r * 0.8f),
                        size = Size(r * 2.2f, r * 1.6f),
                        cornerRadius = CornerRadius(r * 0.35f),
                    )
                    drawRoundRect(
                        Color.White.copy(alpha = 0.8f),
                        topLeft = Offset(p.x - r * 0.55f, p.y - r * 0.4f),
                        size = Size(r * 1.1f, r * 0.8f),
                        cornerRadius = CornerRadius(r * 0.2f),
                    )
                }
                // Nitro canister: a small bright marker with a soft halo.
                TrackElementKind.NITRO_PICKUP -> {
                    drawCircle(Color(0x4433CCFF), r * 1.9f, p)
                    drawCircle(Color(0xFF33CCFF), r * 0.85f, p)
                    drawCircle(Color.White, r * 0.34f, p)
                }
                // Barrel: a dark circle with a shadow under it so it sits on the
                // road instead of floating, plus a warm band.
                TrackElementKind.EXPLOSIVE_BARREL -> {
                    drawCircle(Color.Black.copy(alpha = 0.38f), r * 1.05f, p + Offset(r * 0.3f, r * 0.4f))
                    drawCircle(Color(0xFFC62F1D), r, p)
                    drawCircle(Color(0xFFF2B705), r * 0.46f, p)
                }
            }
        }

        // Tyre marks: recorded when a car is drifting, faded by age.
        for (car in snap.cars) {
            if (car.drifting) {
                val back = car.position - Vec2(cos(car.heading) * 1.8f, sin(car.heading) * 1.8f)
                marks.addLast(SkidMark(toScreen(back), 0))
                while (marks.size > 160) marks.removeFirst()
            }
        }
        for (mark in marks) {
            mark.age++
            val alpha = (0.35f * (1f - mark.age / 220f)).coerceIn(0f, 0.35f)
            if (alpha > 0.01f) {
                drawCircle(Color.Black.copy(alpha = alpha), radius = 3.4f, center = mark.at)
            }
        }

        // Cars.
        for (car in snap.cars) {
            val p = toScreen(car.position)
            val meta = CarMetaCatalog.of(car.specId)
            val angleDeg = Math.toDegrees((car.heading + rot).toDouble()).toFloat()
            if (car.drifting) {
                val back = Vec2(car.position.x - cos(car.heading) * 3.2f, car.position.y - sin(car.heading) * 3.2f)

                val side = Vec2(-sin(car.heading), cos(car.heading))
                listOf(-0.8f, 0.8f).forEach { off ->
                    val from = toScreen(Vec2(car.position.x + side.x * off, car.position.y + side.y * off))
                    val to = toScreen(Vec2(back.x + side.x * off, back.y + side.y * off))
                    drawLine(
                        color = Color.Black.copy(alpha = 0.30f),
                        start = from,
                        end = to,
                        strokeWidth = (1.1f * scale).coerceIn(2f, 9f),
                        cap = StrokeCap.Round,
                    )
                }

            }
            rotate(degrees = angleDeg, pivot = p) {
                drawTopDownCar(
                    center = p,
                    lengthPx = 7.4f * scale,
                    widthPx = 3.2f * scale,
                    paint = Color(meta.paint),
                    paintDark = Color(meta.paintDark),
                    accent = Color(meta.accent),
                    isPlayer = car.isPlayer,
                    nitro = car.nitroActive,
                )
            }
        }

        if (graphics.particles) {
            val speed = abs(snap.player.forwardSpeed)
            val intensity = (speed / 55f).coerceIn(0f, 1f)
            if (intensity > 0.08f) {
                val centre = Offset(size.width / 2f, size.height * 0.60f)
                val base = size.minDimension * 0.42f
                var k = 0
                while (k < 12) {
                    val a = (k * 18f) * Math.PI.toFloat() / 180f
                    val r0 = base + size.minDimension * 0.06f
                    val r1 = r0 + size.minDimension * (0.06f + 0.14f * intensity)
                    drawLine(
                        color = Color.White.copy(alpha = 0.04f + 0.12f * intensity),
                        start = Offset(centre.x + cos(a) * r0, centre.y + sin(a) * r0),
                        end = Offset(centre.x + cos(a) * r1, centre.y + sin(a) * r1),
                        strokeWidth = 3f,
                        cap = StrokeCap.Round,
                    )
                    k++
                }
            }
        }

        if (graphics.postEffects) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.maxDimension * 0.72f,
                ),
                size = size,
            )
        }
    }
}

private class SkidMark(val at: Offset, var age: Int)

private fun DrawScope.drawKerb(
    worldEdge: List<Vec2>,
    screenEdge: List<Offset>,
    index: Int,
    halfWidth: Float,
    color: Color,
    scale: Float,
    toScreen: (Vec2) -> Offset,
) {
    val n = worldEdge.size
    val a = worldEdge[index]
    val b = worldEdge[(index + 3) % n]
    val out = Vec2(b.x - a.x, b.y - a.y)
    val len = kotlin.math.hypot(out.x, out.y).coerceAtLeast(1e-4f)
    // Push the kerb slightly outside the road edge.
    val nx = -out.y / len * 1.6f
    val ny = out.x / len * 1.6f
    val p1 = toScreen(Vec2(a.x + nx, a.y + ny))
    val p2 = toScreen(Vec2(b.x + nx, b.y + ny))
    drawLine(color.copy(alpha = 0.75f), p1, p2, strokeWidth = (2.6f * scale * 0.35f).coerceIn(3f, 9f), cap = StrokeCap.Butt)
}

/** A car seen from above: body, cabin, glass, four tyres, lights. */
private fun DrawScope.drawTopDownCar(
    center: Offset,
    lengthPx: Float,
    widthPx: Float,
    paint: Color,
    paintDark: Color,
    accent: Color,
    isPlayer: Boolean,
    nitro: Boolean,
) {
    val halfLen = lengthPx / 2f
    val halfWid = widthPx / 2f

    // Ground shadow.
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.4f),
        topLeft = Offset(center.x - halfLen + 1.5f, center.y - halfWid + 2.5f),
        size = Size(lengthPx, widthPx),
        cornerRadius = CornerRadius(widthPx * 0.34f),
    )

    // Tyres.
    val tyreLen = lengthPx * 0.20f
    val tyreWid = widthPx * 0.17f
    listOf(
        Offset(-halfLen * 0.52f, -halfWid),
        Offset(halfLen * 0.52f, -halfWid),
        Offset(-halfLen * 0.52f, halfWid - tyreWid),
        Offset(halfLen * 0.52f, halfWid - tyreWid),
    ).forEach { t ->
        drawRoundRect(
            color = Color(0xFF0A0B0D),
            topLeft = Offset(center.x + t.x - tyreLen / 2f, center.y + t.y),
            size = Size(tyreLen, tyreWid),
            cornerRadius = CornerRadius(tyreWid * 0.4f),
        )
    }

    // Body.
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(paint, paintDark),
            start = Offset(center.x - halfLen, center.y - halfWid),
            end = Offset(center.x + halfLen, center.y + halfWid),
        ),
        topLeft = Offset(center.x - halfLen, center.y - halfWid * 0.86f),
        size = Size(lengthPx, widthPx * 0.86f),
        cornerRadius = CornerRadius(widthPx * 0.30f),
    )

    // Cabin + windscreen.
    drawRoundRect(
        color = Color(0xFF0C1219).copy(alpha = 0.92f),
        topLeft = Offset(center.x - halfLen * 0.34f, center.y - halfWid * 0.62f),
        size = Size(lengthPx * 0.62f, widthPx * 0.62f),
        cornerRadius = CornerRadius(widthPx * 0.22f),
    )
    drawRect(
        color = Color.White.copy(alpha = 0.10f),
        topLeft = Offset(center.x + halfLen * 0.10f, center.y - halfWid * 0.55f),
        size = Size(lengthPx * 0.12f, widthPx * 0.55f),
    )

    // Headlights at the front, tail lights at the back.
    listOf(-1f, 1f).forEach { side ->
        drawRoundRect(
            color = accent.copy(alpha = 0.9f),
            topLeft = Offset(center.x + halfLen - lengthPx * 0.06f, center.y + side * halfWid * 0.42f),
            size = Size(lengthPx * 0.05f, widthPx * 0.16f),
            cornerRadius = CornerRadius(widthPx * 0.06f),
        )
        drawRoundRect(
            color = Color(0xFFFF3B30).copy(alpha = 0.85f),
            topLeft = Offset(center.x - halfLen + lengthPx * 0.01f, center.y + side * halfWid * 0.42f),
            size = Size(lengthPx * 0.04f, widthPx * 0.16f),
            cornerRadius = CornerRadius(widthPx * 0.06f),
        )
    }

    if (nitro) {
        drawRoundRect(
            color = Color(0xFF35DEFF).copy(alpha = 0.75f),
            topLeft = Offset(center.x - halfLen - lengthPx * 0.22f, center.y - widthPx * 0.12f),
            size = Size(lengthPx * 0.22f, widthPx * 0.24f),
            cornerRadius = CornerRadius(widthPx * 0.12f),
        )
    }

    // The player keeps a lime ring so it is findable in a pack.
    if (isPlayer) {
        drawRoundRect(
            color = Color(0xFFC9FF3D),
            topLeft = Offset(center.x - halfLen, center.y - halfWid * 0.86f),
            size = Size(lengthPx, widthPx * 0.86f),
            cornerRadius = CornerRadius(widthPx * 0.30f),
            style = Stroke(width = 2.6f),
        )
    }
}

private class RoadPalette(
    val asphalt: Color,
    val ground: Color,
    val kerbRed: Color,
    val kerbWhite: Color,
) {
    companion object {
        fun of(mood: TrackMood): RoadPalette = when (mood) {
            TrackMood.NIGHT -> RoadPalette(
                asphalt = Color(0xFF3A404B),
                ground = Color(0xFF0A0E13),
                kerbRed = Color(0xFFE8503A),
                kerbWhite = Color(0xFFD9DEE7),
            )
            TrackMood.SUNSET -> RoadPalette(
                asphalt = Color(0xFF453634),
                ground = Color(0xFF140F0E),
                kerbRed = Color(0xFFFF6A3D),
                kerbWhite = Color(0xFFE8D9C8),
            )
            TrackMood.DAY -> RoadPalette(
                asphalt = Color(0xFF454B55),
                ground = Color(0xFF0E1318),
                kerbRed = Color(0xFFE24B36),
                kerbWhite = Color(0xFFE4E9F0),
            )
        }
    }
}
