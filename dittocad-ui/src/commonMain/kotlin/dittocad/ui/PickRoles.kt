package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import dittocad.kernel.math.Vec3
import dittocad.viewport.drawnAt

/**
 * The roles two picks take where the action they offer moves one and leaves the other (docs/ux-standards.md §1): the
 * one that [moves] and the one that [stays], each where it is on the model. No word on the model names them: a typed
 * distance or angle shows which moves as it moves it, and Swap roles swaps them.
 */
data class PickRoles(val moves: Vec3, val stays: Vec3)

/**
 * The roles of what is picked, where they matter: of two points, the first is moved onto the second; of two faces, the
 * second is held, turned or set off from the first. Null for anything else, where nothing is moved for another.
 */
internal fun Session.pickRoles(): PickRoles? = when (val picked = view.selection) {
    is Selection.Vertices -> picked.vertices.takeIf { movesPointToPoint() }?.let { (first, second) ->
        // Each where it is drawn, its volume read through its placement.
        PickRoles(view.shown.asDrawn(first).position, view.shown.asDrawn(second).position)
    }
    is Selection.Faces -> picked.faces.takeIf { faces -> faces.size == 2 && faces.none { toolOf(it.body) != null } }
        ?.let { (first, second) -> PickRoles(drawnMiddle(second), drawnMiddle(first)) }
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

    /** What swapping the roles of two picks is called. */
    val SWAP_TITLE: String get() = Language.spoken.swapRoles()

    val ALL: List<Command> get() = listOf(
        Command(
            SWAP_ROLES,
            SWAP_TITLE,
            Language.spoken.selection(),
            Icons.Outlined.SwapHoriz,
            forSelection = true,
            available = { workspace ->
                workspace.front?.let { it.view.sketch.feature == null && !it.inTool && it.pickRoles() != null } == true
            },
        ) { it.front?.swapRoles() },
    )
}
