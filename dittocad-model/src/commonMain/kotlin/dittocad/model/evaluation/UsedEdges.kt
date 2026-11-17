package dittocad.model.evaluation

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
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
        val place = edgeOf(uses.edge, bodies)?.let { placeOf(it, frame) }
        Triple(index, place?.takeIf { fits(curve, it) }, problemOf(curve, place, index))
    }
    return UsedPlaces(
        found.mapNotNull { (index, place, _) -> place?.let { index to it } }.toMap(),
        found.mapNotNull { it.third },
    )
}

/** Whether any of [sketch]'s curves uses an edge of the model. */
fun usesEdges(sketch: SketchDefinition): Boolean = sketch.constraints.any { it is SketchConstraint.UsesEdge }

/** The edge [used] names among [bodies]; null where it is not there. */
fun edgeOf(used: UsedEdge, bodies: Map<BodyId, Body>): Edge? {
    val body = bodies[used.body] ?: return null
    val edges = Blends.edgesBetween(body, FaceName(used.edge.first.value), FaceName(used.edge.second.value))
    return edges.sortedWith(compareBy({ it.midpoint.x }, { it.midpoint.y }, { it.midpoint.z })).getOrNull(used.piece)
}

/**
 * Where [edge] lies seen square to [frame]: a straight edge's ends, a circle's or an arc's centre, radius and ends where
 * its circle lies square to the frame's normal. Null for any other edge, and for a straight one seen end on.
 */
fun placeOf(edge: Edge, frame: Frame): UsedPlace? {
    fun flat(point: Vec3) = frame.toLocal(point).let { Vec2(it.x, it.y) }
    return when (val curve = edge.curve) {
        is Line -> UsedPlace.Straight(flat(edge.startVertex.position), flat(edge.endVertex.position))
            .takeIf { it.start.distanceTo(it.end) > SEEN_END_ON }
        is Circle -> {
            val facing = curve.frame.z dot frame.z
            if (abs(abs(facing) - 1.0) > SLANTED) return null
            val ends = (flat(edge.startVertex.position) to flat(edge.endVertex.position)).takeIf { !edge.isClosed }
            // The edge runs counterclockwise about its circle's axis; seen from behind, the other way round.
            UsedPlace.Round(flat(curve.frame.origin), curve.radius, ends?.let { if (facing > 0) it else it.second to it.first })
        }
        else -> null
    }
}

/** Whether [place] is of [curve]'s kind: a line's straight, a circle's whole, an arc's a piece of one. */
private fun fits(curve: SketchCurve, place: UsedPlace): Boolean = when (curve) {
    is SketchCurve.Line -> place is UsedPlace.Straight
    is SketchCurve.Circle -> place is UsedPlace.Round && place.ends == null
    is SketchCurve.Arc -> place is UsedPlace.Round && place.ends != null
    is EquationCurve -> false
}

/** Why the edge constraint #[index] holds [curve] to cannot hold it, found at [place]; null where it can. */
private fun problemOf(curve: SketchCurve, place: UsedPlace?, index: Int): Problem? {
    val edge = "the model's edge constraint #${index + 1} holds ${curve.id} to"
    return when {
        place == null -> Problem(
            "$edge is not there, or is neither straight nor a circle square to the sketch",
            remedy = "unlink the curve, or use another edge",
        )
        !fits(curve, place) -> Problem("$edge is no longer of the curve's kind", remedy = "unlink the curve, or use the edge again")
        else -> null
    }
}

// How far apart a straight edge's ends must be seen to be a line, and how far from square a circle's axis may stand.
private const val SEEN_END_ON = 1e-9
private const val SLANTED = 1e-9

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

/** A sketch with curves added on edges of the model, and how many edges it was asked to use could not be: neither straight nor round square to it. */
class Using(val sketch: SketchDefinition, val unusable: Int)

/**
 * [this] sketch, lying in [frame], with a curve on each of [edges] not already used, held there: a line on a straight
 * edge, a circle or an arc on a round one, sharing a point wherever two meet. An edge that is neither straight nor round
 * square to the sketch is counted, not used.
 */
fun SketchDefinition.using(edges: List<Pair<UsedEdge, Edge>>, frame: Frame): Using {
    val taken = constraints.filterIsInstance<SketchConstraint.UsesEdge>().map { it.edge }.toSet()
    val fresh = edges.filter { it.first !in taken }.distinctBy { it.first }
    val placed = fresh.map { (used, edge) -> used to placeOf(edge, frame) }
    val points = HashMap<Pair<Long, Long>, SketchPointId>()

    // A point at [at], or the one already made there, so curves meeting at a corner share it.
    fun SketchDefinition.pointAt(at: Vec2): Pair<SketchDefinition, SketchPointId> {
        val key = (at.x * SHARED).roundToLong() to (at.y * SHARED).roundToLong()
        points[key]?.let { return this to it }
        return addingPoint(at.x, at.y).also { points[key] = it.second }
    }
    val sketch = placed.fold(this) { sketch, (used, place) ->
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
        }
        drawn.constrained(SketchConstraint.UsesEdge(curve, used))
    }
    return Using(sketch, placed.count { it.second == null })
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
            radius?.let(curve::withRadius) ?: curve
        },
        constraints = constraints - freed.toSet(),
    )
}

// Corners within a billionth of a millimetre of each other are one corner.
private const val SHARED = 1e9

/** [edge] of volume [body] among [bodies], named as [outlineOf] names it: by the two faces it lies between; null where not two. */
fun usedEdgeOf(body: BodyId, edge: Edge, bodies: Map<BodyId, Body>): UsedEdge? {
    val found = bodies[body] ?: return null
    val faces = found.faces.filter { edge in it.edges }.map { it.name.value }.sorted().takeIf { it.size == 2 } ?: return null
    val (first, second) = faces.map(::FaceReference)
    val pieces = Blends.edgesBetween(found, FaceName(first.value), FaceName(second.value))
        .sortedWith(compareBy({ it.midpoint.x }, { it.midpoint.y }, { it.midpoint.z }))
    return UsedEdge(body, EdgeReference(first, second), pieces.indexOf(edge).coerceAtLeast(0))
}
