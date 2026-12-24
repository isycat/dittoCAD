package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TraceNumbers
import dittocad.kernel.geometry.crossPatch
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.math.Vec3
import kotlin.math.abs

internal class OffsetRail(private val fit: Tolerance) {
    fun of(source: BSplineCurve, normal: Vec3, distance: Double): BSplineCurve? {
        if (distance == 0.0) return source
        val axis = normal.length.takeIf { it > 0.0 && it.isFinite() } ?: return null
        if (!supported(source) || !distance.isFinite()) return null
        val up = (if (distance > 0.0) normal else -normal) / axis
        val origin = source.points.first()
        val planar = source.points.all { abs((it - origin) dot up) <= fit.linear }
        return if (planar) Trace(up, abs(distance)).curve(source) else null
    }

    private fun supported(source: BSplineCurve): Boolean {
        val knots = source.knots
        val weights = source.weights
        val polynomial = weights == null || weights.all { it == weights.first() }
        val inner = knots.subList(source.degree + 1, source.points.size)
        val continuous = inner.indices.all { i -> i < source.degree || inner[i] > inner[i - source.degree] }
        val clamped = knots.first() == source.from && knots.last() == source.to
        return polynomial && continuous && clamped
    }

    private inner class Trace(private val up: Vec3, private val radius: Double) {
        private val knots = mutableListOf<Double>()
        private val points = mutableListOf<Vec3>()
        private val cubicDegree = 3

        fun curve(source: BSplineCurve): BSplineCurve? {
            if (!append(source)) return null
            return BSplineCurve(cubicDegree, listOf(source.from) + knots + List(cubicDegree + 1) { source.to }, points)
        }

        private fun append(span: BSplineCurve): Boolean {
            val controls = span.points
            if (controls.size > span.degree + 1) return divide(span, span.knots[span.knots.size / 2])
            val velocity = controls.zipWithNext { a, b -> (b - a) * span.degree.toDouble() }
            val across = velocity.map { up cross it }
            val cubic = cubic(controls, velocity, across) ?: return false
            return if (within(controls, cubic, across)) {
                record(span, cubic)
                true
            } else {
                divide(span, span.from + (span.to - span.from) / 2)
            }
        }

        private fun record(span: BSplineCurve, cubic: List<Vec3>) {
            if (points.isEmpty()) points += cubic.first()
            points += cubic.drop(1)
            knots += List(cubic.lastIndex) { span.from }
        }

        private fun cubic(controls: List<Vec3>, velocity: List<Vec3>, across: List<Vec3>): List<Vec3>? {
            val start = end(controls.first(), velocity.first(), across) ?: return null
            val finish = end(controls.last(), -velocity.last(), across.asReversed()) ?: return null
            val first = points.lastOrNull() ?: start.first
            return if (first.distanceTo(start.first) <= fit.linear) listOf(first, start.second, finish.second, finish.first) else null
        }

        private fun divide(span: BSplineCurve, at: Double): Boolean {
            if (at <= span.from || at >= span.to) return false
            val (left, right) = span.splitAt(at)
            return append(left) && append(right)
        }

        private fun end(point: Vec3, velocity: Vec3, across: List<Vec3>): Pair<Vec3, Vec3>? {
            val length = across.first().length
            if (length == 0.0) return null
            val normal = across.first() / length
            val turn = (across.lastIndex.toDouble() * radius) / length
            val change = (across.getOrNull(1) ?: across.first()) - across.first()
            val rate = velocity + (change - normal * (change dot normal)) * turn
            val offset = point + normal * radius
            val reach = rate / cubicDegree.toDouble()
            return offset to offset + reach
        }

        private fun within(source: List<Vec3>, cubic: List<Vec3>, across: List<Vec3>): Boolean {
            val degree = maxOf(source.lastIndex, cubic.lastIndex)
            val a = patch(source).elevated(degree, 0)
            val b = patch(cubic).elevated(degree, 0)
            val shift = BernsteinPatch(degree, 0, a.parts, DoubleArray(a.c.size) { b.c[it] - a.c[it] })
            val side = patch(across)
            val along = shift.dot(side).least()
            if (along <= 0.0) return false
            val radial = shift.dot(shift).c.maxOf { abs(it - radius * radius) } / radius
            // With a positive dot product the distance between unit directions is at most the tangent of their angle.
            val turn = shift.crossPatch(side).most() / along
            return radial + radius * turn <= fit.linear
        }
    }

    private fun patch(values: List<Vec3>): BernsteinPatch {
        val coordinates = values.flatMap { listOf(it.x, it.y, it.z) }.toDoubleArray()
        return BernsteinPatch(values.lastIndex, 0, TraceNumbers.AXES, coordinates)
    }
}
