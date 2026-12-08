package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward

/**
 * What moves the row picked in the elements panel a place up its level or down, as carrying it there does: where a row
 * stands is where it applies, wherever what it builds on leaves a choice. Run by its keys and from the palette, never
 * offered beside the selection (owner, 2026-11-18).
 */
object RowCommands {
    const val MOVE_UP = "element.up"
    const val MOVE_DOWN = "element.down"

    private val ELEMENT: String get() = Language.spoken.element()

    /** Whether a part is in front with no sketch open in it, and its picked row has a row [up] its level, or down, to pass. */
    private fun Workspace.steps(up: Boolean) = front?.let { it.view.sketch.feature == null && it.canStep(up) } == true

    val ALL: List<Command> get() = listOf(
        Command(
            MOVE_UP,
            Language.spoken.moveUp(),
            ELEMENT,
            Icons.Outlined.ArrowUpward,
            available = { it.steps(up = true) },
        ) { it.front?.step(up = true) },
        Command(
            MOVE_DOWN,
            Language.spoken.moveDown(),
            ELEMENT,
            Icons.Outlined.ArrowDownward,
            available = { it.steps(up = false) },
        ) { it.front?.step(up = false) },
    )
}
