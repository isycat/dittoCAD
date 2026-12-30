package dittocad.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.BesidePanels
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.compose.ditto.ViewCubeSize

/**
 * How far in from the edge at [side] the view cube stands at the top of the view of [room]: past the panels docked there
 * that come as high, or with none at the edge's own margin. For where a cube carried would land; one that stands is placed
 * by [BesidePanels].
 */
internal fun PanelPlaces.pastAtTop(side: Edge, room: ViewRoom, density: Density): Dp = with(density) {
    val foot = room.origin.y + (PANEL_GAP + ViewCubeSize + PANEL_GAP).toPx()
    val high = room.panels.filter { docked(side, listOf(it)) }.mapNotNull(::bounds).filter { it.top < foot }
    val reach = high.maxOfOrNull { if (side == Edge.Left) it.right - room.origin.x else room.origin.x + room.size.width - it.left }
    PANEL_EDGE + (reach ?: 0f).toDp()
}

/** The view's eye in the bottom right corner, with [cube], the view cube, over it where it stands there, on one middle line. */
@Composable
internal fun EyeCorner(workspace: Workspace, places: PanelPlaces, modifier: Modifier, cube: (@Composable () -> Unit)?) =
    BesidePanels(places, Edge.Right, low = true, modifier, PaddingValues(EYE_EDGE)) {
        cube?.invoke()
        ViewMenu(workspace, standingOver(LocalViewRoom.current, EYE) { true }.graphicsLayer())
    }

/** How far in from the right edge the eye's corner ends. */
internal fun PanelPlaces.eyeEdge(): Dp = if (eyeBeside) PANEL_EDGE + width(Edge.Right) + EYE_EDGE else EYE_EDGE

/** How much of the right edge's foot the eye takes from the panels there, with the view cube over it where [cube]. */
internal fun eyeRoom(cube: Boolean): Dp = EYE_EDGE + EYE_SIZE - PANEL_EDGE + PANEL_GAP + if (cube) ViewCubeSize + CUBE_OVER else 0.dp

// The eye's button, whose icon stands as far from the corner as the panels do.
private val EYE_SIZE = 36.dp
internal val EYE_EDGE = 8.dp
private const val EYE = "eye"

// How far over the eye the cube stands, as BesidePanels spaces what stands in a corner.
private val CUBE_OVER = 10.dp

/** How far from the view's foot the cube stands over the eye. */
internal val OVER_EYE = EYE_EDGE + EYE_SIZE + CUBE_OVER

/** How far from the view's side the eye reaches, with a gap past it. */
internal val EYE_ROOM = EYE_EDGE + EYE_SIZE + PANEL_GAP
