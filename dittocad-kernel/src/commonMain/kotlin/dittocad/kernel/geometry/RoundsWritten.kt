package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.sqrt

/** A circle's control points as a rational quadratic B-spline of four quarters, as shares of two axes, with their weights. */
private val QUARTERS = listOf(
    1.0 to 0.0,
    1.0 to 1.0,
    0.0 to 1.0,
    -1.0 to 1.0,
    -1.0 to 0.0,
    -1.0 to -1.0,
    0.0 to -1.0,
    1.0 to -1.0,
    1.0 to 0.0,
)
private val QUARTER_WEIGHTS = List(QUARTERS.size) { if (it % 2 == 0) 1.0 else sqrt(0.5) }
private val QUARTER_KNOTS = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)

/**
 * This cylinder from [from] to [to] along its axis as a rational B-spline, its seam on the side away from [near], its
 * normal outward from the axis where [outward], else in toward it.
 */
internal fun Cylinder.written(near: Vec3, from: Double, to: Double, outward: Boolean): BSplineSurface {
    val z = frame.z
    val x = (frame.origin - near).let { it - z * (it dot z) }.normalized()
    val y = z cross x
    val along = if (outward) listOf(from, to) else listOf(to, from)
    return BSplineSurface(
        2,
        1,
        QUARTER_KNOTS,
        listOf(0.0, 0.0, 1.0, 1.0),
        QUARTERS.map { (a, b) -> along.map { h -> frame.origin + z * h + (x * a + y * b) * radius } },
        QUARTER_WEIGHTS.map { w -> along.map { w } },
    )
}

/** This cone from [from] to [to] along its axis as a rational B-spline, its seam on the side away from [near], its normal its own. */
internal fun Cone.written(near: Vec3, from: Double, to: Double): BSplineSurface {
    val z = frame.z
    val x = (frame.origin - near).let { it - z * (it dot z) }.normalized()
    val y = z cross x
    return BSplineSurface(
        2,
        1,
        QUARTER_KNOTS,
        listOf(0.0, 0.0, 1.0, 1.0),
        QUARTERS.map { (a, b) -> listOf(from, to).map { h -> frame.origin + z * h + (x * a + y * b) * (radius + slope * h) } },
        QUARTER_WEIGHTS.map { w -> listOf(w, w) },
    )
}

/** This torus as a rational B-spline, its seams away from [near], round the axis and inside the tube, its normal out of the tube where [outward]. */
internal fun Torus.written(near: Vec3, outward: Boolean): BSplineSurface {
    val z = frame.z
    val x = (frame.origin - near).let { it - z * (it dot z) }.normalized()
    val y = z cross x
    val tube = QUARTERS.map { (a, b) -> -a to -b }.let { if (outward) it else it.asReversed() }
    val weights = QUARTER_WEIGHTS
    return BSplineSurface(
        2,
        2,
        QUARTER_KNOTS,
        QUARTER_KNOTS,
        QUARTERS.map { (a, b) -> tube.map { (out, up) -> frame.origin + (x * a + y * b) * (major + minor * out) + z * (minor * up) } },
        weights.map { u -> weights.map { v -> u * v } },
    )
}
