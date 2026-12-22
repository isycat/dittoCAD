package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.extendedTo
import kotlin.math.abs

internal class ContinuedRail(val surface: BSplineSurface, val rail: BSplineCurve)

// The border and the adjacent control row lie in the wall, so the continued patch stays tangent to it.
internal fun BSplineSurface.continuedRail(wall: Plane, cap: Plane): ContinuedRail? {
    if (periodU != null || spanU.start >= spanU.endInclusive || clamped() !== this) return null
    val last = net.first().lastIndex
    val border = listOf(listOf(0, 1), listOf(last, last - 1)).singleOrNull { columns ->
        net.all { row -> columns.all { abs(wall.signedDistance(row[it])) <= Tolerance.DEFAULT.linear } }
    } ?: return null
    val index = border.first()
    val columns = net.first().indices.map { i -> BSplineCurve(degreeU, knotsU, net.map { it[i] }, weights?.map { it[i] }) }
    val limit = columns[index].past(cap) ?: return null
    return outcomeOf { columns.map { it.extendedTo(limit) } }.orNull()?.let { extended ->
        val rows = extended.first().points.indices
        val points = rows.map { i -> extended.map { it.points[i] } }
        val scales = weights?.let { rows.map { i -> extended.map { checkNotNull(it.weights)[i] } } }
        val invalid = scales.orEmpty().any { row -> row.any { it <= 0.0 || !it.isFinite() } }
        val tangent = points.all { row -> border.all { abs(wall.signedDistance(row[it])) <= Tolerance.DEFAULT.linear } }
        if (!tangent || invalid || points.any { row -> row.any { !it.isFinite } }) {
            null
        } else {
            ContinuedRail(copy(knotsU = extended.first().knots, net = points, weights = scales), extended[index])
        }
    }
}

private fun BSplineCurve.past(cap: Plane): Double? {
    val first = abs(cap.signedDistance(points.first())) < abs(cap.signedDistance(points.last()))
    val start = if (first) from else to
    val stop = if (first) knots.first { it > from } else knots.last { it < to }
    val piece = between(minOf(start, stop), maxOf(start, stop))
    val heights = piece.points.mapIndexed { i, p -> cap.signedDistance(p) * (piece.weights?.get(i) ?: 1.0) }
    val ordered = if (first) heights else heights.asReversed()
    val reach = tangentBound(ordered) ?: return null
    return (start + (start - stop) * reach).takeIf { it.isFinite() }
}

// All higher terms of the extrapolated height help the tangent reach the plane, so its root bounds the first crossing.
private fun tangentBound(values: List<Double>): Double? {
    val differences = generateSequence(values) { row ->
        row.takeIf { it.size > 1 }?.zipWithNext { a, b -> a - b }
    }.drop(1).map { it.first() }.toList()
    val slope = differences.first() * values.lastIndex
    val height = values.first()
    return (-height / slope).takeIf { height * slope < 0.0 && differences.all { it * height <= 0.0 } }
}
