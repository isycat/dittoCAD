package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.code.units.Dimension
import dittocad.model.document.Axis
import dittocad.model.document.FeatureId
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement

/**
 * The move tool in the inspector while it is open, whatever is selected: its Apply and Cancel with their keys, what it
 * moves, and the fields of the tool it is, titled with it (owner, 2026-11-16: rotate picks an axis, never a pivot or
 * a point to point). Move: how far, and Point to point, a point and where it goes. Rotate: the axis, picked on the model
 * or X, Y or Z through the middle of what moves, and the angle. Scale: the factor, and the centre it grows about,
 * picked on the model.
 */
@Composable
internal fun MoveToolInspector(session: Session, tool: MoveTool) {
    ToolHead(session, OpenTool.Move(tool))
    ReadOnlyRow(MOVING, tool.bodies.joinToString { bodyName(session, it.value) }.ifEmpty { NOTHING_PICKED })
    val id = tool.placing
    val move = session.placementOf(tool)
    when (tool.handle) {
        ToolHandle.MOVE -> {
            if (id != null && move != null) MoveByField(session, id, move)
            InspectorButtons { WaitAction(tool, POINT_TO_POINT, Icons.Outlined.Timeline, Waiting.POINTS) }
        }
        ToolHandle.ROTATE -> {
            if (id != null && move != null) RotateFields(session, id, move)
            InspectorButtons { WaitAction(tool, PICK_AXIS, Icons.Outlined.Straighten, Waiting.AXIS) }
        }
        ToolHandle.SCALE -> {
            if (id != null && move != null) ScaleFields(session, id, move)
            InspectorButtons { WaitAction(tool, PICK_CENTRE, Icons.Outlined.MyLocation, Waiting.CENTRE) }
        }
    }
}

/** The action that has [tool] wait for [waiting] on the model, shown not offered while it waits for it already. */
@Composable
private fun WaitAction(tool: MoveTool, title: String, icon: ImageVector, waiting: Waiting) =
    InspectorAction(title, icon, enabled = tool.waitingFor != waiting) { tool.waitingFor = waiting }

/** Where the volumes [id] made stand: its placement's numbers, and the move tool to edit them with its handle. */
@Composable
internal fun MoveEditor(session: Session, id: FeatureId, move: VolumePlacement) {
    MoveByField(session, id, move)
    RotateFields(session, id, move)
    ScaleFields(session, id, move)
    InspectorButtons {
        InspectorAction(ToolHandle.MOVE.title, Icons.Outlined.OpenWith) { session.openMove(ToolHandle.MOVE) }
    }
}

/** How far [move], [id], carries what it moves. */
@Composable
private fun MoveByField(session: Session, id: FeatureId, move: VolumePlacement) {
    val values = session.evaluation.parameters.inScope
    XyzField(MOVE_BY, move.by, expressionCheck(values, Dimension.LENGTH)) { axis, written ->
        session.dragTo(id, listOf(Change(Target.Carry(axis), written)))
    }
}

/** The axis [move], [id], rotates about, the line picked on the model or X, Y or Z through the middle of what moves, and by how much. */
@Composable
private fun RotateFields(session: Session, id: FeatureId, move: VolumePlacement) {
    val values = session.evaluation.parameters.inScope
    val set = { target: Target, written: String -> session.dragTo(id, listOf(Change(target, written))) }
    // A line picked on the model stays among the choices while it is the one.
    val picked = move.about.takeIf { it !is TurnAxis.Principal }
    val principal = Axis.entries.map { TurnAxis.Principal(it, move.pivot) }
    val current = picked ?: principal.first { it.axis == (move.about as TurnAxis.Principal).axis }
    Choice(AXIS_ROW, listOfNotNull(picked) + principal, current, { axisName(session, it) }) { about ->
        if (about is TurnAxis.Principal) set(Target.Turn(about.axis.ordinal), move.angle)
    }
    NumberField(ANGLE, move.angle, expressionCheck(values, Dimension.ANGLE), { set(Target.TurnBy, it) })
}

/** How many times [move], [id], grows what it moves, and the centre it grows it about. */
@Composable
private fun ScaleFields(session: Session, id: FeatureId, move: VolumePlacement) {
    val values = session.evaluation.parameters.inScope
    val set = { target: Target, written: String -> session.dragTo(id, listOf(Change(target, written))) }
    NumberField(SCALE, move.scale, expressionCheck(values, Dimension.NONE), { set(Target.Grow, it) })
    XyzField(CENTRE_ROW, move.pivot, expressionCheck(values, Dimension.LENGTH)) { axis, written -> set(Target.Pivot(axis), written) }
}

/** An axis as the rotate tool names it: X, Y or Z through the middle of what moves, or the line picked. */
private fun axisName(session: Session, axis: TurnAxis): String =
    if (axis is TurnAxis.Principal) "${axis.axis.name} axis" else turnAxisName(session, axis)

/** The move tool's rows, named as its handle's parts are. */
const val MOVE_BY = "Move by"
const val AXIS_ROW = "Axis"
const val CENTRE_ROW = "Centre"
const val PICK_AXIS = "Pick axis"
const val PICK_CENTRE = "Pick centre"
const val POINT_TO_POINT = "Point to point"

/** The row naming what the move tool moves, and what it says while that is nothing. */
const val MOVING = "Moving"
const val NOTHING_PICKED = "Nothing: pick volumes"
private const val ANGLE = "Angle"
private const val SCALE = "Scale"
