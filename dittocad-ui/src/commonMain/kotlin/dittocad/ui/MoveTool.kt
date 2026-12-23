package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.axisOfFace
import dittocad.model.evaluation.lineOfEdge

/**
 * The handle shown on the model: arrows that move what the move tool moves, or rings that rotate it, its two modes; or
 * the scale tool's arrow. Scale is a tool of its own, never a mode of the move tool: a move keeps every size, a scale
 * changes them all.
 */
enum class ToolHandle(private val titleSaid: () -> String) {
    MOVE({ Language.spoken.move() }),
    ROTATE({ Language.spoken.rotate() }),
    SCALE({ Language.spoken.scale() }),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * The move tool, open on [movers]: it sets where each stands, its location and rotation, never its origin (owner,
 * 2026-11-18), shown as it is edited, made one edit when it is applied (Enter, Apply, or
 * what it moves picked away) and taken back whole when it is cancelled (Escape). Nothing is added to the part. [handle]
 * is the handle it shows: arrows along what moves' own axes, rings about them, or the scale arrow; each rotation, by a
 * ring or about a line picked ([about]), composes into the one rotation. While [pointing], the next two places clicked
 * are a point and where it goes; while it waits for [Waiting.ORIGIN], the next place clicked is the origin of what
 * moves, nothing moved. [picked] is what was selected as it opened: a move handle dragged stays shown on it.
 */
class MoveTool(movers: List<Mover>, handle: ToolHandle, val picked: Selection = Selection.Empty) {
    /** What it moves: what was picked as it opened, then what is picked while it is open. */
    var movers: List<Mover> by mutableStateOf(movers)

    var handle: ToolHandle by mutableStateOf(handle)

    /** The line picked to rotate about, an edge, a round face's axis or a construction line; null for what moves' own axes. */
    var about: Line? by mutableStateOf(null)

    /**
     * The pivot picked, the point its rings rotate about while it is open; null for what moves' origin. Part of the tool,
     * never kept: what moves keeps its origin, and a rotation about the pivot sets its location and rotation.
     */
    var pivot: Vec3? by mutableStateOf(null)

    /** What it waits for a click on the model to pick, if anything: an origin, an axis, or a point and where it goes. */
    var waitingFor: Waiting? by mutableStateOf(null)

    /** Whether point to point waits for the point to move, then, once it is picked, [from], for where it goes. */
    val pointing: Boolean get() = waitingFor == Waiting.POINTS
    var from: Vec3? by mutableStateOf(null)

    /** Whether [from] is on what it moves: only then is where it goes offered as a link. */
    var fromMoved: Boolean = false

    /** While a place is waited for, where a click would pick it, and what it is on. */
    var aimed: Pair<Vec3, Snapped>? by mutableStateOf(null)

    /** Whether a click on the model is waited for. */
    val waiting: Boolean get() = waitingFor != null
}

/** What the move tool can wait for a click on the model to pick. */
enum class Waiting {
    /** The origin of what it moves, which it rotates and scales about: set, nothing moved. */
    ORIGIN,

    /** The line it rotates about: an edge, a round face's axis or a construction line. */
    AXIS,

    /** A point, then where it goes. */
    POINTS,

    /** The pivot its rings rotate about. */
    PIVOT,
}

/** The volumes [selection] stands for that a move can carry: its own volumes, none of a tool's, all of this part's. */
internal fun Session.movableBodies(selection: Selection = view.selection): List<BodyId> =
    // An assembly is moved by where its parts are placed, not by moving the bodies of the part being edited in it.
    if (selection is Selection.Assembly) {
        emptyList()
    } else {
        view.bodiesOf(selection).filter { toolOf(it.value) == null && it in evaluation.bodies }.sorted()
    }

/** The volumes [movers] stand for, as the part being edited has them now. */
internal fun Session.bodiesOf(movers: List<Mover>): List<BodyId> = evaluation.bodies.keys.filter { body ->
    movers.any { mover ->
        when (mover) {
            is Mover.Volume -> body.creator == mover.feature
            is Mover.Element -> part.featureOrNull(body.creator)?.element?.let { it in part.within(mover.element) } == true
            is Mover.Part -> mover.part == active
            is Mover.Face -> faceOf(mover)?.first == body
        }
    }
}.sorted()

/**
 * Opens the move tool on what is picked, showing [handle], or the scale tool on the one volume picked; with it open
 * already, shows [handle] instead where it is one of its modes. Nothing changes where nothing that moves is picked, nor
 * between moving and scaling: the one is applied or cancelled before the other opens.
 */
fun Session.openMove(handle: ToolHandle) {
    val open = view.tool ?: return openOnPicked(handle)
    if (open.handle == handle || handle !in handlesOf(open)) return
    // Each mode waits for picks of its own: a pick waited for in the mode left is let go of.
    open.waitingFor = null
    open.from = null
    open.aimed = null
    open.handle = handle
}

/**
 * Opens the move tool on what is picked; with two points picked, what the first is on moves so the first lands on the
 * second, as point to point would.
 */
private fun Session.openOnPicked(handle: ToolHandle) {
    // A flat face picked alone is tilted by rings of its own, a turn of the face (owner, 2026-11-18).
    if (handle == ToolHandle.ROTATE && faceToTurn() != null) {
        view.faceRings = true
        return
    }
    val points = twoPointsPicked()
    val movers = points?.let { moversOf(Selection.Body(BodyId(it.first.body))) } ?: moversOf()
    if (movers.isEmpty() || (handle == ToolHandle.SCALE && !scales(movers))) return
    toolEdit.open()
    view.tool = MoveTool(movers, if (points == null) handle else ToolHandle.MOVE)
    // The first point is on what moves, so the second is offered as a link.
    // Each where it is drawn: the second may be another part's, its solid's own volume drawn where the part is placed.
    points?.let { (from, to) ->
        pointToPoint(view.shown.asDrawn(from).position, SnapTarget(view.shown.asDrawn(to).position, Snapped.VERTEX), fromMoved = true)
    }
}

/** Opens the move tool as the move handle of what is picked is pressed: what the handle moves is what it moves. */
internal fun Session.openOriginMove() {
    if (view.tool != null || inTool) return
    val movers = moversOf().takeIf { it.isNotEmpty() } ?: return
    toolEdit.open()
    view.tool = MoveTool(movers, ToolHandle.MOVE, picked = view.selection)
}

/** Shows the move tool's other handle: the rings after the arrows, the arrows after the rings. */
fun Session.cycleMoveHandle() {
    val open = view.tool ?: return
    val shown = handlesOf(open)
    openMove(shown[(shown.indexOf(open.handle) + 1) % shown.size])
}

/** The modes [tool] has, its toggle's and Space's: Move, and Rotate where it rotates; the scale tool has its own alone. */
internal fun Session.handlesOf(tool: MoveTool): List<ToolHandle> = when {
    tool.handle == ToolHandle.SCALE -> listOf(ToolHandle.SCALE)
    rotates(tool) -> listOf(ToolHandle.MOVE, ToolHandle.ROTATE)
    else -> listOf(ToolHandle.MOVE)
}

/** Whether [movers] are what the scale tool scales: one volume alone, about its own origin. */
internal fun Session.scales(movers: List<Mover>): Boolean = movers.singleOrNull().let { it is Mover.Volume && !isConstruction(it) }

/** Makes what the move tool did one edit that can be undone, and closes it. */
fun Session.applyMove() {
    view.tool ?: return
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

/** Sets the origin of what the open move tool moves, alone, to [point], nothing moved (Set origin). */
internal fun Session.originTo(point: Vec3) {
    val mover = view.tool?.movers?.singleOrNull() ?: return
    changeDocument(originSet(document, mover, point))
}
