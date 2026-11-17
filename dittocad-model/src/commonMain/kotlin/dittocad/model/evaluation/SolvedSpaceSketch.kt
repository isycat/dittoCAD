package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.constraints.SpaceRelation
import dittocad.constraints.SpaceSketchSolver
import dittocad.constraints.SpaceSolution
import dittocad.constraints.SpaceSystem
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.SpaceSketch
import dittocad.model.document.spaceValueOf
import kotlin.math.abs

/**
 * A sketch in space as solved: where each point is, how many ways it can still move and which points can, the
 * constraints, by index, that others already imply or that cannot all hold, and why any could not be set up: what of
 * the model it holds to is not there, or not of a shape it can hold to.
 */
class SolvedSpaceSketch(
    val points: Map<SketchPointId, Vec3>,
    val freedom: Int,
    val free: Set<SketchPointId>,
    val redundant: Set<Int>,
    val conflicting: Set<Int>,
    val problems: List<Problem>,
)

/** What of the model a constraint holds to, as found among the bodies: a plane, a line, a cylinder or a sphere. */
private sealed interface Found {
    class Flat(val origin: Vec3, val normal: Vec3) : Found

    class Straight(val origin: Vec3, val direction: Vec3) : Found

    class Round(val origin: Vec3, val axis: Vec3, val radius: Double) : Found

    class Ball(val centre: Vec3, val radius: Double) : Found

    class Conical(val origin: Vec3, val axis: Vec3, val radius: Double, val slope: Double) : Found

    class Ring(val centre: Vec3, val axis: Vec3, val major: Double, val minor: Double) : Found
}

/** [place] found among [bodies], or null where it is not there or is a face of another shape. */
private fun found(place: ModelPlace, bodies: Map<BodyId, Body>): Found? = when (place) {
    is ModelPlace.OfAxis -> Found.Straight(Vec3.ZERO, axisVector(place.axis))
    is ModelPlace.Edge -> edgeOf(place.edge, bodies)?.takeIf { it.curve is Line }?.let {
        Found.Straight(it.startVertex.position, (it.endVertex.position - it.startVertex.position).normalized())
    }
    is ModelPlace.Face -> place.link.faces(bodies).firstOrNull()?.let { face ->
        when (val surface = face.surface) {
            // A flat face's normal points out of its body.
            is Plane -> Found.Flat(surface.frame.origin, if (face.forward) surface.frame.z else -surface.frame.z)
            is Cylinder -> Found.Round(surface.frame.origin, surface.frame.z, surface.radius)
            is Sphere -> Found.Ball(surface.frame.origin, surface.radius)
            is Cone -> Found.Conical(surface.frame.origin, surface.frame.z, surface.radius, surface.slope)
            is Torus -> Found.Ring(surface.frame.origin, surface.frame.z, surface.major, surface.minor)
            else -> null
        }
    }
}

private fun axisVector(axis: Axis) = when (axis) {
    Axis.X -> Vec3(1.0, 0.0, 0.0)
    Axis.Y -> Vec3(0.0, 1.0, 0.0)
    Axis.Z -> Vec3(0.0, 0.0, 1.0)
}

/** Why [constraint] could not be set up: what of the model it names is not there, or not of a shape it holds to. */
private fun unfound(index: Int): Problem = Problem(
    "constraint #${index + 1} of the sketch in space holds to a face or edge that is not there now, or is not flat, " +
        "a cylinder, cone, sphere or torus, or straight",
    remedy = "bring back what it holds to, or delete the constraint",
)

/**
 * Solves [space] with [parameters]' values against what of the model it holds to among [bodies]: a constraint whose
 * face or edge is not there, or not of a shape it can hold to, is left out and said why.
 */
fun solveSpaceSketch(space: SpaceSketch, parameters: Map<String, Quantity>, bodies: Map<BodyId, Body>): SolvedSpaceSketch {
    val ids = space.points.map { it.id }
    val index = ids.withIndex().associate { (at, id) -> id to at }
    val lines = space.lines.associateBy { it.id }
    val problems = ArrayList<Problem>()
    val owners = ArrayList<Int>()
    val relations = ArrayList<SpaceRelation>()
    space.constraints.forEachIndexed { at, constraint ->
        val made = runCatching { relationsOf(constraint, index, lines.mapValues { (_, l) -> l.start to l.end }, parameters, bodies) }
            .getOrNull()
        if (made == null) {
            problems += unfound(at)
        } else {
            made.forEach {
                relations += it
                owners += at
            }
        }
    }
    val drawn = space.points.map { Vec3(it.x, it.y, it.z) }
    val fixed = space.constraints.filterIsInstance<SpaceConstraint.Fixed>().mapNotNull { index[it.point] }.toSet()
    val ownerOf = { relation: Int -> owners[relation] }
    return when (val solution = SpaceSketchSolver().solve(SpaceSystem(drawn, fixed, relations))) {
        is SpaceSolution.Solved -> SolvedSpaceSketch(
            ids.zip(solution.points).toMap(),
            solution.freedom,
            solution.freePoints.map { ids[it] }.toSet(),
            solution.redundant.map(ownerOf).toSet(),
            emptySet(),
            problems,
        )
        is SpaceSolution.Conflict -> SolvedSpaceSketch(
            ids.zip(solution.points).toMap(),
            0,
            emptySet(),
            emptySet(),
            solution.conflicting.map(ownerOf).toSet(),
            problems + Problem(
                "constraints ${solution.conflicting.map(ownerOf).distinct().sorted().joinToString { "#${it + 1}" }} cannot all hold",
                remedy = "remove one of them, or change a size",
            ),
        )
        is SpaceSolution.Unsettled -> SolvedSpaceSketch(
            ids.zip(drawn).toMap(),
            0,
            emptySet(),
            emptySet(),
            emptySet(),
            problems + Problem(
                "solving the sketch in space did not settle",
                remedy = "draw its points nearer where its constraints put them, or remove a constraint",
            ),
        )
    }
}

/** The relations [constraint] makes, by the points' indices, or throws where what it names is not there. */
private fun relationsOf(
    constraint: SpaceConstraint,
    index: Map<SketchPointId, Int>,
    lines: Map<SketchCurveId, Pair<SketchPointId, SketchPointId>>,
    parameters: Map<String, Quantity>,
    bodies: Map<BodyId, Body>,
): List<SpaceRelation> {
    val point = { id: SketchPointId -> index.getValue(id) }
    val line = { id: SketchCurveId -> lines.getValue(id).let { (a, b) -> point(a) to point(b) } }
    val size = { what: String -> length(checkNotNull(spaceValueOf(constraint)), what, parameters) }
    val model = { place: ModelPlace -> checkNotNull(found(place, bodies)) }
    return when (constraint) {
        is SpaceConstraint.Coincident -> listOf(SpaceRelation.Coincident(point(constraint.a), point(constraint.b)))
        is SpaceConstraint.Distance -> listOf(SpaceRelation.Distance(point(constraint.a), point(constraint.b), size("distance")))
        is SpaceConstraint.Length -> line(constraint.line).let { (a, b) -> listOf(SpaceRelation.Distance(a, b, size("length"))) }
        is SpaceConstraint.Along -> line(constraint.line).let { (a, b) ->
            val direction = when (val found = model(constraint.place)) {
                is Found.Straight -> found.direction
                is Found.Flat -> found.normal
                is Found.Round -> found.axis
                is Found.Conical -> found.axis
                is Found.Ring -> found.axis
                is Found.Ball -> error("a line cannot run along a sphere")
            }
            listOf(SpaceRelation.Along(a, b, direction))
        }
        is SpaceConstraint.Parallel -> listOf(line(constraint.a), line(constraint.b)).let { (p, q) ->
            listOf(SpaceRelation.Parallel(p.first, p.second, q.first, q.second))
        }
        is SpaceConstraint.Perpendicular -> listOf(line(constraint.a), line(constraint.b)).let { (p, q) ->
            listOf(SpaceRelation.Perpendicular(p.first, p.second, q.first, q.second))
        }
        is SpaceConstraint.Angle -> listOf(line(constraint.a), line(constraint.b)).let { (p, q) ->
            listOf(SpaceRelation.Angle(p.first, p.second, q.first, q.second, angle(constraint.value, "angle", parameters)))
        }
        is SpaceConstraint.On -> listOf(on(point(constraint.point), model(constraint.place), constraint.value?.let { size("distance") }))
        is SpaceConstraint.AlongFace -> line(constraint.line).let { (a, b) ->
            val flat = model(constraint.place) as? Found.Flat ?: error("a line runs along flat faces only")
            listOf(SpaceRelation.ParallelToPlane(a, b, flat.normal))
        }
        // Held where it is: one of the system's fixed points.
        is SpaceConstraint.Fixed -> emptyList()
    }
}

/** The relation holding [point] on [found], [off] it out along a flat face's normal where given. */
private fun on(point: Int, found: Found, off: Double?): SpaceRelation = when (found) {
    is Found.Flat -> SpaceRelation.OnPlane(point, found.origin, found.normal, off ?: 0.0)
    is Found.Straight -> SpaceRelation.OnLine(point, found.origin, found.direction)
    is Found.Round -> SpaceRelation.OnCylinder(point, found.origin, found.axis, found.radius)
    is Found.Ball -> SpaceRelation.OnSphere(point, found.centre, found.radius)
    is Found.Conical -> SpaceRelation.OnCone(point, found.origin, found.axis, found.radius, found.slope)
    is Found.Ring -> SpaceRelation.OnTorus(point, found.centre, found.axis, found.major, found.minor)
}

/** Each sketch of [part] drawn in space, solved with [parameters] against [bodies]: what the part made. */
internal fun spaceSketchesOf(part: Part, parameters: Map<String, Quantity>, bodies: Map<BodyId, Body>): Map<FeatureId, SolvedSpaceSketch> =
    part.features.filterNot { it.suppressed }.mapNotNull { feature ->
        ((feature.definition as? SketchFeature)?.sketch?.space)?.let { feature.id to solveSpaceSketch(it, parameters, bodies) }
    }.toMap()

/** The faces [space] holds to, and those its edges lie between: what must be made before it is solved. */
internal fun spaceFacesOf(space: SpaceSketch): List<FaceLink> = space.constraints.flatMap { constraint ->
    val place = when (constraint) {
        is SpaceConstraint.On -> constraint.place
        is SpaceConstraint.Along -> constraint.place
        is SpaceConstraint.AlongFace -> constraint.place
        else -> null
    }
    when (place) {
        is ModelPlace.Face -> listOf(place.link)
        is ModelPlace.Edge -> listOf(
            FaceLink(place.edge.body, place.edge.edge.first.value),
            FaceLink(place.edge.body, place.edge.edge.second.value),
        )
        is ModelPlace.OfAxis, null -> emptyList()
    }
}

/**
 * The path the lines [along] names of [space] make, its points where [points] has them solved, for a sweep of a
 * profile drawn in [profile]: the lines end to end from the end that lies within [linear] of the profile's plane.
 * Throws where they do not meet end to end in one open path from there.
 */
internal fun spacePathOf(
    space: SpaceSketch,
    along: PathReference,
    profile: Frame,
    points: Map<SketchPointId, Vec3>,
    linear: Double,
): SweepPath = chainedFrom(space, along, profile, points, linear) ?: throw FeatureFailure(unchained())

private fun chainedFrom(
    space: SpaceSketch,
    along: PathReference,
    profile: Frame,
    points: Map<SketchPointId, Vec3>,
    linear: Double,
): SweepPath? {
    val lines = along.curves.mapNotNull { id -> space.lines.firstOrNull { it.id == id } }
    val ends = lines.flatMap { listOf(it.start, it.end) }.groupingBy { it }.eachCount().filterValues { it == 1 }.keys
    val onPlane = { id: SketchPointId -> points[id]?.let { abs((it - profile.origin) dot profile.z) <= linear } == true }
    // A line it names that the sketch lacks leaves the path broken.
    var at = ends.firstOrNull(onPlane)?.takeIf { lines.size == along.curves.size } ?: return null
    val left = lines.toMutableList()
    val pieces = ArrayList<PathPiece>()
    val start = points.getValue(at)
    while (left.isNotEmpty()) {
        val next = left.firstOrNull { it.start == at || it.end == at } ?: return null
        left.remove(next)
        at = if (next.start == at) next.end else next.start
        pieces += PathPiece.LineTo(points.getValue(at))
    }
    return SweepPath(start, pieces)
}

private fun unchained() = Problem(
    "the lines of the sketch in space it runs along do not meet end to end in one path from the profile's plane",
    remedy = "run it along lines that meet end to end, one end on the plane its profile is drawn on",
)
