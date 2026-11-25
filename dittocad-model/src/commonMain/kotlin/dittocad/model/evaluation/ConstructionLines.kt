package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FeatureId
import dittocad.model.document.RotationAxis
import kotlin.math.abs

/**
 * The line along the axis of the round face [datum]'s link finds among [linkable], a cylinder's or a cone's, running as
 * [datum] says; null while the face is not there or is not round, which [noAxis] says.
 */
internal fun lineOnAxis(datum: Datum.OnAxis, linkable: Map<BodyId, Body>): DatumGeometry.Line? =
    datum.link.faces(linkable).firstNotNullOfOrNull(::axisOf)?.let { running(it.origin, it.direction, datum.runs) }

/**
 * Where construction geometry that finds its own place on the model lies among [linkable], with [parameters] in scope: a
 * plane on a face, on the face its link finds, moved by its origin in the face's axes; a line on a round face's axis,
 * along it; a point between places or at a centroid; a line or plane through places, apart by more than [linear]. A
 * problem, as [FeatureFailure], while what it lies on is not there; null for construction placed by its own numbers.
 */
internal fun placedOnLink(datum: Datum, linkable: Map<BodyId, Body>, parameters: Map<String, Quantity>, linear: Double): DatumGeometry? =
    when (datum) {
        is Datum.OnAxis -> lineOnAxis(datum, linkable) ?: throw FeatureFailure(noAxis(datum))
        is Datum.Between -> pointBetween(datum, linkable, alongOf(datum, parameters))
        is Datum.Centroid -> pointAtCentroid(datum, linkable)
        is Datum.Through -> throughPlaces(datum, linkable, linear)
        is Datum.OnFace -> {
            val frame = planeOf(datum.link, linkable) ?: throw FeatureFailure(
                Problem(
                    "the face ${datum.link.made} of ${datum.link.body} it lies on is not there now, or is not flat",
                    remedy = "bring the face back, or unlink the plane to keep it where it last lay",
                ),
            )
            val (x, y, z) = datum.origin.zip(ORIGIN_AXES) { expression, axis -> measuredLength(expression, "origin $axis", parameters) }
            DatumGeometry.Plane(frame.copy(origin = frame.toWorld(Vec3(x, y, z))))
        }
        else -> null
    }

/**
 * Where [datum] lies among [bodies] as [placedOnLink] finds it, null while what it lies on is not there or it is placed
 * by its own numbers: a construction way's place, read before it is made.
 */
fun linkedPlace(datum: Datum, bodies: Map<BodyId, Body>, parameters: Map<String, Quantity>): DatumGeometry? =
    runCatching { placedOnLink(datum, bodies, parameters, Tolerance.DEFAULT.linear) }
        .onFailure { if (it !is FeatureFailure) throw it }
        .getOrNull()

/** Why the line [datum] runs along no axis: the round face its link finds is not there, or not round. */
internal fun noAxis(datum: Datum.OnAxis): Problem = Problem(
    "the round face ${datum.link.made} of ${datum.link.body} it runs along is not there now, or is not round",
    remedy = "bring the face back, or unlink the line to keep it where it last lay",
)

/** The line [datum] fixes: through its point along its direction, a ray from the point where it runs one way. */
internal fun fixedLine(datum: Datum.FixedLine): DatumGeometry.Line {
    val (x, y, z) = datum.point
    val (dx, dy, dz) = datum.direction
    return running(Vec3(x, y, z), Vec3(dx, dy, dz).normalized(), datum.runs)
}

// The line through [origin] along [direction] running as [runs] says: both ways, or one way from [origin].
private fun running(origin: Vec3, direction: Vec3, runs: Direction): DatumGeometry.Line = when (runs) {
    Direction.BOTH -> DatumGeometry.Line(origin, direction)
    Direction.ALONG -> DatumGeometry.Line(origin, direction, ray = true)
    Direction.AGAINST -> DatumGeometry.Line(origin, -direction, ray = true)
}

/**
 * The line [about] names among [bodies]: an edge run from its first vertex to its last, a round face's axis, or a
 * construction line among [datums]; null where it is not there, and for X, Y or Z through a point, placed by numbers.
 */
internal fun lineNamed(about: RotationAxis, bodies: Map<BodyId, Body>, datums: Map<FeatureId, DatumGeometry>): Line? = when (about) {
    is RotationAxis.Edge -> lineOfEdge(about.edge, bodies)
    is RotationAxis.OfFace -> axisOfFace(about.face, bodies)
    is RotationAxis.OwnAxis -> ownAxisOf(about, bodies)
    is RotationAxis.Construction -> (datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) }
    is RotationAxis.Principal -> null
    is RotationAxis.Fixed -> Line(
        Vec3(about.origin[0], about.origin[1], about.origin[2]),
        Vec3(about.direction[0], about.direction[1], about.direction[2]),
    )
}

/** The unit direction of the line [along] names among [bodies] and [datums], as a pattern along it steps; null where it is not there. */
fun stepDirection(along: RotationAxis, bodies: Map<BodyId, Body>, datums: Map<FeatureId, DatumGeometry>): Vec3? =
    lineNamed(along, bodies, datums)?.direction?.takeIf { it.length > 0.0 }?.normalized()

/** Why a pattern repeats round no line: the face, edge or construction line it names is not there. */
internal fun noLine(): Problem =
    Problem("the line it repeats round is not there now", remedy = "bring back what gives the line, or repeat round X, Y or Z")

/**
 * Where [line] lies in [frame]'s plane: a point on it and its direction, in the plane's coordinates; null where it does
 * not lie in the plane, within [tolerance].
 */
internal fun lineInPlane(line: Line, frame: Frame, tolerance: Tolerance): Pair<Vec2, Vec2>? {
    val point = frame.toLocal(line.origin)
    val along = Vec3(line.direction dot frame.x, line.direction dot frame.y, line.direction dot frame.z)
    if (abs(point.z) > tolerance.linear || abs(along.z) > tolerance.angular) return null
    return Vec2(point.x, point.y) to Vec2(along.x, along.y)
}

/** Why a revolve turns about no line of the model: what gives it is not there, or it does not lie in the sketch's plane. */
internal fun notInPlane(): Problem = Problem(
    "the line it turns about is not there now, or does not lie in the sketch's plane",
    remedy = "turn it about a line in the sketch's plane, or about one of the sketch's own lines",
)

// The axes an origin's coordinates are named by in what is said of them.
private val ORIGIN_AXES = listOf("x", "y", "z")
