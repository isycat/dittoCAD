package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Adjust
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Commit
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Height
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.LineStyle
import androidx.compose.material.icons.outlined.LinearScale
import androidx.compose.material.icons.outlined.Looks
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.splittingSketch
import dittocad.viewport.FaceKey

/** The commands that make, draw and constrain sketches. */
object SketchCommands {
    const val NEW_SKETCH = "sketch.new"
    const val SKETCH_ON = "sketch.on"
    const val EXTRUDE = "sketch.extrude"
    const val CUT = "sketch.cut"
    const val REVOLVE = "sketch.revolve"
    const val SWEEP = "sketch.sweep"
    const val FINISH = "sketch.finish"
    const val MIRROR = "sketch.mirror"
    const val OFFSET = "sketch.offset"
    const val CONSTRUCTION = "sketch.construction"
    const val SPLIT = "sketch.split"
    const val SPLIT_BY_REGION = "sketch.split-by-region"
    const val IMPORT_DXF = "sketch.import-dxf"
    const val EXPORT_DXF = "sketch.export-dxf"

    /** The command that draws with [tool]. */
    fun toolCommand(tool: SketchTool) = "sketch.tool.${tool.name.lowercase()}"

    /** The command that adds [kind] of constraint to what is picked. */
    fun constraintCommand(kind: ConstraintKind) = "sketch.constrain.${kind.name.lowercase()}"

    /** The commands that sweep a sketch into a volume or a cut. */
    val SWEEPS = setOf(EXTRUDE, CUT, REVOLVE, SWEEP)

    private const val SKETCH = "Sketch"
    private const val CREATE = "Create"

    /** The sketch open in the part in front, with the part. */
    private fun Workspace.openSketch(): Pair<Session, FeatureId>? = front?.let { session ->
        session.view.sketch.feature?.let { session to it }
    }

    /** The curves picked in the open sketch, to offset, whatever else is picked with them, as a box picks corners too. */
    private fun Workspace.offsetPicked(): List<dittocad.model.document.SketchCurve>? = openSketch()?.let { (part, sketch) ->
        sketchOf(part, sketch)?.let { definition ->
            part.view.sketch.picked.filterIsInstance<SketchItem.Curve>().mapNotNull { item ->
                definition.curves.firstOrNull {
                    it.id ==
                        item.id
                }
            }
                .takeIf { it.isNotEmpty() }
        }
    }

    /** The curves picked in the open sketch to split into a sketch of their own: some of its curves, not all. */
    private fun Workspace.splitPicked(): Set<dittocad.model.document.SketchCurveId>? = openSketch()?.let { (part, sketch) ->
        val curves = sketchOf(part, sketch)?.curves.orEmpty().map { it.id }.toSet()
        part.view.sketch.picked.filterIsInstance<SketchItem.Curve>().map { it.id }.toSet().takeIf { it.isNotEmpty() && it != curves }
    }

    /** The mirror what is picked in the open sketch asks for, if any. */
    private fun Workspace.mirrorPicked(): Mirror? = openSketch()?.let { (part, sketch) ->
        sketchOf(part, sketch)?.let { mirrorOf(it, part.view.sketch.picked) }
    }

    /** The sketch to sweep: the one open, or the one selected. */
    private fun Workspace.sketchToSweep(): Pair<Session, FeatureId>? = openSketch() ?: front?.let { session ->
        (session.view.selection as? Selection.Feature)?.id?.takeIf { sketchOf(session, it) != null }?.let { session to it }
    }

    /** Where the selection would put a new sketch: on the flat face picked, or on the construction plane selected. */
    private fun Session.sketchPlaceOfSelection(): (() -> Unit)? {
        flatFaceOf(view.selection)?.let { face -> return { newSketch(faceLink = linkTo(BodyId(face.body), face.face.name)) } }
        // Any construction plane, however it is placed: by a principal plane, three points or a face.
        val feature = (view.selection as? Selection.Feature)?.id ?: return null
        return if (evaluation.datums[feature] is DatumGeometry.Plane) ({ newSketch(on = feature) }) else null
    }

    /** The flat face picked in the part in front, outside a sketch, to extrude. */
    private fun Workspace.faceToExtrude(): Pair<Session, FaceKey>? = front?.takeIf { it.view.sketch.feature == null }?.let { session ->
        session.flatFacePicked()?.let { session to it }
    }

    private fun Workspace.placingAllowed() = front?.let { it.view.sketch.feature == null } == true

    private fun sweep(sweep: Sweep, icon: ImageVector, id: String) =
        Command(id, sweep.title, CREATE, icon, forSelection = true, available = { it.sketchToSweep() != null }) {
            val (part, sketch) = checkNotNull(it.sketchToSweep())
            part.sweepSketch(sketch, sweep)
        }

    val ALL: List<Command> = listOf(
        // A sketch goes where the selection says, else on the plane or face picked next in the view.
        Command(NEW_SKETCH, "New sketch", CREATE, Icons.Outlined.Draw, available = { it.placingAllowed() }) {
            val part = checkNotNull(it.front)
            part.sketchPlaceOfSelection()?.invoke() ?: part.view.sketch.place(!part.view.sketch.placing)
        },
        Command(SKETCH_ON, "Sketch on it", CREATE, Icons.Outlined.Draw, forSelection = true, available = {
            it.placingAllowed() && it.front?.sketchPlaceOfSelection() != null
        }) { checkNotNull(checkNotNull(it.front).sketchPlaceOfSelection()).invoke() },
        // The sketch open or selected, else the flat face picked, its new volume following the face.
        Command(EXTRUDE, Sweep.EXTRUDE.title, CREATE, Icons.Outlined.Upload, forSelection = true, available = {
            it.sketchToSweep() != null || it.faceToExtrude() != null
        }) { workspace ->
            workspace.sketchToSweep()?.let { (part, sketch) -> part.sweepSketch(sketch, Sweep.EXTRUDE) }
                ?: checkNotNull(workspace.faceToExtrude()).let { (part, face) -> part.extrudeFrom(face) }
        },
        sweep(Sweep.CUT, Icons.Outlined.ContentCut, CUT),
        sweep(Sweep.REVOLVE, Icons.Outlined.Autorenew, REVOLVE),
        // Along the path of another sketch's curves, offered where there is one.
        Command(SWEEP, Sweep.SWEEP.title, CREATE, Icons.Outlined.Timeline, forSelection = true, available = { workspace ->
            workspace.sketchToSweep()?.let { (part, sketch) -> part.pathFor(sketch) } != null
        }) {
            val (part, sketch) = checkNotNull(it.sketchToSweep())
            part.sweepSketch(sketch, Sweep.SWEEP)
        },
        // The curves picked moved into a sketch of their own, inside the one open, which opens.
        Command(SPLIT, "Split into a sketch", SKETCH, Icons.AutoMirrored.Outlined.CallSplit, forSelection = true, available = {
            it.splitPicked() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val curves = checkNotNull(workspace.splitPicked())
            // A sweep whose regions the split would tear between the two sketches keeps its outline, frozen.
            val (next, child) = part.part.keepingTorn(sketch, curves, part.evaluation).splittingSketch(sketch, curves)
            // Named after the sketch it came out of, numbered past every name taken, so the two are told apart.
            val name = freeName(next.feature(sketch).name, next.features.filter { it.id != child }.map { it.name })
            part.change(next.updating(child) { it.copy(name = name) })
            part.openSketch(child)
        },
        // A sweep of regions apart from each other made one sweep per group of regions that share edges, side by side in a
        // composed element (owner report 316).
        Command(
            SPLIT_BY_REGION,
            "Split into one per region",
            CREATE,
            Icons.AutoMirrored.Outlined.CallSplit,
            forSelection = true,
            available = {
                it.front?.let { part -> (part.view.selection as? Selection.Feature)?.id?.let(part::regionGroupsOf) } != null
            },
        ) { workspace ->
            val part = checkNotNull(workspace.front)
            val feature = (part.view.selection as Selection.Feature).id
            part.splitByRegions(feature)
        },
        // The curves picked made construction curves, or back; with none picked, construction drawing on or off.
        Command(CONSTRUCTION, "Construction", SKETCH, Icons.Outlined.LineStyle, available = { it.openSketch() != null }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val mode = part.view.sketch
            val picked = mode.picked.filterIsInstance<SketchItem.Curve>().map { it.id }.toSet()
            if (picked.isEmpty()) {
                mode.construction = !mode.construction
            } else {
                part.editSketch(sketch) { definition ->
                    // All picked become construction curves, unless all already are: then all bound regions again.
                    val all = definition.curves.filter { it.id in picked }.all { it.construction }
                    definition.copy(curves = definition.curves.map { if (it.id in picked) it.asConstruction(!all) else it })
                }
            }
        },
        // The curves picked drawn again alongside, outward, held that far off them.
        Command(OFFSET, "Offset", SKETCH, Icons.Outlined.FilterNone, forSelection = true, available = {
            it.offsetPicked() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val curves = checkNotNull(workspace.offsetPicked())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            part.editSketch(sketch) { it.offset(solved, curves) }
            part.view.sketch.pick(null, adding = false)
        },
        // The curves picked first drawn again across the line picked last.
        Command(MIRROR, "Mirror", SKETCH, Icons.Outlined.Flip, forSelection = true, available = {
            it.mirrorPicked() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val mirror = checkNotNull(workspace.mirrorPicked())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            part.editSketch(sketch) { it.mirrored(solved, mirror) }
            part.view.sketch.pick(null, adding = false)
        },
        Command(IMPORT_DXF, "Import DXF…", SKETCH, Icons.Outlined.FolderOpen, available = { it.files != null && it.openSketch() != null }) {
            val (part, sketch) = checkNotNull(it.openSketch())
            checkNotNull(it.files).request(FileRequest.ImportSketch(part, sketch))
        },
        Command(EXPORT_DXF, "Export DXF…", SKETCH, Icons.Outlined.SaveAs, available = { it.files != null && it.openSketch() != null }) {
            val (part, sketch) = checkNotNull(it.openSketch())
            checkNotNull(it.files).request(FileRequest.ExportSketch(part, sketch))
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
            available = { workspace -> workspace.openSketch()?.let { (part, sketch) -> constraintFor(kind, part, sketch) } != null },
        ) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            part.constrain(sketch, checkNotNull(constraintFor(kind, part, sketch)))
        }
    }

    fun toolIcon(tool: SketchTool): ImageVector = when (tool) {
        SketchTool.SELECT -> Icons.Outlined.NearMe
        SketchTool.LINE -> Icons.AutoMirrored.Outlined.ShowChart
        SketchTool.RECTANGLE -> Icons.Outlined.CropSquare
        SketchTool.CIRCLE -> Icons.Outlined.RadioButtonUnchecked
        SketchTool.ARC -> Icons.Outlined.Looks
        SketchTool.TRIM -> Icons.AutoMirrored.Outlined.Backspace
        SketchTool.FILLET -> Icons.Outlined.RoundedCorner
    }

    /** The flat face picked on its own, by the name its feature gave it, for a new sketch to be drawn on. */
    private fun flatFaceOf(selection: Selection): FaceKey? =
        (selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { it.face.surface is Plane && toolOf(it.body) == null }

    /** The constraint of [kind] on what is picked in sketch [feature] of [part], or null where the picks do not take it. */
    fun constraintFor(kind: ConstraintKind, part: Session, feature: FeatureId): SketchConstraint? {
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
    COLLINEAR("In line", Icons.Outlined.LinearScale) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Collinear(a.id, b.id) }
    },
    SYMMETRIC("Mirrored about the line", Icons.Outlined.Compare) {
        override fun of(picks: Picks, solved: SolvedSketch) = if (picks.count == POINTS_AND_LINE && picks.points.size == 2 &&
            picks.lines.size == 1
        ) {
            SketchConstraint.Symmetric(picks.points[0], picks.points[1], picks.lines[0].id)
        } else {
            null
        }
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
            // Two lines: the angle between their arms, as it is now.
            picks.count == 2 && picks.lines.size == 2 -> angle(picks.lines[0], picks.lines[1], solved)
            else -> null
        }
    },
    ;

    /** The constraint of this kind on [picks], or null when they are not what it needs. */
    abstract fun of(picks: Picks, solved: SolvedSketch): SketchConstraint?
}

// Two points and the line they are mirrored about.
private const val POINTS_AND_LINE = 3

private fun Picks.oneLine(): SketchCurve.Line? = lines.singleOrNull()?.takeIf { count == 1 }

/** A distance from [a] to [b] that starts at how far apart they are now. */
private fun distance(a: SketchPointId, b: SketchPointId, solved: SolvedSketch): SketchConstraint? {
    val from = solved.geometry.points[a]
    val to = solved.geometry.points[b]
    return if (from == null || to == null) null else SketchConstraint.Distance(a, b, startingSize(from.distanceTo(to)))
}

/** The angle between lines [a] and [b] that starts at the angle between their arms now; none between parallel lines. */
private fun angle(a: SketchCurve.Line, b: SketchCurve.Line, solved: SolvedSketch): SketchConstraint? =
    armsOf(a, b, solved)?.takeIf { it.vertex != null }?.let { SketchConstraint.Angle(a.id, b.id, startingAngle(it.between)) }

private fun Picks.twoLines(): Pair<SketchCurve.Line, SketchCurve.Line>? = lines.takeIf {
    count == 2 && it.size == 2
}?.let { it[0] to it[1] }

/**
 * What the selection offers, in the status line and first in the right button's menu. While a sketch is open its bar
 * offers what can be done in it, so nothing of the sketch's is offered twice.
 */
fun Workspace.selectionActions(): List<Command> {
    val sketching = front?.view?.sketch?.feature != null
    return commands.filter { it.forSelection && it.available(this) && !(sketching && it.id in SketchCommands.SWEEPS) }
}
