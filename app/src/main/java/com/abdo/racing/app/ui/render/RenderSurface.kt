package com.abdo.racing.app.ui.render

import android.content.Context
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.abdo.racing.app.ui.theme.Palette
import com.abdo.racing.app.ui.theme.Type

/** Anything that can hand the UI a live Android View to draw 3D into. */
fun interface RenderSurfaceFactory {
    fun createView(context: Context): View
}

/**
 * The registration point for the 3D renderer.
 *
 * render/ is being written in parallel and nobody can ask which shape it will
 * expose, so the seam takes either: an Android View (GLSurfaceView,
 * SurfaceView, TextureView) or a composable. Whichever arrives, it plugs in with
 * one call and every [RenderSurfaceSlot] in the app switches to it.
 *
 *   RenderBridge.attachView(RenderSurfaceFactory { ctx -> RaceSurface(ctx) })
 *   RenderBridge.attachComposable { RaceSurface(snapshot, graphics) }
 */
object RenderBridge {

    /** Who installed the current renderer, so a screen leaving cannot detach
     *  a surface that another screen just installed. */
    private var owner: Any? = null

    /** A renderer that draws into its own Android View. */
    var viewFactory: RenderSurfaceFactory? by mutableStateOf(null)
        private set

    /** A renderer that draws itself as a composable. */
    var composable: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    val isAttached: Boolean get() = viewFactory != null || composable != null

    /**
     * Whether screens should hand their surface to the live renderer. The
     * screenshot harness turns this off (`-Drenderer.attach=off`): the adapter
     * asks for a frame every frame, which is correct on a device and makes
     * Robolectric's looper never idle. The harness captures the renderer's own
     * Views separately instead.
     */
    val attachAllowed: Boolean
        get() = System.getProperty("renderer.attach", "on") != "off"

    fun attachView(factory: RenderSurfaceFactory) = attachView(Unit, factory)

    fun attachView(owner: Any, factory: RenderSurfaceFactory) {
        this.owner = owner
        composable = null
        viewFactory = factory
    }

    fun attachComposable(content: @Composable () -> Unit) {
        owner = null
        viewFactory = null
        composable = content
    }

    /** Back to the stand-in, e.g. when the renderer is released. */
    fun detach() {
        owner = null
        viewFactory = null
        composable = null
    }

    /** Detach only if this owner is the one currently installed. */
    fun detach(owner: Any) {
        if (this.owner === owner) detach()
    }
}

/**
 * The container every 3D surface in the app lives in.
 *
 * With a renderer attached it hosts whatever the renderer handed over: a View
 * through AndroidView, or the composable directly. Either way Compose owns the
 * lifecycle, size and clipping, and nothing about the screen's state lives in
 * here — so the surface can be created, resized, paused, destroyed and replaced
 * without the screen around it losing anything.
 *
 * With no renderer it shows [standIn] in exactly the same slot, at the same
 * size, so layout and HUD placement are already correct.
 */
@Composable
fun RenderSurfaceSlot(
    modifier: Modifier = Modifier,
    standIn: @Composable () -> Unit,
) {
    val factory = RenderBridge.viewFactory
    val composable = RenderBridge.composable
    Box(modifier) {
        when {
            composable != null -> composable()
            factory != null -> AndroidView(
                factory = { context -> factory.createView(context) },
                modifier = Modifier.matchParentSize(),
            )
            else -> standIn()
        }
    }
}

/** A small, honest label for a surface that is still a stand-in. */
@Composable
fun StandInBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.28f))
            .border(1.dp, Palette.StrokeHi.copy(alpha = 0.5f), CircleShape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        Text(text, style = Type.label.copy(fontSize = 8.sp), color = Palette.TextFaint.copy(alpha = 0.8f))
    }
}
