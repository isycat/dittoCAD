package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import dittocad.code.units.Dimension

/**
 * The move tool in the inspector while it is open, whatever is selected: its Apply and Cancel with their keys, what it
 * moves, and where one thing alone stands, its location and its rotation, each typed as any value is (owner,
 * 2026-11-18: rotation is not location). Never its origin, which Set origin sets on
 * the model, nothing moved. Move: Point to point, a point and where it goes. Rotate: Pick axis, a line on the model to
 * rotate about. Scale, for one volume alone: the factor it grows by about its origin.
 */
@Composable
internal fun MoveToolInspector(session: Session, tool: MoveTool) {
    ToolHead(session, OpenTool.Move(tool))
    ReadOnlyRow(MOVING, tool.movers.joinToString { session.moverName(it) }.ifEmpty { NOTHING_PICKED })
    tool.movers.singleOrNull()?.let { StandingFields(session, it) }
    when (tool.handle) {
        ToolHandle.MOVE -> InspectorButtons { WaitAction(tool, POINT_TO_POINT, Icons.Outlined.Timeline, Waiting.POINTS) }
        ToolHandle.ROTATE -> InspectorButtons {
            WaitAction(tool, PICK_AXIS, Icons.Outlined.Straighten, Waiting.AXIS)
            WaitAction(tool, PICK_PIVOT, Icons.Outlined.CenterFocusStrong, Waiting.PIVOT)
        }
        ToolHandle.SCALE -> (tool.movers.singleOrNull() as? Mover.Volume)?.let { ScaleField(session, it) }
    }
    if (tool.movers.size == 1) InspectorButtons { WaitAction(tool, SET_ORIGIN_TITLE, Icons.Outlined.MyLocation, Waiting.ORIGIN) }
}

/** The action that has [tool] wait for [waiting] on the model, shown not offered while it waits for it already. */
@Composable
private fun WaitAction(tool: MoveTool, title: String, icon: ImageVector, waiting: Waiting) =
    InspectorAction(title, icon, enabled = tool.waitingFor != waiting, modifier = Modifier.testTag(title)) { tool.waitingFor = waiting }

/** Where the one thing [selection] moves stands, where it moves one: none for a face, nor for several. */
@Composable
internal fun StandingFields(session: Session, selection: Selection) {
    val mover by remember(session, selection) { derivedStateOf(structuralEqualityPolicy()) { session.moversOf(selection).singleOrNull() } }
    mover?.let { StandingFields(session, it) }
}

/** Where [mover] stands: its location, three lengths, and its rotation, three angles, X then Y then Z. */
@Composable
internal fun StandingFields(session: Session, mover: Mover) {
    // Read through derived state, so an edit elsewhere composes this again only where it changes what stands here.
    val standing by remember(session, mover) { derivedStateOf(structuralEqualityPolicy()) { session.standingOf(mover) } }
    val (location, rotation) = standing ?: return
    val values = session.evaluation.parameters.inScope
    XyzField(LOCATION_ROW, location, expressionCheck(values, Dimension.LENGTH)) { axis, written ->
        session.dragTo(null, listOf(Change(Target.Location(mover, axis), written)))
    }
    XyzField(ROTATION_ROW, rotation, expressionCheck(values, Dimension.ANGLE)) { axis, written ->
        session.dragTo(null, listOf(Change(Target.Rotation(mover, axis), written)))
    }
}

/** How many times [mover] grows about its own origin. */
@Composable
private fun ScaleField(session: Session, mover: Mover.Volume) {
    val written = session.part.featureOrNull(mover.feature)?.scale ?: return
    val values = session.evaluation.parameters.inScope
    NumberField(SCALE, written, expressionCheck(values, Dimension.NONE), { session.dragTo(mover.feature, listOf(Change(Target.Grow, it))) })
}

/** The move tool's rows and actions. */
const val LOCATION_ROW = "Location"
const val ROTATION_ROW = "Rotation"
const val PICK_AXIS = "Pick axis"
const val PICK_PIVOT = "Pick pivot"
const val POINT_TO_POINT = "Point to point"

/** The row naming what the move tool moves, and what it says while that is nothing. */
const val MOVING = "Moving"
const val NOTHING_PICKED = "Nothing: pick what to move"
private const val SCALE = "Scale"
