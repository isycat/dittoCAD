package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.runtime.Composable
import dittocad.code.units.Dimension
import dittocad.model.document.Axis
import dittocad.model.document.FeatureId
import dittocad.model.document.MoveFeature
import dittocad.model.document.TurnAxis

/**
 * The move tool in the inspector while it is open: which handle shows and the move's numbers ([MoveFields]), then
 * Apply or Cancel. Set pivot waits for a place on the model to stand the handle on; Point to point for a point and
 * where it goes.
 */
@Composable
internal fun MoveToolInspector(session: Session, tool: MoveTool) {
    Heading(tool.handle.title)
    Choice("Handle", ToolHandle.entries, tool.handle, { it.title }) { session.openMove(it) }
    tool.move?.let { id -> session.moveOf(tool)?.let { MoveFields(session, id, it) } }
    InspectorButtons {
        if (tool.move != null) {
            InspectorAction(SET_PIVOT, Icons.Outlined.MyLocation, enabled = !tool.settingPivot) {
                tool.pointing = false
                tool.settingPivot = true
            }
        }
        InspectorAction(POINT_TO_POINT, Icons.Outlined.Timeline, enabled = !tool.pointing) {
            tool.settingPivot = false
            tool.pointing = true
        }
        InspectorAction(APPLY, Icons.Outlined.CheckCircle) { session.applyMove() }
        InspectorAction(CANCEL, Icons.Outlined.Close) { session.cancelMove() }
    }
}

/** A move element selected: its numbers, and the move tool to edit it with its handle. */
@Composable
internal fun MoveEditor(session: Session, id: FeatureId, move: MoveFeature) {
    MoveFields(session, id, move)
    InspectorButtons {
        InspectorAction(ToolHandle.MOVE.title, Icons.Outlined.OpenWith) { session.openMove(ToolHandle.MOVE) }
    }
}

/**
 * The numbers of [move], [id]: how far it carries what it moves, the line it rotates about and by how much,
 * and where its pivot is, each typed as any value is.
 */
@Composable
private fun MoveFields(session: Session, id: FeatureId, move: MoveFeature) {
    val values = session.evaluation.parameters.inScope
    val set = { target: Target, written: String -> session.dragTo(id, listOf(Change(target, written))) }
    XyzField(MOVE_BY, move.by, expressionCheck(values, Dimension.LENGTH)) { axis, written -> set(Target.Origin(axis), written) }
    // A line picked on the model stays among the choices while it is the one; X, Y and Z run through the pivot.
    val picked = move.about.takeIf { it !is TurnAxis.Principal }
    val principal = Axis.entries.map { TurnAxis.Principal(it, move.pivot) }
    val current = picked ?: principal.first { it.axis == (move.about as TurnAxis.Principal).axis }
    Choice(ROTATE_ABOUT, listOfNotNull(picked) + principal, current, { turnAxisName(session, it) }) { about ->
        if (about is TurnAxis.Principal) set(Target.Turn(about.axis.ordinal), move.angle)
    }
    NumberField(ANGLE, move.angle, expressionCheck(values, Dimension.ANGLE), { set(Target.Size(SizeField.ANGLE), it) })
    XyzField(PIVOT_ROW, move.pivot, expressionCheck(values, Dimension.LENGTH)) { axis, written -> set(Target.Pivot(axis), written) }
}

/** The move tool's rows, named as its handle's parts are. */
const val MOVE_BY = "Move by"
const val ROTATE_ABOUT = "Rotate about"
const val PIVOT_ROW = "Pivot"
const val SET_PIVOT = "Set pivot"
const val POINT_TO_POINT = "Point to point"
private const val ANGLE = "Angle"
