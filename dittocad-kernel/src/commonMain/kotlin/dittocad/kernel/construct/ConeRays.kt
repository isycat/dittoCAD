package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** Directions of a cubic cone, ordered from the side that first meets its inward offset. */
internal class ConeRays private constructor(
    private val controls: List<Vec3>,
    val tip: Vec3,
    private val weights: List<Double>,
    private val t: Double,
) {
    // In x = u / (1 - u), remove the positive denominator of the cubic.
    private val rays = controls.zip(weights) { p, w -> (p - tip) * w }.mapIndexed { i, p -> if (i == 1 || i == 2) p * 3.0 else p }
    private val turn = derivative(rays)
    private val cross = product(rays, turn, Vec3.ZERO, Vec3::plus) { a, b -> a cross b }.dropLast(1)
    private val determinant = dots(cross, derivative(turn)).take(rays.size)
    private val forward = determinant.first() < 0.0
    private val normals = if (forward) cross else cross.map { -it }
    val start by lazy { normals.first().normalized() }
    val end by lazy { normals.last().normalized() }

    /** Each generator moves away from the first tangent plane and toward the last. */
    private fun betweenRails(): Boolean {
        val direction = product(cross, rays, Vec3.ZERO, Vec3::plus) { a, b -> a cross b }
        return direction.drop(1).all { (it dot start) < 0.0 } && direction.dropLast(1).all { (it dot end) > 0.0 }
    }

    /** On the unit sphere the generator's geodesic curvature is |det(R,R',R'')| |R|³ / |R × R'|³. */
    private fun decreases(): Boolean {
        val det = if (forward) determinant.map { -it } else determinant
        val d = dots(rays, rays)
        val n = dots(normals, normals)
        val positive = listOf(det, d, n).all { terms -> terms.all { it > 0.0 } }
        if (!positive || !betweenRails()) return false
        val first = times(rate(det), times(d, n))
        val difference = times(rate(d), n).zip(times(d, rate(n))) { a, b -> a - b }
        val second = times(det, difference)
        // The leading terms cancel: 2 deg(det) + 3 (deg(d) - deg(n)) = 0.
        val power = 3.0
        return first.zip(second) { a, b -> 2.0 * a + power * b }.dropLast(1).all { it < 0.0 }
    }

    /** The folded part lies above the kept band. Its least possible distance from the tip comes from the far rail. */
    fun skin(): OffsetSurface {
        val ratio = rays.last().length / normals.last().length
        val reach = abs(determinant.last()) * ratio * ratio * ratio * t
        val span = reach / controls.maxOf { it.distanceTo(tip) }
        // The cusp is on v = 0, so a strip from that rail vanishes where the angular derivative loses rank.
        val near = controls.map { tip + (it - tip) * span }
        val rows = if (forward) listOf(near, controls) else listOf(controls, near)
        val v = List(controls.size) { 0.0 } + List(controls.size) { 1.0 }
        val base = BSplineSurface(1, controls.lastIndex, listOf(0.0, 0.0, 1.0, 1.0), v, rows, listOf(weights, weights))
        return OffsetSurface(base, -t)
    }

    fun ray(u: Double): Ray = Ray(u)

    internal inner class Ray(private val u: Double) {
        private val r = at(rays, u)
        private val dr = slope(rays, u)
        private val raw = at(normals, u)
        private val speed = slope(normals, u)
        private val n = raw.normalized()
        private val dn = (speed - n * (speed dot n)) / raw.length
        private val base = tip - n * t

        fun plane(flat: Plane): Trace {
            val normal = flat.frame.z
            return against(-flat.signedDistance(base) / (r dot normal), normal)
        }

        fun cylinder(origin: Vec3, axis: Vec3, radius: Double): Trace? {
            val v = r - axis * (r dot axis)
            val delta = base - origin
            val h = delta - axis * (delta dot axis)
            val d = v dot h
            val square = d * d - (v dot v) * ((h dot h) - radius * radius)
            if (square <= 0.0) return null
            val along = (sqrt(square) - d) / (v dot v)
            return against(along, h + v * along)
        }

        private fun against(along: Double, normal: Vec3): Trace {
            val rate = dr * along - dn * t
            return Trace(base + r * along, rate - r * ((rate dot normal) / (r dot normal)))
        }

        /** Cancel the double zero where the rail touches its plane before dividing. */
        fun upper(): Trace {
            val tail = normals.drop(1)
            val m = at(tail, u) cross start
            val dm = slope(tail, u) cross start
            val left = -(at(rays.drop(2), u) dot start)
            val leftRate = -(slope(rays.drop(2), u) dot start)
            val size = raw.length
            val growth = speed dot n
            val sum = size + (raw dot start)
            val along = t * (m dot m) / (left * size * sum)
            val change = 2.0 * (m dot dm) / (m dot m) - leftRate / left - growth / size - (growth + (speed dot start)) / sum
            return Trace(base + r * along, (dr + r * change) * along - dn * t)
        }
    }

    internal class Trace(val point: Vec3, val rate: Vec3)

    companion object {
        fun of(surface: BSplineSurface, thickness: Double): ConeRays? {
            val w = surface.weights ?: return null
            val tip = commonTip(surface) ?: return null
            if (w.any { it.first() != it.last() }) return null
            val controls = surface.net.map { it.first() }
            val weights = w.map { it.first() }
            return ConeRays(controls, tip, weights, thickness).takeIf { it.decreases() }
                ?: ConeRays(controls.reversed(), tip, weights.reversed(), thickness).takeIf { it.decreases() }
        }

        private fun commonTip(surface: BSplineSurface): Vec3? {
            val cubic = 3
            if (surface.degreeU != cubic || surface.degreeV != 1 || surface.net.size != cubic + 1) return null
            val clamped = listOf(surface.knotsU, surface.knotsV).all { knots ->
                knots.first() == knots[knots.size / 2 - 1] && knots.last() == knots[knots.size / 2]
            }
            val tip = surface.net.first().last()
            return tip.takeIf { clamped && surface.net.all { it.size == 2 && it.last() == tip } }
        }
    }
}

private fun at(values: List<Vec3>, u: Double): Vec3 {
    var p = values.first()
    var power = 1.0
    for (i in 1..values.lastIndex) {
        power *= u
        p = p * (1.0 - u) + values[i] * power
    }
    return p
}

private fun slope(values: List<Vec3>, u: Double): Vec3 = at(
    values.zipWithNext().mapIndexed { i, (a, b) -> b * (i + 1).toDouble() - a * (values.lastIndex - i).toDouble() },
    u,
)

private fun derivative(c: List<Vec3>) = c.drop(1).mapIndexed { i, p -> p * (i + 1).toDouble() }

private fun rate(c: List<Double>) = c.drop(1).mapIndexed { i, p -> p * (i + 1) }

private fun dots(a: List<Vec3>, b: List<Vec3>) = product(a, b, 0.0, Double::plus) { p, q -> p dot q }

private fun times(a: List<Double>, b: List<Double>) = product(a, b, 0.0, Double::plus) { p, q -> p * q }

private fun <A, T> product(a: List<A>, b: List<A>, zero: T, plus: (T, T) -> T, by: (A, A) -> T) = List(a.size + b.size - 1) { k ->
    val range = maxOf(0, k - b.lastIndex)..minOf(k, a.lastIndex)
    range.fold(zero) { acc, i -> plus(acc, by(a[i], b[k - i])) }
}
