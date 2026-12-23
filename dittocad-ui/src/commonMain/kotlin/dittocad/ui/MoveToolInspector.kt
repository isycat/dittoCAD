package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Rotate90DegreesCcw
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
 * The move tool in the inspector while it is open, whatever is selected: one mode at a time, Move or Rotate, chosen by
 * its toggle (or Space), then its Apply and Cancel, what it moves, and that mode's own values and picks alone.
 * Move: where one thing alone stands, its location, and Point to point, a point and where it goes. Rotate: its rotation
 * (rotation is not location), Pick axis, a line on the model to rotate about, and Pick pivot. The scale tool, a tool of
 * its own with no toggle, for one volume alone: the factor it grows by about its origin. Never its origin, which Set
 * origin sets on the model, nothing moved.
 */
@Composable
internal fun MoveToolInspector(session: Session, tool: MoveTool) {
    val scaling = tool.handle == ToolHandle.SCALE
    // A tool of one mode is headed by its name alone: a toggle of one says nothing.
    ToolHead(session, OpenTool.Move(tool), if (session.handlesOf(tool).size > 1) ({ MoveModes(session, tool) }) else null)
    ReadOnlyRow(
        if (scaling) SCALING else MOVING,
        tool.movers.joinToString { session.moverName(it) }.ifEmpty { if (scaling) NOTHING_TO_SCALE else NOTHING_PICKED },
    )
    val one = tool.movers.singleOrNull()
    when (tool.handle) {
        ToolHandle.MOVE -> {
            one?.let { StandingFields(session, it, rotation = false) }
            InspectorButtons { WaitAction(tool, POINT_TO_POINT, Icons.Outlined.Timeline, Waiting.POINTS) }
        }
        ToolHandle.ROTATE -> {
            one?.let { StandingFields(session, it, location = false) }
            InspectorButtons {
                WaitAction(tool, PICK_AXIS, Icons.Outlined.Straighten, Waiting.AXIS)
                WaitAction(tool, PICK_PIVOT, Icons.Outlined.CenterFocusStrong, Waiting.PIVOT)
            }
        }
        ToolHandle.SCALE -> (one as? Mover.Volume)?.let { ScaleField(session, it) }
    }
    if (one != null && !session.isConstruction(one)) {
        InspectorButtons { WaitAction(tool, SET_ORIGIN_TITLE, Icons.Outlined.MyLocation, Waiting.ORIGIN) }
    }
}

/** The move tool's modes as one toggle, the one shown lit, each with its keys in its tooltip. */
@Composable
private fun MoveModes(session: Session, tool: MoveTool) {
    val keys = LocalKeys.current
    val modes = session.handlesOf(tool).map { Mode(it.title, it.icon, withKeys(it.title, keys(it.command))) }
    ModeToggle(modes, tool.handle.title, Modifier.testTag(TOOL_PANEL)) { title ->
        session.openMove(ToolHandle.entries.first { it.title == title })
    }
}

/** What each mode of the move tool is drawn with, as its command is. */
private val ToolHandle.icon: ImageVector get() = when (this) {
    ToolHandle.MOVE -> Icons.Outlined.OpenWith
    ToolHandle.ROTATE -> Icons.Outlined.Rotate90DegreesCcw
    ToolHandle.SCALE -> Icons.Outlined.OpenInFull
}

/** The command that opens the move tool in each mode, whose keys its toggle's tooltip names. */
private val ToolHandle.command: String get() = when (this) {
    ToolHandle.MOVE -> MoveCommands.MOVE
    ToolHandle.ROTATE -> MoveCommands.ROTATE
    ToolHandle.SCALE -> MoveCommands.SCALE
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

/**
 * Where [mover] stands: its location, three lengths, and its rotation, three angles, X then Y then Z; only the
 * [location] or only the [rotation] where the move tool shows one mode.
 */
@Composable
internal fun StandingFields(session: Session, mover: Mover, location: Boolean = true, rotation: Boolean = true) {
    // Read through derived state, so an edit elsewhere composes this again only where it changes what stands here.
    val standing by remember(session, mover) { derivedStateOf(structuralEqualityPolicy()) { session.standingOf(mover) } }
    val (at, turned) = standing ?: return
    val values = parametersInScope(session)
    if (location) {
        XyzField(LOCATION_ROW, at, expressionCheck(values, Dimension.LENGTH)) { axis, written ->
            session.dragTo(null, listOf(Change(Target.Location(mover, axis), written)))
        }
    }
    if (rotation) {
        XyzField(ROTATION_ROW, turned, expressionCheck(values, Dimension.ANGLE)) { axis, written ->
            session.dragTo(null, listOf(Change(Target.Rotation(mover, axis), written)))
        }
    }
}

/** How many times [mover] grows about its own origin. */
@Composable
private fun ScaleField(session: Session, mover: Mover.Volume) {
    val written = session.part.featureOrNull(mover.feature)?.scale ?: return
    val values = parametersInScope(session)
    NumberField(SCALE, written, expressionCheck(values, Dimension.NONE), { session.dragTo(mover.feature, listOf(Change(Target.Grow, it))) })
}

/** The move tool's rows and actions. */
val LOCATION_ROW: String get() = Language.spoken.location()
val ROTATION_ROW: String get() = Language.spoken.rotation()
val PICK_AXIS: String get() = Language.spoken.pickAxis()
val PICK_PIVOT: String get() = Language.spoken.pickPivot()
val POINT_TO_POINT: String get() = Language.spoken.pointToPoint()

/** The row naming what the move tool moves, and what it says while that is nothing. */
val MOVING: String get() = Language.spoken.moving()
val NOTHING_PICKED: String get() = Language.spoken.nothingPickWhatToMove()

/** The row naming what the scale tool scales, and what it says while that is nothing. */
val SCALING: String get() = Language.spoken.scaling()
val NOTHING_TO_SCALE: String get() = Language.spoken.nothingPickAVolumeToScale()
private val SCALE: String get() = Language.spoken.scale()
