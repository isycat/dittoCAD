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
import dittocad.model.document.MoveFeature
import dittocad.model.document.Part
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.levelFor
import dittocad.viewport.VertexKey

/** The handle the move tool shows on the model: arrows that move what it moves, or rings that rotate it. */
enum class ToolHandle(val title: String) { MOVE("Move"), ROTATE("Rotate") }

/**
 * The move tool, open on the volumes [bodies]: the move element [move] it added, shown as it is edited, made one edit
 * when it is applied (Enter, or Apply) and taken back whole when it is cancelled (Escape); it edits a move made before
 * where it was opened on one, not [added]. Opened by dragging the move handle of something placed by its own origin, it
 * has no move until it rotates: the drag sets that origin, as the handle always has. [handle] is the handle it
 * shows; a drag of that handle, a value typed in the inspector or a point snapped to edits the same move, never a new one.
 * While [settingPivot], the next place clicked on the model is where the handle stands, nothing moved; while
 * [pointing], the next two are a point and where it goes.
 */
class MoveTool(val bodies: List<BodyId>, move: FeatureId?, handle: ToolHandle, val added: Boolean = true) {
    var move: FeatureId? by mutableStateOf(move)
    var handle: ToolHandle by mutableStateOf(handle)
    var settingPivot: Boolean by mutableStateOf(false)

    /** Whether point to point waits for the point to move, then, once it is picked, [from], for where it goes. */
    var pointing: Boolean by mutableStateOf(false)
    var from: Vec3? by mutableStateOf(null)
}

/** The volumes [selection] stands for that a move can carry: its own volumes, none of a tool's, all of this part's. */
internal fun Session.movableBodies(selection: Selection = view.selection): List<BodyId> =
    view.bodiesOf(selection).filter { toolOf(it.value) == null && it in evaluation.bodies }.sorted()

/** Whether the move tool can open on what is picked, or is open. */
internal fun Session.canMove(): Boolean = view.tool != null ||
    (view.sketch.feature == null && (movableBodies().isNotEmpty() || pickedMove() != null || twoPointsPicked() != null))

/** The two points picked, for point to point, where the first is on a volume a move can carry. */
private fun Session.twoPointsPicked(): Pair<VertexKey, VertexKey>? = (view.selection as? Selection.Vertices)?.vertices
    ?.takeIf { it.size == 2 && BodyId(it[0].body) in movableBodies(Selection.Body(BodyId(it[0].body))) }?.let { it[0] to it[1] }

/** The move element picked, where one is. */
private fun Session.pickedMove() =
    (view.selection as? Selection.Feature)?.id?.let(part::featureOrNull)?.takeIf { it.definition is MoveFeature }

/**
 * Opens the move tool on what is picked, showing [handle], its handle standing at the middle of the volumes; with it
 * open already, shows [handle] instead, the move as it was. Nothing changes where nothing that moves is picked.
 */
fun Session.openMove(handle: ToolHandle) {
    val open = view.tool ?: return openOnPicked(handle)
    if (open.move == null && handle == ToolHandle.ROTATE) open.move = addMove(open.bodies, handle)
    open.handle = handle
}

/**
 * Opens the move tool on what is picked: a move picked is edited by it, as made; with two points picked, the first's
 * volume moves so the first lands on the second, as point to point would.
 */
private fun Session.openOnPicked(handle: ToolHandle) {
    val picked = pickedMove()
    val points = twoPointsPicked()
    val bodies = (picked?.definition as? MoveFeature)?.bodies ?: points?.let { listOf(BodyId(it.first.body)) } ?: movableBodies()
    if (bodies.isEmpty()) return
    toolEdit.open()
    val shows = if (points == null) handle else ToolHandle.MOVE
    view.tool = MoveTool(bodies, picked?.id ?: addMove(bodies, shows), shows, added = picked == null)
    points?.let { (from, to) -> pointToPoint(from.vertex.position, SnapTarget(to.vertex.position, Snapped.VERTEX)) }
}

/**
 * Opens the move tool as the move handle of what is picked is pressed, where it is placed by its own origin: the
 * handle sets that origin, as it always has, until the tool is applied or cancelled; Rotate adds a move.
 */
internal fun Session.openOriginMove() {
    if (view.tool != null || inTool) return
    toolEdit.open()
    view.tool = MoveTool(movableBodies(), null, ToolHandle.MOVE)
}

/** Adds a move of [bodies], named for [handle], its pivot at their middle as drawn, carrying and turning nothing yet. */
internal fun Session.addMove(bodies: List<BodyId>, handle: ToolHandle): FeatureId {
    val level = part.levelFor(MoveFeature(bodies), view.editing, evaluation)
    val middle = boxOf(bodies)?.let { (it.min + it.max) * HALF } ?: Vec3.ZERO
    val pivot = (middle - evaluation.offsetOf(level)).let { listOf(it.x, it.y, it.z) }.map(::startingSize)
    val definition = MoveFeature(bodies, about = TurnAxis.Principal(Axis.Z, pivot), pivot = pivot)
    val (next, id) = part.adding(freeName(handle.title, part.features.map { it.name }), definition, element = level)
    change(next)
    return id
}

/** Shows the move tool's other handle: the rings after the arrows, the arrows after the rings. */
fun Session.cycleMoveHandle() {
    val open = view.tool ?: return
    open.handle = ToolHandle.entries[(open.handle.ordinal + 1) % ToolHandle.entries.size]
}

/**
 * Makes what the move tool did one edit that can be undone, and closes it; a move it added that carries nothing and
 * turns nothing is not kept.
 */
fun Session.applyMove() {
    val open = view.tool ?: return
    // A move the tool added that carries and turns nothing goes; one made before stays as it was edited.
    val move = open.move
    if (open.added && move != null && moveOf(open)?.let { isNothing(it) } != false) change(part.unadding(move))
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

/** The move element [tool] is editing, as the document has it now. */
internal fun Session.moveOf(tool: MoveTool): MoveFeature? = part.featureOrNull(tool.move)?.definition as? MoveFeature

/** Whether [move] carries nothing and turns nothing, as its numbers evaluate now. */
private fun Session.isNothing(move: MoveFeature): Boolean {
    val values = evaluation.parameters.inScope
    return move.by.all { lengthOf(it, values) == 0.0 } && quantityOf(move.angle, values, Dimension.ANGLE)?.value == 0.0
}

/** The box round [bodies] as they are drawn. */
private fun Session.boxOf(bodies: List<BodyId>): Aabb? =
    bodies.mapNotNull { view.shown.body(it.value)?.mesh?.box }.reduceOrNull { all, box -> all.union(box) }

/**
 * Turns the open move tool's move about what [pick] is, its angle kept: a straight edge, a round face's axis or a
 * construction line. False, nothing changed, where it is none of them.
 */
internal fun Session.turnAbout(pick: Pick?): Boolean {
    val id = view.tool?.move ?: return false
    val about = when (pick) {
        is Pick.OnEdge -> pick.key.takeIf { it.edge.curve is Line }?.faces?.map { FaceReference(it.value) }?.sortedBy { it.value }
            ?.takeIf { it.size == 2 }?.let { (first, second) -> TurnAxis.Edge(EdgeReference(first, second)) }
        is Pick.OnFace -> pick.key.face.takeIf { it.surface is Cylinder || it.surface is Cone }
            ?.let { TurnAxis.OfFace(FaceReference(it.name.value)) }
        is Pick.OnDatum -> pick.feature.takeIf { evaluation.datums[it] is DatumGeometry.Line }?.let(TurnAxis::Construction)
        is Pick.OnVertex, null -> null
    } ?: return false
    update(id) { feature -> (feature.definition as? MoveFeature)?.let { feature.copy(definition = it.copy(about = about)) } ?: feature }
    return true
}

private const val HALF = 0.5

/** This part without [feature], which was added last: its number free again, as if it had never been added. */
private fun Part.unadding(feature: FeatureId): Part =
    deleting(feature).let { if (feature == FeatureId("F${nextFeature - 1}")) it.copy(nextFeature = nextFeature - 1) else it }
