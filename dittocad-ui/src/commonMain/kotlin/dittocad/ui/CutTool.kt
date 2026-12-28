package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Cutting
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey

/** What a cut cuts with: a construction plane, used as it is; a flat face, which a plane on it is made for; or a sketch's profile. */
sealed interface Cutter {
    data class OnPlane(val plane: FeatureId) : Cutter

    data class OnFace(val face: FaceKey) : Cutter

    data class OnProfile(val sketch: FeatureId) : Cutter
}

/**
 * The cut tool, open on the volumes [targets]: it waits for what to cut with, a plane, a flat face or a profile, unless
 * the selection it opened on held one, and shows the cut as it will be, [cut] the feature that cuts (the plane itself, or
 * the one made); Enter or Apply makes it one edit, Escape or Cancel takes it back whole (docs/ux-standards.md §11).
 */
class CutTool(val targets: List<BodyId>) {
    var cutter: Cutter? by mutableStateOf(null)
    var cut: FeatureId? by mutableStateOf(null)
}

/**
 * What a cut opened on the selection now sets itself up with: the volumes picked, and, where exactly one plane, flat
 * face or profile is picked with them, that; null where no volume is picked. The volumes are those the rows stand for, or
 * those of the faces picked with a plane on the model.
 */
internal fun Session.cutSetUp(selection: Selection = view.selection): Pair<List<BodyId>, Cutter?>? {
    val (cutters, volumes) = when (selection) {
        is Selection.Mixed -> {
            val planes = selection.datums.mapNotNull(::planeCutter)
            if (selection.edges.isNotEmpty() || selection.vertices.isNotEmpty() || planes.size != selection.datums.size) return null
            planes to selection.faces.map { BodyId(it.body) }
        }
        else -> rowsCut(selection)
    }
    val targets = volumes.distinct().filter { it in evaluation.bodies && toolOf(it.value) == null }.sorted()
    if (targets.isEmpty()) return null
    return targets to cutters.singleOrNull()
}

// What rows picked cut with, and the volumes they cut: a plane, a sketch, or a flat face clicked with Ctrl beside the
// volumes picked; none of either where a pick beside them cuts nothing, a round face, an edge, a construction line or point.
private fun Session.rowsCut(selection: Selection): Pair<List<Cutter>, List<BodyId>> {
    val rows = selection.rows
    // Beside volumes picked as rows, a flat face clicked with Ctrl is what cuts them; any other pick on the model
    // beside them, a round face or an edge, is no cut's.
    val beside = selection.picksOnModel
    fun cutting(row: Selection) = rowCutter(row) ?: (row as? Selection.Faces)?.faces?.singleOrNull()
        ?.takeIf { beside }?.let { cutterOf(Pick.OnFace(it)) }

    // Nor is construction geometry that cuts nothing, a line or a point.
    fun cutsNothing(row: Selection) = cutting(row) == null &&
        ((beside && row.picks.each().isNotEmpty()) || (row as? Selection.Feature)?.id?.let { it in evaluation.datums } == true)
    if (rows.any(::cutsNothing)) return emptyList<Cutter>() to emptyList()
    return rows.mapNotNull(::cutting) to rows.filter { cutting(it) == null }.flatMap { movableBodies(it) }
}

/** Whether the cut tool can open on what is picked: volumes, with or without what to cut them with, no tool open. */
internal fun Session.canCut(): Boolean = !inTool && view.sketch.feature == null && cutSetUp() != null

/**
 * Opens the cut tool on what is picked: set up with the plane, face or profile picked with the volumes, the cut shown as
 * it will be; else waiting for one to be picked. Nothing changes where no volume is picked or a tool is open.
 */
fun Session.openCut() {
    if (inTool) return
    val (targets, cutter) = cutSetUp() ?: return
    toolEdit.open()
    view.cut = CutTool(targets)
    // Set up from the selection, it says what it cuts with, as anything inferred is said (docs/ux-standards.md §5).
    cutter?.let {
        cutWith(it)
        view.announce("$CUT_TITLE with ${cutterName(it)}")
    }
}

/**
 * Has the open cut tool cut with [cutter], instead of what it cut with before: a plane picked cuts as it is, the volumes
 * added to those it cuts, with no plane made; a flat face gets a cutting plane on it, linked to it; a profile is cut
 * through all of the volumes. Each cuts the volumes the tool is open on and no others.
 */
fun Session.cutWith(cutter: Cutter) {
    val tool = view.cut ?: return
    toolEdit.restart()
    val listed = TargetScope(TargetMode.LISTED, include = tool.targets)
    tool.cut = when (cutter) {
        is Cutter.OnPlane -> cutter.plane.also { plane ->
            update(plane) { current ->
                val definition = current.definition as? ConstructionFeature ?: return@update current
                current.copy(definition = definition.copy(cutting = definition.cutting.cutting(tool.targets)))
            }
        }
        is Cutter.OnFace -> addConstruction(
            CUTTING_PLANE,
            ConstructionPick.OnFace(linkTo(BodyId(cutter.face.body), cutter.face.name)),
            cutting = Cutting(targets = listed),
        )
        is Cutter.OnProfile -> {
            val onFace = (part.featureOrNull(cutter.sketch)?.definition as? SketchFeature)?.sketch?.face != null
            add(
                CUT_NAME,
                ExtrudeFeature(
                    ProfileDefinition.Sketched(cutter.sketch),
                    CUT_DEPTH,
                    operation = Operation.Cut(listed),
                    extent = Extent.ThroughAll(if (onFace) Direction.AGAINST else Direction.BOTH),
                ),
            )
        }
    }
    tool.cutter = cutter
}

/**
 * A plane's cutting, [this] as it is or none, cutting [targets] too: a plain plane cuts them alone; one cutting those
 * listed lists them too; one cutting all it crosses no longer leaves any of them out, and takes in those it misses.
 */
private fun Cutting?.cutting(targets: List<BodyId>): Cutting {
    val scope = this?.targets ?: return Cutting(targets = TargetScope(TargetMode.LISTED, include = targets))
    val added = scope.copy(include = (scope.include + targets).distinct(), exclude = scope.exclude - targets.toSet())
    return copy(targets = added)
}

/**
 * Makes the open cut tool's cut one edit that can be undone, closes the tool and selects what cuts. With nothing yet to
 * cut with, it stays open: there is nothing to make.
 */
fun Session.applyCut() {
    val open = view.cut ?: return
    // Waiting for what to cut with, there is nothing to make yet: Enter says so, never nothing (regression case 658).
    val cut = open.cut ?: return view.announce(PICK_CUTTER)
    toolEdit.apply()
    view.cut = null
    view.select(Selection.Feature(cut))
}

/** Takes back all the cut tool did and closes it. */
fun Session.cancelCut() {
    view.cut ?: return
    view.cut = null
    toolEdit.cancel()
}

/** What the cut tool says while it waits for what to cut with. */
val PICK_CUTTER: String get() = Language.spoken.pickAPlaneAFlatFace()

private val CUTTING_PLANE: String get() = Language.spoken.cuttingPlane()
private const val CUT_NAME = "cut"

// How far a profile's cut would run were it not through all: the extrusion's size, kept for when it is set to one.
private const val CUT_DEPTH = "10 mm"
