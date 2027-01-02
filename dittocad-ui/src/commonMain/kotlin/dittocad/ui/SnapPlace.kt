// It works out snaps where a face's solid stands and draws them where the face is ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchCurve
import dittocad.model.evaluation.Problem
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAt
import dittocad.viewport.standingAt

/**
 * A place a press held still offers to snap to, where something waits for a place (regression case 630): [point], what it
 * is [on], on the volume [body] or the [plane] through the origin, said as [name]; [shows] is lit on the model while the
 * row is pointed at.
 */
class SnapPlace(
    val name: String,
    val point: Vec3,
    val on: Snapped,
    val body: BodyId?,
    val shows: Selection,
    val plane: OriginPlane? = null,
)

/** The planes through the origin a press held still at [at] offers to snap to, while a handle waiting for its target shows them. */
internal fun Session.planePlaces(aim: Aim, at: Offset): List<SnapPlace> {
    if (view.reaching?.planes != true) return emptyList()
    return aim.planesUnder(at)
        .map { (plane, point, _) -> SnapPlace(plane.words, point, Snapped.PLANE, null, Selection.Empty, plane) }
}

internal fun Aim.planesUnder(at: Offset): List<Triple<OriginPlane, Vec3, Double>> {
    val ray = camera.ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
    return originPlanesAt(ray) { plane, point -> plane.holds(point, planesHalf) }.sortedBy { it.third }
}

/** This plane through the origin in words, as a list names it: "The XY plane". */
internal val OriginPlane.words: String get() = Language.spoken.thePlane2(name).replaceFirstChar(Char::uppercase)

/** Whether something waits for a place on the model: a handle for its target, or the move tool for its origin or a point. */
internal val Session.waitsForPlace: Boolean
    get() = view.reaching?.let { !it.handle.ring }
        ?: view.tool?.let { it.waitingFor == Waiting.ORIGIN || it.waitingFor == Waiting.PIVOT || it.pointing }
        ?: false

/** The circle and arc edges of [face] among [edges], the edges drawn of its body: a round face's rims, a disc's outline. */
internal fun rimsOf(face: FaceKey, edges: List<EdgeKey>): List<EdgeKey> = edges.filter { key ->
    key.body == face.body && key.isAlong(Circle::class) && key.edge in face.face.edges
}

/**
 * The places a press held still at [point] on round [face] offers to snap to (report 630): for each of its [rims],
 * nearest the press first, its centre and its point nearest the press, then [point] on the face itself. None where the
 * face is not round or has no rim.
 */
internal fun Session.roundPlaces(face: FaceKey, point: Vec3, rims: List<EdgeKey>): List<SnapPlace> {
    if (!isRound(face) || rims.isEmpty()) return emptyList()
    val body = BodyId(face.body)
    val faceShown = Selection.Faces(listOf(face))
    // Worked out where the face's volume stands, [point] gone back there, and the places carried where it is drawn: a
    // part placed among others draws its solid's own volume moved.
    val placed = view.shown.asDrawn(face)
    val own = placed.standingAt(point)
    val drawn = { at: Vec3 -> placed.drawnAt(at) }
    val nearest = rims.sortedBy { it.edge.distanceTo(own) }
    // Rims named alike, as a cylinder's two circles are, numbered nearest first; pointing at a row lights its rim.
    val names = distinct(nearest.map { describe(this, Selection.Edges(listOf(it))).orEmpty() })
    return nearest.zip(names).flatMap { (rim, name) ->
        val circle = rim.edge.curve as Circle
        val shown = Selection.Edges(listOf(rim))
        listOf(
            SnapPlace(
                Language.spoken.centreOf(name.replaceFirstChar(Char::lowercase)),
                drawn(circle.frame.origin),
                Snapped.CENTRE,
                body,
                shown,
            ),
            SnapPlace(name, drawn(rim.edge.curve.point(rim.edge.parameterOf(own))), Snapped.EDGE, body, shown),
        )
    } + SnapPlace(describe(this, faceShown).orEmpty(), point, Snapped.FACE, body, faceShown)
}

/**
 * The rims of the round face first among [picks] that is picked now (report 630), each to list after it under a held
 * press where the press did not reach it; none where no round face picked is there.
 */
internal fun Session.rimsPicked(picks: List<Pick>, edgesOf: (String) -> List<EdgeKey>): Pair<FaceKey, List<EdgeKey>>? {
    val picked = view.selection.picks.faces
    val face = picks.filterIsInstance<Pick.OnFace>().firstOrNull { it.key in picked && isRound(it.key) }?.key ?: return null
    val listed = picks.filterIsInstance<Pick.OnEdge>().map { it.key }.toSet()
    return rimsOf(face, edgesOf(face.body)).filterNot { it in listed }.takeIf { it.isNotEmpty() }?.let { face to it }
}

/**
 * Brings what waits for a place to [place], listed under a press held at [at], as a click on it would: a handle's size to it, linked as the settings say;
 * the move tool's origin there, or its next point.
 */
internal fun Session.snapTo(place: SnapPlace, at: Offset) {
    view.reaching?.takeIf { !it.handle.ring }?.let { waiting ->
        val handle = waiting.handle
        val length = handle.lengthReaching(place.point)
        val reach = Reach(place.point, at, length, place.on, place.plane, handle.canBe(length))
        return bringTo(waiting, reach)
    }
    val tool = view.tool ?: return
    when {
        tool.waitingFor == Waiting.ORIGIN -> {
            originTo(place.point)
            tool.waitingFor = null
        }
        tool.waitingFor == Waiting.PIVOT -> {
            pivotTo(place.point)
            tool.waitingFor = null
        }
        tool.pointing -> pointPicked(place.point to place.on, place.body)
    }
}

/**
 * The circle or arc of the open sketch [feature] a press held still on it, or on its centre, offers both of (for
 * picking in constraints), where it is picked already or a constraint waits for picks: the curve, then
 * its centre. None anywhere else.
 */
internal fun Session.roundSketchItems(feature: FeatureId, under: SketchItem?): List<SketchItem> {
    val sketch = sketchOf(this, feature) ?: return emptyList()
    val mode = view.sketch
    val round = sketch.curves.filter { it is SketchCurve.Circle || it is SketchCurve.Arc }.firstOrNull { curve ->
        when (under) {
            is SketchItem.Curve -> curve.id == under.id
            is SketchItem.Point -> curve.centre == under.id
            else -> false
        }
    } ?: return emptyList()
    val items = listOfNotNull(SketchItem.Curve(round.id), round.centre?.let(SketchItem::Point))
    return items.takeIf { mode.arming != null || items.any { it in mode.picked } }.orEmpty()
}

/**
 * [item] of the open sketch [feature] chosen from the list under a held press, as a click on it would pick it: taken by
 * the constraint waiting for picks, which is added once it has all it takes, or said why not; else picked, Shift
 * [adding] it.
 */
internal fun Session.chooseInSketch(feature: FeatureId, item: SketchItem, adding: Boolean) {
    val mode = view.sketch
    val kind = mode.arming ?: return mode.pick(item, adding)
    val sketch = sketchOf(this, feature)
    val solved = evaluation.sketches[feature]
    val takes = item in mode.picked || (sketch != null && solved != null && kind.accepts(mode.picked + item, sketch, solved))
    if (!takes) return refuse(Problem("${kind.toolTitle} takes ${kind.wants()}", remedy = "Pick ${kind.wants()}"))
    mode.pick(item, adding = true)
    if (sketch != null && !kind.wantsMore(Picks(mode.picked, sketch))) constrainArmed(feature)
}
