package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.tracedThrough
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// A round between two planes ends in the inner sections of the rings at its ends.
internal class BetweenRings(
    private val body: Body,
    private val fit: Tolerance,
    private val adjacent: (Edge) -> List<Face> = body::facesOn,
) {
    private val triangleSides = 3
    private val pole = PI + PI / 2

    fun removed(strip: Set<Face>): Body? {
        val gone = strip.flatMapTo(LinkedHashSet()) { it.edges }
        val sides = gone.flatMapTo(LinkedHashSet(), adjacent) - strip
        val planes = sides.filter { it.surface is Plane }
        val rings = sides.filter { it.surface is Torus }
        if (planes.size != 2 || rings.size != 2 || sides.size != planes.size + rings.size) return null
        val tips = gone.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        val ends = rings.map { ring -> End(ring, tips, strip).join(planes) ?: return null }
        return straight(ends.first().foot, ends.last().foot)?.let { edge ->
            val middle = Join(edge, planes.first(), planes.last())
            val removed = strip - ends.mapNotNull { it.kept }.toSet()
            val old = gone - ends.mapNotNull { it.rail }.toSet() + ends.flatMap { it.old }
            rebuild(removed, old, ends.flatMap { it.added } + middle)
        }
    }

    private class Join(val edge: Edge, val a: Face, val b: Face)

    private class Joined(val foot: Vertex, val old: List<Edge>, val added: List<Join>, val rail: Edge? = null, val kept: Face? = null)

    private inner class End(private val ring: Face, private val tips: Set<Vertex>, private val strip: Set<Face>) {
        private val torus = ring.surface as Torus
        private val centre = torus.frame.origin
        private val axis = torus.frame.z

        fun join(planes: List<Face>): Joined? {
            val cap = planes.singleOrNull { (axis cross (it.surface as Plane).frame.z).length <= fit.angular } ?: return null
            val side = planes.single { it !== cap }
            val arc = ring.edges.singleOrNull { it in cap.edges && it.curve is Circle && touches(it) } ?: return null
            return ends(arc).singleOrNull { it in tips }?.let { near -> finish(cap, side, arc, near) }
        }

        private fun finish(cap: Face, side: Face, arc: Edge, near: Vertex): Joined? {
            val curve = section(cap.surface as Plane, side.surface as Plane, near.position) ?: return null
            return clipped(cap, side, near, curve.point(PI)) ?: across(cap, side, arc, near, curve)
        }

        // A triangular end blend crosses the cap. The part beyond the cut still belongs to the ring.
        private fun clipped(cap: Face, side: Face, near: Vertex, node: Vec3): Joined? {
            val rail = ring.edges.singleOrNull { near in ends(it) && ends(it).any { v -> v.position.distanceTo(node) <= fit.linear } }
                ?: return null
            val patch = adjacent(rail).singleOrNull { it in strip && it.surface is BSplineSurface } ?: return null
            val edge = patch.edges.singleOrNull { it in side.edges } ?: return null
            val tip = ends(rail).single { it !== near }
            if (patch.edges.size != triangleSides || tip !in ends(edge)) return null
            return trimmed(edge, tip, cap)?.let { cut ->
                val foot = if (cut.startVertex === tip) cut.endVertex else cut.startVertex
                crossing(patch, cap, foot, near)?.let { seam ->
                    Joined(foot, emptyList(), listOf(Join(cut, patch, side), Join(seam, patch, cap)), rail, patch)
                }
            }
        }

        private fun trimmed(edge: Edge, tip: Vertex, cap: Face): Edge? {
            val roots = curveSurfaceContact(edge.curve, edge.start, edge.end, cap.surface, fit)
            val t = roots.parameters.singleOrNull { it > edge.start && it < edge.end } ?: return null
            val foot = Vertex(edge.curve.point(t))
            return if (edge.startVertex === tip) Edge(edge.curve, edge.start, t, tip, foot) else Edge(edge.curve, t, edge.end, foot, tip)
        }

        private fun crossing(patch: Face, cap: Face, a: Vertex, b: Vertex): Edge? {
            val points = listOf(a.position, b.position)
            val line = tracedThrough(patch.surface, cap.surface, fit, patch.bounds, a.position, points) ?: return null
            val s = line.parameter(a.position)
            val t = line.parameter(b.position)
            if (line.point(s).distanceTo(a.position) > fit.linear || line.point(t).distanceTo(b.position) > fit.linear) return null
            return if (s < t) Edge(line, s, t, a, b) else Edge(line, t, s, b, a)
        }

        private fun across(cap: Face, side: Face, arc: Edge, near: Vertex, curve: TorusSection): Joined? {
            val foot = Vertex(curve.point(pole))
            val through = changed(arc, near, foot) ?: return null
            return contact(curve, side, foot)?.let { root ->
                Joined(foot, root.old + arc, listOf(Join(root.seam, ring, side), Join(through, ring, cap)))
            }
        }

        // The cap touches the ring at the tube's pole and the other plane at its inner equator.
        private fun section(cap: Plane, side: Plane, near: Vec3): TorusSection? {
            val height = cap.signedDistance(centre)
            val offset = side.signedDistance(centre)
            val up = if (height > 0) cap.frame.z else -cap.frame.z
            val toward = if (offset > 0) -side.frame.z else side.frame.z
            val orthogonal = abs(up dot toward) <= fit.angular
            val onCap = abs(abs(height) - torus.minor) <= fit.linear
            val atWall = abs(torus.major - torus.minor - abs(offset)) <= fit.linear
            if (!orthogonal || !onCap || !atWall) return null
            val out = (up cross toward).normalized()
            val along = if ((near - centre) dot out > 0) out else -out
            return TorusSection(centre, up, toward, along, torus.major, torus.minor)
        }

        private fun touches(edge: Edge) = edge.startVertex in tips || edge.endVertex in tips

        private fun contact(curve: TorusSection, wall: Face, foot: Vertex): Contact? {
            val node = curve.point(PI)
            val exact = tips.singleOrNull { it.position.distanceTo(node) <= fit.linear }
            if (exact != null) return Contact(Edge(curve, PI, pole, exact, foot))
            return ring.edges.singleOrNull { it in wall.edges && touches(it) }?.let { edge -> continued(curve, edge, foot) }
        }

        private fun continued(curve: TorusSection, edge: Edge, foot: Vertex): Contact? {
            val beside = ends(edge).singleOrNull { it !in tips } ?: return null
            return if (beside.position.distanceTo(curve.point(PI)) <= fit.linear) {
                Contact(Edge(curve, PI, pole, beside, foot), listOf(edge))
            } else {
                fitted(curve, edge, beside, foot)
            }
        }

        private fun fitted(curve: TorusSection, edge: Edge, beside: Vertex, foot: Vertex): Contact? {
            val ellipse = edge.curve as? Ellipse ?: return null
            val start = if (edge.startVertex === beside) edge.endVertex else edge.startVertex
            val tangent = ellipse.derivative(if (edge.startVertex === beside) edge.end else edge.start)
            val along = -(tangent dot curve.up)
            if (abs(along) <= fit.angular * tangent.length) return null
            val slope = (tangent dot curve.toward) / along
            return FittedSection(curve, start.position, slope).edge(start, foot)?.let { Contact(it) }
        }
    }

    private class Contact(val seam: Edge, val old: List<Edge> = emptyList())

    // The quadratic through the trim's point and slope comes level at twice its tangent's run to the plane.
    private inner class FittedSection(private val curve: TorusSection, at: Vec3, private val slope: Double) {
        private val from = curve.parameter(at)
        private val radius = curve.minor
        private val wall = curve.major - radius
        private val gap = wall - ((at - curve.origin) dot curve.toward)
        private val start = -radius * sin(from)
        private val run = 2 * gap / slope

        fun edge(a: Vertex, b: Vertex): Edge? {
            if (from <= PI || from >= pole || gap <= 0.0) return null
            if (run <= 0.0 || start + run >= radius || !run.isFinite()) return null
            if (point(from).distanceTo(a.position) > fit.linear) return null
            val level = PI + asin((start + run) / radius)
            val line = hermitesThrough(listOf(::point to ::slopeAt), from, pole, fit.linear, listOf(level)).single()
            // The plane distance is affine, so the control hull bounds the entire fitted trim.
            val held = line.points.all { abs(wall - ((it - curve.origin) dot curve.toward)) <= gap + fit.linear }
            return if (held) Edge(line, line.from, line.to, a, b) else null
        }

        private fun rest(x: Double) = (1 - (x - start) / run).coerceIn(0.0, 1.0)

        private fun point(t: Double): Vec3 {
            val x = -radius * sin(t)
            val left = rest(x)
            val y = wall - gap * left * left
            val r = curve.major + radius * cos(t)
            val z = sqrt((r - y) * (r + y))
            return curve.origin - curve.up * x + curve.toward * y + curve.along * z
        }

        private fun slopeAt(t: Double): Vec3 {
            val x = -radius * sin(t)
            val dx = -radius * cos(t)
            val left = rest(x)
            val y = wall - gap * left * left
            val dy = slope * left * dx
            val r = curve.major + radius * cos(t)
            val dz = (r * x - y * dy) / sqrt((r - y) * (r + y))
            return curve.toward * dy + curve.along * dz - curve.up * dx
        }
    }

    private fun ends(edge: Edge) = listOf(edge.startVertex, edge.endVertex)

    private fun straight(a: Vertex, b: Vertex): Edge? {
        val span = b.position - a.position
        return if (span.length <= fit.linear) null else Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b)
    }

    private fun changed(edge: Edge, old: Vertex, new: Vertex): Edge? {
        val circle = edge.curve as Circle
        val first = edge.startVertex === old
        val was = if (first) edge.start else edge.end
        val shift = circle.parameter(new.position) - was
        val now = was + atan2(sin(shift), cos(shift))
        val distance = circle.point(now).distanceTo(new.position)
        val span = if (first) edge.end - now else now - edge.start
        if (distance > fit.linear || span <= 0.0 || span >= circle.period) return null
        return if (first) Edge(circle, now, edge.end, new, edge.endVertex) else Edge(circle, edge.start, now, edge.startVertex, new)
    }

    private fun rebuild(strip: Set<Face>, gone: Set<Edge>, joins: List<Join>): Body? {
        val added = joins.flatMap { listOf(it.a to it.edge, it.b to it.edge) }.groupBy({ it.first }, { it.second })
        val changed = added.mapValues { (face, edges) ->
            val loop = face.loops.singleOrNull { loop -> loop.coedges.any { it.edge in gone } } ?: return null
            val next = replaceRun(loop, gone, edges) ?: return null
            listOf(face.withLoops(face.loops.map { if (it === loop) next else it }))
        }
        val made = carriedBody(body, changed + strip.associateWith { emptyList<Face>() }, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    // Only one run of a loop changes. Its replacement visits each new edge exactly once.
    private fun replaceRun(loop: Loop, gone: Set<Edge>, edges: List<Edge>): Loop? {
        val uses = loop.coedges
        val start = uses.indices.singleOrNull { uses[it].edge !in gone && uses[(it + uses.lastIndex) % uses.size].edge in gone }
            ?: return null
        val kept = (uses.drop(start) + uses.take(start)).takeWhile { it.edge !in gone }
        val beside = edges.flatMap { edge -> listOf(edge.startVertex to edge, edge.endVertex to edge) }.groupBy({ it.first }, { it.second })
        val path = generateSequence(kept.last()) { last ->
            val from = last.endVertex
            beside[from]?.singleOrNull { it !== last.edge }?.let { Coedge(it, it.startVertex === from) }
        }.drop(1).take(edges.size).toList()
        val closed = path.lastOrNull()?.endVertex === kept.first().startVertex
        return if (closed && path.map(Coedge::edge).toSet().size == edges.size) Loop(kept + path) else null
    }
}
