package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.SketchPlane
import dittocad.model.document.UNTURNED
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A plain plane, line or point, [datum], standing at its own [location] turned by its own [rotation], as written. */
class PlainStanding(val datum: Datum, val location: List<String>, val rotation: List<String>)

/** Picks are in part coordinates. Expressions typed in an element are already in its coordinates. */
fun ConstructionPick.standingIn(scope: Transform, geometry: DatumGeometry? = pickedGeometry(this)): PlainStanding? = when {
    this is Datum && geometry == null -> PlainStanding(this, AT_ORIGIN, UNTURNED)
    this is Datum.Point && scope == Transform.IDENTITY -> PlainStanding(Datum.Point(), origin, UNTURNED)
    geometry != null -> plainStanding(geometry, scope)
    else -> null
}

/**
 * Construction [geometry], placed in the model, written as a plain plane, line or point standing there by its own
 * location and rotation in the coordinates of a scope standing at [scope] (Model: attributes): a plane is its own XY,
 * its x axis kept; a line its own Z, a ray running along it; a point its own origin. Links tie it to what it was placed
 * from; this is where it stands until they hold.
 */
fun plainStanding(geometry: DatumGeometry, scope: Transform): PlainStanding {
    val back = scope.inverse()
    val (datum, turn, at) = when (geometry) {
        is DatumGeometry.Point -> Triple(Datum.Point(), Transform.IDENTITY, geometry.at)
        is DatumGeometry.Line -> Triple(
            Datum.Line(Axis.Z, runs = if (geometry.ray) Direction.ALONG else Direction.BOTH),
            turnedFromZ(back.direction(geometry.direction).normalized()),
            geometry.origin,
        )
        is DatumGeometry.Plane -> geometry.frame.let { frame ->
            val (x, y) = back.direction(frame.x).normalized() to back.direction(frame.y).normalized()
            Triple(Datum.Plane(SketchPlane.XY), turnTaking(x, y, x cross y), frame.origin)
        }
    }
    return PlainStanding(datum, Locating.lengthsWritten(back.point(at)), Locating.anglesWritten(Locating.rotationOf(turn)))
}

/**
 * Where [datum], placed by plain lengths as a way places what it reads off picks, stands in the coordinates it is written
 * in: a point; a line along an axis or frozen along a way; a plane of the model's, through three points, or at an angle
 * a number gives about a line. Null for one placed otherwise, as by a length typed or a link.
 */
fun pickedGeometry(datum: ConstructionPick): DatumGeometry? = when (datum) {
    is Datum.Point -> plainPoint(datum.origin)?.let(DatumGeometry::Point)
    is Datum.Plane -> plainPoint(datum.origin)?.let { DatumGeometry.Plane(frameOn(datum.plane, it)) }
    is ConstructionPick.ThroughPoints -> datum.points.map { plainPoint(it) ?: return null }.let { (a, b, c) ->
        val x = (b - a).normalized()
        val normal = (b - a) cross (c - a)
        if (normal.length <= STRAIGHT) null else DatumGeometry.Plane(Frame(a, x, normal.normalized() cross x))
    }
    is Datum.Line -> plainPoint(datum.origin)?.let { at ->
        val axis = when (datum.axis) {
            Axis.X -> Vec3.X
            Axis.Y -> Vec3.Y
            Axis.Z -> Vec3.Z
        }
        lineOf(at, axis, datum.runs)
    }
    is ConstructionPick.Fixed -> plainPoint(datum.origin)?.let { off ->
        val (at, x, normal) = listOf(datum.plane.origin, datum.plane.x, datum.plane.normal).map { it.vec() }
        val frame = Frame(at, x.normalized(), (normal cross x).normalized())
        DatumGeometry.Plane(frame.copy(origin = frame.toWorld(off)))
    }
    is ConstructionPick.FixedLine -> lineOf(datum.point.vec(), datum.direction.vec(), datum.runs)
    is ConstructionPick.AtAngle -> evaluateExpression(datum.angle.trim(), emptyMap()).valueOrNull()
        ?.takeIf { it.dimension == Dimension.ANGLE }
        ?.let { angle -> atAngleFrame(datum, angle.value) }
        ?.let { if (datum.line) DatumGeometry.Line(it.origin, it.y) else DatumGeometry.Plane(it) }
    else -> null
}

/**
 * The plane [datum] makes: through its line, turned by [angle] from the plane its [ConstructionPick.AtAngle.from] lies in; its y
 * axis the way a line at that angle, square to the line, runs.
 */
internal fun atAngleFrame(datum: ConstructionPick.AtAngle, angle: Double): Frame {
    val (point, along, from) = listOf(datum.point, datum.direction, datum.from).map { it.vec() }
    val x = along.normalized()
    val zero = (from - x * (from dot x)).normalized()
    return Frame(point, x, zero * cos(angle) + (x cross zero) * sin(angle))
}

private fun List<Double>.vec() = Vec3(this[0], this[1], this[2])

private fun lineOf(at: Vec3, way: Vec3, runs: Direction) = when (runs) {
    Direction.BOTH -> DatumGeometry.Line(at, way.normalized())
    Direction.ALONG -> DatumGeometry.Line(at, way.normalized(), ray = true)
    Direction.AGAINST -> DatumGeometry.Line(at, -way.normalized(), ray = true)
}

/** The turn that takes X, Y and Z to [x], [y] and [z]. */
private fun turnTaking(x: Vec3, y: Vec3, z: Vec3): Transform =
    Transform(Vec3(x.x, y.x, z.x), Vec3(x.y, y.y, z.y), Vec3(x.z, y.z, z.z), Vec3.ZERO)

/** The least turn that takes Z to run along unit [way]. */
private fun turnedFromZ(way: Vec3): Transform {
    val across = Vec3.Z cross way
    return when {
        across.length > STRAIGHT -> Transform.rotation(across.normalized(), atan2(across.length, Vec3.Z dot way))
        (Vec3.Z dot way) > 0.0 -> Transform.IDENTITY
        else -> Transform.rotation(Vec3.X, PI)
    }
}

// Ways closer than this, as the sine between them, are one.
private const val STRAIGHT = 1e-12
