package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.branchNear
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
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

internal class TorusRim(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val first = listOf(edge.startVertex, edge.endVertex)
    private val p = first.first().position
    private val run = first.last().position - p
    private val axis = run.normalized()
    private val epsilon = tolerance.linear

    private class End(val rim: Edge, val cap: Face, val foot: Vertex, val left: Edge, val right: Edge)

    private class Strip(val flat: Face, val round: Face, val far: Face, val other: Edge, val centre: Vec3, val ends: List<End>)

    private class Arc(val a: Vec3, val b: Vec3, val mid: Vec3, val centre: Vec3)

    private class Cut(val a: Vertex, val b: Vertex, val left: Edge, val right: Edge, val arc: Edge)

    private fun across(e: Edge, v: Vertex) = if (e.startVertex === v) e.endVertex else e.startVertex

    private fun side(face: Face, e: Edge, v: Vertex) = face.edges.singleOrNull {
        it !== e && (it.startVertex === v || it.endVertex === v)
    }

    private class Ends(val flat: Face, val round: Face, val far: Face, val other: Edge, val centre: Vec3)

    private fun strip(): Strip? {
        val faces = body.facesOn(edge)
        val round = faces.singleOrNull { it.forward && it.surface is Cylinder } ?: return null
        val flat = faces.singleOrNull { it.surface is Plane } ?: return null
        return opposite(round, flat)?.let { setup ->
            val ends = first.mapNotNull { end(setup, it) }
            val both = ends.size == first.size && ends.first().cap !== ends.last().cap
            val aligned = both && (ends.first().foot.position + run).distanceTo(ends.last().foot.position) <= epsilon
            Strip(flat, round, setup.far, setup.other, setup.centre, ends).takeIf { aligned }
        }
    }

    private fun opposite(round: Face, flat: Face): Ends? {
        val shape = round.surface as Cylinder
        val centre = shape.frame.origin + axis * ((p - shape.frame.origin) dot axis)
        val other = round.edges.singleOrNull { it !== edge && it.curve is Line } ?: return null
        val far = body.facesOn(other).singleOrNull { it !== round && it.surface is Plane } ?: return null
        val aligned = (axis cross shape.frame.z).length <= tolerance.angular && shape.radius > radius + epsilon
        val bands = far !== flat && round.edges.size == first.size * 2 && listOf(flat, far, round).all { it.loops.size == 1 }
        return Ends(flat, round, far, other, centre).takeIf { aligned && bands }
    }

    private fun end(setup: Ends, at: Vertex): End? {
        val rim = side(setup.round, edge, at) ?: return null
        val cap = body.facesOn(rim).singleOrNull { it !== setup.round && it.forward } ?: return null
        return corner(setup, rim, cap, at)?.takeIf { seated(setup, rim, cap, at) }
    }

    private fun corner(s: Ends, rim: Edge, cap: Face, at: Vertex): End? {
        val foot = across(rim, at)
        val left = side(s.flat, edge, at) ?: return null
        val right = side(s.far, s.other, foot) ?: return null
        return End(rim, cap, foot, left, right).takeIf {
            cap in body.facesOn(left) && cap in body.facesOn(right) && (foot === s.other.startVertex || foot === s.other.endVertex)
        }
    }

    private fun seated(s: Ends, rim: Edge, cap: Face, at: Vertex): Boolean {
        val circle = rim.curve as? Circle ?: return false
        val torus = cap.surface as? Torus ?: return false
        val origin = s.centre + (at.position - p)
        val coaxial = torus.frame.origin.distanceTo(origin) <= epsilon && circle.frame.origin.distanceTo(origin) <= epsilon
        val short = (axis cross torus.frame.z).length <= tolerance.angular && rim.end - rim.start < PI
        val ring = torus.major > torus.minor && abs(torus.major + torus.minor - (s.round.surface as Cylinder).radius) <= epsilon
        return coaxial && short && ring
    }

    private fun inward(point: Vec3, n: Vec3, o: Vec3): Vec3 {
        val tangent = (axis cross n).normalized()
        return if ((tangent dot (o - point)) > 0) tangent else -tangent
    }

    // The rolling centre stays on the two original offsets even where the tangent point passes the rim.
    private fun profile(s: Strip): Arc? {
        val end = s.ends.first().foot.position
        val n = -s.flat.normalAt(p)
        val m = -s.far.normalAt(end)
        val aligned = abs(n dot axis) <= tolerance.angular && abs(m dot axis) <= tolerance.angular
        if (!aligned || ((end - p) dot n) <= epsilon || ((p - end) dot m) <= epsilon) return null
        val a = contact(s, n) ?: return null
        val centre = a + n * radius
        return stopped(s, a, centre, m)?.let { b ->
            val mid = centre + ((a - centre) + (b - centre)).normalized() * radius
            val circle = Circle(Frame.fromZ(centre, axis), radius)
            val turn = along(circle, Vertex(a), Vertex(b), mid)
            Arc(a, b, mid, centre).takeIf { turn.extremes((centre - s.centre).normalized()).isEmpty() }
        }
    }

    private fun contact(s: Strip, normal: Vec3): Vec3? {
        val other = p.distanceTo(s.centre) - radius
        val side = inward(p, normal, s.centre)
        val offset = p + normal * radius - s.centre
        val level = -(offset dot side)
        val d = other * other - (offset dot offset) + level * level
        return if (d > 0.0 && level > sqrt(d) + epsilon) p + side * (level - sqrt(d)) else null
    }

    private fun stopped(s: Strip, a: Vec3, centre: Vec3, normal: Vec3): Vec3? {
        val end = s.ends.first().foot.position
        val h = (centre - end) dot normal
        if (h <= epsilon || h >= radius - epsilon || ((a - end) dot normal) <= epsilon) return null
        val tangent = centre + (centre - s.centre).normalized() * radius
        if (((tangent - end) dot normal) >= -epsilon) return null
        val side = inward(end, normal, s.centre)
        val distance = ((centre - end) dot side) - sqrt(radius * radius - h * h)
        return (end + side * distance).takeIf { distance > epsilon }
    }

    private fun control(o: Vec3, p: Vec3, q: Vec3): Vec3 {
        val u = p - o
        val v = q - o
        return o + (u + v) * ((u dot u) / ((u dot u) + (u dot v)))
    }

    private fun clear(s: Strip, arc: Arc): Boolean {
        val end = s.ends.first().foot.position
        val hull = listOf(p, end, arc.a, arc.b, control(s.centre, p, end), control(arc.centre, arc.a, arc.b))
        val direction = ((p - s.centre) + (end - s.centre)).normalized()
        val low = hull.minOf { (it - s.centre) dot direction }
        val points = s.ends.flatMapIndexed { i, bound ->
            val torus = bound.cap.surface as Torus
            val reach = low - torus.major
            if (reach <= epsilon || reach >= torus.minor) return false
            val shift = sqrt(torus.minor * torus.minor - reach * reach)
            val delta = if (i == 0) -axis * shift else run + axis * shift
            hull.map { it + delta }
        }
        val local = s.ends.map(End::cap) + listOf(s.round, s.flat, s.far)
        val axes = listOf(axis, direction, axis cross direction, s.flat.normalAt(p), s.far.normalAt(end))
        return meeting(Aabb.of(points), epsilon).all { face ->
            face in local || axes.any { direction ->
                val bound = face.spanAlong(direction)
                val from = bound?.start ?: -face.extent.reachAlong(Vec3.ZERO, -direction)
                val to = bound?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, direction)
                points.all { (it dot direction) < from - epsilon } || points.all { (it dot direction) > to + epsilon }
            }
        }
    }

    private inner class EndCut(val s: Strip, val arc: Arc, val band: Cylinder, val i: Int) {
        private val end = s.ends[i]
        private val torus = end.cap.surface as Torus
        private val direction = if (i == 0) -axis else axis
        private val shift = first[i].position - p

        private fun lifted(q: Vec3): Vec3 {
            val high = q.distanceTo(s.centre) - torus.major
            return q + shift + direction * sqrt(torus.minor * torus.minor - high * high)
        }

        private fun trace(face: Face, a: Vertex, b: Vertex, middle: Vec3): Edge? {
            val curve = sectionNear(face.surface, torus, middle, radius, tolerance, listOf(a.position, b.position), true)
            val part = along(curve, a, b, middle)
            return part.takeIf { it.distanceTo(middle) <= epsilon }
        }

        private fun trim(face: Face, original: Edge, at: Vertex, cut: Vertex): Edge? {
            val far = across(original, at)
            val along = (far.position - torus.frame.origin) dot direction
            val to = (cut.position - torus.frame.origin) dot direction
            if (to <= epsilon || along <= to + epsilon) return null
            val foot = far.position - direction * along - shift
            val here = cut.position - direction * to - shift
            val before = at.position - shift
            val tangent = (foot - before).normalized()
            if (((foot - s.centre) dot tangent) >= 0.0 || foot.distanceTo(s.centre) < torus.major - epsilon) return null
            val between = ((here - before) dot tangent) > epsilon && ((foot - here) dot tangent) > epsilon
            return if (between && (tangent cross (here - before)).length <= epsilon) {
                trace(face, cut, far, lifted((foot + here) / 2.0))
            } else {
                null
            }
        }

        fun cut(): Cut? {
            val a = Vertex(lifted(arc.a))
            val b = Vertex(lifted(arc.b))
            val left = trim(s.flat, end.left, first[i], a) ?: return null
            val right = trim(s.far, end.right, end.foot, b) ?: return null
            val at = lifted(arc.mid)
            // The arc has no radial turning point, so these two heights bound the branch up to the stop.
            val controls = listOf(arc.a, arc.b, control(arc.centre, arc.a, arc.b))
            val hull = listOf(a, b).flatMap { v ->
                val height = (v.position - torus.frame.origin) dot direction
                controls.map { it + shift + direction * height }
            }
            val region = Aabb.of(hull).grown(epsilon)
            val toward = (arc.centre - s.centre).normalized()
            val touch = torus.frame.origin + toward * (torus.major + torus.minor)
            return branchNear(band, torus, at, region, listOf(touch))?.let { curve ->
                val side = along(curve, a, b, at)
                Cut(a, b, left, right, side).takeIf { side.distanceTo(at) <= epsilon }
            }
        }
    }

    private fun patch(face: Face, edges: Map<Edge, Edge>, points: Map<Vertex, Vertex>): Face {
        val loops = face.loops.map { loop ->
            if (loop.coedges.none { it.edge in edges }) {
                loop
            } else {
                Loop(
                    loop.coedges.map { use ->
                        val changed = edges[use.edge]
                        val from = points[use.startVertex] ?: use.startVertex
                        if (changed == null) use else Coedge(changed, changed.startVertex === from)
                    },
                )
            }
        }
        return face.withLoops(loops)
    }

    private fun joined(s: Strip, arc: Arc, name: String): Body? {
        val cylinder = Cylinder(Frame.fromZ(arc.centre, axis), radius)
        val cuts = s.ends.indices.map { EndCut(s, arc, cylinder, it).cut() ?: return null }
        val left = segment(cuts.first().a, cuts.last().a)
        val right = segment(cuts.first().b, cuts.last().b)
        val trimmed = s.ends.zip(cuts).flatMap { (e, c) -> listOf(e.rim to c.arc, e.left to c.left, e.right to c.right) }
        val edges = (trimmed + listOf(edge to left, s.other to right)).toMap()
        val points = (first.zip(cuts.map(Cut::a)) + s.ends.map(End::foot).zip(cuts.map(Cut::b))).toMap()
        val faces = s.ends.map(End::cap) + listOf(s.flat, s.far)
        val changes = faces.associateWith { listOf(patch(it, edges, points)) } + (s.round to emptyList())
        val rail = closedLoop(listOf(left, right) + cuts.map(Cut::arc), cylinder, true)
        val label = listOf(s.flat, s.round).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val fillet = Face(cylinder, true, listOf(rail), FaceName(label))
        val made = carriedBody(body, changes, listOf(fillet))
        val sound = BodyCheck.soundSince(made, listOf(body), tolerance)
        return made.takeIf { sound }
    }

    fun made(name: String): Body? = outcomeOf {
        val s = strip() ?: return@outcomeOf null
        val arc = profile(s) ?: return@outcomeOf null
        if (clear(s, arc)) joined(s, arc, name) else null
    }.orNull()
}
