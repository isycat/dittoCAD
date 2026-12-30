package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.signedArea
import dittocad.kernel.topology.windings
import kotlin.math.abs

/** Where two lines in one plane cross, in closed form. */
internal fun meet(a: Line, b: Line, tolerance: Tolerance): Vec3 {
    val normal = a.direction cross b.direction
    val squared = normal dot normal
    if (squared <= tolerance.angular * tolerance.angular) {
        fail(FailureKind.INVALID_INPUT, "two edges at a corner run in one line, so the blend has no corner point there", listOf(a.origin))
    }
    return a.point((((b.origin - a.origin) cross b.direction) dot normal) / squared)
}

/** Where a line crosses a plane, in closed form. */
internal fun crossing(line: Line, plane: Plane, tolerance: Tolerance): Vec3 {
    val rate = line.direction dot plane.frame.z
    if (abs(rate) <= tolerance.angular) {
        fail(FailureKind.INVALID_INPUT, "a blend's contact line runs parallel to the plane it must end on", listOf(line.origin))
    }
    return line.point(-plane.signedDistance(line.origin) / rate)
}

/** The point three planes share, by Cramer's rule. */
internal fun meet(a: Plane, b: Plane, c: Plane): Vec3 {
    val na = a.frame.z
    val nb = b.frame.z
    val nc = c.frame.z
    val denominator = na dot (nb cross nc)
    return ((nb cross nc) * (na dot a.frame.origin) + (nc cross na) * (nb dot b.frame.origin) + (na cross nb) * (nc dot c.frame.origin)) /
        denominator
}

/** The one curve where [surface] crosses [plane]. */
internal fun section(surface: Surface, plane: Plane, tolerance: Tolerance): Curve {
    val meeting = intersect(surface, plane, tolerance)
    return (meeting as? SurfaceIntersection.Curves)?.curves?.singleOrNull() ?: fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend surface does not cross a plane at its corner in one curve",
        listOf(plane.frame.origin),
    )
}

/**
 * The edge along [curve] between two of its points; on a closed curve, the arc whose middle lies nearer the corner [near].
 * A branch that leaves a touching point and comes back to it is closed too, though its parameter does not wrap: a point
 * at the touching point is at both its ends, and the edge runs from the end that keeps its middle nearer the corner.
 * A ball's contact, where its [centre] beside the edge's middle is given, is measured by the centre's path, whose
 * parameter it shares, against that centre: on a closed path round two crossed rounds, the contact on a round bent
 * much more sharply than the ball swings round it, and the long way round may pass nearer the corner than the short.
 * A contact with no such path is measured from its point beside that centre: it lies a setback off the edge's middle.
 */
internal fun along(curve: Curve, from: Vertex, to: Vertex, near: Vec3, centre: Vec3? = null): Edge {
    val a = curve.parameter(from.position)
    val b = curve.parameter(to.position)
    val path = centre?.let { (curve as? ContactCurve)?.spine }
    val beside = centre?.takeIf { path == null }?.let { curve.point(curve.parameter(it)) } ?: near
    val farFrom = { start: Double, end: Double ->
        path?.point((start + end) / 2)?.distanceTo(checkNotNull(centre)) ?: curve.point((start + end) / 2).distanceTo(beside)
    }
    val period = curve.period ?: return loopEnds(curve, from, to)?.let { (ends, fromThere) ->
        val (start, end) = ends.map { at -> if (fromThere) at to b else a to at }.minBy { (start, end) -> farFrom(start, end) }
        if (start < end) Edge(curve, start, end, from, to) else Edge(curve, end, start, to, from)
    } ?: if (a < b) Edge(curve, a, b, from, to) else Edge(curve, b, a, to, from)
    val ahead = a + wrapped(b - a, 0.0, period)
    val back = b + wrapped(a - b, 0.0, period)
    val aheadIsNear = farFrom(a, ahead) <= farFrom(b, back)
    return if (aheadIsNear) Edge(curve, a, ahead, from, to) else Edge(curve, b, back, to, from)
}

/**
 * Both ends of [curve]'s parameter, and whether [from] rather than [to] lies there, where the curve is a branch that
 * comes back to the touching point it left, or a ball's contact along one, and one of the two lies at that point; null
 * otherwise. A ball rolled between faces that touch at its edge's end has its centre on such a branch of their offsets.
 */
private fun loopEnds(curve: Curve, from: Vertex, to: Vertex): Pair<List<Double>, Boolean>? {
    val branch = curve as? TouchingBranch ?: (curve as? ContactCurve)?.spine as? TouchingBranch ?: return null
    val node = curve.point(0.0)
    val closes = node.distanceTo(curve.point(branch.span)) <= Tolerance.DEFAULT.linear
    val there = listOf(from, to).map { it.position.distanceTo(node) <= Tolerance.DEFAULT.linear }
    return (listOf(0.0, branch.span) to there.first()).takeIf { closes && there.count { it } == 1 }
}

/** The straight edge from one vertex to another. */
internal fun segment(from: Vertex, to: Vertex): Edge {
    val length = from.position.distanceTo(to.position)
    return Edge(Line(from.position, (to.position - from.position) / length), 0.0, length, from, to)
}

/** [edges] taken in turn from [start], each joined at the vertex the one before it ends at. */
internal fun walk(start: Vertex, edges: List<Edge>): List<Coedge> {
    val count = edges.size
    val byVertex = LinkedHashMap<Vertex, ArrayList<Int>>(count * 2)
    for (i in 0 until count) {
        val edge = edges[i]
        byVertex.getOrPut(edge.startVertex) { ArrayList(2) }.add(i)
        if (edge.endVertex !== edge.startVertex) byVertex.getOrPut(edge.endVertex) { ArrayList(2) }.add(i)
    }
    val used = BooleanArray(count)
    val walked = ArrayList<Coedge>(count)
    var at = start
    repeat(count) {
        val nextIdx = firstUnused(byVertex[at], used)
        if (nextIdx < 0) fail(FailureKind.INVALID_RESULT, "a blend's boundary does not close", listOf(at.position))
        used[nextIdx] = true
        val next = edges[nextIdx]
        val forward = next.startVertex === at
        walked.add(Coedge(next, forward))
        at = if (forward) next.endVertex else next.startVertex
    }
    return walked
}

private fun firstUnused(candidates: List<Int>?, used: BooleanArray): Int {
    if (candidates == null) return -1
    for (k in candidates.indices) {
        val idx = candidates[k]
        if (!used[idx]) return idx
    }
    return -1
}

/** [edges] closed into a loop with the face's interior on its left about its outward normal. */
internal fun closedLoop(edges: List<Edge>, surface: Surface, forward: Boolean): Loop {
    val coedges = walk(edges.first().startVertex, edges)
    if (coedges.last().endVertex !== coedges.first().startVertex) {
        fail(FailureKind.INVALID_RESULT, "a blend face's boundary does not close", listOf(coedges.last().endVertex.position))
    }
    val loop = Loop(coedges)

    // A loop through a point the surface closes to, as a cone's apex, runs along the closing the way that keeps the
    // face on its left: drawn the wrong way round it winds round the surface instead of closing on itself.
    fun fits(way: Loop): Boolean {
        val poly = way.parameterPolyline(surface, forward)
        return (poly.signedArea() > 0.0) == forward && poly.windings(surface.periodU) == 0
    }
    if (fits(loop)) return loop
    val reversed = loop.reversed()
    if (fits(reversed)) return reversed
    return if ((loop.parameterPolyline(surface).signedArea() > 0.0) == forward) loop else reversed
}

internal fun lineOf(edge: Edge): Line = edge.curve as Line

internal fun planeOf(face: Face): Plane = face.surface as Plane
