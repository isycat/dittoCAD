package dittocad.ui

import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.compose.ditto.Tool
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint

/** Marks the action bar's surface while it offers the open sketch's tools. */
const val SKETCH_BAR = "sketch-bar"

/**
 * What the open sketch offers: its drawing tools, the one drawing lit; the constraints that can be put on what is
 * picked; and the ways out, each once: extruding it and cutting with it, where nothing or only regions are picked, and
 * finishing it. How defined it is stands in its inspector; splitting curves off is on their menu.
 */
internal fun sketchTools(workspace: Workspace, session: Session): List<List<Tool>> {
    val mode = session.view.sketch
    val feature = mode.feature ?: return emptyList()
    fun run(id: String, title: String, icon: ImageVector, lit: Boolean = false, enabled: Boolean = true) =
        Tool(title, icon, keysFor(workspace, id), lit, enabled) { workspace.runCommand(id) }
    val drawing = SketchTool.entries.filter { it.listed }.map { tool ->
        val ways = SketchWays.of(tool)
        if (ways == null) {
            Tool(tool.title, SketchCommands.toolIcon(tool), keysFor(workspace, SketchCommands.toolCommand(tool)), mode.tool == tool) {
                mode.choose(tool)
            }
        } else {
            // Its other ways on its hold menu: a circle from 2 or 3 points, a centre rectangle, an arc from 3 points (report 503).
            val title = if (tool == SketchTool.FILLET) Language.spoken.filletOrChamfer() else tool.title
            heldTool(workspace, ways, SketchCommands.toolIcon(tool), title, lit = mode.tool in SketchWays.tools(ways))
        }
    }
    // Lit while waiting for what it needs; never greyed out for want of picks (report 351).
    val constraining = ConstraintKind.entries.map { kind ->
        run(
            SketchCommands.constraintCommand(kind),
            kind.title,
            kind.icon,
            mode.arming == kind,
        )
    }
    val looking = listOf(
        run(SketchCommands.DRAW_3D, "3D: draw lines off the plane", Icons.Outlined.ViewInAr, mode.threeD),
        run(SketchCommands.LOOK_AT_PLANE, "Look at plane", Icons.Outlined.CropFree, mode.lookedFrom != null),
        run(SketchCommands.CONSTRUCTION, "Construction", Icons.Outlined.LineStyle, mode.construction),
    )
    val copying = listOf(
        SketchCommands.OFFSET to Icons.Outlined.FilterNone,
        SketchCommands.MIRROR to Icons.Outlined.Flip,
    ).map { (id, icon) ->
        val command = workspace.commandsById[id]
        run(
            id,
            command?.title.orEmpty(),
            icon,
            id == SketchCommands.OFFSET && mode.tool == SketchTool.OFFSET,
            command?.available?.invoke(workspace) == true,
        )
    }
    // What the points picked draw, offered only while they are what it takes (report 532).
    val pointed = PointDrawing.entries.map { SketchCommands.pointDrawingCommand(it) to it }
        .filter { (id, _) -> workspace.commandsById[id]?.available?.invoke(workspace) == true }
        .map { (id, drawing) -> run(id, drawing.title, SketchCommands.toolIcon(drawing.tool)) }
    // Made from the sketch or its picked regions: offered only where what is picked is regions, or nothing. All four
    // ways a sketch makes a volume stand here, so none is hidden in a menu (report 502); Sweep with no path yet waits
    // for the curves or edges clicked next, as a face's does.
    val making = SWEEP_BUTTONS.takeIf { mode.picked.all { it is SketchItem.Region } }.orEmpty().map { (sweep, id, icon) ->
        Tool(sweep.title, icon, keysFor(workspace, id)) { session.sweepSketch(feature, sweep) }
    }
    val finish = Tool("Finish", Icons.Outlined.Check, keysFor(workspace, SketchCommands.FINISH)) { mode.open(null) }
    return listOf(drawing, constraining + looking + copying + pointed, making + finish)
}

/** What a sketch makes a volume by, on its bar: the way, its command and its icon, as the action bar shows them. */
private val SWEEP_BUTTONS = listOf(
    Triple(Sweep.EXTRUDE, SketchCommands.EXTRUDE, Icons.Outlined.Upload),
    Triple(Sweep.CUT, SketchCommands.CUT, Icons.Outlined.ContentCut),
    Triple(Sweep.REVOLVE, SketchCommands.REVOLVE, Icons.Outlined.Autorenew),
    Triple(Sweep.SWEEP, SketchCommands.SWEEP, Icons.Outlined.Timeline),
)

/** What [sweep] is drawn with, as its button is. */
internal fun sweepIcon(sweep: Sweep): ImageVector = SWEEP_BUTTONS.first { it.first == sweep }.third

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
