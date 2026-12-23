package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.CylinderTrim
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

private class SectionRound(
    private val along: Vec3,
    val profile: BSplineCurve,
    private val plane: Vec3,
    private val out: Vec3,
    private val radius: Double,
    private val fit: Double,
) {
    class Cut(val at: Double, val foot: Vec3, val flat: Vec3, val roll: Cylinder)

    private val end = profile.to
    private val corner = profile.point(end)
    private val start = profile.knots.last { it < end }
    private val forward = (along cross profile.derivative(end)) dot out

    private fun normal(t: Double): Vec3 {
        val n = (along cross profile.derivative(t)).normalized()
        return if (forward > 0.0) n else -n
    }

    private fun centre(t: Double) = profile.point(t) + normal(t) * radius

    private fun height(t: Double) = ((centre(t) - corner) dot plane) - radius

    // The offset turns parallel to the plane at the same parameter as the quadratic.
    private fun parallel(): Double? {
        val a = profile.derivative(start) dot plane
        val b = profile.derivative(end) dot plane
        if (b >= 0.0) return null
        return if (a <= 0.0) start else start + (end - start) * (a / (a - b))
    }

    private tailrec fun root(low: Double, high: Double): Double {
        val middle = (low + high) / 2
        return when {
            middle == low || middle == high -> if (abs(height(low)) < abs(height(high))) low else high
            height(middle) > 0.0 -> root(middle, high)
            else -> root(low, middle)
        }
    }

    fun cut(): Cut? {
        val limit = parallel() ?: return null
        val turning = (profile.derivative(end) - profile.derivative(start)) dot out
        if (turning > 0.0 || height(limit) <= fit || height(end) >= -fit) return null
        val at = root(limit, end)
        val c = centre(at)
        val flat = c - plane * radius
        val foot = profile.point(at)
        val roll = Cylinder(Frame.fromZ(c, along), radius)
        val meets = abs(height(at)) <= fit && (out dot normal(end)) > 0.0 && (plane dot normal(at)) > 0.0
        return Cut(at, foot, flat, roll).takeIf { meets }
    }
}

private class CutEnd(
    private val vertex: Vertex,
    val cap: Face,
    private val side: Edge,
    private val land: Edge,
    private val trim: CylinderTrim,
    private val fit: Double,
) {
    class End(val cap: Face, val foot: Vertex, val flat: Vertex, val turn: Coedge, val changes: Map<Edge, Coedge>)

    private fun between(curve: Curve, a: Vertex, b: Vertex): Coedge? {
        val x = curve.parameter(a.position)
        val y = curve.parameter(b.position)
        val end = curve.period?.let { wrapped(y, x - it / 2, it) } ?: y
        val error = maxOf(curve.point(x).distanceTo(a.position), curve.point(end).distanceTo(b.position))
        if (error > fit || x == end) return null
        return if (x < end) Coedge(Edge(curve, x, end, a, b), true) else Coedge(Edge(curve, end, x, b, a), false)
    }

    private fun shorter(border: BSplineCurve, at: Double, foot: Vertex): Coedge? {
        val forward = side.endVertex === vertex
        val other = if (forward) side.startVertex else side.endVertex
        val start = border.parameter(other.position)
        if (at <= start || at >= border.to) return null
        val miss = maxOf(border.point(at).distanceTo(foot.position), border.point(start).distanceTo(other.position))
        return if (miss <= fit) Coedge(Edge(border, start, at, other, foot), forward) else null
    }

    fun cut(round: SectionRound, cut: SectionRound.Cut, tolerance: Tolerance): End? {
        if (!trim.reaches(cut.flat) || !trim.reaches(cut.foot)) return null
        val foot = Vertex(trim.point(cut.foot))
        val flat = Vertex(trim.point(cut.flat))
        val curves = intersect(cut.roll, cap.surface, tolerance) as? SurfaceIntersection.Curves ?: return null
        val turn = curves.curves.mapNotNull { between(it, foot, flat) }.singleOrNull() ?: return null
        return changes(round, cut.at, foot, flat)?.let { End(cap, foot, flat, turn, it) }
    }

    private fun changes(round: SectionRound, at: Double, foot: Vertex, flat: Vertex): Map<Edge, Coedge>? {
        val border = trim.trim(round.profile) ?: return null
        val old = shorter(border, at, foot) ?: return null
        val shelf = land.shortenedAt(vertex, flat, fit) ?: return null
        return mapOf(side to old, land to Coedge(shelf, true))
    }
}

// The retained boundary can run farther than half a turn around the cylinder.
internal fun Edge.shortenedAt(endPoint: Vertex, next: Vertex, fit: Double): Edge? {
    val at = parameterOf(next.position)
    if (at <= start || at >= end || curve.point(at).distanceTo(next.position) > fit) return null
    return when (endPoint) {
        startVertex -> Edge(curve, at, end, next, endVertex)
        endVertex -> Edge(curve, start, at, startVertex, next)
        else -> null
    }
}

private class SweptCorner(
    private val body: Body,
    private val edge: Edge,
    private val wall: Face,
    private val flat: Face,
    private val tolerance: Tolerance,
    private val near: (Aabb) -> List<Face>,
) {
    private val eps = tolerance.linear
    private val a = edge.startVertex
    private val b = edge.endVertex
    private val axis = (b.position - a.position).normalized()

    private fun profile(): BSplineCurve? {
        val surface = wall.surface as BSplineSurface
        if (surface.degreeU != 2 || surface.degreeV != 1 || surface.weights != null) return null
        val rows = surface.net
        if (rows.any { row -> row.size != 2 || ((row.first() - row.last()) cross axis).length > eps }) return null
        val points = rows.map { row -> row.first() - axis * ((row.first() - edge.midpoint) dot axis) }
        val knots = surface.knotsU
        return when {
            points.last().distanceTo(edge.midpoint) <= eps -> BSplineCurve(surface.degreeU, knots, points)
            points.first().distanceTo(edge.midpoint) <= eps ->
                BSplineCurve(surface.degreeU, knots.asReversed().map { knots.first() + knots.last() - it }, points.asReversed())
            else -> null
        }
    }

    private fun end(v: Vertex): CutEnd? {
        val pair = body.edgesEnding(v).filter { it !== edge }.takeIf { it.size == 2 } ?: return null
        val side = pair.singleOrNull { it in wall.edges } ?: return null
        val land = pair.singleOrNull { it in flat.edges } ?: return null
        return cap(v, side, land)
    }

    private fun cap(v: Vertex, side: Edge, land: Edge): CutEnd? {
        val face = body.facesOn(side).singleOrNull { it !== wall && it in body.facesOn(land) } ?: return null
        val cylinder = face.surface as? Cylinder ?: return null
        val radial = (v.position - cylinder.frame.origin) dot axis
        val square = abs(cylinder.frame.z dot axis) <= tolerance.angular && abs(radial) > eps
        val trim = CylinderTrim(cylinder, if (radial > 0) axis else -axis, eps)
        return if (square) CutEnd(v, face, side, land, trim, eps) else null
    }

    private fun changed(face: Face, edits: Map<Edge, Coedge>, end: CutEnd.End? = null): Face {
        val loops = face.loops.map { loop ->
            Loop(
                loop.coedges.flatMap { use ->
                    val next = edits[use.edge]?.let { if (use.forward) it else it.reversed() } ?: use
                    when (next.endVertex) {
                        end?.foot -> listOf(next, end.turn)
                        end?.flat -> listOf(next, end.turn.reversed())
                        else -> listOf(next)
                    }
                },
            )
        }
        return face.withLoops(loops)
    }

    private fun patch(x: CutEnd.End, y: CutEnd.End, rails: Pair<Edge, Edge>, roll: Cylinder, name: String): Face {
        val (foot, line) = rails
        val forward = wall.loops.single().coedges.single { it.edge === edge }.forward
        val rim = Loop(listOf(Coedge(foot, false), x.turn, Coedge(line, true), y.turn.reversed()))
        val label = listOf(wall, flat).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        return Face(roll, false, listOf(if (forward) rim else rim.reversed()), FaceName(label))
    }

    fun made(radius: Double, name: String): Body? {
        if (wall.loops.size != 1 || flat.loops.size != 1) return null
        val p = profile() ?: return null
        val normal = flat.normalAt(edge.midpoint)
        if (abs(axis dot normal) > tolerance.angular) return null
        val round = SectionRound(axis, p, normal, wall.normalAt(edge.midpoint), radius, eps)
        return round.cut()?.let { clipped(round, it, name) }
    }

    private fun clipped(round: SectionRound, cut: SectionRound.Cut, name: String): Body? {
        val start = end(a) ?: return null
        val finish = end(b) ?: return null
        if (!coaxial(start.cap, finish.cap)) return null
        return start.cut(round, cut, tolerance)?.let { x ->
            finish.cut(round, cut, tolerance)?.let { y -> stitched(x, y, cut.roll, name) }
        }
    }

    private fun coaxial(first: Face, second: Face): Boolean {
        val from = (first.surface as Cylinder).frame
        val to = (second.surface as Cylinder).frame
        val apart = ((from.origin - to.origin) cross from.z).length
        val branch = ((a.position - from.origin) dot axis) * ((b.position - from.origin) dot axis)
        return apart <= eps && (from.z cross to.z).length <= tolerance.angular && branch > 0.0
    }

    private fun stitched(x: CutEnd.End, y: CutEnd.End, roll: Cylinder, name: String): Body? {
        val foot = segment(x.foot, y.foot)
        val line = segment(x.flat, y.flat)
        val patch = patch(x, y, foot to line, roll, name)
        val edits = x.changes + y.changes
        val local = mapOf(
            wall to listOf(changed(wall, edits + (edge to Coedge(foot, true)))),
            flat to listOf(changed(flat, edits + (edge to Coedge(line, true)))),
            x.cap to listOf(changed(x.cap, edits, x)),
            y.cap to listOf(changed(y.cap, edits, y)),
        )
        if (near(edge.bounds.union(patch.bounds)).any { it !in local }) return null
        val made = carriedBody(body, local, listOf(patch))
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }
}

internal fun sweptCorner(
    body: Body,
    edge: Edge,
    radius: Double,
    name: String,
    tolerance: Tolerance,
    near: (Aabb) -> List<Face> = { body.facesMeeting(it, tolerance.linear) },
): Body? {
    if (edge.curve !is Line) return null
    val faces = body.facesOn(edge)
    val wall = faces.singleOrNull { it.surface is BSplineSurface } ?: return null
    val plane = faces.singleOrNull { it.surface is Plane } ?: return null
    return outcomeOf { SweptCorner(body, edge, wall, plane, tolerance, near).made(radius, name) }.orNull()
}
