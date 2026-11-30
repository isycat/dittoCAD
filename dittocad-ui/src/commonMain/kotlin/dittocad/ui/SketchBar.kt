package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.LineStyle
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.evaluation.SolvedSketch

/** Marks the action bar's surface while it offers the open sketch's tools. */
const val SKETCH_BAR = "sketch-bar"

/**
 * What the open sketch offers: its drawing tools, the one drawing lit; the constraints that can be put on what is
 * picked; and the ways out, each once: extruding it and cutting with it, where nothing or only regions are picked, and
 * finishing it. How defined it is stands in its inspector; splitting curves off is on their menu. The contents alone,
 * for whichever bar holds them.
 */
@Composable
fun RowScope.SketchActions(workspace: Workspace, session: Session) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    SketchTool.entries.filter { it.listed }.forEach { tool ->
        val description = tool.title + keysOf(workspace, SketchCommands.toolCommand(tool))
        val ways = SketchWays.of(tool)
        if (ways == null) {
            ToolButton(SketchCommands.toolIcon(tool), description, mode.tool == tool) { mode.choose(tool) }
        } else {
            // Its other ways on its hold menu: a circle from 2 or 3 points, a centre rectangle, an arc from 3 points (report 503).
            HoldToolButton(
                workspace,
                ways,
                SketchCommands.toolIcon(tool),
                description,
                enabled = true,
                lit =
                mode.tool in SketchWays.tools(ways),
            )
        }
    }
    Divider()
    // Lit while waiting for what it needs; never greyed out for want of picks (report 351).
    ConstraintKind.entries.forEach { kind ->
        val command = SketchCommands.constraintCommand(kind)
        ToolButton(kind.icon, kind.title + keysOf(workspace, command), lit = mode.arming == kind) { workspace.runCommand(command) }
    }
    ToolButton(Icons.Outlined.ViewInAr, "3D: draw lines off the plane" + keysOf(workspace, SketchCommands.DRAW_3D), lit = mode.threeD) {
        workspace.runCommand(SketchCommands.DRAW_3D)
    }
    ToolButton(Icons.Outlined.CropFree, "Look at plane" + keysOf(workspace, SketchCommands.LOOK_AT_PLANE), lit = mode.lookedFrom != null) {
        workspace.runCommand(SketchCommands.LOOK_AT_PLANE)
    }
    ToolButton(Icons.Outlined.LineStyle, "Construction" + keysOf(workspace, SketchCommands.CONSTRUCTION), lit = mode.construction) {
        workspace.runCommand(SketchCommands.CONSTRUCTION)
    }
    listOf(
        SketchCommands.OFFSET to Icons.Outlined.FilterNone,
        SketchCommands.MIRROR to Icons.Outlined.Flip,
    ).forEach { (id, icon) ->
        val command = workspace.commandsById[id]
        ToolButton(
            icon,
            command?.title.orEmpty() + keysOf(workspace, id),
            lit = id == SketchCommands.OFFSET && mode.tool == SketchTool.OFFSET,
            enabled =
            command?.available?.invoke(workspace) == true,
        ) {
            workspace.runCommand(id)
        }
    }
    // What the points picked draw, offered only while they are what it takes (report 532).
    PointDrawing.entries.map { SketchCommands.pointDrawingCommand(it) to it }.forEach { (id, drawing) ->
        if (workspace.commandsById[id]?.available?.invoke(workspace) == true) {
            ToolButton(SketchCommands.toolIcon(drawing.tool), drawing.title + keysOf(workspace, id), lit = false) {
                workspace.runCommand(id)
            }
        }
    }
    Divider()
    // Made from the sketch or its picked regions: offered only where what is picked is regions, or nothing. All four
    // ways a sketch makes a volume stand here, so none is hidden in a menu (report 502); Sweep with no path yet waits
    // for the curves or edges clicked next, as a face's does (owner, 2026-11-20).
    if (mode.picked.all { it is SketchItem.Region }) {
        SWEEP_BUTTONS.forEach { (sweep, id, icon) ->
            ToolButton(icon, sweep.title + keysOf(workspace, id), lit = false) { session.sweepSketch(feature, sweep) }
        }
    }
    ToolButton(Icons.Outlined.Check, "Finish" + keysOf(workspace, SketchCommands.FINISH), lit = false) { mode.open(null) }
}

/** What a sketch makes a volume by, on its bar: the way, its command and its icon, as the action bar shows them. */
private val SWEEP_BUTTONS = listOf(
    Triple(Sweep.EXTRUDE, SketchCommands.EXTRUDE, Icons.Outlined.Upload),
    Triple(Sweep.CUT, SketchCommands.CUT, Icons.Outlined.ContentCut),
    Triple(Sweep.REVOLVE, SketchCommands.REVOLVE, Icons.Outlined.Autorenew),
    Triple(Sweep.SWEEP, SketchCommands.SWEEP, Icons.Outlined.Timeline),
)

@Composable
private fun Divider() =
    VerticalDivider(Modifier.height(DIVIDER).padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** Adds [constraint] to sketch [feature], from what was picked, which it then lets go; a conflict it makes is asked about. */
fun Session.constrain(feature: FeatureId, constraint: SketchConstraint) {
    val index = sketchOf(this, feature)?.constraints?.size ?: return
    editSketch(feature) { it.constrained(constraint) }
    view.sketch.added = index
    view.sketch.pick(null, adding = false)
}

/**
 * Adds the constraint of [kind] that what is picked in sketch [feature] makes; where the picks make none, waits for
 * what it needs, keeping the picks that are a start on it, or with [kind] already waiting stops waiting.
 */
fun Session.constrainOrArm(kind: ConstraintKind, feature: FeatureId) {
    val mode = view.sketch
    val made = SketchCommands.constraintFor(kind, this, feature)
    val sketch = sketchOf(this, feature)
    val solved = evaluation.sketches[feature]
    when {
        made != null -> constrain(feature, made)
        mode.arming == kind -> mode.arm(null)
        sketch != null && solved != null -> {
            val kept = mode.picked.takeIf { kind.accepts(it, sketch, solved) }.orEmpty()
            mode.arm(kind)
            if (kept != mode.picked) mode.picked = kept
        }
    }
}

/** Adds the constraint the armed tool's picks in sketch [feature] make; true where they made one. */
fun Session.constrainArmed(feature: FeatureId): Boolean {
    val kind = view.sketch.arming ?: return false
    val made = SketchCommands.constraintFor(kind, this, feature) ?: return false
    constrain(feature, made)
    return true
}

private val DIVIDER = 28.dp
