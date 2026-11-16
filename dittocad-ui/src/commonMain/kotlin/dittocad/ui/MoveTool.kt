package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.VertexKey

/** The handle the move tool shows on the model: arrows that move what it moves, rings that rotate it, or one that scales it. */
enum class ToolHandle(val title: String) { MOVE("Move"), ROTATE("Rotate"), SCALE("Scale") }

/**
 * The move tool, open on the volumes [bodies]: it edits where they stand, the placement of the features that made them
 * ([makers]), shown as it is edited, made one edit when it is applied (Enter, or Apply) and taken back whole when it is
 * cancelled (Escape). Nothing is added to the part: a volume's placement is a value of it (owner, 2026-11-16). Opened by
 * dragging the move handle of something placed by its own origin, it edits no placement until it rotates or scales:
 * the drag sets that origin, as the handle always has. [placing] is the maker whose placement it shows; the others are
 * set the same. [handle] is the handle it shows; a drag of that handle, a value typed in the inspector or a point
 * snapped to edits the same placement. While [settingPivot], the next place clicked on the model is where the handle
 * stands, nothing moved; while [pointing], the next two are a point and where it goes. [picked] is what was selected
 * as it opened: a move handle dragged stays shown on it, whatever is picked after.
 */
class MoveTool(bodies: List<BodyId>, placing: FeatureId?, handle: ToolHandle, val picked: Selection = Selection.Empty) {
    /** What it moves: the volumes picked as it opened, then those picked while it is open. */
    var bodies: List<BodyId> by mutableStateOf(bodies)

    var placing: FeatureId? by mutableStateOf(placing)
    var handle: ToolHandle by mutableStateOf(handle)

    /** What it waits for a click on the model to pick, if anything: a centre, an axis, or a point and where it goes. */
    var waitingFor: Waiting? by mutableStateOf(null)

    /** Whether it waits for a place to stand its handle on, the centre it scales about and the middle it rotates through. */
    val settingPivot: Boolean get() = waitingFor == Waiting.CENTRE

    /** The features that made [bodies], whose placements it sets. */
    val makers: List<FeatureId> get() = bodies.map { it.creator }.distinct()

    /** Whether point to point waits for the point to move, then, once it is picked, [from], for where it goes. */
    val pointing: Boolean get() = waitingFor == Waiting.POINTS
    var from: Vec3? by mutableStateOf(null)

    /** Whether [from] is on a volume it moves: only then is where it goes offered as a link. */
    var fromMoved: Boolean = false

    /** While a place is waited for, where a click would pick it, and what it is on. */
    var aimed: Pair<Vec3, Snapped>? by mutableStateOf(null)

    /** Whether a click on the model is waited for. */
    val waiting: Boolean get() = waitingFor != null
}

/** What the move tool can wait for a click on the model to pick. */
enum class Waiting {
    /** The centre it scales about, where its handle stands. */
    CENTRE,

    /** The line it rotates about: an edge, a round face's axis or a construction line. */
    AXIS,

    /** A point, then where it goes. */
    POINTS,
}

/** The volumes [selection] stands for that a move can carry: its own volumes, none of a tool's, all of this part's. */
internal fun Session.movableBodies(selection: Selection = view.selection): List<BodyId> =
    // An assembly is moved by where its parts are placed, not by moving the bodies of the part being edited in it.
    if (selection is Selection.Assembly) {
        emptyList()
    } else {
        view.bodiesOf(selection).filter { toolOf(it.value) == null && it in evaluation.bodies }.sorted()
    }

/**
 * Opens the move tool on what is picked, showing [handle], its handle standing at the middle of the volumes; with it
 * open already, shows [handle] instead, where they stand kept. Nothing changes where nothing that moves is picked.
 */
fun Session.openMove(handle: ToolHandle) {
    val open = view.tool ?: return openOnPicked(handle)
    if (open.placing == null && handle != ToolHandle.MOVE) open.placing = placementOf(open.bodies)
    open.handle = handle
}

/**
 * Opens the move tool on what is picked, editing where it stands; with two points picked, the first's volume moves so
 * the first lands on the second, as point to point would.
 */
private fun Session.openOnPicked(handle: ToolHandle) {
    val points = twoPointsPicked()
    val bodies = points?.let { listOf(BodyId(it.first.body)) } ?: movableBodies()
    if (bodies.isEmpty()) return
    toolEdit.open()
    val shows = if (points == null) handle else ToolHandle.MOVE
    view.tool = MoveTool(bodies, placementOf(bodies), shows)
    // The first point is on the volume it moves, so the second is offered as a link.
    points?.let { (from, to) -> pointToPoint(from.vertex.position, SnapTarget(to.vertex.position, Snapped.VERTEX), fromMoved = true) }
}

/**
 * Opens the move tool as the move handle of what is picked is pressed, where it is placed by its own origin: the
 * handle sets that origin, as it always has, until the tool is applied or cancelled; Rotate and Scale place it.
 */
internal fun Session.openOriginMove() {
    if (view.tool != null || inTool) return
    toolEdit.open()
    view.tool = MoveTool(movableBodies(), null, ToolHandle.MOVE, picked = view.selection)
}

/**
 * The maker of [bodies] whose placement the move tool shows, every maker of them given one where it has none: its
 * pivot at the middle of the volumes as drawn, nothing moved yet. Null where they have no maker in this part.
 */
internal fun Session.placementOf(bodies: List<BodyId>): FeatureId? {
    val makers = bodies.map { it.creator }.distinct().filter { part.featureOrNull(it) != null }
    val middle = boxOf(bodies)?.let { (it.min + it.max) * HALF } ?: Vec3.ZERO
    val unplaced = makers.filter { part.feature(it).placement == null }
    if (unplaced.isNotEmpty()) {
        change(
            unplaced.fold(part) { next, maker ->
                next.updating(maker) { feature ->
                    val pivot = (middle - evaluation.offsetOf(feature.element)).let { listOf(it.x, it.y, it.z) }.map(::startingSize)
                    feature.copy(placement = VolumePlacement(about = TurnAxis.Principal(Axis.Z, pivot), pivot = pivot))
                }
            },
        )
    }
    return makers.firstOrNull()
}

/** Shows the move tool's next handle: the rings after the arrows, the scale after the rings, the arrows after the scale. */
fun Session.cycleMoveHandle() {
    val open = view.tool ?: return
    openMove(ToolHandle.entries[(open.handle.ordinal + 1) % ToolHandle.entries.size])
}

/**
 * Makes what the move tool did one edit that can be undone, and closes it; a placement that carries, turns and grows
 * nothing is no placement, and goes.
 */
fun Session.applyMove() {
    val open = view.tool ?: return
    val still = open.makers.filter { maker -> part.featureOrNull(maker)?.placement?.let { isNothing(it) } == true }
    if (still.isNotEmpty()) change(still.fold(part) { next, maker -> next.updating(maker) { it.copy(placement = null) } })
    toolEdit.apply()
    view.tool = null
}

/** Takes back all the move tool did and closes it. */
fun Session.cancelMove() {
    view.tool ?: return
    view.tool = null
    linkOffer = null
    toolEdit.cancel()
}

/** Where [tool] stands what it moves, as the document has it now. */
internal fun Session.placementOf(tool: MoveTool): VolumePlacement? = part.featureOrNull(tool.placing)?.placement

/** Whether [placement] carries nothing, turns nothing and grows nothing, as its numbers evaluate now. */
private fun Session.isNothing(placement: VolumePlacement): Boolean {
    val values = evaluation.parameters.inScope
    return placement.by.all { lengthOf(it, values) == 0.0 } && quantityOf(placement.angle, values, Dimension.ANGLE)?.value == 0.0 &&
        quantityOf(placement.scale, values, Dimension.NONE)?.value == 1.0
}

/** The box round [bodies] as they are drawn. */
private fun Session.boxOf(bodies: List<BodyId>): Aabb? =
    bodies.mapNotNull { view.shown.body(it.value)?.mesh?.box }.reduceOrNull { all, box -> all.union(box) }

/**
 * Turns the open move tool's move about what [pick] is, its angle kept: a straight edge, a round face's axis or a
 * construction line. False, nothing changed, where it is none of them.
 */
internal fun Session.turnAbout(pick: Pick?): Boolean {
    val open = view.tool ?: return false
    val about = when (pick) {
        // A circle or an arc turns it about the axis of the round face it bounds (report 521).
        is Pick.OnEdge -> roundAxisOf(pick.key)?.also { view.announce(AXIS_FROM_ROUND) }
            ?: pick.key.takeIf { it.edge.curve is Line }?.faces?.map { FaceReference(it.value) }?.sortedBy { it.value }
                ?.takeIf { it.size == 2 }?.let { (first, second) -> TurnAxis.Edge(EdgeReference(first, second)) }
        is Pick.OnFace -> pick.key.face.takeIf { it.surface is Cylinder || it.surface is Cone }
            ?.let { TurnAxis.OfFace(FaceReference(it.name.value)) }?.also { view.announce(AXIS_FROM_ROUND) }
        is Pick.OnDatum -> pick.feature.takeIf { evaluation.datums[it] is DatumGeometry.Line }?.let(TurnAxis::Construction)
        is Pick.OnVertex, null -> null
    } ?: return false
    if (open.placing == null) open.placing = placementOf(open.bodies)
    change(open.makers.fold(part) { next, maker -> next.updating(maker) { it.copy(placement = it.placement?.copy(about = about)) } })
    return true
}

private const val HALF = 0.5
