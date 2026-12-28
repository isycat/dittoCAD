package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.sketchLinksOf
import dittocad.model.document.sketchPoint
import dittocad.model.document.sketchPointHandle
import dittocad.model.document.sketchWayHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointOn
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.faces
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.plainStanding
import dittocad.model.evaluation.point
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.inPart
import kotlin.math.abs

/** What of the model the pointer is on, where a 3D line places its next point: a vertex, an edge or a face. */
sealed interface ModelHit {
    val at: Vec3

    /** On the face [key], at [at]. */
    class OnFace(override val at: Vec3, val key: FaceKey) : ModelHit

    /** On the edge [key], at [at]. */
    class OnEdge(override val at: Vec3, val key: EdgeKey) : ModelHit

    /** At a vertex of body [body], at [at]. */
    class OnVertex(override val at: Vec3, val body: String) : ModelHit

    /** At the middle of the edge [key], at [at]. */
    class AtMiddle(override val at: Vec3, val key: EdgeKey) : ModelHit

    /** At the centre of the round edge [key], at [at]. */
    class AtCentre(override val at: Vec3, val key: EdgeKey) : ModelHit
}

/** What a 3D line's next point lands on, as the pointer shows it before the click. */
sealed interface SpaceSnap {
    /** What the mark beside the pointer says. */
    val words: String

    /** On a point of the sketch, in 3D or on its plane: the line joins it. */
    class OnPoint(val id: SketchPointId) : SpaceSnap {
        override val words = Language.spoken.onPoint()
    }

    /** On the model: linked to the spot on the face or edge, or to the corner. */
    class OnModel(val hit: ModelHit) : SpaceSnap {
        override val words = when (hit) {
            is ModelHit.OnFace -> Language.spoken.onFace()
            is ModelHit.OnEdge -> Language.spoken.onEdge()
            is ModelHit.OnVertex -> Language.spoken.onCorner()
            is ModelHit.AtMiddle -> Language.spoken.edgeMiddle()
            is ModelHit.AtCentre -> Language.spoken.centre()
        }
    }

    /** Along [axis] from the line's last point: the line is linked along it. */
    class Along(val axis: Axis) : SpaceSnap {
        override val words = "Along ${axis.name}"
    }

    /** On the sketch's plane, where a line in 3D starts in empty space. */
    data object OnPlane : SpaceSnap {
        override val words = Language.spoken.onTheSketchSPlane()
    }

    /** On the plane of the flat face picked to draw on, [plane]: the point is linked to the spot of the face's plane. */
    class OnFacePlane(val plane: SpacePlane) : SpaceSnap {
        override val words = if (plane.construction != null) Language.spoken.onThePlane() else Language.spoken.onTheFaceSPlane()
    }

    /**
     * Over nothing that gives the point a depth: a click places nothing; a length typed places it that far toward the
     * pointer, on the plane through the line's last point that faces the view.
     */
    data object Free : SpaceSnap {
        override val words = Language.spoken.typeALengthOrTapX()
    }
}

/**
 * What is drawn on in 3D, its plane through [origin] square to [normal]: a flat face picked, face [face] of body [body],
 * found again by its name as the model is made anew, which adds no element, each point drawn on it linked to it; or a
 * construction plane made on the fly through three of the sketch's points (decision 6).
 */
data class SpacePlane(
    val body: String?,
    val face: dittocad.kernel.topology.FaceName?,
    val origin: Vec3,
    val normal: Vec3,
    /** The construction plane made on the fly through three of the sketch's points, where this is one. */
    val construction: FeatureId? = null,
)

/** Where the Line tool in 3D would put its next point: [at], landing on [on]. */
class SpaceAim(val at: Vec3, val on: SpaceSnap)

/**
 * A drag in 3D: from where it was pressed, [from], the points it moves and where each started; and the links of those
 * linked to a spot on a face or along an edge, [sliding], which move the spot with the point so it slides along them.
 */
class SpaceDrag(
    val from: Vec3,
    val starts: Map<SketchPointId, Vec3>,
    val normal: Vec3,
    val sliding: Map<SketchPointId, SnapLink> = emptyMap(),
)

/** Where every point of [solved] is in the model: flat ones on its plane, free ones off it at their heights. */
fun pointsInModel(solved: SolvedSketch?): Map<SketchPointId, Vec3> =
    solved?.geometry?.points?.keys?.associateWith { solved.frame.toWorld(checkNotNull(solved.geometry.at(it))) }.orEmpty()

/** [sketch]'s free points, off its plane. */
fun freePointsOf(sketch: SketchDefinition?): Set<SketchPointId> = sketch?.points?.filter { it.free }?.mapTo(HashSet()) { it.id }.orEmpty()

/** [sketch]'s lines with a free end, which run off its plane and are drawn and picked in 3D. */
fun freeLinesOf(sketch: SketchDefinition?): List<SketchCurve.Line> {
    val free = freePointsOf(sketch)
    return sketch?.curves?.filterIsInstance<SketchCurve.Line>()?.filter { it.start in free || it.end in free }.orEmpty()
}

/** Whether [item] of [sketch] is off its plane: a free point, or a line with a free end. */
fun isFree(sketch: SketchDefinition?, item: SketchItem): Boolean = when (item) {
    is SketchItem.Point -> item.id in freePointsOf(sketch)
    is SketchItem.Curve -> freeLineOf(sketch, item.id) != null
    else -> false
}

/** Line [id] of [sketch], looked up by its id, where it has a free end; else null. */
private fun freeLineOf(sketch: SketchDefinition?, id: dittocad.model.document.SketchCurveId): SketchCurve.Line? {
    val line = sketch?.curvesById?.get(id) as? SketchCurve.Line ?: return null
    val points = sketch.pointsById
    return line.takeIf { points[it.start]?.free == true || points[it.end]?.free == true }
}

/**
 * The pointer in 3D in an open sketch: the Line tool places a point where it is clicked, on a point of the sketch, held
 * to the corner, edge or face of the model it is on, held along X, Y or Z from the last point, or else on the sketch's
 * plane for a first point and on the plane through the last point facing the view after; and joins it to that point.
 * The selection tool picks and drags the 3D points and lines.
 */
class SpacePointer(
    private val session: Session,
    private val feature: FeatureId,
    private val cameraOf: () -> Camera,
    private val size: Pair<Int, Int>,
    private val reach: Float,
    private val hit: (Offset) -> ModelHit?,
) {
    private val mode get() = session.view.sketch
    private val solved get() = session.evaluation.sketches[feature]
    private val sketch get() = sketchOf(session, feature)

    private fun screen(at: Vec3): Offset? =
        cameraOf().project(at, size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    /** Where every point of the sketch is in the model: its free points, and its flat ones. */
    private fun everyPoint(): Map<SketchPointId, Vec3> = pointsInModel(solved)

    /**
     * The point of the sketch, 3D or on its plane, within reach of [at], the nearest; but not one the model under the
     * pointer, [model], hides, as a face hides the sketch's origin under it.
     */
    private fun anyPointAt(at: Offset, model: ModelHit?): Pair<SketchPointId, Vec3>? {
        val eye = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second).origin
        val front = model?.at?.distanceTo(eye)
        return everyPoint().filterValues { front == null || it.distanceTo(eye) <= front + HIDDEN_BEHIND }
            .mapNotNull { (id, point) -> screen(point)?.let { Triple(id, point, (it - at).getDistance()) } }
            .filter { it.third <= reach }.minByOrNull { it.third }?.let { it.first to it.second }
    }

    /** The free point within reach of [at], the nearest. */
    private fun pointAt(at: Offset): SketchPointId? {
        val free = freePointsOf(sketch)
        return everyPoint().filterKeys { it in free }
            .mapNotNull { (id, point) -> screen(point)?.let { id to (it - at).getDistance() } }
            .filter { it.second <= reach }.minByOrNull { it.second }?.first
    }

    /** The free point or line under [at]: a point first, as it is the smaller target. */
    fun itemAt(at: Offset): SketchItem? {
        pointAt(at)?.let { return SketchItem.Point(it) }
        val points = everyPoint()
        return freeLinesOf(sketch).mapNotNull { line ->
            val a = points[line.start]?.let(::screen) ?: return@mapNotNull null
            val b = points[line.end]?.let(::screen) ?: return@mapNotNull null
            line.id to spanDistance(at, a, b)
        }.filter { it.second <= reach }.minByOrNull { it.second }?.let { SketchItem.Curve(it.first) }
    }

    /** The pointer at [at]: with the Line tool, where its next point would go; else what a click would pick. */
    fun hover(at: Offset) {
        mode.spacePointer = at
        mode.spaceAim = if (mode.tool == SketchTool.LINE) aimAt(at) else null
        mode.hovered = if (mode.tool == SketchTool.LINE) null else itemAt(at)
    }

    /**
     * Where the Line tool's next point goes for the pointer at [at]: on a point of the sketch, a corner or an edge of
     * the model, along X, Y or Z from the last point, on a face, or else in space.
     */
    fun aimAt(at: Offset): SpaceAim? {
        val from = mode.chainedFrom?.let { everyPoint()[it] }
        val model = hit(at)
        // An axis tapped holds the line along it whatever else the pointer is near.
        val locked = mode.spaceLock?.let { axis -> from?.let { alongAxis(at, it, setOf(axis), Float.POSITIVE_INFINITY) } }
        return locked
            ?: anyPointAt(at, model)?.let { (id, point) -> SpaceAim(point, SpaceSnap.OnPoint(id)) }
            ?: edgePlaceAt(at, model)?.let { SpaceAim(it.at, SpaceSnap.OnModel(it)) }
            ?: aimOnModel(at, model, from)
            ?: inSpace(at, from)
    }

    /** On a corner or an edge of the model under the pointer, else along X, Y or Z from [from], else on a face. */
    private fun aimOnModel(at: Offset, model: ModelHit?, from: Vec3?): SpaceAim? =
        model?.takeIf { it !is ModelHit.OnFace }?.let { SpaceAim(it.at, SpaceSnap.OnModel(it)) }
            ?: from?.let { alongAxis(at, it, Axis.entries.toSet(), reach) }
            ?: model?.let { SpaceAim(it.at, SpaceSnap.OnModel(it)) }

    /**
     * The middle of the edge the pointer is on, [model], where the pointer at [at] is within reach of it; or the centre
     * of the round edge it was last on, where it is within reach of that. Being on a round edge marks it for its centre.
     */
    private fun edgePlaceAt(at: Offset, model: ModelHit?): ModelHit? {
        val edge = (model as? ModelHit.OnEdge)?.key
        if (edge != null && edge.isAlong(Circle::class)) mode.spaceRound = edge
        return edge?.let { middleNear(at, it) } ?: mode.spaceRound?.let { centreNear(at, it) }
    }

    /** The middle of [edge], where the pointer at [at] is within reach of it. */
    private fun middleNear(at: Offset, edge: EdgeKey): ModelHit? =
        edge.pointAt((edge.start + edge.end) / 2).takeIf { withinReach(it, at) }?.let { ModelHit.AtMiddle(it, edge) }

    /** The centre of round edge [round], where the pointer at [at] is within reach of it. */
    private fun centreNear(at: Offset, round: EdgeKey): ModelHit? =
        (round.analytic as? Circle)?.frame?.origin?.takeIf { withinReach(it, at) }?.let { ModelHit.AtCentre(it, round) }

    /** Whether [point] is seen within reach of the pointer at [at]. */
    private fun withinReach(point: Vec3, at: Offset): Boolean = screen(point)?.let { (it - at).getDistance() <= reach } == true

    /** Where the pointer at [at] meets the plane through [from] facing the view, or with no [from] the sketch's plane. */
    private fun inSpace(at: Offset, from: Vec3?): SpaceAim? = mode.spacePlane?.let { plane ->
        // A face picked to draw on: the pointer lands on its plane, wherever it is over nothing.
        onPlane(at, plane.origin, plane.normal)?.let { SpaceAim(it, SpaceSnap.OnFacePlane(plane)) }
    } ?: if (from != null) {
        onPlane(at, from, cameraOf().facing)?.let { SpaceAim(it, SpaceSnap.Free) }
    } else {
        session.evaluation.sketches[feature]?.frame
            ?.let { plane -> onPlane(at, plane.origin, plane.z) }
            ?.let { SpaceAim(it, SpaceSnap.OnPlane) }
    }

    /**
     * The point on the one of [axes] through [from] nearest the pointer's ray, of those passing within [within] pixels
     * of [at] on the screen, the nearest.
     */
    private fun alongAxis(at: Offset, from: Vec3, axes: Set<Axis>, within: Float): SpaceAim? {
        val start = screen(from) ?: return null
        val ray = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
        return axes.mapNotNull { axis ->
            val direction = axisVector(axis)
            val end = screen(from + direction) ?: return@mapNotNull null
            val across = lineDistance(at, start, end) ?: return@mapNotNull null
            if (across > within) return@mapNotNull null
            nearestOnLine(from, direction, ray.origin, ray.direction)?.let { Triple(axis, it, across) }
        }.minByOrNull { it.third }
            // A point on the axis at the last point itself would draw no line.
            ?.takeIf { (_, point) -> point.distanceTo(from) > 0.0 }
            ?.let { (axis, point) -> SpaceAim(point, SpaceSnap.Along(axis)) }
    }

    /** A click at [at]: the Line tool places its next point there, as [aimAt] says; the selection tool picks what is there. */
    fun click(at: Offset, adding: Boolean) {
        if (mode.tool != SketchTool.LINE) return mode.pick(itemAt(at), adding)
        if (mode.pickingPlane) return pickPlane(at)
        aimAt(at)?.let {
            if (mode.drawingInput?.blank != false) {
                mode.stopTyping()
                session.placeInSpace(feature, it)
            } else {
                mode.spaceAim = it
                session.placeTyped()
            }
        }
    }

    /** A click while a plane to draw on is asked for: a flat face there becomes it; anything else says what to pick. */
    private fun pickPlane(at: Offset) {
        val model = hit(at)
        // Three of the sketch's points, one click each, make a plane through them on the fly.
        anyPointAt(at, model)?.let { (id, _) -> return throughPoint(id) }
        val flat = (model as? ModelHit.OnFace)?.takeIf { it.key.isOn(dittocad.kernel.geometry.Plane::class) }
            ?: return session.view.announce(PICK_A_FLAT_FACE)
        mode.pickingPlane = false
        mode.spacePlane = SpacePlane(flat.key.body, flat.key.name, flat.at, flat.key.normalAt(flat.at))
        mode.spaceAim = null
    }

    /** Point [id] picked for a plane on the fly: with three, the plane is made and drawn on. */
    private fun throughPoint(id: SketchPointId) {
        val through = (mode.planeThrough - id + id).takeLast(PLANE_POINTS)
        mode.planeThrough = through
        if (through.size < PLANE_POINTS) return
        mode.planeThrough = emptyList()
        val made = session.planeOnTheFly(feature, through) ?: return
        mode.pickingPlane = false
        mode.spacePlane = made
        mode.spaceAim = null
    }

    /**
     * A press at [at] that starts a drag with the selection tool: on a free point that can still move, or a free line
     * whose free ends can, which then moves on the plane through where it was pressed, square to the view.
     */
    fun grab(at: Offset): Boolean {
        val solved = solved ?: return false
        if (mode.tool != SketchTool.SELECT) return false
        val free = freePointsOf(sketch)
        // A point linked to a spot on a face or along an edge slides along it, its link following, as it is dragged.
        val sliding = session.document.sketchLinksOf(session.active, feature)
            .filter { it.to is Anchor.OnFace || it.to is Anchor.OnEdge }
            .mapNotNull { link -> link.handle.sketchPoint?.let { it to link } }.toMap()
        val moved = when (val item = itemAt(at)) {
            is SketchItem.Point -> listOf(item.id)
            is SketchItem.Curve -> freeLineOf(sketch, item.id)?.let { listOf(it.start, it.end) }
            else -> null
        }?.filter { (it in solved.freedom.points || it in sliding) && it in free }.orEmpty()
        val points = everyPoint()
        val starts = moved.mapNotNull { id -> points[id]?.let { id to it } }.toMap()
        val first = starts.values.firstOrNull() ?: return false
        // On a face, it slides over the face's own plane there, so it goes where the pointer does; else square to the view.
        val normal = (hit(at) as? ModelHit.OnFace)?.takeIf { it.at.distanceTo(first) < ON_FACE }?.let { it.key.normalAt(it.at) }
            ?: cameraOf().facing
        val pressed = onPlane(at, first, normal) ?: return false
        mode.spaceDragged = SpaceDrag(pressed, starts, normal, sliding.filterKeys { it in starts })
        session.beginGesture()
        return true
    }

    /** Moves what is dragged as far as the pointer has come; the sketch solves from there, its constraints holding. */
    fun dragTo(at: Offset) {
        val drag = mode.spaceDragged ?: return
        val by = onPlane(at, drag.from, drag.normal)?.minus(drag.from) ?: return
        val frame = solved?.frame ?: return
        val bodies = session.evaluation.bodies
        // Each linked point's spot moved to where the pointer puts it on its face or edge, and the point with it.
        val slid = drag.sliding.mapNotNull { (id, link) ->
            val wanted = drag.starts[id]?.plus(by) ?: return@mapNotNull null
            session.slidTo(link.to, wanted, bodies.laidOutView())?.let { anchor -> Triple(id, link, anchor) }
        }
        val placed = drag.starts.mapValues { (id, start) ->
            slid.firstOrNull { it.first == id }?.third?.point(bodies.laidOutView()) ?: (start + by)
        }
        // By the point the link holds, not the link itself: from the second step on the document holds the last step's.
        val moved = slid.associate { (_, link, anchor) -> link.handle to anchor }
        val drawn = (session.part.featureOrNull(feature)?.definition as? SketchFeature)?.sketch ?: return
        val settled = session.settledSketch(feature, drawn)
        val next = settled.copy(
            points = settled.points.map { point ->
                placed[point.id]?.let(frame::toLocal)?.let { to -> point.copy(x = to.x, y = to.y, z = to.z) } ?: point
            },
        )
        session.changeDocument(
            session.document.updatingPart(session.active) {
                it.updating(feature) { current -> current.copy(definition = SketchFeature(next)) }
            }
                .let { document -> document.copy(snapLinks = document.snapLinks.map { it.slidTo(moved) }) },
        )
    }

    /** Lets the drag go: all it moved is one edit. */
    fun drop() {
        mode.spaceDragged ?: return
        mode.spaceDragged = null
        session.endGesture()
    }

    /** Where the pointer's ray at [at] meets the plane through [through] square to [normal]. */
    private fun onPlane(at: Offset, through: Vec3, normal: Vec3): Vec3? {
        val ray = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
        val along = ray.direction dot normal
        if (abs(along) < PARALLEL) return null
        return ray.origin + ray.direction * (((through - ray.origin) dot normal) / along)
    }

    private companion object {
        const val PARALLEL = 1e-9

        // How near a point the face under the pointer must be met for the point to be taken as on it, in millimetres.
        const val ON_FACE = 1e-3

        // How far behind what the pointer is on a point of the sketch may lie and still be seen, as one on it, in millimetres.
        const val HIDDEN_BEHIND = 1e-3
    }
}

/**
 * The place of the model [hit] is on, as a link holds a point there: the corner, the spot along the edge, the spot on the
 * face; null where none names it, as an edge between other than two faces.
 */
private fun Session.anchorOf(hit: ModelHit): Anchor? {
    val bodies = evaluation.bodies
    return when (hit) {
        is ModelHit.OnVertex -> cornerAt(active, BodyId(hit.body), hit.at, bodies.laidOutView())
        is ModelHit.OnEdge -> hit.key.anchorAt(active, hit.at, bodies.laidOutView())
        is ModelHit.OnFace -> hit.key.anchorAt(active, hit.at, bodies.laidOutView())
        // An edge's middle is the spot half way along it, wherever it moves (decision 5).
        is ModelHit.AtMiddle -> hit.key.anchorAt(active, hit.at, bodies.laidOutView())?.copy(along = HALF_WAY)
        is ModelHit.AtCentre -> centreAt(active, BodyId(hit.key.body), hit.key.inPart(hit.at), bodies.laidOutView())
    }
}

/**
 * [place], a spot on a face or along an edge, moved to the spot of the same face or edge nearest [wanted]; null where
 * the face or edge is not there.
 */
private fun Session.slidTo(place: Anchor, wanted: Vec3, bodies: Map<BodyId, dittocad.kernel.topology.Body>): Anchor? = when (place) {
    is Anchor.OnFace -> place.face.faces(bodies).firstOrNull()?.surface?.parameters(wanted)?.let { place.copy(at = listOf(it.x, it.y)) }
    is Anchor.OnEdge -> {
        val (a, b) = place.faces.takeIf { it.size == 2 }?.map { it.faces(bodies) } ?: return null
        val other = b.flatMapTo(HashSet()) { it.edges }
        val edge = a.flatMap { it.edges }.filter { it in other }.minByOrNull { it.distanceTo(wanted) }
        edge?.let { edgePointOn(active, place.faces.first().body, it, wanted, bodies) }
    }
    else -> null
}

/** This link with its spot on a face or along an edge where [moved] puts the point it holds; else as it is. */
private fun SnapLink.slidTo(moved: Map<SnappedHandle, Anchor>): SnapLink =
    moved[handle]?.takeIf { to is Anchor.OnFace || to is Anchor.OnEdge }?.let { copy(to = it) } ?: this

/** The spot [at] of [plane]'s face's surface, past the face too; null where the face is no longer there. */
private fun Session.facePlaneSpot(plane: SpacePlane, at: Vec3): Anchor? {
    val bodies = evaluation.bodies
    val body = BodyId(plane.body ?: return null)
    val face = plane.face?.let { name -> bodies[body]?.solid?.faceOfName(name) } ?: return null
    return facePointAt(active, body, face, at, bodies.laidOutView())
}

/** The principal plane square to [axis], whose normal a line held along the axis runs along. */
private fun squareTo(axis: Axis): SketchPlane = when (axis) {
    Axis.X -> SketchPlane.YZ
    Axis.Y -> SketchPlane.XZ
    Axis.Z -> SketchPlane.XY
}

/**
 * Places the next point of the line drawn in 3D in sketch [feature] where [aim] lands, joined to the last point, and goes
 * on from it; with [length] typed, at that length from the last point toward where [aim] lands, its distance held. A
 * point on the sketch's plane is flat; any other is free, at its height off the plane. A point on the model is linked to
 * the corner, the spot along the edge or the spot on the face it is on, and a line along X, Y or Z linked along it, as
 * every link is (decisions 4 and 5); where no place names it, it is fixed where it was clicked.
 */
fun Session.placeInSpace(feature: FeatureId, aim: SpaceAim, length: Pair<String, Double>? = null) {
    val mode = view.sketch
    val solved = evaluation.sketches[feature] ?: return
    val from = mode.chainedFrom
    val landing = landingOf(aim, from?.let { inModel(solved, it) }, length)
    val drawn = (part.featureOrNull(feature)?.definition as? SketchFeature)?.sketch
    if (landing == null || drawn == null) return
    var sketch = settledSketch(feature, drawn)
    val links = mutableListOf<SnapLink>()
    val point = (landing.on as? SpaceSnap.OnPoint)?.id ?: withLandedPoint(feature, sketch, solved, landing, links).let { (landed, added) ->
        sketch = landed
        added
    }
    if (from != null && from != point) {
        val (withLine, line) = sketch.addingCurve { SketchCurve.Line(it, from, point) }
        sketch = withLine
        (landing.on as? SpaceSnap.Along)?.axis?.let { axis ->
            links += SnapLink(sketchWayHandle(active, feature, line), Anchor.OnPlane(active, squareTo(axis), listOf(0.0, 0.0, 0.0)))
        }
        length?.let { sketch = sketch.constrained(SketchConstraint.Distance(from, point, it.first)) }
    }
    val next = sketch
    changeDocument(
        document.updatingPart(active) { it.updating(feature) { current -> current.copy(definition = SketchFeature(next)) } }
            .let { it.copy(snapLinks = it.snapLinks + links) },
    )
    mode.chainedFrom = point
    mode.spaceAim = null
    mode.spaceLock = null
}

/**
 * Where the next point lands: where [aim] does, or, with [length] typed, that far from [start] toward it, on nothing but
 * the line. Null where it lands nowhere: a length with no line yet, or a click on nothing, which says what to do, as a
 * depth is never guessed.
 */
private fun Session.landingOf(aim: SpaceAim, start: Vec3?, length: Pair<String, Double>?): SpaceAim? {
    if (length != null) return aim.atLength(start, length.second)
    if (aim.on == SpaceSnap.Free) view.announce(NOTHING_GIVES_DEPTH)
    return aim.takeIf { it.on != SpaceSnap.Free }
}

/**
 * [sketch] with a new point where [landing] lands, flat on the plane or free at its height, and the point's id. A point on
 * the model is linked to the place it is on, the link added to [links]; where no place names it, it is fixed there.
 */
private fun Session.withLandedPoint(
    feature: FeatureId,
    sketch: SketchDefinition,
    solved: SolvedSketch,
    landing: SpaceAim,
    links: MutableList<SnapLink>,
): Pair<SketchDefinition, SketchPointId> {
    val local = solved.frame.toLocal(landing.at)
    val (withPoint, added) = sketch.addingPoint(local.x, local.y, local.z.takeIf { landing.on != SpaceSnap.OnPlane })
    val on = landing.on
    // On a plane made on the fly, which reads the sketch's points: its depth only, as a link to it would read itself.
    if (!(on is SpaceSnap.OnModel || (on is SpaceSnap.OnFacePlane && on.plane.construction == null))) return withPoint to added
    // On the model, the place it is on; on a face's plane, past the face too, the spot of its plane, which moves as the face does.
    val anchor = (on as? SpaceSnap.OnModel)?.let { anchorOf(it.hit) }
        ?: (on as? SpaceSnap.OnFacePlane)?.let { facePlaneSpot(it.plane, landing.at) }
    return if (anchor == null) {
        withPoint.constrained(SketchConstraint.Fixed(added)) to added
    } else {
        (withPoint to added).also { links += SnapLink(sketchPointHandle(active, feature, added), anchor) }
    }
}

/** Whether a length can be typed for the 3D line being drawn in [session]: once it has a point to go on from. */
fun typesInSpace(session: Session): Boolean {
    val mode = session.view.sketch
    return mode.feature != null && mode.threeD && mode.tool == SketchTool.LINE && mode.chainedFrom != null
}

/**
 * P tapped while drawing in 3D: asks for a flat face to draw on, the next click picking it; tapped with one picked,
 * draws in space again, as before one was.
 */
fun Session.pickPlaneInSpace() {
    val mode = view.sketch
    if (mode.spacePlane != null || mode.pickingPlane) {
        mode.spacePlane = null
        mode.pickingPlane = false
        mode.planeThrough = emptyList()
    } else {
        mode.pickingPlane = true
        view.announce(PICK_A_FLAT_FACE)
    }
    mode.spaceAim = null
}

/** X, Y or Z tapped while a 3D line is drawn: holds its next segment along that axis, or, tapped again, lets go. */
fun Session.lockInSpace(axis: Axis) {
    view.sketch.spaceLock = axis.takeIf { it != view.sketch.spaceLock }
}

/** The model's [axis] as a direction. */
internal fun axisVector(axis: Axis): Vec3 = when (axis) {
    Axis.X -> Vec3(1.0, 0.0, 0.0)
    Axis.Y -> Vec3(0.0, 1.0, 0.0)
    Axis.Z -> Vec3(0.0, 0.0, 1.0)
}

/**
 * The point on the line through [origin] along [direction] nearest the ray from [from] along [toward]; null where the
 * two run parallel.
 */
private fun nearestOnLine(origin: Vec3, direction: Vec3, from: Vec3, toward: Vec3): Vec3? {
    val across = direction cross toward
    val square = across dot across
    if (square == 0.0) return null
    val t = ((from - origin) cross toward) dot across / square
    return origin + direction * t
}

/** How far [point] is from the whole line through [a] and [b], on the screen; null where they are one point. */
private fun lineDistance(point: Offset, a: Offset, b: Offset): Float? {
    val along = b - a
    val length = along.getDistance().takeIf { it > 0f } ?: return null
    return abs((point - a).x * along.y - (point - a).y * along.x) / length
}

/** How far [point] is from the segment [a] to [b], on the screen. */
private fun spanDistance(point: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (point - a).getDistance()
    val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
    return (point - (a + along * t)).getDistance()
}

/** The colour X, Y or Z is drawn in, everywhere. */
private fun colourOf(axis: Axis): Color = when (axis) {
    Axis.X -> X_AXIS
    Axis.Y -> Y_AXIS
    Axis.Z -> Z_AXIS
}

/**
 * The open sketch's 3D lines and points over the model, each in the free colour while it can still move, else the
 * defined colour; picked ones lit, the one under the pointer bold. In 3D, with the Line tool: the line the next click
 * would draw, dashed from the last point to where it would land, with its length; the axis it would run along, drawn
 * through the last point in its colour; and a mark where it lands saying what holds it there.
 */
@Composable
fun SpaceSketchOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val feature = session.view.sketch.feature ?: return
    val mode = session.view.sketch
    val sketch = sketchOf(session, feature)
    val lines = freeLinesOf(sketch)
    val free = freePointsOf(sketch)
    if (free.isEmpty() && !mode.threeD) return
    val solved = session.evaluation.sketches[feature]
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val points = pointsInModel(solved)
    Canvas(Modifier.fillMaxSize()) {
        val screen = { at: Vec3 -> camera().project(at, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
        if (solved != null) {
            val conflicting = solved.conflicting.isNotEmpty()
            val moving = solved.freedom.points
            lines.forEach { line ->
                val a = points[line.start]?.let(screen) ?: return@forEach
                val b = points[line.end]?.let(screen) ?: return@forEach
                val item = SketchItem.Curve(line.id)
                val colour = when {
                    item in mode.picked -> Picked
                    conflicting -> colors.error
                    line.start in moving || line.end in moving -> colors.primary
                    else -> colors.onSurface
                }
                drawLine(colour, a, b, (if (item == mode.hovered || item in mode.picked) SPACE_BOLD else SPACE_STROKE).toPx())
            }
            free.forEach { id ->
                val centre = points[id]?.let(screen) ?: return@forEach
                val item = SketchItem.Point(id)
                val colour = when {
                    item in mode.picked -> Picked
                    id in moving -> colors.primary
                    else -> colors.onSurface
                }
                drawCircle(colour, (if (item == mode.hovered) SPACE_DOT_HOVERED else SPACE_DOT).toPx(), centre)
            }
        }
        if (!mode.threeD) return@Canvas
        // While drawing in 3D it says so at all times, so 3D and the plane are never mistaken for each other.
        val said = when {
            mode.pickingPlane -> PICK_A_FLAT_FACE
            mode.spacePlane != null -> ON_FACE_PLANE
            else -> IN_3D
        }
        val banner = measurer.measure(labelText(said), TextStyle(color = colors.primary, fontSize = LABEL_SIZE))
        drawOutlinedText(banner, Offset((size.width - banner.size.width) / 2f, BANNER_TOP.toPx()))
        val from = mode.chainedFrom?.let { points[it] }
        val raw = mode.spaceAim ?: return@Canvas
        val aim = mode.drawingInput?.first?.let { raw.atLength(from, it.value) } ?: raw
        val landing = screen(aim.at) ?: return@Canvas
        val snap = aim.on
        val guide = if (snap is SpaceSnap.Along) colourOf(snap.axis) else colors.primary
        if (from != null && snap is SpaceSnap.Along) axisGuide(from, snap.axis, screen, guide)
        val start = from?.let(screen)
        if (start != null) {
            drawLine(guide, start, landing, SPACE_STROKE.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_ON, DASH_ON)))
        }
        landingMark(snap, landing, guide)
        val words = listOfNotNull(
            snap.words.takeIf { it.isNotEmpty() },
            from?.takeIf { snap != SpaceSnap.Free && mode.drawingInput == null }?.let { Units.shown.length(it.distanceTo(aim.at)) },
        ).joinToString("  ")
        if (words.isNotEmpty()) {
            val layout = measurer.measure(labelText(words), TextStyle(color = guide, fontSize = LABEL_SIZE))
            drawOutlinedText(layout, landing + Offset(LABEL_OFF.toPx(), LABEL_OFF.toPx()))
        }
    }
}

/** The whole of [axis] through [from], faint, in its colour, as far as the view shows it. */
private fun DrawScope.axisGuide(from: Vec3, axis: Axis, screen: (Vec3) -> Offset?, colour: Color) {
    val a = screen(from) ?: return
    val b = screen(from + axisVector(axis)) ?: return
    val length = (b - a).getDistance().takeIf { it > 0f } ?: return
    val along = (b - a) / length
    val far = size.width + size.height
    drawLine(colour.copy(alpha = GUIDE_ALPHA), a - along * far, a + along * far, SPACE_STROKE.toPx())
}

/**
 * The mark where the next point lands, by what holds it: a ring on a point, a square on a corner, a diamond on an edge,
 * a dot on a face.
 */
private fun DrawScope.landingMark(snap: SpaceSnap, at: Offset, colour: Color) {
    val r = SPACE_SNAP.toPx()
    val stroke = Stroke(SPACE_STROKE.toPx())
    when (snap) {
        is SpaceSnap.OnPoint -> drawCircle(colour, r, at, style = stroke)
        is SpaceSnap.OnModel -> when (snap.hit) {
            is ModelHit.OnVertex -> drawRect(colour, at - Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = stroke)
            is ModelHit.OnEdge -> drawPath(
                Path().apply {
                    moveTo(at.x, at.y - r)
                    lineTo(at.x + r, at.y)
                    lineTo(at.x, at.y + r)
                    lineTo(at.x - r, at.y)
                    close()
                },
                colour,
                style = stroke,
            )
            is ModelHit.OnFace -> drawCircle(colour, r, at)
            // A triangle at an edge's middle; a ring round a dot at a round edge's centre.
            is ModelHit.AtMiddle -> drawPath(
                Path().apply {
                    moveTo(at.x, at.y - r)
                    lineTo(at.x + r, at.y + r)
                    lineTo(at.x - r, at.y + r)
                    close()
                },
                colour,
                style = stroke,
            )
            is ModelHit.AtCentre -> {
                drawCircle(colour, r, at, style = stroke)
                drawCircle(colour, SPACE_DOT.toPx() / 2, at)
            }
        }
        is SpaceSnap.Along, SpaceSnap.OnPlane, is SpaceSnap.OnFacePlane -> drawCircle(colour, SPACE_DOT.toPx(), at)
        // A cross: nothing there to land on.
        SpaceSnap.Free -> {
            drawLine(colour, at - Offset(r, r), at + Offset(r, r), stroke.width)
            drawLine(colour, at - Offset(r, -r), at + Offset(r, -r), stroke.width)
        }
    }
}

private val SPACE_STROKE = 1.5.dp
private val SPACE_BOLD = 3.dp
private val SPACE_DOT = 3.5.dp
private val SPACE_DOT_HOVERED = 5.dp
private val SPACE_SNAP = 6.dp
private val LABEL_OFF = 10.dp
private val LABEL_SIZE = 12.sp
private val BANNER_TOP = 48.dp

/** Said when a click in 3D lands on nothing that gives its point a depth, so nothing is placed. */
internal val NOTHING_GIVES_DEPTH: String get() = Language.spoken.nothingHereGivesThePointA()

private val IN_3D: String get() = Language.spoken.drawingIn3d3ToDraw()

/** Said while a flat face to draw on is asked for. */
internal val PICK_A_FLAT_FACE: String get() = Language.spoken.clickAFlatFaceOrThree()

private val ON_FACE_PLANE: String get() = Language.spoken.drawingIn3dOnAPlane()
private const val DASH_ON = 8f
private const val PLANE_POINTS = 3

private const val HALF_WAY = 0.5
private const val GUIDE_ALPHA = 0.5f
