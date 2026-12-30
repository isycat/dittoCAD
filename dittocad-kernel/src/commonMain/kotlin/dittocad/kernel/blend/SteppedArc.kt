package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.branchBetween
import dittocad.kernel.geometry.nearest
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sqrt

internal fun steppedArc(a: Surface, b: Surface, ends: Pair<Vec3, Vec3>, region: Aabb, fit: Tolerance): IntersectionCurve? {
    val section = when {
        a is Torus && b is Cylinder -> RoundSection(a, b)
        b is Torus && a is Cylinder -> RoundSection(b, a)
        else -> return null
    }
    if (!section.single(ends, region, fit.linear)) return null
    return tried {
        val meeting = Meeting(a, b)

        // The carried vertex may lie off the new wall. The walk uses its first point as a knot without projecting it.
        fun placed(p: Vec3) = meeting.nearest(p)?.takeIf { it.distanceTo(p) <= fit.linear }
        val from = placed(ends.first) ?: return@tried null
        val to = placed(ends.second) ?: return@tried null
        branchBetween(a, b, fit, from to to)?.takeIf { curve ->
            section.holds(curve, ends, region, fit.linear)
        }
    }
}

private class RoundSection(private val ring: Torus, private val bore: Cylinder) {
    private val y = bore.frame.z
    private val z = ring.frame.z
    private val x = y cross z
    private val c = bore.frame.origin
    private val t = ring.frame.origin
    private val axisGap = abs((c dot z) - (t dot z))

    private fun Frame.axial() = x.axial() && y.axial() && z.axial()

    private fun Vec3.axial() = listOf(x, y, z).count { it == 0.0 } == 2 && largestComponent == 1.0

    // In the outer half of the torus, z fixes x on each cylinder side, then y on each torus side.
    fun single(ends: Pair<Vec3, Vec3>, region: Aabb, fit: Double): Boolean {
        if (!ring.frame.axial() || !bore.frame.axial() || (y dot z) != 0.0) return false
        val furthest = (abs((c dot x) - (t dot x)).nextUp() + bore.radius).nextUp()
        if (furthest >= (ring.major - ring.minor).nextDown() || !open(region)) return false
        return sameSide(ends.toList(), fit)
    }

    fun holds(curve: IntersectionCurve, ends: Pair<Vec3, Vec3>, region: Aabb, fit: Double): Boolean {
        val points = curve.trace.points
        val from = curve.parameter(ends.first)
        val to = curve.parameter(ends.second)
        if (from >= to || !inHeightOrder(points)) return false
        val reached = curve.point(from).distanceTo(ends.first) <= fit && curve.point(to).distanceTo(ends.second) <= fit
        val margin = curve.errorBound.nextUp()
        return reached && points.all { region.contains(it, -margin) } && sameSide(points, margin)
    }

    private fun inHeightOrder(points: List<Vec3>): Boolean {
        val up = if ((points.first() dot z) < (points.last() dot z)) z else -z
        return (1..points.lastIndex).all { (points[it - 1] dot up) < (points[it] dot up) }
    }

    private fun sameSide(points: List<Vec3>, fit: Double): Boolean {
        val from = points.first()
        val radial = if ((from dot x) > (c dot x)) x else -x
        val side = if ((from dot y) > (t dot y)) y else -y
        return points.all { p ->
            val same = ((p dot radial) - (c dot radial)).nextDown() > fit &&
                ((p dot side) - (t dot side)).nextDown() > (ring.major + fit).nextUp()
            val above = (abs((p dot z) - (c dot z)).nextUp() + fit).nextUp() < bore.radius
            val within = (abs((p dot z) - (t dot z)).nextUp() + fit).nextUp() < ring.minor
            same && above && within
        }
    }

    // One cylinder pole lies beyond the torus. A return must cross the bore centre's level on the inner half, outside the walk.
    private fun open(region: Aabb): Boolean {
        if (axisGap.nextUp() >= ring.minor || (axisGap.nextDown() + bore.radius).nextDown() <= ring.minor) return false
        val square = ((ring.minor * ring.minor).nextDown() - (axisGap.nextUp() * axisGap.nextUp()).nextUp()).nextDown()
        val inner = (ring.major - sqrt(square).nextDown()).nextUp()
        val walk = region.grown(region.size.length * Marcher.MARGIN)
        val a = (walk.min dot y) - (t dot y)
        val b = (walk.max dot y) - (t dot y)
        return minOf(a, b).nextDown() > inner || maxOf(a, b).nextUp() < -inner
    }
}
