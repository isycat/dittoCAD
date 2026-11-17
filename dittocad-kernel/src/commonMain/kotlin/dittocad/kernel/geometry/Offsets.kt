package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The surface moved [distance] along its natural normal: every analytic surface's offset is one of its own kind, which
 * keeps a rolling ball's centre path and its contacts exact. An offset that would turn a surface inside out has none.
 */
internal fun Surface.offset(distance: Double): Surface = when (this) {
    is Plane -> Plane(Frame(frame.origin + frame.z * distance, frame.x, frame.y))
    is Cylinder -> Cylinder(frame, positive(radius + distance))
    is Sphere -> Sphere(frame, positive(radius + distance))
    is Torus -> Torus(frame, major, positive(minor + distance), seam)
    is Cone -> Cone(frame, radius + distance * sqrt(1.0 + slope * slope), slope)
    is Pipe -> copy(radius = positive(radius + distance))
    is Ruled -> notCrossable()
    is SetbackPatch -> notCrossable()
    is BSplineSurface -> notOffset()
    is OffsetSurface -> base.notOffset()
}

/**
 * The surface [distance] off this one along its natural normal, as a file's offset surface is: a plane, cylinder,
 * sphere, torus or cone of the same kind, and an offset over a B-spline's parameters for one. Its normal is its own
 * derivatives crossed: moved past the axis of a cylinder, the centre of a sphere or of a torus's tube, it is the one of
 * the size left on the far side, its normal pointing away from that axis or centre as every such surface's does. Null
 * where nothing of it is left but a line or a point, or the surface has no offset of its kind.
 */
fun Surface.offsetAlongNormal(distance: Double): Surface? = when (this) {
    is Plane -> Plane(Frame(frame.origin + frame.z * distance, frame.x, frame.y))
    is Cylinder -> beyondCentre(radius + distance) { Cylinder(frame, it) }
    is Sphere -> beyondCentre(radius + distance) { Sphere(frame, it) }
    is Torus -> beyondCentre(minor + distance) { Torus(frame, major, it, seam) }
    is Cone -> Cone(frame, radius + distance * sqrt(1.0 + slope * slope), slope)
    is BSplineSurface -> OffsetSurface(this, distance)
    is OffsetSurface -> OffsetSurface(base, this.distance + distance)
    is Pipe, is Ruled, is SetbackPatch -> null
}

/** The surface [made] of a size [size] on either side of its centre, or null where it is none. */
private fun beyondCentre(size: Double, made: (Double) -> Surface): Surface? = if (size == 0.0) null else made(abs(size))

private fun positive(size: Double): Double = size.takeIf { it > 0.0 } ?: fail(
    FailureKind.INVALID_INPUT,
    "a blend's ball does not fit inside a curved face it rolls on",
    remedy = "use a smaller radius",
)

/**
 * The second derivatives of the surface's signed distance at [p]: how its gradient turns as [p] moves. On the surface
 * this is the shape operator; off it, the shape operator of the offset surface through [p].
 */
internal fun Surface.hessian(p: Vec3): Matrix3 = when (this) {
    is Plane -> Matrix3.ZERO
    is Cylinder -> around(frame, p).let { (radial, distance) -> circling(frame.z, radial, 1.0 / distance) }
    is Sphere -> {
        val offset = p - frame.origin
        val distance = offset.length
        val unit = offset / distance
        (Matrix3.IDENTITY + Matrix3.outer(unit, unit) * -1.0) * (1.0 / distance)
    }
    is Torus -> torusHessian(this, p)
    is Cone -> around(frame, p).let { (radial, distance) -> circling(frame.z, radial, 1.0 / (distance * sqrt(1.0 + slope * slope))) }
    is Pipe -> pipeHessian(this, p)
    is Ruled -> notCrossable()
    is SetbackPatch -> notCrossable()
    is BSplineSurface -> distanceHessian(p)
    is OffsetSurface -> distanceHessian(p)
}

/** The unit direction from [frame]'s z axis to [p], square to the axis, with the distance. */
private fun around(frame: Frame, p: Vec3): Pair<Vec3, Double> {
    val offset = p - frame.origin
    val across = offset - frame.z * (offset dot frame.z)
    val distance = across.length
    return across / distance to distance
}

/** `w c cᵀ` for c the direction circling [axis] at [radial]. */
private fun circling(axis: Vec3, radial: Vec3, weight: Double): Matrix3 {
    val round = axis cross radial
    return Matrix3.outer(round, round) * weight
}

/** Along the tube's meridian the gradient turns by one over the distance from the tube's centre circle; round the axis, less. */
private fun torusHessian(torus: Torus, p: Vec3): Matrix3 {
    val (radial, distance) = around(torus.frame, p)
    val height = (p - torus.frame.origin) dot torus.frame.z
    val fromCircle = radial * (distance - torus.major) + torus.frame.z * height
    val reach = fromCircle.length
    val unit = fromCircle / reach
    val meridian = radial * -(unit dot torus.frame.z) + torus.frame.z * (unit dot radial)
    return Matrix3.outer(meridian, meridian) * (1.0 / reach) +
        circling(torus.frame.z, radial, (distance - torus.major) / (distance * reach))
}

/**
 * The distance from a pipe is the distance from its spine less the radius; its gradient points from the nearest spine
 * point, which slides along the spine as [p] moves, by the spine's speed less its curvature's pull.
 */
private fun pipeHessian(pipe: Pipe, p: Vec3): Matrix3 {
    if (pipe.rate != 0.0) fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling on a fillet of varying radius is not built yet", listOf(p))
    val t = pipe.spine.parameter(p)
    val centre = pipe.spine.point(t)
    val tangent = pipe.spine.derivative(t).normalized()
    val offset = p - centre
    val distance = offset.length
    val unit = offset / distance
    val slide = 1.0 - (offset dot pipe.spine.curvature(t))
    val across = Matrix3.IDENTITY + Matrix3.outer(unit, unit) * -1.0
    val along = Matrix3.IDENTITY + Matrix3.outer(tangent, tangent) * (-1.0 / slide)
    return product(across, along) * (1.0 / distance)
}

private fun product(a: Matrix3, b: Matrix3): Matrix3 {
    val columns = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { a * (b * it) }
    return Matrix3(
        Vec3(columns[0].x, columns[1].x, columns[2].x),
        Vec3(columns[0].y, columns[1].y, columns[2].y),
        Vec3(columns[0].z, columns[1].z, columns[2].z),
    )
}

/**
 * The curvature vector of the curve at [t], per unit of arc length: it points towards the centre of curvature and its
 * length is the curvature. A traced curve's comes from its surfaces: on each it must bend by that surface's normal
 * curvature along the tangent, which fixes both its shares across the curve.
 */
internal fun Curve.curvature(t: Double): Vec3 = when (this) {
    is Line -> Vec3.ZERO
    is Circle -> (point(t) - frame.origin) * (-1.0 / (radius * radius))
    is Ellipse -> bending(derivative(t), (point(t) - frame.origin) * -1.0)
    is TorusSection -> bending(derivative(t), secondDerivative(t))
    is Parabola -> bending(derivative(t), bend)
    is BSplineCurve -> bending(derivative(t), secondDerivative(t))
    is MitreSeam -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along two blends' seam is not built yet")
    is NormalFoot -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along a chamfer's edge is not built yet")
    is ConicalSpiral -> bending(derivative(t), secondDerivative(t))
    is SectionAcross -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along a chamfer's end is not built yet")
    is TouchingBranch -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along a curve through a touching point is not built yet")
    is IntersectionCurve -> bendingBetween(first, second, point(t), derivative(t).normalized())
    is ContactCurve -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along another ball's contact is not built yet")
}

/**
 * The curvature vector at [p] of the curve along [tangent] where [first] meets [second]: on each it bends by that
 * surface's normal curvature along the tangent, which fixes both its shares across the curve.
 */
internal fun bendingBetween(first: Surface, second: Surface, p: Vec3, tangent: Vec3): Vec3 {
    val (na, nb) = first.gradient(p) to second.gradient(p)
    val (ka, kb) = first.hessian(p).form(tangent) to second.hessian(p).form(tangent)
    val c = na dot nb
    val squeeze = 1.0 - c * c
    return na * ((-ka + c * kb) / squeeze) + nb * ((-kb + c * ka) / squeeze)
}

/** The curvature vector of a curve with velocity [velocity] and acceleration [acceleration]. */
internal fun bending(velocity: Vec3, acceleration: Vec3): Vec3 {
    val speed = velocity dot velocity
    return (acceleration - velocity * ((acceleration dot velocity) / speed)) / speed
}
