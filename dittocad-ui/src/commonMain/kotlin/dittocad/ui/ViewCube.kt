package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.CubePlace
import com.isycat.compose.ditto.CubeSpot
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.Turn
import com.isycat.compose.ditto.ViewCube
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import com.isycat.compose.ditto.Vec3 as SharedVec3

/** Marks the view cube. */
const val VIEW_CUBE = "view-cube"

/**
 * The view cube of [session], which a drag carries to another place of [spot]: the camera as the world has it
 * ([PartView.worldCamera]), so it shows the world's axes, never those of a part, an assembly or a file.
 */
@Composable
fun PlacedViewCube(session: Session, spot: CubeSpot) {
    SideEffect { PanelWork.seen("ViewCube") }
    ViewCube(
        { session.view.worldCamera.asTurn() },
        { turn -> session.view.camera = session.view.camera.turnedAs(-turn.facing.ours(), turn.right.ours()) },
        spot,
        standingOver(LocalViewRoom.current, VIEW_CUBE) { !spot.carried }.testTag(VIEW_CUBE),
        spins = true,
    )
}

/** Whether it is at [side]'s edge, at its top where [top] is true, else at its bottom; any other stands in the middle. */
internal fun CubePlace.at(side: Edge?, top: Boolean): Boolean = this == when (side) {
    Edge.Left -> if (top) CubePlace.TopLeft else CubePlace.BottomLeft
    Edge.Right -> if (top) CubePlace.TopRight else CubePlace.BottomRight
    else -> if (top) CubePlace.Top else CubePlace.Bottom
}

/** Which way the camera is turned, as the shared parts ask it: what it looks along, and what is right on the screen. */
internal fun Camera.asTurn() = Turn(facing.negated(), right.shared())

private fun Vec3.negated() = SharedVec3(-x, -y, -z)

private fun Vec3.shared() = SharedVec3(x, y, z)

private fun SharedVec3.ours() = Vec3(x, y, z)

/** How wide and high the view cube is. */
internal val CUBE_SIZE = 84.dp
