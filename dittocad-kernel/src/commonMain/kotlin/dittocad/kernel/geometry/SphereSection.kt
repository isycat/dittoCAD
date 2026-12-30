package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign

internal fun sphereSection(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb? = null): SurfaceIntersection.Curves? {
    val sphere = a as? Sphere ?: b as? Sphere ?: return null
    val strip = a as? BSplineSurface ?: b as? BSplineSurface ?: return null
    val fit = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
    val start = strip.net.first().first()
    val scale = sphere.frame.origin.length + start.length + sphere.radius + start.distanceTo(strip.net.first().last())
    val rounding = minOf(fit, PLACE_ROUNDING * scale)
    val d = strip.translation(fit, tolerance.angular, rounding) ?: return null
    return SphereSection(sphere, d, fit, rounding).meeting(strip, region)
}

private fun BSplineSurface.translation(fit: Double, angular: Double, rounding: Double): Vec3? {
    if (degreeV != 1 || net.first().size != 2) return null
    if (knotsV[1] != knotsV.first() || knotsV[2] != knotsV.last()) return null
    val step = net.first().last() - net.first().first()
    val limit = minOf(rounding, angular * step.length)
    return step.takeIf {
        it.length > fit && polynomialAlongV && net.all { row -> (row.last() - row.first() - step).length <= limit }
    }
}

private class SphereSection(private val sphere: Sphere, private val step: Vec3, private val fit: Double, private val rounding: Double) {
    private val centre = sphere.frame.origin
    private val along = step.normalized()

    private fun height(p: Vec3) = (p - centre) dot along

    // Two end points on one sphere have equal squared lengths. Their difference is linear in the sweep parameter.
    private fun share(strip: BSplineSurface): Double? {
        if (strip.knotsU.first() != strip.spanU.start || strip.knotsU.last() != strip.spanU.endInclusive) return null
        if ((1 until strip.net.size).any { strip.knotsU[it] == strip.knotsU[it + strip.degreeU] }) return null
        val a = strip.net.first().first() - centre
        val b = strip.net.last().first() - centre
        val gap = (a - b) dot along
        return if (abs(gap) <= fit) null else (((b - a) dot (a + b)) / (2 * ((a - b) dot step))).takeIf { it in 0.0..1.0 }
    }

    // Every line through a sphere cuts it in two points reflected across the central plane normal to the line.
    fun meeting(strip: BSplineSurface, region: Aabb?): SurfaceIntersection.Curves? {
        val section = section(strip, region) ?: return null
        val second = section.copy(points = section.points.map { it - along * (2 * height(it)) })
        val at = crossing(section, section.from, section.to, sign(height(section.points.first())))
        if (abs(height(at)) > rounding) return null
        return SurfaceIntersection.Curves(listOf(section, second), listOf(at))
    }

    private fun section(strip: BSplineSurface, region: Aabb?): BSplineCurve? {
        val t = share(strip) ?: return null
        val points = strip.net.map { it.first() + (it.last() - it.first()) * t }
        val up = normal(points) ?: return null
        if (!oneCrossing(points, up) || !reaches(points, up, t, region)) return null
        val on = strip.bezierPatches?.all { row -> onSphere(row.single().map { it.first().between(it.last(), t) }) }
        return if (on == true) BSplineCurve(strip.degreeU, strip.knotsU, points, strip.weights?.map { it.first() }) else null
    }

    // The reflected branch stays between the ends of the strip, or the whole search box does.
    private fun reaches(points: List<Vec3>, up: Vec3, t: Double, region: Aabb?): Boolean {
        if (points.all { (t - 2 * height(it) / step.length) in 0.0..1.0 }) return true
        val rise = step dot up
        val levels = points.map { (it - points.first()) dot up }
        val low = levels.max() + minOf(-t * rise, (1.0 - t) * rise)
        val high = levels.min() + maxOf(-t * rise, (1.0 - t) * rise)
        return region?.corners?.all { ((it - points.first()) dot up) in low..high } == true
    }

    // In a plane swept along itself both arcs could be one and the same.
    private fun normal(points: List<Vec3>): Vec3? {
        val start = points.first()
        val chord = points.last() - start
        val normal = points.map { (it - start) cross chord }.maxBy { it.length }
        if (normal.length <= fit * chord.length) return null
        val up = normal.normalized()
        return up.takeIf { abs(up dot step) > fit && points.all { abs((it - start) dot up) <= rounding } }
    }

    // One sign change of the weighted control heights bounds the number of roots by one.
    private fun oneCrossing(points: List<Vec3>, up: Vec3): Boolean {
        val levels = points.map(::height)
        val ends = minOf(abs(levels.first()), abs(levels.last())) * abs(up dot along)
        if (ends <= fit || levels.first() * levels.last() >= 0.0) return false
        val sides = levels.map(::sign).filter { it != 0.0 }
        return sides.zipWithNext().count { it.first != it.second } == 1
    }

    // A gap at a tangency can split the roots by its square root. Require the whole section to agree to placement rounding.
    private fun onSphere(piece: List<Homogeneous>): Boolean {
        if (piece.all { abs(height(it.point)) <= rounding }) return false
        val weight = piece.minOf { it.w }
        val bound = rounding * sphere.radius * weight * weight
        val values = product(piece.map { listOf(it) }) { a, b ->
            (((a.point - centre) dot (b.point - centre)) - sphere.radius * sphere.radius) * a.w * b.w
        }
        return values.all { abs(it.single()) <= bound }
    }

    private tailrec fun crossing(section: BSplineCurve, low: Double, high: Double, side: Double): Vec3 {
        val t = (low + high) / 2
        val p = section.point(t)
        return when {
            height(p) == 0.0 || t == low || t == high -> p
            sign(height(p)) == side -> crossing(section, t, high, side)
            else -> crossing(section, low, t, side)
        }
    }
}
