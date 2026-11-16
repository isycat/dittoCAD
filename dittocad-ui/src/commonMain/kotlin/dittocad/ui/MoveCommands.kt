package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Rotate90DegreesCcw
import androidx.compose.material.icons.outlined.SwapHoriz

/**
 * The move tool, opened with its arrows, its rings or its scale handle on what is picked, or switched to them while it is open; applied,
 * its work one edit, or cancelled, all it did taken back.
 */
object MoveCommands {
    const val MOVE = "feature.move"
    const val ROTATE = "feature.rotate"
    const val SCALE = "feature.scale"
    const val TOOL_APPLY = "tool.apply"
    const val TOOL_CANCEL = "tool.cancel"
    const val TOOL_HANDLE = "tool.switch-handle"

    private const val EDIT = "Edit"

    private fun Workspace.canMove() = front?.canMove() == true

    private fun Workspace.inTool() = front?.inTool == true

    private fun Workspace.inMoveTool() = front?.view?.tool != null

    val ALL: List<Command> = listOf(
        Command(MOVE, ToolHandle.MOVE.title, EDIT, Icons.Outlined.OpenWith, forSelection = true, available = { it.canMove() }) {
            it.front?.openMove(ToolHandle.MOVE)
        },
        Command(ROTATE, ToolHandle.ROTATE.title, EDIT, Icons.Outlined.Rotate90DegreesCcw, forSelection = true, available = {
            it.canMove()
        }) {
            it.front?.openMove(ToolHandle.ROTATE)
        },
        Command(SCALE, ToolHandle.SCALE.title, EDIT, Icons.Outlined.OpenInFull, forSelection = true, available = { it.canMove() }) {
            it.front?.openMove(ToolHandle.SCALE)
        },
        Command(TOOL_APPLY, APPLY, EDIT, Icons.Outlined.CheckCircle, available = { it.inTool() }) { it.front?.applyTool() },
        Command(TOOL_CANCEL, CANCEL, EDIT, Icons.Outlined.Close, available = { it.inTool() }) { it.front?.cancelTool() },
        Command(
            TOOL_HANDLE,
            "Switch between moving, rotating and scaling",
            EDIT,
            Icons.Outlined.SwapHoriz,
            available = { it.inMoveTool() },
        ) {
            it.front?.cycleMoveHandle()
        },
    )
}
