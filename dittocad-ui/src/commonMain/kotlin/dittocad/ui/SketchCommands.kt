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
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Height
import androidx.compose.material.icons.outlined.Hexagon
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.HorizontalSplit
import androidx.compose.material.icons.outlined.LineStyle
import androidx.compose.material.icons.outlined.LinearScale
import androidx.compose.material.icons.outlined.Link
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
import androidx.compose.material.icons.outlined.Start
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.TripOrigin
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.VerticalAlignCenter
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.model.document.BodyId
import dittocad.model.document.EquationCurve
import dittocad.model.document.FULL_TURN
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.splittingSketch
import dittocad.model.evaluation.unlinking
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin

/** The commands that make, draw and constrain sketches. */
object SketchCommands {
    const val NEW_SKETCH = "sketch.new"
    const val SKETCH_ON = "sketch.on"
    const val EXTRUDE = "sketch.extrude"
    const val CUT = "sketch.cut"
    const val REVOLVE = "sketch.revolve"
    const val SWEEP = "sketch.sweep"
    const val LOFT = "sketch.loft"
    const val FINISH = "sketch.finish"
    const val MIRROR = "sketch.mirror"
    const val LINEAR_PATTERN = "sketch.linear-pattern"
    const val CIRCULAR_PATTERN = "sketch.circular-pattern"
    const val OFFSET = "sketch.offset"
    const val FLIP_OFFSET = "sketch.flip-offset"
    const val UNLINK_CURVES = "sketch.unlink-curves"
    const val CONSTRUCTION = "sketch.construction"
    const val DRAW_3D = "sketch.3d"
    const val LOOK_AT_PLANE = "sketch.look-at-plane"
    const val SPLIT = "sketch.split"
    const val SPLIT_BY_REGION = "sketch.split-by-region"
    const val IMPORT_DXF = "sketch.import-dxf"
    const val EXPORT_DXF = "sketch.export-dxf"
    const val EQUATION_CURVE = "sketch.equation-curve"

    /** The command that draws [drawing] through the points picked. */
    fun pointDrawingCommand(drawing: PointDrawing) = "sketch.from-points.${drawing.name.lowercase()}"

    /** The command that draws with [tool]. */
    fun toolCommand(tool: SketchTool) = "sketch.tool.${tool.name.lowercase()}"

    /** The command that adds [kind] of constraint to what is picked. */
    fun constraintCommand(kind: ConstraintKind) = "sketch.constrain.${kind.name.lowercase()}"

    /** The commands that sweep a sketch into a volume or a cut. */
    val SWEEPS = setOf(EXTRUDE, CUT, REVOLVE, SWEEP, LOFT)

    private val SKETCH: String get() = Language.spoken.sketch()
    private val CREATE: String get() = Language.spoken.create()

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
                definition.curvesById[item.id]
            }.filterNot { it is EquationCurve }.takeIf { it.isNotEmpty() }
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

    /** The open sketch with [drawing] drawn through the points picked in it, if they are what it takes. */
    private fun Workspace.pointDrawnPicked(drawing: PointDrawing): SketchDefinition? = openSketch()?.let { (part, sketch) ->
        val solved = part.evaluation.sketches[sketch] ?: return@let null
        sketchOf(part, sketch)?.let { pointDrawn(drawing, it, solved, part.view.sketch.picked) }
    }

    /** The mirror what is picked in the open sketch asks for, if any. */
    private fun Workspace.mirrorPicked(): Mirror? = openSketch()?.let { (part, sketch) ->
        sketchOf(part, sketch)?.let { mirrorOf(it, part.view.sketch.picked) }
    }

    /** The pattern what is picked in the open sketch asks for, linear or [circular], if any. */
    private fun Workspace.patternPicked(circular: Boolean): PatternPicks? = openSketch()?.let { (part, sketch) ->
        sketchOf(part, sketch)?.let {
            if (circular) circularPatternOf(it, part.view.sketch.picked) else linearPatternOf(it, part.view.sketch.picked)
        }
    }

    /** Patterns what is picked in the open sketch, linear or [circular], and waits for its count and step to be typed. */
    private fun Workspace.pattern(circular: Boolean) {
        val (part, sketch) = checkNotNull(openSketch())
        val picks = checkNotNull(patternPicked(circular))
        val solved = part.evaluation.sketches[sketch] ?: return
        var made: Int? = null
        part.editSketch(sketch) { it.patterned(solved, picks).let { (next, index) -> next.also { made = index } } }
        part.view.sketch.pick(null, adding = false)
        part.view.sketch.patterning = made
    }

    /** The sketch to sweep: the one open, or the one selected. */
    private fun Workspace.sketchToSweep(): Pair<Session, FeatureId>? = openSketch() ?: front?.let { session ->
        // A sketch selected, or regions of it picked on the model (report 633).
        val selected = when (val selection = session.view.selection) {
            is Selection.Feature -> selection.id
            is Selection.Regions -> selection.sketch
            is Selection.SketchedPoints -> selection.sketch
            else -> null
        }
        selected?.takeIf { session.sketchShown(it) && sketchOf(session, it) != null }?.let { session to it }
    }

    /** Where the selection would put a new sketch: on the flat face picked, or on the construction plane selected. */
    private fun Session.sketchPlaceOfSelection(): (() -> Unit)? {
        flatFaceOf(view.selection)?.let { face -> return { newSketch(faceLink = linkTo(BodyId(face.body), face.name)) } }
        // Any construction plane, however it is placed: by a principal plane, three points or a face.
        val feature = (view.selection as? Selection.Feature)?.id ?: return null
        return if (evaluation.datums[feature] is DatumGeometry.Plane) ({ newSketch(on = feature) }) else null
    }

    /** The flat face picked in the part in front, outside a sketch, to extrude. */
    private fun Workspace.faceToExtrude(): Pair<Session, FaceKey>? = front?.takeIf { it.view.sketch.feature == null }?.let { session ->
        session.flatFacePicked()?.let { session to it }
    }

    /** The flat face picked in the part in front, outside a sketch, with the edges picked along with it, to sweep. */
    private fun Workspace.faceToSweepFrom() = front?.takeIf { it.view.sketch.feature == null }?.let { session ->
        session.faceToSweep()?.let { session to it }
    }

    /** The flat face picked, outside a sketch, and the straight edge it would turn about. */
    private fun Workspace.faceToRevolve() = front?.takeIf { it.view.sketch.feature == null }?.let { session ->
        session.faceToSweep()?.takeIf { (face, edges) -> revolvable(face, edges) }?.let { session to it }
    }

    /**
     * The profiles picked together that [sweep] can be made of, each one: sketches, their regions and flat faces, with the
     * edges beside them (owner, 2026-11-20: a face and a profile picked offer Extrude, Revolve and Sweep).
     */
    private fun Workspace.profilesFor(sweep: Sweep) = front?.let { session ->
        session.profilesPicked()?.takeIf { session.sweepsAll(it, sweep) }?.let { session to it }
    }

    /** Makes [sweep] of every profile picked together. */
    private fun Workspace.sweepProfiles(sweep: Sweep) = checkNotNull(profilesFor(sweep)).let { (session, picked) ->
        session.sweepProfiles(picked, sweep)
    }

    /** The profiles picked together a loft can run through, two or more with nothing else beside them. */
    private fun Workspace.profilesToLoft() = front?.let { session -> session.profilesPicked()?.takeIf(::lofts)?.let { session to it } }

    private fun Workspace.placingAllowed() = front?.let { it.view.sketch.feature == null } == true

    private fun sweep(sweep: Sweep, icon: ImageVector, id: String) = Command(
        id,
        sweep.title,
        CREATE,
        icon,
        forSelection = true,
        available = { it.sketchToSweep() != null },
        inputs = listOf(ToolInput.Picks(setOf(PickKind.FEATURE), PICK_SKETCH)),
        makes = startOf(sweep),
    ) {
        val (part, sketch) = checkNotNull(it.sketchToSweep())
        part.sweepSketch(sketch, sweep)
    }

    private val DRAWING_ON_PLANE: String get() = Language.spoken.drawingOnTheSketchSPlane()
    private val PICK_SKETCH: String get() = Language.spoken.pickASketch()
    private val PICK_SKETCH_OR_FACE: String get() = Language.spoken.pickASketchOrAFlat()

    /** What [sweep] starts as, of whichever sketch is picked, its values as the tool's. */
    private fun startOf(sweep: Sweep) =
        PICKED_SKETCH.let { sweep.makes(ProfileDefinition.Sketched(it), PathReference.Curves(it, emptyList())) }

    /** The sketch a sweep's tool is given, as its starting values are told before one is. */
    private val PICKED_SKETCH = FeatureId("picked")

    val ALL: List<Command> get() = listOf(
        // A sketch goes where the selection says, else on the plane or face picked next in the view.
        Command(NEW_SKETCH, Language.spoken.newSketch(), CREATE, Icons.Outlined.Draw, available = { it.placingAllowed() }) {
            val part = checkNotNull(it.front)
            part.sketchPlaceOfSelection()?.invoke() ?: part.view.sketch.place(!part.view.sketch.placing)
        },
        Command(SKETCH_ON, Language.spoken.sketchOnIt(), CREATE, Icons.Outlined.Draw, forSelection = true, available = {
            it.placingAllowed() && it.front?.sketchPlaceOfSelection() != null
        }) { checkNotNull(checkNotNull(it.front).sketchPlaceOfSelection()).invoke() },
        // The sketch open or selected, else the flat face picked, its new volume following the face.
        Command(
            EXTRUDE,
            Sweep.EXTRUDE.title,
            CREATE,
            Icons.Outlined.Upload,
            forSelection = true,
            available = { it.sketchToSweep() != null || it.faceToExtrude() != null || it.profilesFor(Sweep.EXTRUDE) != null },
            inputs = listOf(ToolInput.Picks(setOf(PickKind.FEATURE, PickKind.FACE), Language.spoken.pickASketchOrAFlat())),
            makes = startOf(Sweep.EXTRUDE),
        ) { workspace ->
            workspace.sketchToSweep()?.let { (part, sketch) -> part.sweepSketch(sketch, Sweep.EXTRUDE) }
                ?: workspace.faceToExtrude()?.let { (part, face) -> part.extrudeFrom(face) }
                ?: workspace.sweepProfiles(Sweep.EXTRUDE)
        },
        sweep(Sweep.CUT, Icons.Outlined.ContentCut, CUT),
        // A sketch about its axis; or a flat face picked about the straight edge picked with it, else one of its own.
        Command(
            REVOLVE,
            Sweep.REVOLVE.title,
            CREATE,
            Icons.Outlined.Autorenew,
            forSelection = true,
            available = { it.sketchToSweep() != null || it.faceToRevolve() != null || it.profilesFor(Sweep.REVOLVE) != null },
            inputs = listOf(ToolInput.Picks(setOf(PickKind.FEATURE, PickKind.FACE), PICK_SKETCH_OR_FACE)),
            makes = startOf(Sweep.REVOLVE),
        ) { workspace ->
            workspace.sketchToSweep()?.let { (part, sketch) -> part.sweepSketch(sketch, Sweep.REVOLVE) }
                ?: workspace.faceToRevolve()?.let { (part, picked) ->
                    val (face, edges) = picked
                    part.revolveFrom(face, checkNotNull(part.revolveAxisOf(face, edges)))
                }
                ?: workspace.sweepProfiles(Sweep.REVOLVE)
        },
        // A sketch along the path of another sketch's curves, or, with none, those clicked next; or a flat face picked along
        // the edges picked with it, or those clicked next.
        Command(
            SWEEP,
            Sweep.SWEEP.title,
            CREATE,
            Icons.Outlined.Timeline,
            forSelection = true,
            available = { workspace ->
                workspace.sketchToSweep() != null || workspace.faceToSweepFrom() != null || workspace.profilesFor(Sweep.SWEEP) != null
            },
            inputs = listOf(ToolInput.Picks(setOf(PickKind.FEATURE, PickKind.FACE), PICK_SKETCH_OR_FACE)),
            makes = startOf(Sweep.SWEEP),
        ) { workspace ->
            workspace.sketchToSweep()?.let { (part, sketch) -> part.sweepSketch(sketch, Sweep.SWEEP) }
                ?: workspace.faceToSweepFrom()?.let { (part, face) -> part.sweepFrom(face.first, face.second) }
                ?: workspace.sweepProfiles(Sweep.SWEEP)
        },
        // One volume through every profile picked, each a sketch, a region of one or a flat face.
        Command(
            LOFT,
            Language.spoken.loft(),
            CREATE,
            Glyphs.Loft,
            forSelection = true,
            available = { it.profilesToLoft() != null },
            offeredFor = { workspace -> workspace.profilesToLoft()?.let { (_, picked) -> loftsBetween(picked) } == true },
            inputs = listOf(ToolInput.Picks(setOf(PickKind.FEATURE, PickKind.FACE), Language.spoken.pickTwoOrMoreSketchesOrFlat())),
            makes = ProfileDefinition.Sketched(PICKED_SKETCH).let { LoftFeature(listOf(it, it)) },
        ) { workspace ->
            val (part, picked) = checkNotNull(workspace.profilesToLoft())
            part.loftThrough(picked)
        },
        // The curves picked moved into a sketch of their own, inside the one open, which opens.
        Command(SPLIT, Language.spoken.splitIntoASketch(), SKETCH, Icons.AutoMirrored.Outlined.CallSplit, forSelection = true, available = {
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
        // composed element (regression case 316).
        Command(
            SPLIT_BY_REGION,
            Language.spoken.splitIntoOnePerRegion(),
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
        // Lines drawn off the sketch's plane, about the model, or back on the plane. Looking straight at the plane, the
        // view turns so depth can be seen; back on the plane, it turns to look straight at the sketch's own plane again,
        // whichever way that plane lies.
        Command(DRAW_3D, "3D", SKETCH, Icons.Outlined.ViewInAr, available = { it.openSketch() != null }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            part.view.sketch.toggleThreeD()
            if (part.view.sketch.threeD) {
                // Also while the view is still turning, as it does to a sketch just opened, or it would end flat on.
                val flatOn = part.view.camera.turnedToFace || part.view.turning != null
                // The banner over the view says so for as long as it lasts; a heads-up as well would say it twice.
                if (flatOn) workspace.runCommand(Commands.viewCommand(StandardView.ISOMETRIC))
            } else {
                part.evaluation.sketches[sketch]?.frame?.let {
                    part.view.turningRight = it.x
                    part.view.turning = it.z
                }
                part.view.announce(DRAWING_ON_PLANE)
            }
        },
        // Square to the sketch's own plane, whichever way it lies; again, back to the view as it was.
        Command(LOOK_AT_PLANE, Language.spoken.lookAtPlane(), SKETCH, Icons.Outlined.CropFree, available = {
            it.openSketch() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            part.lookAtPlane(sketch)
        },
        // The curves picked made construction curves, or back; with none picked, construction drawing on or off.
        Command(CONSTRUCTION, Language.spoken.construction(), SKETCH, Icons.Outlined.LineStyle, available = {
            it.openSketch() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val mode = part.view.sketch
            val picked = mode.picked.filterIsInstance<SketchItem.Curve>().map { it.id }.toSet()
            if (picked.isEmpty()) {
                mode.construction = !mode.construction
            } else {
                part.editSketch(sketch) { it.asConstruction(picked) }
            }
        },
        // A curve a formula draws, its anchor on the sketch's origin, picked so the inspector opens on its formula.
        Command(EQUATION_CURVE, Language.spoken.equationCurve(), SKETCH, EQUATION_ICON, available = {
            it.openSketch() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            part.editSketch(sketch) { it.withEquationCurve(Vec2(0.0, 0.0)).first }
            // A curve added is the sketch's last.
            sketchOf(part, sketch)?.curves?.lastOrNull()?.let { part.view.sketch.picked = listOf(SketchItem.Curve(it.id)) }
        },
        // The curves picked drawn again alongside, outward, held that far off them by one size; with none picked, the
        // offset tool, which offsets the chain or loop clicked.
        Command(OFFSET, Language.spoken.offset(), SKETCH, Icons.Outlined.FilterNone, forSelection = true, available = {
            it.openSketch() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val mode = part.view.sketch
            val curves =
                workspace.offsetPicked()
                    ?: return@Command mode.use(if (mode.tool == SketchTool.OFFSET) SketchTool.SELECT else SketchTool.OFFSET)
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            var refused = false
            part.editSketch(sketch) { it.offset(solved, curves) ?: it.also { refused = true } }
            // Not made, it says why by the curves it would have copied.
            val by = curves.flatMap { it.points }.firstNotNullOfOrNull(solved.geometry.points::get)
            if (refused) part.refuse(offsetRefused(listOfNotNull(by?.let { lifted(solved.frame, it) })))
            mode.pick(null, adding = false)
        },
        // The offset picked, or the one a picked copy belongs to, drawn on the other side of what it copies.
        Command(FLIP_OFFSET, Language.spoken.flipTheOffsetSSide(), SKETCH, Icons.Outlined.SwapHoriz, forSelection = true, available = {
            it.offsetToFlip() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val index = checkNotNull(workspace.offsetToFlip())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            val flipped = sketchOf(part, sketch)?.flippedOffset(solved, index)
            if (flipped == null) {
                part.refuse(
                    Problem(
                        Language.spoken.theOtherSideHasNoRoom(),
                        remedy = Language.spoken.offsetByLessOrKeepIt(),
                    ),
                )
                return@Command
            }
            part.editSketch(sketch) { it.flippedOffset(solved, index) ?: it }
            part.view.sketch.pick(null, adding = false)
        },
        // The curves picked held on the model's edges no more: each stays where it is, a curve like any other.
        Command(UNLINK_CURVES, Language.spoken.unlinkFromTheModel(), SKETCH, Icons.Outlined.LinkOff, forSelection = true, available = {
            it.linkedPicked() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val curves = checkNotNull(workspace.linkedPicked())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            part.editSketch(sketch) { it.unlinking(curves, solved.geometry) }
        },
        // The curves picked first drawn again across the line picked last.
        Command(MIRROR, Language.spoken.mirror(), SKETCH, Icons.Outlined.Flip, forSelection = true, available = {
            it.mirrorPicked() != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val mirror = checkNotNull(workspace.mirrorPicked())
            val solved = part.evaluation.sketches[sketch] ?: return@Command
            part.editSketch(sketch) { it.mirrored(solved, mirror) }
            part.view.sketch.pick(null, adding = false)
        },
        // The curves picked copied in a row along X, or along the construction line picked last; how many and how far
        // apart typed after, as "4, 20".
        Command(LINEAR_PATTERN, Language.spoken.linearPattern(), SKETCH, Icons.Outlined.ViewWeek, forSelection = true, available = {
            it.patternPicked(circular = false) != null
        }) { it.pattern(circular = false) },
        // The curves picked copied round the point picked with them, or the origin; how many, and the angle between
        // them, typed after, as "6" for once round or "6, 30".
        Command(CIRCULAR_PATTERN, Language.spoken.circularPattern(), SKETCH, Icons.Outlined.DonutLarge, forSelection = true, available = {
            it.patternPicked(circular = true) != null
        }) { it.pattern(circular = true) },
        Command(IMPORT_DXF, Language.spoken.importDxf2(), SKETCH, Icons.Outlined.FolderOpen, available = {
            it.files != null &&
                it.openSketch() != null
        }) {
            val (part, sketch) = checkNotNull(it.openSketch())
            checkNotNull(it.files).request(FileRequest.ImportSketch(part, sketch))
        },
        Command(EXPORT_DXF, Language.spoken.exportDxf(), SKETCH, Icons.Outlined.SaveAs, available = {
            it.files != null &&
                it.openSketch() != null
        }) {
            val (part, sketch) = checkNotNull(it.openSketch())
            checkNotNull(it.files).request(FileRequest.ExportSketch(part, sketch))
        },
        Command(FINISH, Language.spoken.finishTheSketch(), SKETCH, Icons.Outlined.Check, available = { it.openSketch() != null }) {
            checkNotNull(it.front).view.sketch.open(null)
        },
    ) + PointDrawing.entries.map { drawing ->
        // A line between two points picked, a circle through three (report 532).
        Command(pointDrawingCommand(drawing), drawing.title, SKETCH, toolIcon(drawing.tool), forSelection = true, available = {
            it.pointDrawnPicked(drawing) != null
        }) { workspace ->
            val (part, sketch) = checkNotNull(workspace.openSketch())
            val drawn = checkNotNull(workspace.pointDrawnPicked(drawing))
            part.editSketch(sketch) { drawn }
            part.view.sketch.pick(null, adding = false)
        }
    } + SketchTool.entries.filter { it.commanded }.map { tool ->
        Command(toolCommand(tool), tool.title, SKETCH, toolIcon(tool), available = { it.openSketch() != null }) {
            checkNotNull(it.front).view.sketch.choose(tool)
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
        SketchTool.RECTANGLE, SketchTool.CENTRE_RECTANGLE -> Icons.Outlined.CropSquare
        SketchTool.POLYGON -> Icons.Outlined.Hexagon
        SketchTool.CIRCLE, SketchTool.CIRCLE_2_POINTS, SketchTool.CIRCLE_3_POINTS -> Icons.Outlined.RadioButtonUnchecked
        SketchTool.ARC, SketchTool.ARC_3_POINTS, SketchTool.TANGENT_ARC -> Icons.Outlined.Looks
        SketchTool.SLOT -> Glyphs.Slot
        SketchTool.TEXT -> Icons.Outlined.TextFields
        SketchTool.TRIM -> Icons.AutoMirrored.Outlined.Backspace
        SketchTool.SPLIT -> Icons.Outlined.HorizontalSplit
        SketchTool.EXTEND -> Icons.Outlined.Start
        SketchTool.FILLET -> Icons.Outlined.RoundedCorner
        SketchTool.CHAMFER -> Glyphs.Chamfer
        SketchTool.OFFSET -> Icons.Outlined.FilterNone
        SketchTool.USE_EDGE -> Icons.Outlined.Link
    }

    /** The flat face picked on its own, by the name its feature gave it, for a new sketch to be drawn on. */
    private fun flatFaceOf(selection: Selection): FaceKey? =
        (selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { it.isOn(Plane::class) && toolOf(it.body) == null }

    /** The constraint of [kind] on what is picked in sketch [feature] of [part], or null where the picks do not take it. */
    fun constraintFor(kind: ConstraintKind, part: Session, feature: FeatureId): SketchConstraint? {
        val sketch = sketchOf(part, feature) ?: return null
        val solved = part.evaluation.sketches[feature] ?: return null
        return kind.on(Picks(part.view.sketch.picked, sketch), solved)
    }
}

/** What is picked in a sketch, read as points, lines and circles or arcs. */
class Picks(items: List<SketchItem>, sketch: SketchDefinition) {
    val points = items.filterIsInstance<SketchItem.Point>().map { it.id }
    private val curves = items.filterIsInstance<SketchItem.Curve>().mapNotNull { item -> sketch.curvesById[item.id] }
    val lines = curves.filterIsInstance<SketchCurve.Line>()
    val rounds = curves.filterIsInstance<SketchCurve.Round>()

    // Splines, which a point can be held on and nothing else asks for.
    val splines = curves.filterIsInstance<SketchCurve.Spline>()
    val count = items.size

    /** Whether any point picked, or any point of a curve picked, is free, off the sketch's plane. */
    val free: Boolean = sketch.points.filter { it.free }.mapTo(HashSet()) { it.id }.let { off ->
        points.any { it in off } || curves.any { curve -> curve.points.any { it in off } }
    }

    /** The one line of the sketch that ends at [point], or null where none or several do. */
    val lineEndingAt: (SketchPointId) -> SketchCurve.Line? = { point ->
        sketch.curves.filterIsInstance<SketchCurve.Line>().filter { point == it.start || point == it.end }.singleOrNull()
    }
}

/**
 * What a constraint needs picked, in any order: so many points, lines, circles or arcs, and [curves] of either kind;
 * nothing else.
 */
class Need(val points: Int = 0, val lines: Int = 0, val rounds: Int = 0, val curves: Int = 0) {
    val size = points + lines + rounds + curves

    /** What this is, in words: "a line and a circle or an arc", "two points". */
    fun describe(): String = listOf(points to "point", lines to "line", rounds to Language.spoken.circleOrArc(), curves to "curve")
        .filter { it.first > 0 }
        .map { (count, what) -> if (count == 1) "${if (what.first() in "aeiou") "an" else "a"} $what" else "${NUMBERS[count]} ${what}s" }
        .let { parts -> if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString() + " and " + parts.last() }
        .replace("circle or arcs", Language.spoken.circlesOrArcs())

    /** Whether [picks] are all of this or a start on it. */
    fun holds(picks: Picks): Boolean = picks.count == picks.points.size + picks.lines.size + picks.rounds.size + picks.splines.size &&
        picks.points.size <= points &&
        (picks.lines.size - lines).coerceAtLeast(0) + (picks.rounds.size - rounds).coerceAtLeast(0) + picks.splines.size <= curves
}

/**
 * The constraints a sketch's picks can take, each with what it needs picked; [inSpace] where it means the same off the
 * sketch's plane, so free points and lines can take it too (decision of 2026-11-30: the others hold flat points only).
 */
enum class ConstraintKind(private val titleSaid: () -> String, val icon: ImageVector, val needs: List<Need>, val inSpace: Boolean = false) {
    HORIZONTAL({ Language.spoken.level() }, Icons.Outlined.HorizontalRule, listOf(Need(lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.oneLine()?.let { SketchConstraint.Horizontal(it.id) }
    },
    VERTICAL({ Language.spoken.upright() }, Icons.Outlined.Height, listOf(Need(lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.oneLine()?.let { SketchConstraint.Vertical(it.id) }
    },
    PARALLEL({ Language.spoken.parallel() }, Icons.Outlined.Pause, listOf(Need(lines = 2)), inSpace = true) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Parallel(a.id, b.id) }
    },
    COLLINEAR({ Language.spoken.inLine() }, Icons.Outlined.LinearScale, listOf(Need(lines = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Collinear(a.id, b.id) }
    },
    SYMMETRIC({ Language.spoken.mirroredAboutTheLine() }, Icons.Outlined.Compare, listOf(Need(points = 2, lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = if (picks.count == POINTS_AND_LINE && picks.points.size == 2 &&
            picks.lines.size == 1
        ) {
            SketchConstraint.Symmetric(picks.points[0], picks.points[1], picks.lines[0].id)
        } else {
            null
        }
    },
    PERPENDICULAR({ Language.spoken.perpendicular() }, Icons.Outlined.SquareFoot, listOf(Need(lines = 2)), inSpace = true) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.twoLines()?.let { (a, b) -> SketchConstraint.Perpendicular(a.id, b.id) }
    },
    EQUAL({ Language.spoken.equal() }, Icons.Outlined.DragHandle, listOf(Need(lines = 2), Need(rounds = 2)), inSpace = true) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.count != 2 -> null
            picks.lines.size == 2 -> SketchConstraint.Equal(picks.lines[0].id, picks.lines[1].id)
            picks.rounds.size == 2 -> SketchConstraint.Equal(picks.rounds[0].id, picks.rounds[1].id)
            else -> null
        }
    },
    COINCIDENT(
        { Language.spoken.coincident() },
        Icons.Outlined.Adjust,
        listOf(Need(points = 2), Need(points = 1, curves = 1)),
        inSpace = true,
    ) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.count != 2 -> null
            picks.points.size == 2 -> SketchConstraint.Coincident(picks.points[0], picks.points[1])
            // A point and a curve: the point on it, as "On the curve" holds it.
            else -> ON_CURVE.of(picks, solved)
        }
    },
    TANGENT(
        { Language.spoken.touching() },
        Icons.Outlined.RadioButtonChecked,
        listOf(Need(lines = 1, rounds = 1), Need(rounds = 2), Need(points = 1, rounds = 1)),
    ) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.count != 2 -> null
            picks.lines.size == 1 && picks.rounds.size == 1 -> touching(picks.lines[0], picks.rounds[0], solved)
            picks.rounds.size == 2 -> SketchConstraint.RoundsTouching(picks.rounds[0].id, picks.rounds[1].id)
            // A line's end and a round: the line touching it at that end.
            picks.points.size == 1 && picks.rounds.size == 1 -> picks.lineEndingAt(picks.points[0])
                ?.takeIf { picks.points[0] !in picks.rounds[0].points }
                ?.let { SketchConstraint.Tangent(it.id, picks.rounds[0].id, at = picks.points[0]) }
            else -> null
        }
    },
    CONCENTRIC({ Language.spoken.concentric() }, Icons.Outlined.TripOrigin, listOf(Need(rounds = 2))) {
        override fun of(picks: Picks, solved: SolvedSketch) = picks.rounds.takeIf { picks.count == 2 && it.size == 2 }
            ?.takeIf { (a, b) -> a.centre != b.centre }
            ?.let { (a, b) -> SketchConstraint.Concentric(a.id, b.id) }
    },
    ON_CURVE({ Language.spoken.onTheCurve() }, Icons.Outlined.Commit, listOf(Need(points = 1, curves = 1)), inSpace = true) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? {
            val curve = (if (picks.free) picks.lines else picks.lines + picks.rounds + picks.splines).singleOrNull()
            return if (picks.count == 2 && picks.points.size == 1 &&
                curve != null
            ) {
                SketchConstraint.OnCurve(picks.points[0], curve.id)
            } else {
                null
            }
        }
    },
    MIDPOINT({ Language.spoken.halfwayAlongTheLine() }, Icons.Outlined.VerticalAlignCenter, listOf(Need(points = 1, lines = 1))) {
        override fun of(picks: Picks, solved: SolvedSketch) = if (picks.count == 2 && picks.points.size == 1 && picks.lines.size == 1) {
            SketchConstraint.Midpoint(picks.points[0], picks.lines[0].id)
        } else {
            null
        }
    },
    FIXED({ Language.spoken.fixed() }, Icons.Outlined.PushPin, listOf(Need(points = 1)), inSpace = true) {
        override fun of(picks: Picks, solved: SolvedSketch) =
            picks.points.singleOrNull()?.takeIf { picks.count == 1 }?.let { SketchConstraint.Fixed(it) }
    },
    DIMENSION(
        { Language.spoken.dimension() },
        Icons.Outlined.Straighten,
        listOf(Need(lines = 1), Need(rounds = 1), Need(points = 2), Need(points = 1, curves = 1), Need(curves = 2)),
        inSpace = true,
    ) {
        override fun of(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
            picks.free -> inSpace(picks, solved)
            picks.count == 1 && picks.lines.size == 1 -> picks.lines[0].let { distance(it.start, it.end, solved) }
            picks.count == 1 && picks.rounds.size == 1 -> picks.rounds[0].let { round ->
                solved.geometry.radii[round.id]?.let { SketchConstraint.Radius(round.id, startingSize(it)) }
            }
            picks.count != 2 -> null
            picks.points.size == 2 -> distance(picks.points[0], picks.points[1], solved)
            picks.points.size == 1 -> (picks.lines + picks.rounds).single().let { curve -> pointGap(picks.points[0], curve, solved) }
            // Two lines: the distance between them where they are parallel, or nearly, else the angle between their arms.
            picks.lines.size == 2 -> picks.lines.let { (a, b) ->
                if (nearlyParallel(a, b, solved)) curveGap(a, b, solved) else angle(a, b, solved)
            }
            // Two rounds: round one centre, the gap between them; else how far apart their centres are.
            picks.rounds.size == 2 -> picks.rounds.let { (a, b) -> centresApart(a, b, solved) ?: curveGap(a, b, solved) }
            else -> curveGap(picks.lines[0], picks.rounds[0], solved)
        }
    },
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    /** The constraint of this kind on [picks], or null when they are not what it needs. */
    abstract fun of(picks: Picks, solved: SolvedSketch): SketchConstraint?

    /** [of], where [picks] can take it: one that holds things on the plane takes no free point or line. */
    fun on(picks: Picks, solved: SolvedSketch): SketchConstraint? = if (picks.free && !inSpace) null else of(picks, solved)

    /** What it takes, in words, each choice of [needs] in turn. */
    fun wants(): String = needs.joinToString(", or ") { it.describe() }

    /** Whether more could be picked after [picks] to make a constraint of this kind. */
    fun wantsMore(picks: Picks): Boolean = needs.any { it.holds(picks) && it.size > picks.count }

    /** Whether [items] picked in [sketch] make a constraint of this kind or are a start on one. */
    fun accepts(items: List<SketchItem>, sketch: SketchDefinition, solved: SolvedSketch): Boolean =
        Picks(items, sketch).let { picks -> (inSpace || !picks.free) && (wantsMore(picks) || on(picks, solved) != null) }
}

private val NUMBERS = listOf("no", "one", "two", "three", "four")

// Two points and the line they are mirrored about.
private const val POINTS_AND_LINE = 3

private fun Picks.oneLine(): SketchCurve.Line? = lines.singleOrNull()?.takeIf { count == 1 }

/**
 * [line] touching [round], where they really meet: where the point of the line's whole line that touches lies off the
 * line as drawn, the line touches at its nearer end.
 */
private fun touching(line: SketchCurve.Line, round: SketchCurve, solved: SolvedSketch): SketchConstraint.Tangent? {
    val points = solved.geometry.points
    val ends = points[line.start]?.let { a -> points[line.end]?.let { a to it } }
    val centre = round.centre?.let(points::get)
    if (ends == null || centre == null) return null
    val (a, b) = ends
    val way = b - a
    val along = ((centre - a) dot way) / (way dot way)
    val end = when {
        along < 0.0 -> line.start
        along > 1.0 -> line.end
        else -> null
    }
    return SketchConstraint.Tangent(line.id, round.id, at = end)
}

/** A point [point] and a curve [curve] apart as they are now; none where the point is on it already or holds it. */
private fun pointGap(point: SketchPointId, curve: SketchCurve, solved: SolvedSketch): SketchConstraint? {
    val at = solved.geometry.points[point] ?: return null
    if (point in curve.points) return null
    val gap = Nearest.toCurve(at, curve, solved)?.distanceTo(at)?.takeIf { it > Tolerance.DEFAULT.linear } ?: return null
    return SketchConstraint.PointGap(point, curve.id, startingSize(gap))
}

/** Curves [a] and [b] apart as they are now where nearest; none where they meet. */
private fun curveGap(a: SketchCurve, b: SketchCurve, solved: SolvedSketch): SketchConstraint? {
    val gap = Nearest.between(a, b, solved)?.let { (from, to) -> from.distanceTo(to) }?.takeIf { it > Tolerance.DEFAULT.linear }
        ?: return null
    return SketchConstraint.CurveGap(a.id, b.id, startingSize(gap))
}

/** Whether lines [a] and [b] run within [PARALLEL_DEGREES] of one way, as a line is held level within as many. */
private fun nearlyParallel(a: SketchCurve.Line, b: SketchCurve.Line, solved: SolvedSketch): Boolean {
    val points = solved.geometry.points
    val way = { line: SketchCurve.Line -> points[line.start]?.let { s -> points[line.end]?.let { it - s } } }
    val (u, v) = (way(a) ?: return false) to (way(b) ?: return false)
    return abs(u cross v) <= sin(PARALLEL_DEGREES * PI / HALF_TURN_DEGREES) * u.length * v.length
}

private const val PARALLEL_DEGREES = 2.0
private const val HALF_TURN_DEGREES = 180.0

/** How far apart the centres of rounds [a] and [b] are now, where they are not round one centre. */
private fun centresApart(a: SketchCurve, b: SketchCurve, solved: SolvedSketch): SketchConstraint? {
    val (ca, cb) = (a.centre ?: return null) to (b.centre ?: return null)
    val (pa, pb) = (solved.geometry.points[ca] ?: return null) to (solved.geometry.points[cb] ?: return null)
    return if (ca == cb || pa.distanceTo(pb) <= Tolerance.DEFAULT.linear) null else distance(ca, cb, solved)
}

/** A distance from [a] to [b] that starts at how far apart they are now. */
private fun distance(a: SketchPointId, b: SketchPointId, solved: SolvedSketch): SketchConstraint? {
    val from = solved.geometry.at(a)
    val to = solved.geometry.at(b)
    return if (from == null || to == null) null else SketchConstraint.Distance(a, b, startingSize(from.distanceTo(to)))
}

/** The angle between lines [a] and [b] that starts at the angle between their arms now; none between parallel lines. */
private fun angle(a: SketchCurve.Line, b: SketchCurve.Line, solved: SolvedSketch): SketchConstraint? =
    armsOf(a, b, solved)?.takeIf { it.vertex != null }?.let { SketchConstraint.Angle(a.id, b.id, startingAngle(it.between)) }

/**
 * A size on picks off the sketch's plane, in space: two points' distance apart, a line's length, or two lines' angle
 * from one way to the other.
 */
private fun inSpace(picks: Picks, solved: SolvedSketch): SketchConstraint? = when {
    picks.count == 1 && picks.lines.size == 1 -> picks.lines[0].let { distance(it.start, it.end, solved) }
    picks.count == 2 && picks.points.size == 2 -> distance(picks.points[0], picks.points[1], solved)
    picks.count == 2 && picks.lines.size == 2 -> picks.lines.let { (a, b) ->
        val way = { line: SketchCurve.Line -> solved.geometry.at(line.start)?.let { s -> solved.geometry.at(line.end)?.minus(s) } }
        val (u, v) = (way(a) ?: return null) to (way(b) ?: return null)
        val turn = acos(((u dot v) / (u.length * v.length)).coerceIn(-1.0, 1.0))
        SketchConstraint.Angle(a.id, b.id, startingAngle(turn))
    }
    else -> null
}

private fun Picks.twoLines(): Pair<SketchCurve.Line, SketchCurve.Line>? = lines.takeIf {
    count == 2 && it.size == 2
}?.let { it[0] to it[1] }

/**
 * What the selection offers, in the status line and first in the right button's menu. While a sketch is open its bar
 * offers what can be done in it, so nothing of the sketch's is offered twice.
 */
fun Workspace.selectionActions(): List<Command> {
    val sketching = front?.view?.sketch?.feature != null
    return commands.filter { it.inMenu(this) && !(sketching && it.id in SketchCommands.SWEEPS) }
}
