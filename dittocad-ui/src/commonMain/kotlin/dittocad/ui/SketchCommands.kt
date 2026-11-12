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
import androidx.compose.material.icons.outlined.CropFree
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
import androidx.compose.material.icons.outlined.LinkOff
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
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec2
import dittocad.model.document.BodyId
import dittocad.model.document.EquationCurve
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.outlineOf
import dittocad.model.evaluation.splittingSketch
import dittocad.model.evaluation.unlinking
import dittocad.model.evaluation.using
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
    const val FLIP_OFFSET = "sketch.flip-offset"
    const val USE_OUTLINE = "sketch.use-outline"
    const val UNLINK_CURVES = "sketch.unlink-curves"
    const val CONSTRUCTION = "sketch.construction"
    const val SPLIT = "sketch.split"
    const val SPLIT_BY_REGION = "sketch.split-by-region"
    const val IMPORT_DXF = "sketch.import-dxf"
    const val EXPORT_DXF = "sketch.export-dxf"
    const val EQUATION_CURVE = "sketch.equation-curve"

    /** The command that draws with [tool]. */
    fun toolCommand(tool: SketchTool) = "sketch.tool.${tool.name.lowercase()}"

    /** The command that adds [kind] of constraint to what is picked. */
    fun constraintCommand(kind: ConstraintKind) = "sketch.constrain.${kind.name.lowercase()}"

    /** The commands that sweep a sketch into a volume or a cut. */
    val SWEEPS = setOf(EXTRUDE, CUT, REVOLVE, SWEEP)

    private const val SKETCH = "Sketch"
    private const val CREATE = "Create"

    /** The commands that act only in an open sketch: their keys act there, unless a scheme says otherwise (report 366). */
    val IN_SKETCH: Set<String> by lazy { ALL.filter { it.category == SKETCH }.map { it.id }.toSet() }

    /** The sketch open in the part in front, with the part. */
    private fun Workspace.openSketch(): Pair<Session, FeatureId>? = front?.let { session ->
        session.view.sketch.feature?.let { session to it }
    }

    /** The curves picked in the open sketch, to offset, whatever else is picked with them, as a box picks corners too. */
    private fun Workspace.offsetPicked(): List<dittocad.model.document.SketchCurve>? = openSketch()?.let { (part, sketch) ->
        sketchOf(part, sketch)?.let { definition ->
            part.view.sketch.picked.filterIsInstance<SketchItem.Curve>().mapNotNull { item ->
                definition.curves.firstOrNull { it.id == item.id }
            }.filterNot { it is EquationCurve }.takeIf { it.isNotEmpty() }
        }
    }

    /**
     * The open sketch, the face it lies on as the part in front has it, and the edges round that face it does not use yet:
     * none where it lies on no face, or uses every edge round it.
     */
    private fun Workspace.outlineToUse(): OutlineToUse? = openSketch()?.let { (part, sketch) ->
        val link = sketchOf(part, sketch)?.faceLink ?: return@let null
        val solved = part.evaluation.sketches[sketch] ?: return@let null
        val taken = sketchOf(part, sketch)?.constraints.orEmpty().filterIsInstance<SketchConstraint.UsesEdge>().map { it.edge }.toSet()
        outlineOf(link, part.evaluation.bodies).filter { it.first !in taken }.takeIf { it.isNotEmpty() }?.let {
            OutlineToUse(part, sketch, it, solved.frame)
        }
    }

    /** The curves picked in the open sketch that are held on the model's edges, to unlink. */
    private fun Workspace.linkedPicked(): Set<SketchCurveId>? = openSketch()?.let { (part, sketch) ->
        val linked = sketchOf(part, sketch)?.constraints.orEmpty().filterIsInstance<SketchConstraint.UsesEdge>().map { it.curve }.toSet()
        part.view.sketch.picked.filterIsInstance<SketchItem.Curve>().map {
            it.id
        }.filter { it in linked }.toSet().takeIf { it.isNotEmpty() }
    }

    /** The offset picked in the open sketch, as its dimension or by one of its copies, by its index. */
    private fun Workspace.offsetToFlip(): Int? = openSketch()?.let { (part, sketch) ->
        val definition = sketchOf(part, sketch) ?: return@let null
        part.view.sketch.picked.firstNotNullOfOrNull { item ->
            when (item) {
                is SketchItem.Constraint -> item.index.takeIf { definition.constraints.getOrNull(it) is SketchConstraint.Offset }
                is SketchItem.Curve -> definition.constraints.indexOfFirst { it is SketchConstraint.Offset && it.curve == item.id }
                    .takeIf { it >= 0 }
                else -> null
            }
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
        // A curve a formula draws, its anchor on the sketch's origin, picked so the inspector opens on its formula.
        Command(EQUATION_CURVE, "Equation curve", SKETCH, EQUATION_ICON, available = { it.openSketch() != null }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            part.editSketch(sketch) { it.withEquationCurve(Vec2(0.0, 0.0)).first }
            // A curve added is the sketch's last.
            sketchOf(part, sketch)?.curves?.lastOrNull()?.let { part.view.sketch.picked = listOf(SketchItem.Curve(it.id)) }
        },
        // The curves picked drawn again alongside, outward, held that far off them by one size; with none picked, the
        // offset tool, which offsets the chain or loop clicked.
        Command(OFFSET, "Offset", SKETCH, Icons.Outlined.FilterNone, forSelection = true, available = {
            it.openSketch() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val mode = part.view.sketch
            val curves =
                workspace.offsetPicked()
                    ?: return@Command mode.use(if (mode.tool == SketchTool.OFFSET) SketchTool.SELECT else SketchTool.OFFSET)
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            part.editSketch(sketch) { it.offset(solved, curves) ?: it }
            mode.pick(null, adding = false)
        },
        // The offset picked, or the one a picked copy belongs to, drawn on the other side of what it copies.
        Command(FLIP_OFFSET, "Flip the offset's side", SKETCH, Icons.Outlined.SwapHoriz, forSelection = true, available = {
            it.offsetToFlip() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val index = checkNotNull(workspace.offsetToFlip())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            val flipped = sketchOf(part, sketch)?.flippedOffset(solved, index)
            if (flipped == null) {
                workspace.notices.notify(
                    Tab.Part(part),
                    Notice("The other side has no room: a circle or an arc there is smaller than the offset", failed = false),
                )
                return@Command
            }
            part.editSketch(sketch) { it.flippedOffset(solved, index) ?: it }
            part.view.sketch.pick(null, adding = false)
        },
        // A curve on each edge round the face the sketch lies on, held there as the model changes (report 352).
        Command(USE_OUTLINE, "Use the face's outline", SKETCH, Icons.Outlined.CropFree, available = {
            it.outlineToUse() != null
        }) { workspace ->
            val use = checkNotNull(workspace.outlineToUse())
            var unusable = 0
            use.part.editSketch(use.sketch) { definition -> definition.using(use.edges, use.frame).also { unusable = it.unusable }.sketch }
            if (unusable > 0) {
                val edges = if (unusable == 1) "1 edge of the face is" else "$unusable edges of the face are"
                workspace.notices.notify(
                    Tab.Part(use.part),
                    Notice("$edges neither straight nor round, so the sketch does not use them", failed = false),
                )
            }
        },
        // The curves picked held on the model's edges no more: each stays where it is, a curve like any other.
        Command(UNLINK_CURVES, "Unlink from the model", SKETCH, Icons.Outlined.LinkOff, forSelection = true, available = {
            it.linkedPicked() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val curves = checkNotNull(workspace.linkedPicked())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            part.editSketch(sketch) { it.unlinking(curves, solved.geometry) }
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
    ) + SketchTool.entries.filter { it.listed }.map { tool ->
        Command(toolCommand(tool), tool.title, SKETCH, toolIcon(tool), available = { it.openSketch() != null }) {
            checkNotNull(it.front).view.sketch.use(tool)
        }
    } + ConstraintKind.entries.map { kind ->
        // Offered whatever is picked: what is picked made the constraint at once, else the tool waits for the rest (report 351).
        Command(constraintCommand(kind), kind.title, SKETCH, kind.icon, available = { it.openSketch() != null }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            part.constrainOrArm(kind, sketch)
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
        SketchTool.OFFSET -> Icons.Outlined.FilterNone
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

/** The edges round the face [sketch] lies on in [part] that it does not use yet, and the plane it lies in, [frame]. */
private class OutlineToUse(
    val part: Session,
    val sketch: FeatureId,
    val edges: List<Pair<dittocad.model.document.UsedEdge, dittocad.kernel.topology.Edge>>,
    val frame: dittocad.kernel.math.Frame,
)

/** What is picked in a sketch, read as points, lines and circles or arcs. */
class Picks(items: List<SketchItem>, sketch: SketchDefinition) {
    val points = items.filterIsInstance<SketchItem.Point>().map { it.id }
    private val curves = items.filterIsInstance<SketchItem.Curve>().mapNotNull { item -> sketch.curves.firstOrNull { it.id == item.id } }
    val lines = curves.filterIsInstance<SketchCurve.Line>()
    val rounds = curves.filterNot { it is SketchCurve.Line }
    val count = items.size
}

/**
 * What a constraint needs picked, in any order: so many points, lines, circles or arcs, and [curves] of either kind;
 * nothing else.
 */
class Need(val points: Int = 0, val lines: Int = 0, val rounds: Int = 0, val curves: Int = 0) {
    val size = points + lines + rounds + curves

    /** Whether [picks] are all of this or a start on it. */
    fun holds(picks: Picks): Boolean = picks.count == picks.points.size + picks.lines.size + picks.rounds.size &&
        picks.points.size <= points &&
        (picks.lines.size - lines).coerceAtLeast(0) + (picks.rounds.size - rounds).coerceAtLeast(0) <= curves
}

/** The constraints a sketch's picks can take, each with what it needs picked. */
enum class ConstraintKind(val title: String, val icon: ImageVector, val needs: List<Need>) {
    HORIZONTAL("Level", Icons.Outlined.HorizontalRule, listOf(Need(lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.oneLine()?.let { SketchConstraint.Horizontal(it.id) }
    },
    VERTICAL("Upright", Icons.Outlined.Height, listOf(Need(lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.oneLine()?.let { SketchConstraint.Vertical(it.id) }
    },
    PARALLEL("Parallel", Icons.Outlined.Pause, listOf(Need(lines = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Parallel(a.id, b.id) }
    },
    COLLINEAR("In line", Icons.Outlined.LinearScale, listOf(Need(lines = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Collinear(a.id, b.id) }
    },
    SYMMETRIC("Mirrored about the line", Icons.Outlined.Compare, listOf(Need(points = 2, lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = if (picks.count == POINTS_AND_LINE && picks.points.size == 2 &&
            picks.lines.size == 1
        ) {
            SketchConstraint.Symmetric(picks.points[0], picks.points[1], picks.lines[0].id)
        } else {
            null
        }
    },
    PERPENDICULAR("Square to each other", Icons.Outlined.SquareFoot, listOf(Need(lines = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Perpendicular(a.id, b.id) }
    },
    EQUAL("Equal", Icons.Outlined.DragHandle, listOf(Need(lines = 2), Need(rounds = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.count != 2 -> null
            picks.lines.size == 2 -> SketchConstraint.Equal(picks.lines[0].id, picks.lines[1].id)
            picks.rounds.size == 2 -> SketchConstraint.Equal(picks.rounds[0].id, picks.rounds[1].id)
            else -> null
        }
    },
    COINCIDENT("Coincident", Icons.Outlined.Adjust, listOf(Need(points = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch) =
            picks.points.takeIf { picks.count == 2 && it.size == 2 }?.let { (a, b) -> SketchConstraint.Coincident(a, b) }
    },
    TANGENT("Touching", Icons.Outlined.RadioButtonChecked, listOf(Need(lines = 1, rounds = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = if (picks.count == 2 && picks.lines.size == 1 &&
            picks.rounds.size == 1
        ) {
            SketchConstraint.Tangent(picks.lines[0].id, picks.rounds[0].id)
        } else {
            null
        }
    },
    ON_CURVE("On the curve", Icons.Outlined.Commit, listOf(Need(points = 1, curves = 1))) {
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
    FIXED("Fixed", Icons.Outlined.PushPin, listOf(Need(points = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) =
            picks.points.singleOrNull()?.takeIf { picks.count == 1 }?.let { SketchConstraint.Fixed(it) }
    },
    DIMENSION("Dimension", Icons.Outlined.Straighten, listOf(Need(lines = 1), Need(rounds = 1), Need(points = 2), Need(lines = 2))) {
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

    /** Whether more could be picked after [picks] to make a constraint of this kind. */
    fun wantsMore(picks: Picks): Boolean = needs.any { it.holds(picks) && it.size > picks.count }

    /** Whether [items] picked in [sketch] make a constraint of this kind or are a start on one. */
    fun accepts(items: List<SketchItem>, sketch: SketchDefinition, solved: SolvedSketch): Boolean =
        Picks(items, sketch).let { picks -> wantsMore(picks) || of(picks, solved) != null }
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
