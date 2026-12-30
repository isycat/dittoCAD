package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * How a surface bends at a point of it: [sharpest], the curvature it bends at most, signed so that the centre of that
 * bend lies at the point less its normal over it; [gentlest], the curvature it bends at least; and [along], the way it
 * bends least, as a round runs along its length.
 */
internal class Bending(val sharpest: Double, val gentlest: Double, val along: Vec3) {
    /** Whether it bends far more one way than the other, as a round does, and so runs [along] the other: a ball runs no way. */
    val runs: Boolean get() = abs(gentlest) < abs(sharpest) * RUNS
}

/** How much less sharply than across it a round at most bends along its length. */
private const val RUNS = 0.5

/** How this surface bends at [p], a point of it, read off its signed distance's second derivatives there. */
internal fun Surface.bending(p: Vec3): Bending {
    val normal = gradient(p).normalized()
    val first = normal.anyPerpendicular().normalized()
    val second = normal cross first
    val shape = hessian(p)
    val a = shape.form(first)
    val b = (shape * second) dot first
    val c = shape.form(second)
    val half = (a + c) / 2.0
    val diff = (a - c) / 2.0
    val spread = sqrt(diff * diff + b * b)
    val high = half + spread
    val low = half - spread
    val highLarger = abs(high) >= abs(low)
    val most = if (highLarger) high else low
    val least = if (highLarger) low else high
    // The way of a principal bend, from the row of the shape form less that bend.
    val way = { bend: Double -> if (abs(a - bend) >= abs(c - bend)) first * -b + second * (a - bend) else first * (c - bend) + second * -b }
    val leastWay = way(least).takeIf { it.length > 0.0 } ?: (way(most).takeIf { it.length > 0.0 }?.let { normal cross it } ?: first)
    return Bending(most, least, leastWay.normalized())
}

/**
 * The cylinder or torus this surface is, as a file writes a round as a B-spline, read at [points] of it: the centres of
 * its sharpest bend there lie on one line or one circle, each [within] of its radius; null where they do not, or where
 * it bends alike both ways, as a ball.
 */
internal fun Surface.roundThrough(points: List<Vec3>, within: Double): Surface? {
    val bends = points.map { it to bending(it) }.takeIf { all -> all.all { it.second.runs } } ?: return null
    val radius = bends.map { 1.0 / abs(it.second.sharpest) }.average()
    val centres = bends.map { (p, bend) -> p - gradient(p).normalized() / bend.sharpest }
    val first = centres.first()
    val far = centres.maxBy { it.distanceTo(first) }
    val way = (far - first).takeIf { it.length > within }?.normalized()
    val even = bends.all { abs(1.0 / abs(it.second.sharpest) - radius) <= within }
    return way?.takeIf { even }?.let { along -> spineThrough(centres, first, far, along, within) }?.let { spine ->
        when (spine) {
            is Line -> Cylinder(Frame.fromZ(spine.origin, spine.direction), radius)
            is Circle -> Torus(spine.frame, spine.radius, radius)
            else -> null
        }
    }
}

/** The line or circle through [centres], from [first] to [far] the way [along] or round through a third, each [within] of it. */
private fun spineThrough(centres: List<Vec3>, first: Vec3, far: Vec3, along: Vec3, within: Double): Curve? {
    val off = { c: Vec3 -> ((c - first) cross along).length }
    if (centres.all { off(it) <= within }) return Line(first, along)
    val circle = circleThrough(first, far, centres.maxBy(off))
    return circle.takeIf { centres.all { c -> circle.point(circle.parameter(c)).distanceTo(c) <= within } }
}

/** The circle through [a], [b] and [c], which lie on no one line. */
internal fun circleThrough(a: Vec3, b: Vec3, c: Vec3): Circle {
    val (ab, ac) = (b - a) to (c - a)
    val normal = ab cross ac
    val centre = a + ((normal cross ab) * (ac dot ac) + (ac cross normal) * (ab dot ab)) / (2.0 * (normal dot normal))
    return Circle(Frame.fromZ(centre, normal.normalized()), centre.distanceTo(a))
}
