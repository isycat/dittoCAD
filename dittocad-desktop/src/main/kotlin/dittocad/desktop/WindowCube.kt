package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.isycat.compose.ditto.CubePlace
import dittocad.kernel.math.Vec3
import dittocad.ui.VIEW_CUBE
import dittocad.ui.Workspace
import dittocad.ui.newDocument
import java.awt.Window
import kotlin.math.sqrt

internal const val VIEW_CUBE_EDIT = "view-cube"

/**
 * `view-cube`: in a new document the view cube, dragged in turn to each of its six places, stands there and turns nothing;
 * a press on a face, an edge and a corner of it each looks from there.
 */
internal fun viewCube(workspace: Workspace, window: Window, steps: WindowSteps) = with(steps) {
    onWindow { workspace.newDocument() }
    val session = checkNotNull(workspace.front)
    val layer = inputCanvas(window) ?: stop("the window has no canvas")
    val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    val cube = { boundsOf(window) { it.tag == VIEW_CUBE } }
    awaitUntil("the view cube laid out") { cube() != null }
    val seen = session.view.worldCamera
    PLACES.forEach { (place, share) ->
        val view = boundsOf(window) { node -> MODEL_VIEW in node.said } ?: stop("the window shows no model view")
        val from = checkNotNull(cube()).center
        drag(layer, view, scale, from = (from.x - view.left) / view.width to (from.y - view.top) / view.height, to = share)
        awaitUntil("the cube standing at $place") { workspace.places.cube == place && cube()?.standsAt(share, view) == true }
    }
    if (session.view.worldCamera != seen) stop("a drag of the cube turned the view")
    listOf("face" to Vec3(0.0, -1.0, 0.0), "edge" to Vec3(1.0, -1.0, 0.0), "corner" to Vec3(1.0, -1.0, 1.0)).forEach { (what, way) ->
        onWindow { session.view.worldCamera = session.view.worldCamera.turnedTo(ASIDE.normalized()) }
        WindowWaits.still()
        val drawn = checkNotNull(cube())
        val camera = session.view.worldCamera
        // On the cube's front, in its middle or in the bands along its edges.
        val on = Vec3(way.x * BAND, way.y, way.z * BAND)
        val at = drawn.center + Offset((on dot camera.right).toFloat(), -(on dot camera.up).toFloat()) * (drawn.width / 2 / sqrt(3f) * FILL)
        click(layer, Rect(at, at), scale)
        awaitUntil("the $what pressed looked from") { session.view.worldCamera.facing dot way.normalized() > LOOKS }
    }
    println(
        "Window check: $VIEW_CUBE_EDIT: dragged to ${PLACES.joinToString {
            it.first.name
        }}, it stood at each; a face, an edge and a corner pressed were looked from",
    )
}

/** Whether it stands in the part of [view] round [share]: its third across, its half down. */
private fun Rect.standsAt(share: Pair<Float, Float>, view: Rect): Boolean {
    val (x, y) = (center.x - view.left) / view.width to (center.y - view.top) / view.height
    return kotlin.math.abs(x - share.first) < THIRD && (y < HALF) == (share.second < HALF)
}

/** Each place of the cube and where in the view it is let go for it, as shares of the view's width and height. */
private val PLACES = listOf(
    CubePlace.TopLeft to (0.06f to 0.08f),
    CubePlace.Top to (0.5f to 0.08f),
    CubePlace.Bottom to (0.5f to 0.92f),
    CubePlace.BottomLeft to (0.06f to 0.92f),
    CubePlace.BottomRight to (0.94f to 0.92f),
    CubePlace.TopRight to (0.94f to 0.08f),
)

// A view that shows the front, the right and the top, and is none the cube turns to.
private val ASIDE = Vec3(1.0, -2.0, 1.2)

// The shared cube's own measures: how much of its square it fills, and the middle of the band along a face's edge.
private const val FILL = 0.7f
private const val BAND = 0.78

private const val LOOKS = 1 - 1e-6
private const val HALF = 0.5f

// How near the middle of the side it is let go at: beside docked panels it stands further in.
private const val THIRD = 0.34f
