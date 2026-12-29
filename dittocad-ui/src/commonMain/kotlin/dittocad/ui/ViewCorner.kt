package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.PanelPlaces

/** How far in from the edge at [side] what stands beside the panels [shown] there is: past them, or with none there at the edge's own margin. */
internal fun PanelPlaces.past(side: Edge, shown: Set<String>): Dp =
    if (docked(side, shown)) PANEL_EDGE + width(side) + PANEL_EDGE else PANEL_EDGE

/**
 * The view's eye in the bottom right corner, with [cube], the view cube, over it where it stands there, on one middle
 * line; [beside] the panels that need the corner themselves, both stand [past] them.
 */
@Composable
internal fun BoxScope.EyeCorner(workspace: Workspace, beside: Boolean, past: Dp, cube: (@Composable () -> Unit)?) = Column(
    Modifier.align(Alignment.BottomEnd).padding(end = if (beside) past - PANEL_EDGE + EYE_EDGE else EYE_EDGE, bottom = EYE_EDGE),
    Arrangement.spacedBy(PANEL_GAP),
    Alignment.CenterHorizontally,
) {
    cube?.invoke()
    ViewMenu(workspace, standingOver(LocalViewRoom.current, EYE) { true })
}

/** How much of the right edge's foot the eye takes from the panels there, with the view cube over it where [cube]. */
internal fun eyeRoom(cube: Boolean): Dp = EYE_EDGE + EYE_SIZE - PANEL_EDGE + PANEL_GAP + if (cube) CUBE_SIZE + PANEL_GAP else 0.dp

// The eye's button, whose icon stands as far from the corner as the panels do.
private val EYE_SIZE = 36.dp
private val EYE_EDGE = 8.dp
private const val EYE = "eye"
