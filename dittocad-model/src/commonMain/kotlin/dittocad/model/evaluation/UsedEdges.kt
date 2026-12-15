package dittocad.model.evaluation

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.EquationCurve
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.document.UsedEdge
import kotlin.math.abs
import kotlin.math.roundToLong

/** Where an edge a sketch's curve uses lies, seen square to the sketch, in the sketch's own coordinates. */
sealed interface UsedPlace {
    /** A straight edge, from [start] to [end]. */
    data class Straight(val start: Vec2, val end: Vec2) : UsedPlace

    /** A circle round [centre], or where it has [ends], the arc counterclockwise from the first to the second. */
    data class Round(val centre: Vec2, val radius: Double, val ends: Pair<Vec2, Vec2>? = null) : UsedPlace

    /**
     * Any other edge, as it is: [spline] in the sketch's plane, its z nothing, from where the edge starts to where it
     * ends, exactly where a B-spline writes the edge (a B-spline, an ellipse, a circle seen aslant), else within
     * [FITTED] of it.
     */
    data class Curved(val spline: BSplineCurve) : UsedPlace {
        val start: Vec2 get() = spline.points.first().let { Vec2(it.x, it.y) }
        val end: Vec2 get() = spline.points.last().let { Vec2(it.x, it.y) }
    }
}

/** Where the edges a sketch's curves use lie, by the index of the constraint that uses each, and why any cannot be used. */
class UsedPlaces(val places: Map<Int, UsedPlace>, val problems: List<Problem>)

/**
 * Where each edge [sketch]'s curves use lies among [bodies], seen square to the sketch's plane [frame], by the index of
 * the constraint that uses it; and the problem of each that cannot be used: not there, not straight or round square to
 * the sketch, or not of its curve's kind.
 */
fun usedPlaces(sketch: SketchDefinition, frame: Frame, bodies: Map<BodyId, Body>): UsedPlaces {
    val curves = sketch.curves.associateBy { it.id }
    val found = sketch.constraints.withIndex().mapNotNull { (index, constraint) ->
        val uses = constraint as? SketchConstraint.UsesEdge ?: return@mapNotNull null
        val curve = curves[uses.curve] ?: return@mapNotNull null
        // Found where its solid stands and seen from the sketch's plane carried there: where it lies in the plane is the same.
        val found = standingEdgeOf(uses.edge, bodies)
        val edge = found?.first
        val place = found?.let { (on, own) -> placeOf(on, own?.let { frame.transformed(it.inverse()) } ?: frame, uses.half) }
        Triple(index, place?.takeIf { fits(curve, it) }, problemOf(curve, place, index, found = edge != null))
    }
    return UsedPlaces(
        found.mapNotNull { (index, place, _) -> place?.let { index to it } }.toMap(),
        found.mapNotNull { it.third },
    )
}

/** Whether any of [sketch]'s curves uses an edge of the model. */
fun usesEdges(sketch: SketchDefinition): Boolean = sketch.constraints.any { it is SketchConstraint.UsesEdge }

/**
 * The edge [used] names among [bodies] on its solid where it stands, with the motion carrying that into the part: the
 * pieces counted in the order their middles lie in the part, as [edgeOf] counts them. Null where it is not there.
 */
private fun standingEdgeOf(used: UsedEdge, bodies: Map<BodyId, Body>): Pair<Edge, Transform?>? {
    val (body, own) = bodies.standingOf(used.body) ?: return null
    val edges = Blends.edgesBetween(body, FaceName(used.edge.first.value), FaceName(used.edge.second.value))
    val inPart = { edge: Edge -> own?.point(edge.midpoint) ?: edge.midpoint }
    return edges.sortedWith(compareBy({ inPart(it).x }, { inPart(it).y }, { inPart(it).z })).getOrNull(used.piece)?.let { it to own }
}

/** The edge [used] names among [bodies]; null where it is not there. */
fun edgeOf(used: UsedEdge, bodies: Map<BodyId, Body>): Edge? {
    val body = bodies[used.body] ?: return null
    val edges = Blends.edgesBetween(body, FaceName(used.edge.first.value), FaceName(used.edge.second.value))
    return edges.sortedWith(compareBy({ it.midpoint.x }, { it.midpoint.y }, { it.midpoint.z })).getOrNull(used.piece)
}

/**
 * Where [edge] lies seen square to [frame]: a straight edge's ends, a circle's or an arc's centre, radius and ends where
 * its circle lies square to the frame's normal, and any other edge as a spline; of an edge that closes on itself, the
 * [half] asked for, where one is. Null for a straight edge seen end on, and an edge seen as no more than a point.
 */
fun placeOf(edge: Edge, frame: Frame, half: Int? = null): UsedPlace? {
    fun flat(point: Vec3) = frame.toLocal(point).let { Vec2(it.x, it.y) }
    return when (val curve = edge.curve) {
        is Line -> UsedPlace.Straight(flat(edge.startVertex.position), flat(edge.endVertex.position))
            .takeIf { it.start.distanceTo(it.end) > SEEN_END_ON }
        is Circle -> {
            val facing = curve.frame.z dot frame.z
            if (abs(abs(facing) - 1.0) > SLANTED) return curvedOf(edge, frame, half)
            val ends = (flat(edge.startVertex.position) to flat(edge.endVertex.position)).takeIf { !edge.isClosed }
            // The edge runs counterclockwise about its circle's axis; seen from behind, the other way round.
            UsedPlace.Round(flat(curve.frame.origin), curve.radius, ends?.let { if (facing > 0) it else it.second to it.first })
        }
        else -> curvedOf(edge, frame, half)
    }
}

/**
 * [edge] seen square to [frame] as a spline in its plane: the edge's own curve written as a B-spline, its control points
 * seen square to the plane, which is the curve seen so exactly; of an edge that closes on itself, the [half] asked for,
 * where one is. Null where it is seen as no more than a point.
 */
private fun curvedOf(edge: Edge, frame: Frame, half: Int?): UsedPlace.Curved? {
    val period = edge.curve.period
    val end = if (period != null && edge.end <= edge.start) edge.end + period else edge.end
    val middle = (edge.start + end) / 2
    val (from, to) = when (half) {
        null -> edge.start to end
        0 -> edge.start to middle
        else -> middle to end
    }
    val spline = edge.curve.asSpline(from, to, FITTED)
    val flat =
        BSplineCurve(spline.degree, spline.knots, spline.points.map { frame.toLocal(it).let { p -> Vec3(p.x, p.y, 0.0) } }, spline.weights)
    val reach = flat.points.maxOf { p -> flat.points.maxOf { it.distanceTo(p) } }
    return UsedPlace.Curved(flat).takeIf { reach > SEEN_END_ON }
}

/** Whether [place] is of [curve]'s kind: a line's straight, a circle's whole, an arc's a piece of one, a spline's any other. */
private fun fits(curve: SketchCurve, place: UsedPlace): Boolean = when (curve) {
    is SketchCurve.Line -> place is UsedPlace.Straight
    is SketchCurve.Circle -> place is UsedPlace.Round && place.ends == null
    is SketchCurve.Arc -> place is UsedPlace.Round && place.ends != null
    is SketchCurve.Spline -> place is UsedPlace.Curved
    is EquationCurve -> false
}

/**
 * Why the edge constraint #[index] holds [curve] to cannot hold it, found at [place], or no longer [found] in the model;
 * null where it can. The curve stays where it was meanwhile.
 */
private fun problemOf(curve: SketchCurve, place: UsedPlace?, index: Int, found: Boolean): Problem? {
    val edge = "the model's edge constraint #${index + 1} holds ${curve.id} to"
    return when {
        !found -> Problem(
            "$edge is no longer in the model, so the curve stays where it was",
            remedy = "unlink the curve, or use another edge",
        )
        place == null -> Problem("$edge is now seen end on, as a point", remedy = "unlink the curve, or use another edge")
        !fits(curve, place) -> Problem("$edge is no longer of the curve's kind", remedy = "unlink the curve, or use the edge again")
        else -> null
    }
}

// How far apart a straight edge's ends must be seen to be a line, and how far from square a circle's axis may stand.
private const val SEEN_END_ON = 1e-9
private const val SLANTED = 1e-9

/** How near, in millimetres, a spline written for an edge no B-spline writes exactly keeps to it. */
const val FITTED = 1e-5

/**
 * Each edge round the face [link] finds among [bodies], every piece of it, named by the two faces it lies between, as
 * the faces' own names in name order; an edge that does not lie between two faces is left out.
 */
fun outlineOf(link: FaceLink, bodies: Map<BodyId, Body>): List<Pair<UsedEdge, Edge>> {
    val body = bodies[link.body] ?: return emptyList()
    val users = body.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
    return link.faces(bodies).flatMap { it.edges }.distinct().mapNotNull { edge ->
        val faces = users[edge].orEmpty().map { it.name.value }.sorted().takeIf { it.size == 2 } ?: return@mapNotNull null
        val (first, second) = faces.map(::FaceReference)
        val named = EdgeReference(first, second)
        val pieces = Blends.edgesBetween(body, FaceName(first.value), FaceName(second.value))
            .sortedWith(compareBy({ it.midpoint.x }, { it.midpoint.y }, { it.midpoint.z }))
        UsedEdge(link.body, named, pieces.indexOf(edge).coerceAtLeast(0)) to edge
    }
}

/** A sketch with curves added on edges of the model, and how many edges it was asked to use could not be: seen end on. */
class Using(val sketch: SketchDefinition, val unusable: Int)

/**
 * [this] sketch, lying in [frame], with a curve on each of [edges] not already used, held there: a line on a straight
 * edge, a circle or an arc on one round square to the sketch, a spline on any other, sharing a point wherever two meet;
 * on an edge that closes on itself and is no circle square to the sketch, a spline on each half. An edge seen end on is
 * counted, not used.
 */
fun SketchDefinition.using(edges: List<Pair<UsedEdge, Edge>>, frame: Frame): Using {
    val taken = constraints.filterIsInstance<SketchConstraint.UsesEdge>().map { it.edge }.toSet()
    val fresh = edges.filter { it.first !in taken }.distinctBy { it.first }
    val placed = fresh.flatMap { (used, edge) ->
        when (val place = placeOf(edge, frame)) {
            is UsedPlace.Curved -> if (edge.isClosed) {
                (0..1).map {
                    Triple(used, it, placeOf(edge, frame, it))
                }
            } else {
                listOf(Triple(used, null, place))
            }
            else -> listOf(Triple(used, null, place))
        }
    }
    val points = LinkedHashMap<Pair<Long, Long>, SketchPointId>()

    // A point at [at], or the one already made there, so curves meeting at a corner share it.
    fun SketchDefinition.pointAt(at: Vec2): Pair<SketchDefinition, SketchPointId> {
        val key = (at.x * SHARED).roundToLong() to (at.y * SHARED).roundToLong()
        points[key]?.let { return this to it }
        return addingPoint(at.x, at.y).also { points[key] = it.second }
    }
    val sketch = placed.fold(this) { sketch, (used, half, place) ->
        val (drawn, curve) = when (place) {
            null -> return@fold sketch
            is UsedPlace.Straight -> {
                val (withStart, start) = sketch.pointAt(place.start)
                val (withEnd, end) = withStart.pointAt(place.end)
                withEnd.addingCurve { SketchCurve.Line(it, start, end) }
            }
            is UsedPlace.Round -> {
                val (withCentre, centre) = sketch.pointAt(place.centre)
                when (val ends = place.ends) {
                    null -> withCentre.addingCurve { SketchCurve.Circle(it, centre, place.radius) }
                    else -> {
                        val (withStart, start) = withCentre.pointAt(ends.first)
                        val (withEnd, end) = withStart.pointAt(ends.second)
                        withEnd.addingCurve { SketchCurve.Arc(it, centre, start, end, place.radius) }
                    }
                }
            }
            is UsedPlace.Curved -> {
                val (withStart, start) = sketch.pointAt(place.start)
                val (withEnd, end) = withStart.pointAt(place.end)
                withEnd.addingCurve { splineOf(it, start, end, place.spline) }
            }
        }
        drawn.constrained(SketchConstraint.UsesEdge(curve, used, half))
    }
    return Using(sketch, placed.count { it.third == null })
}

/** A sketch's spline [id] from [start] to [end], of [shape], a B-spline in the sketch's plane. */
fun splineOf(id: SketchCurveId, start: SketchPointId, end: SketchPointId, shape: BSplineCurve, construction: Boolean = false) =
    SketchCurve.Spline(id, start, end, shape.degree, shape.knots, shape.points.map { listOf(it.x, it.y) }, shape.weights, construction)

/** [spline]'s shape as a B-spline in the sketch's plane, its z nothing, moved so it starts at [start]. */
fun shapeOf(spline: SketchCurve.Spline, start: Vec2? = null): BSplineCurve {
    val first = spline.controls.first()
    val (dx, dy) = start?.let { (it.x - first[0]) to (it.y - first[1]) } ?: (0.0 to 0.0)
    return BSplineCurve(spline.degree, spline.knots, spline.controls.map { Vec3(it[0] + dx, it[1] + dy, 0.0) }, spline.weights)
}

/**
 * [this] sketch with [curves] no longer held on the model's edges: each stays where [geometry] has it, a curve like any
 * other.
 */
fun SketchDefinition.unlinking(curves: Set<SketchCurveId>, geometry: SketchGeometry): SketchDefinition {
    val freed = constraints.filter { it is SketchConstraint.UsesEdge && it.curve in curves }
    if (freed.isEmpty()) return this
    val ids = this.curves.filter { it.id in curves }.flatMap(SketchCurve::points).toSet()
    return copy(
        points = points.map { point ->
            geometry.points[point.id]?.takeIf { point.id in ids }?.let { point.copy(x = it.x, y = it.y) }
                ?: point
        },
        curves = this.curves.map { curve ->
            val radius = geometry.radii[curve.id]?.takeIf { curve.id in curves }
            val shape = geometry.splines[curve.id]?.takeIf { curve.id in curves && curve is SketchCurve.Spline }
            when {
                shape != null && curve is SketchCurve.Spline -> splineOf(curve.id, curve.start, curve.end, shape, curve.construction)
                else -> radius?.let(curve::withRadius) ?: curve
            }
        },
        constraints = constraints - freed.toSet(),
    )
}

// Corners within a billionth of a millimetre of each other are one corner.
private const val SHARED = 1e9

/** [edge] of volume [body] among [bodies], named as [outlineOf] names it: by the two faces it lies between; null where not two. */
fun usedEdgeOf(body: BodyId, edge: Edge, bodies: Map<BodyId, Body>): UsedEdge? {
    val found = bodies[body] ?: return null
    val faces = found.facesOn(edge).map { it.name.value }.sorted().takeIf { it.size == 2 } ?: return null
    val (first, second) = faces.map(::FaceReference)
    val pieces = Blends.edgesBetween(found, FaceName(first.value), FaceName(second.value))
        .sortedWith(compareBy({ it.midpoint.x }, { it.midpoint.y }, { it.midpoint.z }))
    return UsedEdge(body, EdgeReference(first, second), pieces.indexOf(edge).coerceAtLeast(0))
}
