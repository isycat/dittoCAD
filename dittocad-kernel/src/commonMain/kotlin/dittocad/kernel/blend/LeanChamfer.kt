package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.localUses
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

/** On differently leaning walls the two chamfer feet are at different levels along the rounded upright. */
internal class LeanChamfer(
    private val body: Body,
    private val picked: List<Edge>,
    private val section: Section.Flat,
    private val name: String,
    private val tolerance: Tolerance,
) {
    private val straight = picked.filter { it.curve is Line }
    private val arcs = picked - straight.toSet()

    fun made(): Body? {
        val top = picked.map { edge -> body.facesOn(edge).filter { it.surface is Plane } }
            .reduce { one, other -> one.filter(other::contains) }.singleOrNull() ?: return null
        val sweeps = straight.mapNotNull(::sweep)
        if (sweeps.size != straight.size) return null
        return assembled(top, sweeps)
    }

    private fun assembled(top: Face, sweeps: List<Sweep>): Body? {
        val sides = sweeps.flatMap { listOf(it.edge.startVertex to it, it.edge.endVertex to it) }.toMap()
        if (sides.size != straight.size * 2 || sides.size != arcs.size * 2) return null
        val patches = arcs.mapNotNull { patch(it, sides, top) }
        val ends = patches.flatMap { listOf(it.from, it.to) }.associateBy { it.rail.vertex }
        if (patches.size != arcs.size || ends.keys != sides.keys) return null
        val lines = sweeps.mapNotNull { span(it, ends) }
        return if (lines.size == sweeps.size) changed(top, lines + patches.map { it.span }, ends.values.map { it.rail }) else null
    }

    private fun sweep(edge: Edge): Sweep? {
        val uses = body.localUses(edge)
        if (uses.any { it.first.surface !is Plane }) return null
        return Sweep(edge, uses.single { it.second.forward }.first, uses.single { !it.second.forward }.first, section, tolerance)
    }

    private fun span(line: Sweep, ends: Map<Vertex, End>): Span? {
        val from = ends.getValue(line.edge.startVertex)
        val to = ends.getValue(line.edge.endVertex)
        val length = (to.high.position - from.high.position) dot line.direction
        val base = (to.rail.foot.position - from.rail.foot.position) dot line.direction
        if (minOf(length, base) <= tolerance.linear) return null
        val low = segment(from.rail.foot, to.rail.foot)
        val high = segment(from.high, to.high)
        val loop = closedLoop(listOf(low, high) + from.edges + to.edges, line.surface, line.surfaceForward)
        return Span(line.edge, low, high, line.surface, line.surfaceForward, loop)
    }

    private fun patch(edge: Edge, sides: Map<Vertex, Sweep>, top: Face): Patch? {
        val wall = body.facesOn(edge).singleOrNull { it !== top } ?: return null
        val round = wall.surface as? Cylinder ?: return null
        if (wall.forward != sides[edge.startVertex]?.convex || wall.forward != sides[edge.endVertex]?.convex) return null
        val a = rail(edge, edge.startVertex, sides, wall, top) ?: return null
        val b = rail(edge, edge.endVertex, sides, wall, top) ?: return null
        val cross = a.cut.frame.z cross b.cut.frame.z
        if (cross.length <= tolerance.angular) return null
        return LeanCorner(edge, round, a, b, cross.normalized()).patch(planeOf(top))
    }

    private fun rail(edge: Edge, vertex: Vertex, sides: Map<Vertex, Sweep>, wall: Face, top: Face): Rail? {
        val sweep = sides[vertex]?.takeIf { runOnAt(edge, it.edge, vertex) } ?: return null
        val side = sweep.other(top)
        val old = body.edgesEnding(vertex).singleOrNull { wall in body.facesOn(it) && side in body.facesOn(it) } ?: return null
        val plane = sweep.surface as Plane
        val line = (old.curve as? Line)?.takeIf { abs(it.direction dot plane.frame.z) > tolerance.angular } ?: return null
        val foot = Vertex(crossingNear(line, plane, vertex.position, section.size, tolerance))
        val at = line.parameter(foot.position)
        return Rail(vertex, old, plane, foot, sweep.contact(top)).takeIf {
            at > old.start + tolerance.linear && at < old.end - tolerance.linear
        }
    }

    private fun changed(top: Face, spans: List<Span>, rails: List<Rail>): Body? {
        val upper = spans.associate { it.edge to it.high }
        val lower = spans.associate { it.edge to it.low } + rails.associate { it.old to shortened(it.old, it.vertex, it.foot) }
        val changed = lower.keys.flatMap(body::facesOn).distinct().associateWith { face ->
            val loops = face.loops.map { loop ->
                val kept = loop.coedges.mapNotNull { use ->
                    if (face === top && use.edge in upper) {
                        upper[use.edge]?.let { Coedge(it, use.forward) }
                    } else {
                        lower[use.edge]?.let { Coedge(it, use.forward) } ?: use
                    }
                }
                Loop(kept)
            }
            listOf(face.withLoops(loops))
        }
        val called = names(top, spans)
        val appended = spans.map { Face(it.surface, it.forward, listOf(it.loop), called.getValue(it.edge)) }
        val result = carriedBody(body, changed, appended)
        return result.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
    }

    private fun names(top: Face, spans: List<Span>): Map<Edge, FaceName> {
        val swept = spans.associate { span ->
            val names = body.facesOn(span.edge).map { it.name.value }.sorted()
            span.edge to FaceName(names.joinToString("|", "$name[", "]"))
        }
        if (section.corner != BlendCorner.EVEN) return swept
        val at = straight.flatMap { edge ->
            listOf(edge.startVertex to swept.getValue(edge), edge.endVertex to swept.getValue(edge))
        }.toMap()
        return swept + arcs.associateWith { arc ->
            val owner = body.facesOn(arc).single { it !== top }.name.value.substringBefore('[')
            val faces = listOf(at.getValue(arc.startVertex), at.getValue(arc.endVertex))
            FaceName(faces.sorted().joinToString("|", "$owner[", "]"))
        }
    }

    private class Rail(val vertex: Vertex, val old: Edge, val cut: Plane, val foot: Vertex, val onTop: Line)

    private class End(val rail: Rail, val high: Vertex, val edges: List<Edge>)

    private class Span(val edge: Edge, val low: Edge, val high: Edge?, val surface: Surface, val forward: Boolean, val loop: Loop)

    private class Patch(val span: Span, val from: End, val to: End)

    private inner class LeanCorner(val arc: Edge, val stem: Cylinder, val a: Rail, val b: Rail, val seam: Vec3) {
        private val axis = stem.frame.z
        private val start = stem.frame.origin

        fun patch(plane: Plane): Patch? {
            if (abs(seam dot plane.frame.z) <= tolerance.angular) return null
            val course = course() ?: return null
            val low = Edge(course.curve(), 0.0, 1.0, a.foot, b.foot)
            return if (section.corner == BlendCorner.EVEN) {
                val high = course.projected { p -> p - seam * (plane.signedDistance(p) / (seam dot plane.frame.z)) }
                carried(course, low, high)
            } else {
                cone(course, low, plane)
            }
        }

        /** The seam comes nearest the axis at the tip. Inside the cylinder each ray meets the wall only once. */
        private fun cone(course: Row, low: Edge, plane: Plane): Patch? {
            val top = Vertex(meet(a.onTop, b.onTop, tolerance))
            val sideways = seam - axis * (axis dot seam)
            if (sideways.length <= tolerance.angular) return null
            val along = ((start - top.position) dot sideways) / (sideways dot sideways)
            val tip = if (abs(along) <= tolerance.linear) top else Vertex(top.position + seam * along)
            if (stem.frame.offAxis(tip.position) >= stem.radius - tolerance.linear) return null
            val height = plane.signedDistance(tip.position)
            return if (height * plane.signedDistance(a.foot.position) < 0.0 && tip !== top) {
                course.seenFrom(tip.position, plane)?.let { carried(course, low, it) }
            } else {
                val unequal = abs((a.foot.position - b.foot.position) dot axis) > tolerance.linear
                if (unequal) pointed(course, low, tip, top) else null
            }
        }

        private fun pointed(course: Row, low: Edge, tip: Vertex, top: Vertex): Patch {
            val along = if (tip === top) null else segment(tip, top)
            val from = segment(a.foot, tip)
            val to = segment(b.foot, tip)
            val surface = course.join(course.projected { tip.position })
            val span = span(surface, low, null, listOf(from, to))
            return Patch(span, End(a, top, listOfNotNull(from, along)), End(b, top, listOfNotNull(to, along)))
        }

        private fun carried(course: Row, low: Edge, upper: Row): Patch {
            val one = Vertex(upper.points.first())
            val other = Vertex(upper.points.last())
            val high = Edge(upper.curve(), 0.0, 1.0, one, other)
            val from = segment(a.foot, one)
            val to = segment(b.foot, other)
            val span = span(course.join(upper), low, high, listOf(from, high, to))
            return Patch(span, End(a, one, listOf(from)), End(b, other, listOf(to)))
        }

        private fun span(surface: BSplineSurface, low: Edge, high: Edge?, ends: List<Edge>): Span {
            val forward = body.localUses(arc).single { it.first.surface is Plane }.second.forward
            return Span(arc, low, high, surface, forward, closedLoop(listOf(low) + ends, surface, forward))
        }

        /** Raise the circle to degree three. Its two inner controls move along the upright onto the two cut planes. */
        private fun course(): Row? {
            val p = a.foot.position
            val q = b.foot.position
            val radial = { v: Vec3 -> (v - start).let { it - axis * (it dot axis) } }
            val u = radial(p)
            val v = radial(q)
            val d = 1.0 + ((u dot v) / (stem.radius * stem.radius))
            if (d <= 0.0) return null
            val tangent = start + (u + v) / d
            val twice = sqrt(2.0 * d)
            val weight = (1.0 + twice) / 3.0
            val raised = { r: Rail ->
                val at = (r.foot.position + tangent * twice) / (1.0 + twice)
                at - axis * (r.cut.signedDistance(at) / (axis dot r.cut.frame.z))
            }
            return Row(listOf(p, raised(a), raised(b), q), listOf(1.0, weight, weight, 1.0))
        }
    }

    private class Row(val points: List<Vec3>, val weights: List<Double>) {
        private val knots = List(points.size) { 0.0 } + List(points.size) { 1.0 }

        fun curve() = BSplineCurve(points.lastIndex, knots, points, weights)

        fun projected(by: (Vec3) -> Vec3) = Row(points.map(by), weights)

        fun seenFrom(tip: Vec3, plane: Plane): Row? {
            val at = plane.signedDistance(tip)
            val depths = points.map { (at - plane.signedDistance(it)) / at }
            if (depths.any { it <= 1.0 }) return null
            val projected = points.zip(depths) { p, d -> tip + (p - tip) / d }
            return Row(projected, weights.zip(depths) { w, d -> w * d })
        }

        fun join(other: Row) = BSplineSurface(
            points.lastIndex,
            1,
            knots,
            listOf(0.0, 0.0, 1.0, 1.0),
            points.zip(other.points) { p, q -> listOf(p, q) },
            weights.zip(other.weights) { w, d -> listOf(w, d) },
        )
    }
}
