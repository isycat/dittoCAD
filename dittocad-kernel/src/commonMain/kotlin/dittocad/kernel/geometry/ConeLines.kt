package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

internal class ConeLines(val cone: Cone, val apex: Vec3, private val quadric: Quadric, val beta: Harmonic, val along: Harmonic) {
    private val slope = cone.slope
    private val x = cone.frame.x * slope
    private val y = cone.frame.y * slope
    private val z = cone.frame.z

    private fun direction(angle: Double) = z + x * cos(angle) + y * sin(angle)

    private fun reach(region: Aabb) = region.corners.maxOf { it.distanceTo(apex) } / hypot(1.0, slope)

    // On a generator D the second root is -2β/a. A common zero gives an entire line instead.
    fun crossing(other: Surface, region: Aabb, tolerance: Tolerance): SurfaceIntersection.Curves? {
        if (abs(quadric.c) > tolerance.linear * tolerance.linear) return null
        val swing = hypot(beta.c1, beta.s1)
        val half = acos(-beta.c0 / swing)
        val start = atan2(beta.s1, beta.c1) - half
        val end = start + 2 * half
        val crosses = abs(beta.c0) < swing && listOf(start, end).none { abs(along(it)) <= tolerance.angular }
        if (!crosses) return null
        val limit = sign(slope) * reach(region)
        // Start at a tip so neither the pole nor the clipping equation has a root on the angular seam.
        val poles = along.from(start).zeros().map { start + it.at }
        val ends = (along * limit + beta * 2.0).from(start).zeros().filterNot { it.double }.map { start + it.at }
        val cuts = (listOf(start, end, start + TWO_PI) + poles + ends).distinct().sorted()
        val spans = cuts.zipWithNext().filter { (from, to) ->
            val angle = (from + to) / 2
            val fraction = -2 * beta(angle) / (along(angle) * limit)
            fraction > 0.0 && fraction <= 1.0 && onNappe(other, angle, fraction * limit)
        }
        val curves = spans.map { (from, to) -> branch(from, to, tolerance) ?: return null }
        return SurfaceIntersection.Curves(curves)
    }

    private fun onNappe(other: Surface, angle: Double, height: Double): Boolean {
        if (other !is Cone) return true
        // Changing nappes would put the second tip on a generator through both tips, excluded by the common-zero check.
        val point = apex + direction(angle) * height
        return other.radius + other.slope * ((point - other.frame.origin) dot other.frame.z) > 0.0
    }

    private fun branch(from: Double, to: Double, tolerance: Tolerance): BSplineCurve? {
        val arc = conicArc(z, x, y, from, to)
        val directions = arc.points.zip(arc.weights ?: return null) { p, w -> p * w }
        val breaks = arc.knots.distinct()
        val pieces = directions.windowed(arc.degree + 1, arc.degree).flatMapIndexed { index, rays ->
            pieces(rays, breaks[index], breaks[index + 1], tolerance) ?: return null
        }
        val controls = pieces.first().controls + pieces.drop(1).flatMap { it.controls.drop(1) }
        val degree = pieces.first().controls.lastIndex
        val knots = listOf(from) + (pieces.map { it.from } + to).flatMap { t -> List(degree) { t } } + to
        return BSplineCurve(degree, knots, controls.map { apex + it.p / it.w }, controls.map { abs(it.w) })
    }

    private class Span(val from: Double, val controls: List<Pole>)

    private class Pole(val p: Vec3, val w: Double) {
        operator fun plus(other: Pole) = Pole(p + other.p, w + other.w)
    }

    // Multiply the quadratic direction by its linear form in Bernstein coordinates, with DᵀMD as weight.
    private fun pieces(rays: List<Vec3>, from: Double, to: Double, tolerance: Tolerance): List<Span>? {
        val r = binomials(rays.lastIndex)
        val w = binomials(2 * rays.lastIndex)
        val controls = w.indices.map { k ->
            rays.indices.filter { k - it in rays.indices }.map { i ->
                val d = rays[i] * (r[i] * r[k - i] / w[k])
                val e = rays[k - i]
                Pole(d * (-2 * (quadric.b dot e)), d dot quadric.m(e))
            }.reduce(Pole::plus)
        }
        if (controls.all { it.w > 0.0 } || controls.all { it.w < 0.0 }) return listOf(Span(from, controls))
        val middle = (from + to) / 2
        return if (to - from <= tolerance.angular || middle <= from || middle >= to) null else halves(rays, from, to, tolerance)
    }

    private fun halves(rays: List<Vec3>, from: Double, to: Double, tolerance: Tolerance): List<Span>? {
        val middle = (from + to) / 2
        val (a, b, c) = rays
        val left = (a + b) / 2.0
        val right = (b + c) / 2.0
        val centre = (left + right) / 2.0
        val first = pieces(listOf(a, left, centre), from, middle, tolerance) ?: return null
        return pieces(listOf(centre, right, c), middle, to, tolerance)?.let { first + it }
    }
}
