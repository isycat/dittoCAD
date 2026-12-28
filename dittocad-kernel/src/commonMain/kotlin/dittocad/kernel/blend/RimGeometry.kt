package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.between
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

internal fun sameRimPatch(a: Face, b: Face, fit: Tolerance): Boolean =
    a.loops.isNotEmpty() && a.loops.size == b.loops.size && RimGeometry(fit).matches(a, b)

private class RimGeometry(private val fit: Tolerance) {
    fun matches(a: Face, b: Face): Boolean {
        if (!support(a, b)) return false
        val remaining = b.loops.toMutableSet()
        return a.loops.all { loop ->
            val match = remaining.singleOrNull { sameLoop(loop, it) }
            match != null && remaining.remove(match)
        }
    }

    private fun support(a: Face, b: Face): Boolean {
        val surface = a.surface
        val other = b.surface
        if (surface is BSplineSurface && other is BSplineSurface) {
            return sameNet(surface, other, a.forward != b.forward)
        }
        val point = a.edges.firstOrNull()?.midpoint ?: return false
        val analytic = surface is Plane || surface is Cylinder || surface is Cone || surface is Torus
        return analytic && surface.coincidesWith(other, fit, point) && (a.normalAt(point) dot b.normalAt(point)) > 0.0
    }

    private fun sameLoop(a: Loop, b: Loop): Boolean {
        val n = a.coedges.size
        if (n == 0 || n != b.coedges.size) return false
        val first = b.coedges.indices.singleOrNull { sameEdge(a.coedges.first(), b.coedges[it]) } ?: return false
        return a.coedges.indices.all { i -> sameEdge(a.coedges[i], b.coedges[(i + first) % n]) }
    }

    private fun sameEdge(a: Coedge, b: Coedge): Boolean {
        if (a.edge.isClosed != b.edge.isClosed) return false
        if (a.startVertex.position.distanceTo(b.startVertex.position) > fit.linear) return false
        if (a.endVertex.position.distanceTo(b.endVertex.position) > fit.linear) return false
        val x = a.edge.curve
        val y = b.edge.curve
        return when {
            x is BSplineCurve && y is BSplineCurve -> sameSpline(x.trim(a), y.trim(b), a.forward != b.forward)
            x is BSplineCurve -> follows(x.trim(a), a.forward, b)
            y is BSplineCurve -> follows(y.trim(b), b.forward, a)
            x is Line && y is Line -> x.coincidesWith(y, fit)
            else -> sameArc(a, b)
        }
    }

    private fun BSplineCurve.trim(use: Coedge) = between(use.edge.start, use.edge.end)

    private fun Curve.conic(): Curve? = when (this) {
        is Circle -> this
        is Ellipse -> if (abs(major - minor) <= fit.linear) Circle(frame, major) else this
        else -> null
    }

    private fun sameArc(a: Coedge, b: Coedge): Boolean {
        val x = a.edge.curve.conic() ?: return false
        val y = b.edge.curve.conic() ?: return false
        val first = a.endParameter - a.startParameter
        val second = b.endParameter - b.startParameter
        val along = x.derivative(a.startParameter) dot y.derivative(b.startParameter)
        return x.coincidesWith(y, fit) && abs(abs(first) - abs(second)) <= fit.angular && along * first * second > 0.0
    }

    private fun follows(spline: BSplineCurve, forward: Boolean, use: Coedge): Boolean {
        val line = use.edge.curve as? Line ?: return sweeps(spline, forward, use)
        val direction = if (forward == use.forward) line.direction else -line.direction
        return spline.points.all { ((it - line.origin) cross direction).length <= fit.linear } &&
            spline.points.zipWithNext().all { (a, b) -> ((b - a) dot direction) >= 0.0 }
    }

    private fun sweeps(spline: BSplineCurve, forward: Boolean, use: Coedge): Boolean {
        val conic = use.edge.curve.conic() ?: return false
        if (spline.degree != 2 || spline.weights == null) return false
        val sign = if (forward == use.forward) 1.0 else -1.0
        val knots = spline.knots.distinct().filter { it in spline.from..spline.to }
        val angle = knots.zipWithNext().sumOf { (s, t) ->
            turn(spline.between(s, t), conic, sign) ?: return false
        }
        return abs(angle - (use.edge.end - use.edge.start)) <= fit.angular
    }

    // In homogeneous coordinates the middle pole of a conic span has weight cos(half its turn).
    private fun turn(piece: BSplineCurve, conic: Curve, sign: Double): Double? {
        val weights = piece.weights ?: return null
        if (piece.points.size != piece.degree + 1) return null
        val (a, b, c) = piece.points
        val from = conic.parameter(a)
        val to = conic.parameter(c)
        val angle = (sign * (to - from) + 2 * PI) % (2 * PI)
        val scale = weights[1] / sqrt(weights.first()) / sqrt(weights.last())
        val centre = when (conic) {
            is Circle -> conic.frame.origin
            is Ellipse -> conic.frame.origin
            else -> return null
        }
        val mid = conic.point(from + sign * angle / 2)
        return angle.takeIf {
            abs(scale - cos(angle / 2)) <= fit.angular && (centre + (b - centre) * scale).distanceTo(mid) <= fit.linear &&
                conic.point(from).distanceTo(a) <= fit.linear && conic.point(to).distanceTo(c) <= fit.linear
        }
    }

    private fun sameSpline(a: BSplineCurve, b: BSplineCurve, reverse: Boolean): Boolean {
        if (!basis(a.knots, a.degree, b.knots, b.degree, reverse)) return false
        val scale = weight(a, 0) / weight(b, if (reverse) b.points.lastIndex else 0)
        return a.points.indices.all { i ->
            val j = if (reverse) b.points.lastIndex - i else i
            a.points[i].distanceTo(b.points[j]) <= fit.linear && sameWeight(weight(a, i), weight(b, j) * scale)
        }
    }

    private fun weight(curve: BSplineCurve, i: Int) = curve.weights?.get(i) ?: 1.0

    private fun sameWeight(a: Double, b: Double) = abs(a - b) <= fit.angular * minOf(a, b)

    private fun basis(a: List<Double>, degree: Int, b: List<Double>, otherDegree: Int, reverse: Boolean): Boolean {
        if (degree != otherDegree || a.size != b.size) return false
        val last = a.lastIndex - degree
        val from = if (reverse) b[last] else b[degree]
        val to = if (reverse) b[degree] else b[last]
        return a.indices.all { i ->
            val u = (a[i] - a[degree]) / (a[last] - a[degree])
            val v = (b[if (reverse) b.lastIndex - i else i] - from) / (to - from)
            abs(u - v) <= fit.angular
        }
    }

    // Swapping the two parameters and reversing either one each reverse the patch normal.
    private fun sameNet(a: BSplineSurface, b: BSplineSurface, flipped: Boolean): Boolean {
        val directions = listOf(false, true)
        return directions.any { swap ->
            directions.any { back ->
                val u = Axis(a.knotsU, a.degreeU, back)
                val v = Axis(a.knotsV, a.degreeV, flipped xor swap xor back)
                val first = if (swap) v else u
                val second = if (swap) u else v
                basis(first.knots, first.degree, b.knotsU, b.degreeU, first.reverse) &&
                    basis(second.knots, second.degree, b.knotsV, b.degreeV, second.reverse) &&
                    controls(a, b, first, second, swap)
            }
        }
    }

    private class Axis(val knots: List<Double>, val degree: Int, val reverse: Boolean) {
        fun index(i: Int) = if (reverse) knots.lastIndex - degree - 1 - i else i
    }

    private fun controls(a: BSplineSurface, b: BSplineSurface, u: Axis, v: Axis, swap: Boolean): Boolean {
        fun weight(i: Int, j: Int) = b.weights?.get(i)?.get(j) ?: 1.0
        val scale = (a.weights?.first()?.first() ?: 1.0) / weight(u.index(0), v.index(0))
        return a.net.indices.all { i ->
            a.net[i].indices.all { j ->
                val x = u.index(if (swap) j else i)
                val y = v.index(if (swap) i else j)
                val w = a.weights?.get(i)?.get(j) ?: 1.0
                a.net[i][j].distanceTo(b.net[x][y]) <= fit.linear && sameWeight(w, weight(x, y) * scale)
            }
        }
    }
}
