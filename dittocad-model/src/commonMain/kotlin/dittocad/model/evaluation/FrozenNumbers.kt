package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FixedPlane
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import kotlin.math.abs

// Planes and lines frozen as numbers are kept in the coordinates of the element they stand in, as every other place is,
// so they go where that element goes.

/** This definition with every plane and line it holds frozen in numbers carried by [move]; the rest as it is. */
internal fun FeatureDefinition.frozenCarried(move: Transform): FeatureDefinition = when (this) {
    is SketchFeature -> sketch.fixed?.let { copy(sketch = sketch.copy(fixed = it.carried(move))) } ?: this
    is ExtrudeFeature -> (extent as? Extent.UpToFixed)?.let { copy(extent = Extent.UpToFixed(it.plane.carried(move))) } ?: this
    is MirrorFeature -> (plane as? PlaneReference.Fixed)?.let { copy(plane = PlaneReference.Fixed(it.plane.carried(move))) } ?: this
    is PlaneCutFeature -> (plane as? PlaneReference.Fixed)?.let { copy(plane = PlaneReference.Fixed(it.plane.carried(move))) } ?: this
    is ConstructionFeature -> copy(datum = datum.carried(move))
    else -> this
}

/**
 * [datum], its numbers read where the part's coordinates are, written in the coordinates of the element standing at
 * [place], as every place is kept: frozen numbers, and the plain lengths a point, line or plane picked on the model is
 * written in, each written back by [written]. Lengths written as anything but a plain length were typed in the element,
 * so are kept as they are, as is one placed otherwise.
 */
fun inCoordinatesOf(datum: Datum, place: Transform, written: (Double) -> String = { "$it mm" }): Datum {
    if (place == Transform.IDENTITY) return datum
    val back = place.inverse()
    return picked(datum, back, written) ?: datum.carried(back)
}

/** [datum], placed by plain lengths read where the part's coordinates are, those carried by [back]; null where it is not. */
private fun picked(datum: Datum, back: Transform, written: (Double) -> String): Datum? {
    fun Vec3.out() = listOf(x, y, z).map { written(if (it == 0.0) 0.0 else it) }
    return when (datum) {
        is Datum.Point -> plainPoint(datum.origin)?.let { Datum.Point(back.point(it).out()) }
        is Datum.ThroughPoints -> datum.points.map { plainPoint(it) ?: return null }.let { points ->
            Datum.ThroughPoints(points.map { back.point(it).out() })
        }
        is Datum.Plane -> plainPoint(datum.origin)?.let { at ->
            val frame = frameOn(datum.plane, at).transformed(back)
            // Still one of the element's planes where it lies square to its axes the same way round; through three
            // points on it otherwise.
            SketchPlane.entries.firstOrNull { frameOn(it, frame.origin).same(frame) }?.let { Datum.Plane(it, frame.origin.out()) }
                ?: Datum.ThroughPoints(listOf(frame.origin, frame.origin + frame.x, frame.origin + frame.y).map { it.out() })
        }
        is Datum.Line -> plainPoint(datum.origin)?.let { at ->
            val direction = back.direction(AXIS_DIRECTIONS.getValue(datum.axis))
            // Still along one of the element's axes the same way; fixed along its direction otherwise.
            AXIS_DIRECTIONS.entries.firstOrNull { (_, axis) -> axis.along(direction) }?.let { (axis, _) ->
                datum.copy(axis = axis, origin = back.point(at).out())
            } ?: Datum.FixedLine(back.point(at).listed(), direction.listed(), datum.runs)
        }
        else -> null
    }
}

/** [point], where each of its three is a plain length; null where any is written otherwise, as one typed is. */
internal fun plainPoint(point: List<String>): Vec3? = point.map { expression ->
    val quantity = (evaluateExpression(expression, emptyMap()) as? Checked.Accepted)?.value ?: return null
    quantity.value.takeIf { quantity.dimension == Dimension.LENGTH && it.isFinite() } ?: return null
}.let { (x, y, z) -> Vec3(x, y, z) }

private fun Frame.same(other: Frame) = x.along(other.x) && y.along(other.y)

private fun Vec3.along(other: Vec3) = abs(x - other.x) <= SAME_WAY && abs(y - other.y) <= SAME_WAY && abs(z - other.z) <= SAME_WAY

private val AXIS_DIRECTIONS = mapOf(Axis.X to Vec3.X, Axis.Y to Vec3.Y, Axis.Z to Vec3.Z)

// How near, per axis, two unit directions are to be taken as the same.
private const val SAME_WAY = 1e-9

/** This, frozen numbers, carried by [move]; one placed otherwise as it is. */
internal fun Datum.carried(move: Transform): Datum = when (this) {
    is Datum.Fixed -> copy(plane = plane.carried(move))
    is Datum.FixedLine -> copy(point = move.point(point.vector()).listed(), direction = move.direction(direction.vector()).listed())
    is Datum.AtAngle -> copy(
        point = move.point(point.vector()).listed(),
        direction = move.direction(direction.vector()).listed(),
        from = move.direction(from.vector()).listed(),
    )
    else -> this
}

/** This frozen plane carried by [move]. */
internal fun FixedPlane.carried(move: Transform): FixedPlane = copy(
    origin = move.point(origin.vector()).listed(),
    x = move.direction(x.vector()).listed(),
    normal = move.direction(normal.vector()).listed(),
)

private fun List<Double>.vector() = Vec3(this[0], this[1], this[2])

private fun Vec3.listed() = listOf(x, y, z)
