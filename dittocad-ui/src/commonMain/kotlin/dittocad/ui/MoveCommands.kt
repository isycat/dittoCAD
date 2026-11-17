package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Rotate90DegreesCcw
import androidx.compose.material.icons.outlined.SwapHoriz
import dittocad.model.document.BodyId
import dittocad.viewport.VertexKey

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

    /** What Move is called with two points picked: the first's volume moved to put it on the second. */
    const val POINT_TO_POINT = "Move point to point"

    private fun Workspace.canMove() = front?.canMove() == true

    private fun Workspace.inTool() = front?.toolOpen == true

    private fun Workspace.inMoveTool() = front?.view?.tool != null

    val ALL: List<Command> = listOf(
        Command(
            MOVE,
            ToolHandle.MOVE.title,
            EDIT,
            Icons.Outlined.OpenWith,
            forSelection = true,
            available = { it.canMove() },
            looks = { workspace ->
                workspace.front?.takeIf(Session::movesPointToPoint)?.let { Look(POINT_TO_POINT, Icons.Outlined.OpenWith) }
            },
        ) {
            it.front?.openMove(ToolHandle.MOVE)
        },
        Command(ROTATE, ToolHandle.ROTATE.title, EDIT, Icons.Outlined.Rotate90DegreesCcw, forSelection = true, available = {
            it.front?.canRotate() == true
        }) {
            it.front?.openMove(ToolHandle.ROTATE)
        },
        Command(SCALE, ToolHandle.SCALE.title, EDIT, Icons.Outlined.OpenInFull, forSelection = true, available = {
            it.front?.canRotate() == true
        }) {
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

/**
 * Whether the move tool can open on what is picked with its rings or its scale handle, or is open: two points move point
 * to point, and never turn or grow.
 */
internal fun Session.canRotate(): Boolean = view.tool != null ||
    (!inTool && view.sketch.feature == null && (volumesPicked()))

/** Whether what is picked is two points, and Move moves the first's volume to put it on the second. */
internal fun Session.movesPointToPoint(): Boolean = view.tool == null && view.sketch.feature == null && twoPointsPicked() != null

/** Whether whole volumes a move can carry are picked, and nothing else: no faces, edges or vertices of them, no construction. */
internal fun Session.volumesPicked(): Boolean = view.selection.picks.each().isEmpty() && !view.selection.picksOnModel &&
    // Each row picked moves, so none is left behind: construction geometry beside a volume is not carried.
    view.selection.rows.all { movableBodies(it).isNotEmpty() }

/**
 * Whether the move tool can open on what is picked, or is open: on whole volumes (a volume, an element, a part, rows),
 * never on a face, an edge or a vertex of one, which have their own actions; on two points, point to point.
 */
internal fun Session.canMove(): Boolean = view.tool != null ||
    (!inTool && view.sketch.feature == null && (volumesPicked() || twoPointsPicked() != null))

/** The two points picked, for point to point, where the first is on a volume a move can carry. */
internal fun Session.twoPointsPicked(): Pair<VertexKey, VertexKey>? = (view.selection as? Selection.Vertices)?.vertices
    ?.takeIf { it.size == 2 && BodyId(it[0].body) in movableBodies(Selection.Body(BodyId(it[0].body))) }?.let { it[0] to it[1] }
