package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.math.Vec3
import kotlin.math.abs

// One side of a circular seam may be trimmed in the control net itself.
internal fun BSplineSurface.continuedAlong(other: BSplineSurface, contact: Vec3, fit: Tolerance): BSplineSurface? {
    if (!shorterThan(other)) return null
    val across = other.borders().singleOrNull { it.reaches(contact, fit) } ?: return null
    return if (borders().any { it.reaches(contact, fit) }) null else continuedTo(across)
}

private fun BSplineSurface.shorterThan(other: BSplineSurface): Boolean {
    val inside = spanV.start in other.spanV && spanV.endInclusive in other.spanV && spanV != other.spanV
    val compatible = degreeV == other.degreeV && singleSpan() && other.singleSpan()
    return inside && compatible
}

private fun BSplineSurface.borders() = listOf(row(0), row(net.lastIndex))

private fun BSplineCurve.reaches(contact: Vec3, fit: Tolerance) = point(parameter(contact)).distanceTo(contact) <= fit.linear

private fun BSplineSurface.continuedTo(across: BSplineCurve): BSplineSurface? {
    val rows = outcomeOf { net.indices.map { row(it).extendedTo(across.from).extendedTo(across.to) } }.orNull() ?: return null
    val invalid = rows.any { curve -> curve.points.any { !it.isFinite } || curve.weights.orEmpty().any { !it.isFinite() } }
    if (invalid || listOf(rows.first(), rows.last()).none { it.matches(across) }) return null
    return copy(knotsV = rows.first().knots, net = rows.map { it.points }, weights = weights?.let { rows.map { checkNotNull(it.weights) } })
}

private fun BSplineSurface.singleSpan() = net.first().size == degreeV + 1 && periodV == null && clamped() === this

private fun BSplineSurface.row(index: Int) = BSplineCurve(degreeV, knotsV, net[index], weights?.get(index))

// The same rational Bézier in either direction, up to a common weight factor.
private fun BSplineCurve.matches(other: BSplineCurve): Boolean = listOf(false, true).any { reverse ->
    val indices = if (reverse) points.indices.reversed() else points.indices
    val a = weights
    val b = other.weights
    points.indices.zip(indices).all { (i, j) ->
        val own = if (a == null) 1.0 else a[i] / a.first()
        val theirs = if (b == null) 1.0 else b[j] / b[indices.first]
        points[i].distanceTo(other.points[j]) <= Tolerance.DEFAULT.linear && abs(own - theirs) <= Tolerance.DEFAULT.angular
    }
}
