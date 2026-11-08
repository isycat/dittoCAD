package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Adjust
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Commit
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Height
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.Looks
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.kernel.geometry.Plane
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.baseOf

/** The commands that make, draw and constrain sketches. */
object SketchCommands {
    const val NEW_SKETCH = "sketch.new"
    const val EXTRUDE = "sketch.extrude"
    const val FINISH = "sketch.finish"

    /** The command that draws with [tool]. */
    fun toolCommand(tool: SketchTool) = "sketch.tool.${tool.name.lowercase()}"

    /** The command that adds [kind] of constraint to what is picked. */
    fun constraintCommand(kind: ConstraintKind) = "sketch.constrain.${kind.name.lowercase()}"

    private const val SKETCH = "Sketch"
    private const val CREATE = "Create"

    /** The sketch open in the part in front, with the part. */
    private fun Workspace.openSketch(): Pair<Session, FeatureId>? = front?.let { part -> part.view.sketch.feature?.let { part to it } }

    /** The sketch to sweep: the one open, or the one selected. */
    private fun Workspace.sketchToSweep(): Pair<Session, FeatureId>? = openSketch() ?: front?.let { part ->
        (part.view.selection as? Selection.Feature)?.id?.takeIf { sketchOf(part, it) != null }?.let { part to it }
    }

    val ALL: List<Command> = listOf(
        Command(NEW_SKETCH, "New sketch", CREATE, Icons.Outlined.Draw, available = { it.front != null && it.openSketch() == null }) {
            val part = checkNotNull(it.front)
            part.newSketch(face = flatFaceOf(part.view.selection))
        },
        Command(EXTRUDE, "Extrude the sketch", CREATE, Icons.Outlined.Upload, forSelection = true, available = {
            it.sketchToSweep() != null
        }) {
            val (part, sketch) = checkNotNull(it.sketchToSweep())
            part.extrudeSketch(sketch)
        },
        Command(FINISH, "Finish the sketch", SKETCH, Icons.Outlined.Check, available = { it.openSketch() != null }) {
            checkNotNull(it.front).view.sketch.open(null)
        },
    ) + SketchTool.entries.map { tool ->
        Command(toolCommand(tool), tool.title, SKETCH, toolIcon(tool), available = { it.openSketch() != null }) {
            checkNotNull(it.front).view.sketch.use(tool)
        }
    } + ConstraintKind.entries.map { kind ->
        Command(
            constraintCommand(kind),
            kind.title,
            SKETCH,
            kind.icon,
            forSelection = true,
            available = { workspace -> workspace.openSketch()?.let { (part, sketch) -> constraintFor(kind, part, sketch) } != null },
        ) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val constraint = checkNotNull(constraintFor(kind, part, sketch))
            part.editSketch(sketch) { it.constrained(constraint) }
            part.view.sketch.pick(null, adding = false)
        }
    }

    fun toolIcon(tool: SketchTool): ImageVector = when (tool) {
        SketchTool.SELECT -> Icons.Outlined.NearMe
        SketchTool.LINE -> Icons.AutoMirrored.Outlined.ShowChart
        SketchTool.RECTANGLE -> Icons.Outlined.CropSquare
        SketchTool.CIRCLE -> Icons.Outlined.RadioButtonUnchecked
        SketchTool.ARC -> Icons.Outlined.Looks
    }

    /** The flat face picked on its own, by the name its feature gave it, for a new sketch to be drawn on. */
    private fun flatFaceOf(selection: Selection): FaceReference? =
        (selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { it.face.surface is Plane }?.let { baseOf(it.face.name) }

    private fun constraintFor(kind: ConstraintKind, part: Session, feature: FeatureId): SketchConstraint? {
        val sketch = sketchOf(part, feature) ?: return null
        val solved = part.evaluation.sketches[feature] ?: return null
        return kind.of(Picks(part.view.sketch.picked, sketch), solved)
    }
}

/** What is picked in a sketch, read as points, lines and circles or arcs. */
class Picks(items: List<SketchItem>, sketch: SketchDefinition) {
    val points = items.filterIsInstance<SketchItem.Point>().map { it.id }
    private val curves = items.filterIsInstance<SketchItem.Curve>().mapNotNull { item -> sketch.curves.firstOrNull { it.id == item.id } }
    val lines = curves.filterIsInstance<SketchCurve.Line>()
    val rounds = curves.filterNot { it is SketchCurve.Line }
    val count = items.size
}

/** The constraints a sketch's picks can take, each with what it needs picked. */
enum class ConstraintKind(val title: String, val icon: ImageVector) {
    HORIZONTAL("Level", Icons.Outlined.HorizontalRule) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.oneLine()?.let { SketchConstraint.Horizontal(it.id) }
    },
    VERTICAL("Upright", Icons.Outlined.Height) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.oneLine()?.let { SketchConstraint.Vertical(it.id) }
    },
    PARALLEL("Parallel", Icons.Outlined.Pause) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Parallel(a.id, b.id) }
    },
    PERPENDICULAR("Square to each other", Icons.Outlined.SquareFoot) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Perpendicular(a.id, b.id) }
    },
    EQUAL("Equal", Icons.Outlined.DragHandle) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.count != 2 -> null
            picks.lines.size == 2 -> SketchConstraint.Equal(picks.lines[0].id, picks.lines[1].id)
            picks.rounds.size == 2 -> SketchConstraint.Equal(picks.rounds[0].id, picks.rounds[1].id)
            else -> null
        }
    },
    COINCIDENT("Coincident", Icons.Outlined.Adjust) {
        override fun of(picks: Picks, solved: SolvedSketch) =
            picks.points.takeIf { picks.count == 2 && it.size == 2 }?.let { (a, b) -> SketchConstraint.Coincident(a, b) }
    },
    TANGENT("Touching", Icons.Outlined.RadioButtonChecked) {
        override fun of(picks: Picks, solved: SolvedSketch) = if (picks.count == 2 && picks.lines.size == 1 &&
            picks.rounds.size == 1
        ) {
            SketchConstraint.Tangent(picks.lines[0].id, picks.rounds[0].id)
        } else {
            null
        }
    },
    ON_CURVE("On the curve", Icons.Outlined.Commit) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? {
            val curve = (picks.lines + picks.rounds).singleOrNull()
            return if (picks.count == 2 && picks.points.size == 1 &&
                curve != null
            ) {
                SketchConstraint.OnCurve(picks.points[0], curve.id)
            } else {
                null
            }
        }
    },
    FIXED("Fixed", Icons.Outlined.PushPin) {
        override fun of(picks: Picks, solved: SolvedSketch) =
            picks.points.singleOrNull()?.takeIf { picks.count == 1 }?.let { SketchConstraint.Fixed(it) }
    },
    DIMENSION("Dimension", Icons.Outlined.Straighten) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.count == 1 && picks.lines.size == 1 -> picks.lines[0].let { distance(it.start, it.end, solved) }
            picks.count == 1 && picks.rounds.size == 1 -> picks.rounds[0].let { round ->
                solved.geometry.radii[round.id]?.let { SketchConstraint.Radius(round.id, startingSize(it)) }
            }
            picks.count == 2 && picks.points.size == 2 -> distance(picks.points[0], picks.points[1], solved)
            else -> null
        }
    },
    ;

    /** The constraint of this kind on [picks], or null when they are not what it needs. */
    abstract fun of(picks: Picks, solved: SolvedSketch): SketchConstraint?
}

private fun Picks.oneLine(): SketchCurve.Line? = lines.singleOrNull()?.takeIf { count == 1 }

/** A distance from [a] to [b] that starts at how far apart they are now. */
private fun distance(a: SketchPointId, b: SketchPointId, solved: SolvedSketch): SketchConstraint? {
    val from = solved.geometry.points[a]
    val to = solved.geometry.points[b]
    return if (from == null || to == null) null else SketchConstraint.Distance(a, b, startingSize(from.distanceTo(to)))
}

private fun Picks.twoLines(): Pair<SketchCurve.Line, SketchCurve.Line>? = lines.takeIf {
    count == 2 && it.size == 2
}?.let { it[0] to it[1] }
