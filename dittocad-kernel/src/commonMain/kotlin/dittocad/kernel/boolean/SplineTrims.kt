package dittocad.kernel.boolean

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.keepsToOneSideOf
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs

private val Surface.openSpline: Boolean get() = this is BSplineSurface && periodU == null && periodV == null

internal val Face.openSpline: Boolean get() = surface.openSpline

internal val Edge.splineCrossing: Boolean
    get() = (curve as? IntersectionCurve)?.let { it.first.openSpline && it.second.openSpline } == true

// At a two-edge junction the trace fixes the stop. The nearest point of the circle is its orthogonal projection.
internal fun circleStop(ends: List<Pair<Edge, Double>>): Pair<Edge, Double>? {
    if (ends.size != 2) return null
    val (rim, at) = ends.singleOrNull { it.first.curve is Circle } ?: return null
    val (trace, t) = ends.singleOrNull { it.first.splineCrossing } ?: return null
    val circle = rim.curve as Circle
    val point = trace.curve.point(t)
    val nearest = wrapped(circle.parameter(point), at - PI, 2 * PI)
    if (abs(nearest - at) >= (rim.end - rim.start) / 2) return null
    return (rim to nearest).takeIf { circle.point(nearest).distanceTo(point) < circle.point(at).distanceTo(point) }
}

/**
 * Where the rims of spline faces, fitted to a file's precision, are cut to [own] instead of the looser [tolerance]:
 * [edgeFaces] says which faces lie either side of an edge, and [strays] how far a loose edge lies off its own.
 */
internal class SplineRims(
    private val own: Tolerance,
    private val tolerance: Tolerance,
    private val edgeFaces: Map<Edge, List<Face>>,
    private val strays: Map<Edge, Double>,
) {
    private val exactSeams = mutableMapOf<Edge, Boolean>()

    // An edge that strays from its own faces crosses another only as nearly as it was written.
    fun trims(edge: Edge, face: Face): Boolean =
        own.linear < tolerance.linear && face.openSpline && edge !in strays && edgeFaces[edge].orEmpty().any { it.openSpline }

    // A fitted tube can cross the same straight trim twice while staying within file precision between the crossings.
    fun precision(edge: Edge, face: Face): Tolerance {
        val trims = trims(edge, face) || (
            edge.curve is Line && (face.surface as? BSplineSurface)?.periodU != null &&
                edge !in strays && edgeFaces[edge].orEmpty().any { it.surface is Cylinder }
            )
        return if (trims) own else tolerance
    }

    // A clamped surface's seam is its control row, so its crossings cannot slide by a fitted rim's error.
    fun onSeam(edge: Edge, face: Face): Boolean =
        own.linear < tolerance.linear && face.surface is Cylinder && edge.curve is BSplineCurve && exactSeams.getOrPut(edge) {
            val sheet = edgeFaces[edge]?.singleOrNull()?.surface as? BSplineSurface
            sheet?.seam == edge.curve
        }

    // A distant corner cannot end a cut that only touches the wall throughout the trace and the corner's box.
    fun shallowEnd(curve: Curve, face: Face, other: Face, corner: Vec3, ends: (Vertex) -> Boolean): Boolean {
        if (curve !is IntersectionCurve || curve.period != null || own.linear >= tolerance.linear) return false
        val (wall, tube) = if (face.surface is Cylinder) face to other else other to face
        val sheet = tube.surface as? BSplineSurface ?: return false
        val atSeam = wall.surface is Cylinder && sheet.periodU != null && tube.edges.any { edge ->
            (ends(edge.startVertex) || ends(edge.endVertex)) && onSeam(edge, wall)
        }
        val near = if (atSeam) curve.enclosure(0.0, curve.knots.last())?.including(corner) else null
        return near != null && sheet.keepsToOneSideOf(wall.surface, tolerance, tube.rim.past, near)
    }

    /** Whether a spline edge of whichever of the two is flat, the other an open spline, runs between [ends]. */
    fun joins(ends: Pair<Vertex, Vertex>, face: Face, other: Face, boundaryOf: (Face) -> Iterable<Edge>): Boolean {
        val (start, end) = ends
        val cap = when {
            face.surface is Plane && other.openSpline -> face
            other.surface is Plane && face.openSpline -> other
            else -> return false
        }
        return boundaryOf(cap).any {
            it.curve is BSplineCurve && it.endGap <= own.linear && it !in strays &&
                ((it.startVertex === start && it.endVertex === end) || (it.startVertex === end && it.endVertex === start))
        }
    }

    // A wall already bounding the sheet can cut it again only outside the error of their common trim.
    fun followsTrim(curve: Curve, span: ClosedFloatingPointRange<Double>, face: Face, other: Face): Boolean {
        if (curve !is IntersectionCurve || curve.period != null || strays.isEmpty()) return false
        val (sheet, wall) = if (face.openSpline) face to other else other to face
        if (!sheet.openSpline || wall.openSpline) return false
        return sheet.edges.any { seam ->
            val gap = strays[seam] ?: return@any false
            if (gap <= own.linear) return@any false
            val held = edgeFaces[seam].orEmpty().any { it !== sheet && it.surface == wall.surface }
            held && seam.curve is BSplineCurve && curve.follows(seam, span, gap, own.linear)
        }
    }

    // A trace swallowed by a fitted rim on one side cannot separate regions on both sides.
    fun swallowed(face: Face, through: List<Edge>, regions: List<List<Loop>>): Set<Edge> {
        if (own.linear >= tolerance.linear || !face.openSpline) return emptySet()
        val crossed = through.filter { it.splineCrossing }
        if (crossed.isEmpty()) return emptySet()
        val kept = regions.flatten().flatMapTo(mutableSetOf()) { loop -> loop.coedges.map { it.edge } }
        return crossed.toSet() - kept
    }
}

// Each trace chord stands for its entire arc, including the portions beyond the ends of the cut.
internal fun IntersectionCurve.follows(edge: Edge, span: ClosedFloatingPointRange<Double>, gap: Double, precision: Double): Boolean {
    val reach = gap - errorBound
    if (period != null || reach <= 0.0 || span.start >= span.endInclusive) return false
    if (span.start < 0.0 || span.endInclusive > knots.last()) return false
    val first = knots.binarySearch(span.start).let { if (it < 0) -it - 2 else it }
    val last = knots.binarySearch(span.endInclusive).let { if (it < 0) -it - 1 else it }
    return (first until last).all { chordInside(edge, trace.points[it], trace.points[it + 1], reach, precision) }
}

// Distance to the edge grows by at most the distance travelled from the midpoint.
private fun chordInside(edge: Edge, a: Vec3, b: Vec3, reach: Double, precision: Double): Boolean {
    val centre = (a + b) * 0.5
    val distance = edge.distanceTo(centre)
    val radius = maxOf(centre.distanceTo(a), centre.distanceTo(b))
    return when {
        distance + radius <= reach -> true
        distance > reach || radius <= precision || centre == a || centre == b -> false
        else -> chordInside(edge, a, centre, reach, precision) && chordInside(edge, centre, b, reach, precision)
    }
}
