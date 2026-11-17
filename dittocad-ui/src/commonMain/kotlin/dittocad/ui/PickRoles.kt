package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.roundToInt

/**
 * The roles two picks take where the action they offer moves one and leaves the other (docs/ux-standards.md §1): the
 * one that [moves] and the one that [stays], each where it is on the model.
 */
data class PickRoles(val moves: Vec3, val stays: Vec3)

/**
 * The roles of what is picked, where they matter: of two points, the first is moved onto the second; of two faces, the
 * second is held, turned or set off from the first. Null for anything else, where nothing is moved for another.
 */
internal fun Session.pickRoles(): PickRoles? = when (val picked = view.selection) {
    is Selection.Vertices -> picked.vertices.takeIf { movesPointToPoint() }?.let { (first, second) ->
        PickRoles(first.vertex.position, second.vertex.position)
    }
    is Selection.Faces -> picked.faces.takeIf { faces -> faces.size == 2 && faces.none { toolOf(it.body) != null } }
        ?.let { (first, second) -> PickRoles(faceMiddle(second), faceMiddle(first)) }
    else -> null
}

/** Swaps the roles of the two picks: the one that moved stays, and the other moves. */
internal fun Session.swapRoles() {
    when (val picked = view.selection) {
        is Selection.Vertices -> view.select(picked.copy(vertices = picked.vertices.reversed()))
        is Selection.Faces -> view.select(picked.copy(faces = picked.faces.reversed()))
        else -> Unit
    }
}

/** The command that swaps the roles of two picks. */
object RoleCommands {
    const val SWAP_ROLES = "selection.swap-roles"

    /** What swapping the roles of two picks is called, and what marks each role on the model. */
    const val SWAP_TITLE = "Swap roles"
    const val MOVES = "Moves"
    const val STAYS = "Stays"

    val ALL: List<Command> = listOf(
        Command(SWAP_ROLES, SWAP_TITLE, "Selection", Icons.Outlined.SwapHoriz, forSelection = true, available = { workspace ->
            workspace.front?.let { it.view.sketch.feature == null && !it.inTool && it.pickRoles() != null } == true
        }) { it.front?.swapRoles() },
    )
}

/** On the model, which of two picks moves and which stays, where their roles matter: each a tag beside its pick. */
@Composable
fun RolesOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    SideEffect { PanelWork.seen("RolesOverlay") }
    val roles = session.pickRoles()?.takeIf { session.view.sketch.feature == null && !session.inTool } ?: return
    val places = listOf(roles.moves, roles.stays)
    Layout(
        content = {
            RoleTag(RoleCommands.MOVES, lit = true)
            RoleTag(RoleCommands.STAYS, lit = false)
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val seen = camera()
        val placeables = measurables.map { it.measure(loose) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.zip(places).forEach { (placeable, at) ->
                seen.project(at, width, height)?.pixel?.let { pixel ->
                    val x = (pixel.x + TAG_OFFSET.roundToPx()).roundToInt()
                    placeable.place(IntOffset(x, (pixel.y - placeable.height / 2.0).roundToInt()))
                }
            }
        }
    }
}

/** One role's tag, the moving one in the accent. */
@Composable
private fun RoleTag(text: String, lit: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = if (lit) colors.onPrimary else colors.onSurface,
        modifier = Modifier.testTag("$ROLE_TAG:$text")
            .background(if (lit) colors.primary else colors.surfaceVariant, RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** The test tag of a role's tag on the model, before its word. */
const val ROLE_TAG = "role"

private val TAG_OFFSET = 10.dp
