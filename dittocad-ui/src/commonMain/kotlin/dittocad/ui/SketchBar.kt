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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.LineStyle
import androidx.compose.material.icons.outlined.Upload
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

/** Marks how defined the open sketch is, in its bar; a click picks what can still move. */
const val SKETCH_FREEDOM = "sketch-freedom"

/** Marks the question a constraint that over-constrains its sketch asks. */
const val CONFLICT_PROMPT = "conflict-prompt"

/**
 * What the open sketch offers: its drawing tools, the one drawing lit; the constraints that can be put on what is
 * picked; how defined the sketch is, a click on which picks what can still move; and the ways out, each once:
 * extruding it, cutting with it, and finishing it. The contents alone, for whichever bar holds them.
 */
@Composable
fun RowScope.SketchActions(workspace: Workspace, session: Session) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    SketchTool.entries.filter { it.listed }.forEach { tool ->
        ToolButton(SketchCommands.toolIcon(tool), tool.title + keysOf(workspace, SketchCommands.toolCommand(tool)), mode.tool == tool) {
            mode.use(tool)
        }
    }
    Divider()
    // Lit while waiting for what it needs; never greyed out for want of picks (report 351).
    ConstraintKind.entries.forEach { kind ->
        val command = SketchCommands.constraintCommand(kind)
        ToolButton(kind.icon, kind.title + keysOf(workspace, command), lit = mode.arming == kind) { workspace.runCommand(command) }
    }
    ToolButton(Icons.Outlined.LineStyle, "Construction" + keysOf(workspace, SketchCommands.CONSTRUCTION), lit = mode.construction) {
        workspace.runCommand(SketchCommands.CONSTRUCTION)
    }
    listOf(
        SketchCommands.USE_OUTLINE to Icons.Outlined.CropFree,
        SketchCommands.OFFSET to Icons.Outlined.FilterNone,
        SketchCommands.MIRROR to Icons.Outlined.Flip,
        SketchCommands.SPLIT to Icons.AutoMirrored.Outlined.CallSplit,
    ).forEach { (id, icon) ->
        val command = workspace.commands.firstOrNull { it.id == id }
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
    Divider()
    session.evaluation.sketches[feature]?.let { Freedom(session, it) }
    Divider()
    ToolButton(Icons.Outlined.Upload, Sweep.EXTRUDE.title + keysOf(workspace, SketchCommands.EXTRUDE), lit = false) {
        session.sweepSketch(feature, Sweep.EXTRUDE)
    }
    ToolButton(Icons.Outlined.ContentCut, Sweep.CUT.title + keysOf(workspace, SketchCommands.CUT), lit = false) {
        session.sweepSketch(feature, Sweep.CUT)
    }
    ToolButton(Icons.Outlined.Check, "Finish" + keysOf(workspace, SketchCommands.FINISH), lit = false) { mode.open(null) }
}

@Composable
private fun Divider() =
    VerticalDivider(Modifier.height(DIVIDER).padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)

/**
 * How defined the sketch is; where something can still move, a click opens the list of what can, each named as the
 * Elements panel names it, lit in the drawing while the pointer is on it, picked by a click, added with Shift.
 */
@Composable
private fun Freedom(session: Session, solved: SolvedSketch) {
    var listed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val free = freeItems(session, solved)
    val (text, colour) = when {
        solved.conflicting.isNotEmpty() -> "Over-constrained" to colors.error
        solved.freedom.count == 0 -> "Fully defined" to colors.onSurfaceVariant
        else -> "${solved.freedom.count} free" to colors.primary
    }
    val pick = Modifier.pointerTarget().clickable(enabled = free.isNotEmpty()) { listed = true }
    // As wide as its longest wording, so the buttons after it never move under the pointer as the sketch changes.
    Box(
        Modifier.testTag(SKETCH_FREEDOM).then(pick).widthIn(min = FREEDOM_WIDTH).padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = colour)
        if (listed && free.isNotEmpty()) FreeList(session, solved, free) { listed = false }
    }
}

/** Marks each row of the list of what can still move in a sketch. */
const val FREE_ROW = "free-row"

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FreeList(session: Session, solved: SolvedSketch, free: List<SketchItem>, close: () -> Unit) {
    val mode = session.view.sketch
    val names = sketchOf(session, mode.feature)?.let { SketchNames(it, solved) } ?: return
    DropdownMenu(expanded = true, onDismissRequest = {
        mode.hovered = null
        close()
    }) {
        ClosesOnEscape {
            mode.hovered = null
            close()
        }
        free.forEach { item ->
            val name = when (item) {
                is SketchItem.Point -> names.point(item.id)
                is SketchItem.Curve -> names.curve(item.id)
                is SketchItem.Constraint, is SketchItem.Region -> return@forEach
            }
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().testTag(FREE_ROW).padding(horizontal = 12.dp, vertical = 6.dp)
                    .onPointerEvent(PointerEventType.Enter) { mode.hovered = item }
                    .onPointerEvent(PointerEventType.Exit) { if (mode.hovered == item) mode.hovered = null }
                    .onPointerEvent(PointerEventType.Press) { mode.pick(item, adding = it.keyboardModifiers.isShiftPressed) },
            )
        }
    }
}

/** What can still move in the open sketch: its free points and the curves that move with them. */
fun freeItems(session: Session, solved: SolvedSketch): List<SketchItem> {
    val sketch = sketchOf(session, session.view.sketch.feature) ?: return emptyList()
    return solved.freedom.points.map { SketchItem.Point(it) } +
        sketch.curves.filter { curveIsFree(it, solved) }.map { SketchItem.Curve(it.id) }
}

/**
 * After a constraint was added that its sketch cannot hold with the others: which ones it conflicts with, and the
 * three ways on: take those out, keep the conflict to sort out later, or take the new one back.
 */
@Composable
fun ConflictPrompt(session: Session, feature: FeatureId) {
    val mode = session.view.sketch
    val sketch = sketchOf(session, feature)
    val solved = session.evaluation.sketches[feature]
    val added = mode.added?.takeIf { solved != null && it in solved.conflicting }
    if (added == null || sketch == null || solved == null) return
    val others = (solved.conflicting - added).sorted()
    val colors = MaterialTheme.colorScheme
    FloatingSurface(Modifier.padding(top = 8.dp).width(PROMPT_WIDTH).testTag(CONFLICT_PROMPT)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("This constraint over-constrains the sketch", style = MaterialTheme.typography.titleSmall, color = colors.error)
            Caption("It cannot hold together with:", Modifier.padding(top = 6.dp))
            val names = SketchNames(sketch, solved)
            others.mapNotNull { index -> sketch.constraints.getOrNull(index)?.let { index to it } }.forEach { (index, constraint) ->
                Text("${index + 1}. ${names.constraint(constraint)}", style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onClick = {
                    session.editSketch(feature) { it.copy(constraints = it.constraints.filterIndexed { index, _ -> index !in others }) }
                    mode.added = null
                }) { Text("Delete those") }
                TextButton(onClick = { mode.added = null }) { Text("Keep the conflict") }
                TextButton(onClick = {
                    session.editSketch(feature) { it.copy(constraints = it.constraints.filterIndexed { index, _ -> index != added }) }
                    mode.added = null
                }) { Text("Cancel") }
            }
        }
    }
}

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

/** Adds the constraint the armed tool's picks in sketch [feature] make, if they make one. */
fun Session.constrainArmed(feature: FeatureId) {
    val kind = view.sketch.arming ?: return
    SketchCommands.constraintFor(kind, this, feature)?.let { constrain(feature, it) }
}

private val DIVIDER = 28.dp
private val FREEDOM_WIDTH = 128.dp
private val PROMPT_WIDTH = 380.dp
