package dittocad.kernel.construct

import dittocad.kernel.construct.OffsetMove.Companion.FITTED
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Offset
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Piecing
import dittocad.kernel.geometry.RailCheck
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.spans
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The walls between a spline face and [landing], checked at the [tolerance] its solid keeps to. Their new edges are fitted
 * [FITTED] times as closely as that, no closer than [made] asks: each piece of a closer fit is measured and checked again
 * by every edit after.
 */
internal class SplineSheets(
    private val landing: OffsetSurface,
    private val tolerance: Tolerance,
    private val made: Tolerance = tolerance,
) {
    private val advance = landing.distance
    private val base = landing.base
    private val fitted = maxOf(tolerance.linear * FITTED, minOf(made.linear, tolerance.linear))
    private val check by lazy { RailCheck(landing, tolerance.linear) }

    fun regular(): Boolean {
        val hull = base.hull
        val reach = hull.size.length / 2 + tolerance.linear
        if (base.bends.fits(hull.center, reach) { abs(advance) * it < 1.0 }) return true
        val split = Piecing(base.edgeFit, 1.0 / hull.size.length)
        val offset = Offset(split, advance)
        return base.spans.all { clear(split.root(it), offset) }
    }

    // Every stretch 1 - s*k must stay positive along the normal from s = 0 to s = advance.
    private fun clear(piece: dittocad.kernel.geometry.Piece, offset: Offset): Boolean {
        val bounds = piece.curvatures
        return when {
            bounds != null && advance * (if (advance > 0) bounds.highest else bounds.lowest) < 1.0 -> true
            piece.fixed || piece.size <= base.edgeFit || offset.settled(piece) -> false
            piece.seen?.any { advance * it >= 1.0 } == true -> false
            else -> piece.halves().all { clear(it, offset) }
        }
    }

    fun strip(edge: Edge, a: Vertex, b: Vertex): Pair<Edge, BSplineSurface>? {
        val curve = edge.curve
        if (curve !is Circle && curve !is BSplineCurve) return null
        val breaks = (curve as? BSplineCurve)?.knots.orEmpty()
        val sheet = Ruled(curve, ContactCurve(curve, landing), edge.start..edge.end)
            .asSpline(edge.start, edge.end, fitted, breaks)
        if (!regular(sheet) || !check.fits(curve, sheet)) return null
        val rim = BSplineCurve(sheet.degreeU, sheet.knotsU, sheet.net.map { it.last() })
        val top = Edge(rim, edge.start, edge.end, a, b)
        val expected = edge.midpoint + base.normal(base.parameters(edge.midpoint)) * advance
        return (top to sheet).takeIf { top.endGap <= tolerance.linear && top.midpoint.distanceTo(expected) <= tolerance.linear }
    }

    private fun regular(sheet: BSplineSurface): Boolean {
        val degree = sheet.degreeU
        val knots = sheet.knotsU
        var distinct = 0
        for (i in knots.indices) {
            if (i == 0 || knots[i] != knots[i - 1]) distinct++
        }
        val spans = distinct - 1
        if (sheet.weights != null || sheet.net.size != spans * degree + 1) return false
        return (0 until spans).all { i ->
            val rows = sheet.net.subList(i * degree, (i + 1) * degree + 1)
            regular(rows.map { it.first() }, rows.map { it.last() })
        }
    }

    // All rulings and all tangents are convex combinations of these vectors, up to a positive scale.
    private fun regular(start: List<Vec3>, end: List<Vec3>): Boolean {
        val displacements = List(start.size) { i -> end[i] - start[i] }
        val startDiffs = differences(start)
        val endDiffs = differences(end)
        val axis = ((start.last() - start.first()) + (end.last() - end.first())) cross (displacements.first() + displacements.last())
        val turns = boundedTurn(start, startDiffs) && boundedTurn(end, endDiffs)
        return turns && allCrossPositive(startDiffs, displacements, axis) && allCrossPositive(endDiffs, displacements, axis)
    }

    private fun allCrossPositive(tangents: List<Vec3>, displacements: List<Vec3>, axis: Vec3): Boolean =
        tangents.all { t -> displacements.all { d -> ((t cross d) dot axis) > 0.0 } }

    private fun differences(points: List<Vec3>): List<Vec3> = List(points.size - 1) { i -> points[i + 1] - points[i] }

    // The variation of the derivative divided by its least speed bounds total tangent turn.
    private fun boundedTurn(points: List<Vec3>, rates: List<Vec3>): Boolean {
        val chord = points.last() - points.first()
        if (chord.length == 0.0) return false
        val axis = chord.normalized()
        var slowest = Double.POSITIVE_INFINITY
        var variation = 0.0
        for (i in rates.indices) {
            val speed = rates[i] dot axis
            if (speed < slowest) slowest = speed
            if (i > 0) variation += (rates[i] - rates[i - 1]).length
        }
        return slowest > 0.0 && (variation / slowest).isFinite()
    }
}
