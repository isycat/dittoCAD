package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.anyFaceHoldingWhere
import dittocad.kernel.topology.spanAlong

internal class SweepCover(private val tool: Body, fit: Tolerance) {
    private val margin = fit.linear * FIT_MARGIN
    var facesRead = 0L
        private set

    // Opposite signs on each pair of parameter sides give every tool point a preimage by Poincaré–Miranda.
    fun holds(sweep: SplineSweep): Boolean {
        val floor = sweep.floor.net
        val roof = sweep.roof.net
        val origin = floor.first().first()
        val u = floor.last().first() - origin
        val v = floor.first().last() - origin
        val normal = sweep.by.normalized()
        val orientation = (u cross v) dot normal
        if (orientation == 0.0) return false
        val out = if (orientation > 0.0) normal else -normal
        return between(normal, floor.maxOf { it.high(normal) }, roof.minOf { it.low(normal) }) &&
            across(v cross out, floor, roof) && along(out cross u, floor, roof)
    }

    private fun across(axis: Vec3, floor: List<List<Vec3>>, roof: List<List<Vec3>>): Boolean {
        if (axis.length == 0.0) return false
        val n = axis.normalized()
        val low = maxOf(floor.first().high(n), roof.first().high(n))
        val high = minOf(floor.last().low(n), roof.last().low(n))
        return between(n, low, high)
    }

    private fun along(axis: Vec3, floor: List<List<Vec3>>, roof: List<List<Vec3>>): Boolean {
        if (axis.length == 0.0) return false
        val n = axis.normalized()
        val low = maxOf(floor.maxOf { it.first() dot n }, roof.maxOf { it.first() dot n })
        val high = minOf(floor.minOf { it.last() dot n }, roof.minOf { it.last() dot n })
        return between(n, low, high)
    }

    private fun List<Vec3>.high(n: Vec3) = maxOf { it dot n }
    private fun List<Vec3>.low(n: Vec3) = minOf { it dot n }

    private fun between(n: Vec3, low: Double, high: Double): Boolean =
        low + margin < high - margin && inside(n, high - margin) && inside(-n, -low - margin)

    private fun inside(axis: Vec3, limit: Double): Boolean =
        !tool.anyFaceHoldingWhere({ it.reachAlong(Vec3.ZERO, axis) >= limit }) { face ->
            facesRead++
            (face.spanAlong(axis)?.endInclusive ?: Double.POSITIVE_INFINITY) >= limit
        }
}
