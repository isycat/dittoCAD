package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.constraints.SpaceRelation
import dittocad.constraints.SpaceSketchSolver
import dittocad.constraints.SpaceSolution
import dittocad.constraints.SpaceSystem
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.geometry.Circle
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
import dittocad.model.document.Feature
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

/** What of the model a constraint holds to, as found among the bodies: a plane, a line, a circle, a cylinder or a sphere. */
private sealed interface Found {
    class Flat(val origin: Vec3, val normal: Vec3) : Found

    /** A round edge: a circle or an arc of one, round [centre] square to [axis]. */
    class Circle(val centre: Vec3, val axis: Vec3, val radius: Double) : Found

    class Straight(val origin: Vec3, val direction: Vec3) : Found

    class Round(val origin: Vec3, val axis: Vec3, val radius: Double) : Found

    class Ball(val centre: Vec3, val radius: Double) : Found

    class Conical(val origin: Vec3, val axis: Vec3, val radius: Double, val slope: Double) : Found

    class Ring(val centre: Vec3, val axis: Vec3, val major: Double, val minor: Double) : Found
}

/** [place] found among [bodies], or null where it is not there or is of another shape. */
private fun found(place: ModelPlace, bodies: Map<BodyId, Body>): Found? = when (place) {
    is ModelPlace.OfAxis -> Found.Straight(Vec3.ZERO, axisVector(place.axis))
    is ModelPlace.Edge -> edgeOf(place.edge, bodies)?.let { edge ->
        when (val curve = edge.curve) {
            is Line -> Found.Straight(edge.startVertex.position, (edge.endVertex.position - edge.startVertex.position).normalized())
            is Circle -> Found.Circle(curve.frame.origin, curve.frame.z, curve.radius)
            else -> null
        }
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

/** What of the model [place] is, as a constraint's problem names it. */
private fun placeName(place: ModelPlace): String = when (place) {
    is ModelPlace.Face -> "a face of ${place.link.body.value}"
    is ModelPlace.Edge -> "an edge of ${place.edge.body.value}"
    is ModelPlace.OfAxis -> "the ${place.axis.name} axis"
}

/** Why constraint #[index] is left out: what of the model it holds to is not there now. */
private fun unfound(index: Int, place: ModelPlace): Problem = Problem(
    "constraint #${index + 1} of the sketch in space holds to ${placeName(place)} that is not there now",
    remedy = "bring back what it holds to, or delete the constraint",
)

/** Why constraint #[index] is left out: what it holds to is not of a shape it can hold to, [why]. */
private fun misshapen(index: Int, place: ModelPlace, why: String): Problem = Problem(
    "constraint #${index + 1} of the sketch in space holds to ${placeName(place)} that is not of a shape it holds to: $why",
    remedy = "hold it to a flat face, a cylinder, cone, sphere or torus, or a straight or round edge, or delete it",
)

/**
 * The problem of the [index]th constraint, whose face is now [count] faces that do not lie on one surface, as where a
 * later step reshaped it: which of them it holds to is not guessed (it used to take the first).
 */
private fun split(index: Int, place: ModelPlace, count: Int): Problem = Problem(
    "constraint #${index + 1} of the sketch in space holds to ${placeName(place)} that is now $count faces of different shapes",
    remedy = "hold it to one of those faces again, or delete it",
)

/** Whether [place] is there among [bodies], whatever its shape. */
private fun isThere(place: ModelPlace, bodies: Map<BodyId, Body>): Boolean = when (place) {
    is ModelPlace.OfAxis -> true
    is ModelPlace.Edge -> edgeOf(place.edge, bodies) != null
    is ModelPlace.Face -> place.link.faces(bodies).isNotEmpty()
}

/** Why [place], there, cannot be held to: its shape. */
private fun shapeWhy(place: ModelPlace): String = when (place) {
    is ModelPlace.Edge -> "an edge neither straight nor round"
    else -> "a free-form face"
}

/** Why a space sketch's constraint is left out, as setting it up found. */
private class SpaceSetupFailure(val problem: Problem) : Exception(problem.message)

/**
 * Solves [space] with [parameters]' values against what of the model it holds to among [bodies]: a constraint whose
 * face or edge is not there, or not of a shape it can hold to, is left out and said why.
 */
fun solveSpaceSketch(
    space: SpaceSketch,
    parameters: Map<String, Quantity>,
    bodies: Map<BodyId, Body>,
    plane: Map<SketchPointId, Vec3> = emptyMap(),
): SolvedSpaceSketch {
    // A point of the sketch's plane that a line or constraint in space names is where the plane puts it, held there.
    val own = space.points.map { it.id }.toSet()
    val borrowed = namedPoints(space).filter { it !in own }.mapNotNull { id -> plane[id]?.let { id to it } }
    val ids = space.points.map { it.id } + borrowed.map { it.first }
    val setup = SpaceSetup(space, parameters, bodies, ids)
    val (relations, owners, problems) = setup.all()
    val drawn = space.points.map { Vec3(it.x, it.y, it.z) } + borrowed.map { it.second }
    val fixed = space.constraints.filterIsInstance<SpaceConstraint.Fixed>().mapNotNull { setup.index[it.point] }.toSet() +
        (space.points.size until ids.size)
    val ownerOf = { relation: Int -> owners[relation] }
    val named = { relations: Collection<Int> -> relations.distinct().sorted().joinToString { "#${it + 1}" } }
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
                "constraints ${named(solution.conflicting.map(ownerOf))} cannot all hold",
                remedy = "remove one of them, or change a size",
            ),
        )
        // The pieces that settle are solved; the others' points stay where they were drawn and their constraints are named, as on a plane.
        is SpaceSolution.Unsettled -> SolvedSpaceSketch(
            ids.zip(solution.points).toMap(),
            0,
            emptySet(),
            emptySet(),
            emptySet(),
            problems + Problem(
                "solving constraints ${named(
                    solution.unsettled.map(ownerOf),
                )} of the sketch in space did not settle from where it is drawn",
                remedy = "drag their points nearer where the constraints put them, or remove one of them",
            ),
        )
    }
}

/**
 * [space]'s constraints in the solver's terms, with [parameters]' values, against what of the model they hold to among
 * [bodies]: each relation with the constraint it came from, and why each constraint left out is.
 */
private class SpaceSetup(
    private val space: SpaceSketch,
    private val parameters: Map<String, Quantity>,
    private val bodies: Map<BodyId, Body>,
    ids: List<SketchPointId>,
) {
    val index = ids.withIndex().associate { (at, id) -> id to at }
    private val lines = space.lines.associate { it.id to (it.start to it.end) }

    /** Every relation, the constraint each came from, and the problems of those left out. */
    fun all(): Triple<List<SpaceRelation>, List<Int>, List<Problem>> {
        val made = space.constraints.mapIndexed { at, constraint ->
            // A constraint that cannot be set up is left out and says why: its own reason, never another's.
            try {
                relationsOf(constraint, at).map { it to at } to null
            } catch (failure: SpaceSetupFailure) {
                emptyList<Pair<SpaceRelation, Int>>() to failure.problem
            } catch (failure: SketchSetupFailure) {
                emptyList<Pair<SpaceRelation, Int>>() to
                    Problem("constraint #${at + 1} of the sketch in space: ${failure.problem.message}", remedy = failure.problem.remedy)
            }
        }
        val relations = made.flatMap { it.first }
        return Triple(relations.map { it.first }, relations.map { it.second }, made.mapNotNull { it.second })
    }

    private fun point(id: SketchPointId, at: Int) = index[id] ?: throw SpaceSetupFailure(lacking(at, "point ${id.value}"))

    private fun line(id: SketchCurveId, at: Int) = lines[id]?.let { (a, b) -> point(a, at) to point(b, at) }
        ?: throw SpaceSetupFailure(lacking(at, "line ${id.value}"))

    // What it holds to, or why not: not there now, there as faces of more than one shape, or of a shape it cannot hold to.
    private fun model(place: ModelPlace, at: Int): Found {
        val shapes = (place as? ModelPlace.Face)?.link?.faces(bodies)?.map { it.surface to it.forward }?.distinct().orEmpty()
        if (shapes.size > 1) throw SpaceSetupFailure(split(at, place, shapes.size))
        return found(place, bodies)
            ?: throw SpaceSetupFailure(if (isThere(place, bodies)) misshapen(at, place, shapeWhy(place)) else unfound(at, place))
    }

    private fun size(constraint: SpaceConstraint, what: String) = length(checkNotNull(spaceValueOf(constraint)), what, parameters)

    /** The relations [constraint], the [at]th, makes, by the points' indices; throws where what it names is not there. */
    private fun relationsOf(constraint: SpaceConstraint, at: Int): List<SpaceRelation> = when (constraint) {
        is SpaceConstraint.Coincident -> listOf(SpaceRelation.Coincident(point(constraint.a, at), point(constraint.b, at)))
        is SpaceConstraint.Distance ->
            listOf(SpaceRelation.Distance(point(constraint.a, at), point(constraint.b, at), size(constraint, "distance")))
        is SpaceConstraint.Length -> line(constraint.line, at).let { (a, b) ->
            listOf(SpaceRelation.Distance(a, b, size(constraint, "length")))
        }
        is SpaceConstraint.Along -> line(constraint.line, at).let { (a, b) ->
            listOf(SpaceRelation.Along(a, b, directionOf(model(constraint.place, at), constraint.place, at)))
        }
        is SpaceConstraint.Parallel -> listOf(line(constraint.a, at), line(constraint.b, at)).let { (p, q) ->
            listOf(SpaceRelation.Parallel(p.first, p.second, q.first, q.second))
        }
        is SpaceConstraint.Perpendicular -> listOf(line(constraint.a, at), line(constraint.b, at)).let { (p, q) ->
            listOf(SpaceRelation.Perpendicular(p.first, p.second, q.first, q.second))
        }
        is SpaceConstraint.Angle -> listOf(line(constraint.a, at), line(constraint.b, at)).let { (p, q) ->
            listOf(SpaceRelation.Angle(p.first, p.second, q.first, q.second, angle(constraint.value, "angle", parameters)))
        }
        is SpaceConstraint.On ->
            on(point(constraint.point, at), model(constraint.place, at), constraint.value?.let { size(constraint, "distance") })
        is SpaceConstraint.AlongFace -> line(constraint.line, at).let { (a, b) ->
            val flat = model(constraint.place, at) as? Found.Flat
                ?: throw SpaceSetupFailure(misshapen(at, constraint.place, "a line runs along flat faces only"))
            listOf(SpaceRelation.ParallelToPlane(a, b, flat.normal))
        }
        // Held where it is: one of the system's fixed points.
        is SpaceConstraint.Fixed -> emptyList()
    }

    /** The direction a line runs along [found], the [at]th constraint's [place]: a sphere has none. */
    private fun directionOf(found: Found, place: ModelPlace, at: Int): Vec3 = when (found) {
        is Found.Straight -> found.direction
        is Found.Flat -> found.normal
        is Found.Circle -> found.axis
        is Found.Round -> found.axis
        is Found.Conical -> found.axis
        is Found.Ring -> found.axis
        is Found.Ball -> throw SpaceSetupFailure(misshapen(at, place, "a line cannot run along a sphere"))
    }
}

/** Why constraint #[index] is left out: it names [what] the sketch lacks. */
private fun lacking(index: Int, what: String) = Problem(
    "constraint #${index + 1} of the sketch in space names $what, which the sketch does not have",
    remedy = "delete the constraint",
)

/** The relations holding [point] on [found], [off] it out along a flat face's normal where given: on a circle, in its plane and round its axis. */
private fun on(point: Int, found: Found, off: Double?): List<SpaceRelation> = when (found) {
    is Found.Flat -> listOf(SpaceRelation.OnPlane(point, found.origin, found.normal, off ?: 0.0))
    is Found.Straight -> listOf(SpaceRelation.OnLine(point, found.origin, found.direction))
    is Found.Circle -> listOf(
        SpaceRelation.OnPlane(point, found.centre, found.axis),
        SpaceRelation.OnCylinder(point, found.centre, found.axis, found.radius),
    )
    is Found.Round -> listOf(SpaceRelation.OnCylinder(point, found.origin, found.axis, found.radius))
    is Found.Ball -> listOf(SpaceRelation.OnSphere(point, found.centre, found.radius))
    is Found.Conical -> listOf(SpaceRelation.OnCone(point, found.origin, found.axis, found.radius, found.slope))
    is Found.Ring -> listOf(SpaceRelation.OnTorus(point, found.centre, found.axis, found.major, found.minor))
}

/** The points [space]'s lines and constraints name: its own, and any of its sketch's plane. */
private fun namedPoints(space: SpaceSketch): Set<SketchPointId> =
    space.lines.flatMap { listOf(it.start, it.end) }.toSet() + space.constraints.flatMap { constraint ->
        when (constraint) {
            is SpaceConstraint.Coincident -> listOf(constraint.a, constraint.b)
            is SpaceConstraint.Distance -> listOf(constraint.a, constraint.b)
            is SpaceConstraint.On -> listOf(constraint.point)
            is SpaceConstraint.Fixed -> listOf(constraint.point)
            else -> emptyList()
        }
    }

/** The points of [solved]'s plane where they lie in space. */
fun planePointsOf(solved: SolvedSketch?): Map<SketchPointId, Vec3> =
    solved?.geometry?.points?.mapValues { lifted(solved.frame, it.value) }.orEmpty()

/** Of [sketches], the 3D lines of each solved among [bodies], from where [planes] puts the points of its plane. */
internal fun spaceSketchesOf(
    sketches: List<Feature>,
    parameters: Map<String, Quantity>,
    bodies: Map<BodyId, Body>,
    planes: Map<FeatureId, SolvedSketch>,
): Map<FeatureId, SolvedSpaceSketch> = sketches.mapNotNull { feature ->
    ((feature.definition as? SketchFeature)?.sketch?.space)?.let {
        feature.id to solveSpaceSketch(it, parameters, bodies, planePointsOf(planes[feature.id]))
    }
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
    along: PathReference.Curves,
    profile: Frame,
    points: Map<SketchPointId, Vec3>,
    linear: Double,
): SweepPath = chainedFrom(space, along, profile, points, linear) ?: throw FeatureFailure(unchained())

private fun chainedFrom(
    space: SpaceSketch,
    along: PathReference.Curves,
    profile: Frame,
    points: Map<SketchPointId, Vec3>,
    linear: Double,
): SweepPath? {
    val lines = along.curves.mapNotNull { id -> space.linesById[id] }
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
