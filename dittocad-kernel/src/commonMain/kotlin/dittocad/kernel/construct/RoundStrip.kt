package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

// Where a wider round consumes a whole strip, the two runs of rounds meet along a single trimmed seam.
internal class RoundStrip(
    private val body: Body,
    private val surfaceOf: (Face) -> Surface,
    private val tolerance: Tolerance,
    private val turned: (Edge) -> Boolean,
) {
    private val borders = RoundBorders(tolerance)

    private fun across(edge: Edge, wall: Face) = body.facesOn(edge).singleOrNull { it !== wall }

    private class Band(val wall: Face, val before: Edge, val after: Edge, val pairs: List<Span>)

    private class Span(val a: Rail, val b: Rail)

    private fun band(wall: Face, before: Edge): Band? {
        val loop = wall.loops.singleOrNull()?.coedges?.takeIf {
            it.size / 2 > 1 && it.size % 2 == 0 && surfaceOf(wall) == wall.surface
        } ?: return null
        val half = loop.size / 2
        val start = loop.indexOfFirst { it.edge === before }
        val after = loop[(start + half) % loop.size].edge
        if (!turned(after)) return null
        val pairs = (1 until half).map { offset ->
            val a = loop[(start + offset) % loop.size]
            val b = loop[(start + loop.size - offset) % loop.size].reversed()
            span(a, b, wall) ?: return null
        }
        return Band(wall, before, after, pairs)
    }

    private fun span(first: Coedge, second: Coedge, wall: Face): Span? {
        val a = rail(first, wall) ?: return null
        val b = rail(second, wall) ?: return null
        return if (a.moving != b.moving) Span(a, b) else null
    }

    private fun rail(use: Coedge, wall: Face): Rail? {
        val round = across(use.edge, wall) ?: return null
        val surface = surfaceOf(round)
        if ((surface !is Cylinder && surface !is Torus) || !smoothAlong(use.edge, wall, round, tolerance)) return null
        return Rail(use, round, surface)
    }

    fun of(flips: List<Edge>): Pair<Body, Placed>? = flips.firstNotNullOfOrNull { edge ->
        body.facesOn(edge).firstNotNullOfOrNull { wall -> from(edge, wall) }
    }

    private fun from(first: Edge, wall: Face): Pair<Body, Placed>? {
        val cap = across(first, wall) ?: return null
        if (cap.surface !is Cylinder || surfaceOf(cap) != cap.surface || smoothAlong(first, wall, cap, tolerance)) return null
        val seen = LinkedHashSet<Face>()
        val chain = ArrayList<Band>()
        var part = band(wall, first)
        while (part != null && seen.add(part.wall)) {
            chain += part
            val next = across(part.after, part.wall)
            if (next === cap) return join(chain, cap)
            part = if (next != null && smoothAlong(part.after, part.wall, next, tolerance)) band(next, part.after) else null
        }
        return null
    }

    private inner class Rail(val use: Coedge, val round: Face, val surface: Surface) {
        val moving = surface != round.surface

        fun accepts(p: Vec3): Boolean {
            val curve = use.edge.curve
            if (use.edge.distanceTo(curve.point(curve.parameter(p))) > tolerance.linear) return false
            val section = listOf(use.startVertex, use.endVertex).firstNotNullOfOrNull { v ->
                body.edgesEnding(v).singleOrNull { it !== use.edge && round in body.facesOn(it) && it.curve is Circle }
            } ?: return false
            val circle = section.curve as Circle
            return sectionDirection(p, circle)?.let { out ->
                section.passing(circle.frame.origin + out * circle.radius, tolerance.linear)
            } != null
        }

        private fun sectionDirection(p: Vec3, circle: Circle): Vec3? {
            val normal = surface.gradient(p).normalized()
            return when (surface) {
                is Cylinder -> normal
                is Torus -> {
                    val along = surface.radial(p) ?: return null
                    val at = surface.radial(circle.frame.origin) ?: return null
                    val axis = surface.frame.z
                    at * (normal dot along) + axis * (normal dot axis)
                }
                else -> null
            }
        }

        // Two rails can reach their next sections at different places along the same seam.
        fun joint(next: Rail, opposite: Rail): Vec3? {
            val edge = body.edgesEnding(use.endVertex).singleOrNull { round in body.facesOn(it) && next.round in body.facesOn(it) }
                ?: return null
            val old = edge.curve as? Circle ?: return null
            val circle = section(old, surface) ?: return null
            return curveSurfaceContact(circle, edge.start, edge.end, opposite.surface, tolerance).parameters.map(circle::point)
                .singleOrNull { opposite.accepts(it) && abs(next.surface.signedDistance(it)) <= tolerance.linear }
        }
    }

    private fun Torus.radial(p: Vec3): Vec3? {
        val d = p - frame.origin
        return (d - frame.z * (d dot frame.z)).takeIf { it.length > tolerance.linear }?.normalized()
    }

    private fun section(old: Circle, surface: Surface): Circle? {
        val p = old.frame.origin
        val centre = when (surface) {
            is Cylinder -> surface.frame.origin + surface.frame.z * ((p - surface.frame.origin) dot surface.frame.z)
            is Torus -> surface.frame.origin + (surface.radial(p) ?: return null) * surface.major
            else -> return null
        }
        val size = if (surface is Cylinder) surface.radius else (surface as Torus).minor
        return Circle(old.frame.copy(origin = centre), size)
    }

    private fun limit(pair: Span, stop: Face, end: Edge): Vertex? {
        val lines = intersect(pair.a.surface, pair.b.surface, tolerance) as? SurfaceIntersection.Curves ?: return null
        val reach = stop.bounds.size.length
        val pts = lines.curves.filterIsInstance<Line>().flatMap { line ->
            val t = line.parameter(end.midpoint)
            curveSurfaceContact(line, t - reach, t + reach, stop.surface, tolerance).parameters.map(line::point)
        }
        return pts.singleOrNull {
            pair.a.accepts(it) && pair.b.accepts(it) && stop.locate(it, tolerance) != Containment.OUTSIDE
        }?.let(::Vertex)
    }

    private fun join(chain: List<Band>, cap: Face): Pair<Body, Placed>? {
        val pairs = chain.flatMap { it.pairs }
        val moving = pairs.first().a.moving
        if (pairs.any { it.a.moving != moving }) return null
        return seam(pairs, cap, chain.first().before, chain.last().after)?.rebuild(chain)
    }

    private fun seam(pairs: List<Span>, cap: Face, before: Edge, after: Edge): Seam? {
        val start = limit(pairs.first(), cap, before) ?: return null
        val end = limit(pairs.last(), cap, after) ?: return null
        return Seam(start).takeIf { it.connect(pairs, end) }
    }

    private inner class Seam(private var at: Vertex) {
        private val corners = LinkedHashMap<Vertex, Vertex>()
        private val spans = LinkedHashMap<Edge, MutableList<Coedge>>()

        fun connect(pairs: List<Span>, end: Vertex): Boolean {
            val initial = pairs.first()
            val final = pairs.last()
            corners[initial.a.use.startVertex] = at
            corners[initial.b.use.startVertex] = at
            corners[final.a.use.endVertex] = end
            corners[final.b.use.endVertex] = end
            return pairs.zipWithNext().all { (pair, next) -> advance(pair, next) } && link(final, end)
        }

        private fun advance(pair: Span, next: Span): Boolean {
            val a = pair.a.joint(next.a, pair.b)
            val b = pair.b.joint(next.b, pair.a)
            val p = a ?: pair.a.joint(next.a, next.b) ?: return false
            val q = b ?: pair.b.joint(next.b, next.a) ?: return false
            val x = Vertex(p)
            val y = if (p.distanceTo(q) <= tolerance.linear) x else Vertex(q)
            corners[pair.a.use.endVertex] = x
            corners[pair.b.use.endVertex] = y
            return when {
                x === y -> link(pair, x)
                a != null && b == null -> link(pair, x) && link(Span(next.a, pair.b), y)
                b != null && a == null -> link(pair, y) && link(Span(pair.a, next.b), x)
                else -> false
            }
        }

        private fun link(pair: Span, to: Vertex): Boolean {
            val curve = crossing(pair.a.surface, pair.b.surface, at, to) ?: return false
            val use = borders.between(curve, at, to) ?: return false
            val along = directed(use, pair.a.use) ?: return false
            spans.getOrPut(pair.a.use.edge) { mutableListOf() } += along
            spans.getOrPut(pair.b.use.edge) { mutableListOf() } += along
            at = to
            return true
        }

        fun rebuild(chain: List<Band>): Pair<Body, Placed> {
            val gone = chain.mapTo(LinkedHashSet()) { it.wall }
            val ends = chain.flatMapTo(LinkedHashSet()) { listOf(it.before, it.after) }
            val moved = LinkedHashMap<Edge, Edge>()
            val changed = corners.keys.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }.associateWith { face ->
                if (face in gone) {
                    emptyList()
                } else {
                    val loops = face.loops.map { loop ->
                        Loop(loop.coedges.filterNot { it.edge in ends }.flatMap { replace(it, moved) })
                    }
                    listOf(face.withLoops(loops))
                }
            }
            val placed = Placed(corners.values.toSet(), spans.values.flatten().mapTo(LinkedHashSet()) { it.edge })
            return carriedBody(body, changed, emptyList()) to placed
        }

        private fun replace(use: Coedge, moved: MutableMap<Edge, Edge>): List<Coedge> {
            val edge = use.edge
            spans[edge]?.let { pieces ->
                val start = corners.getValue(use.startVertex)
                return if (pieces.first().startVertex === start) pieces else pieces.asReversed().map(Coedge::reversed)
            }
            if (use.startVertex !in corners && use.endVertex !in corners) return listOf(use)
            val now = moved.getOrPut(edge) {
                val start = corners[edge.startVertex] ?: edge.startVertex
                val end = corners[edge.endVertex] ?: edge.endVertex
                Edge(edge.curve, edge.start, edge.end, start, end)
            }
            return listOf(Coedge(now, use.forward))
        }
    }

    private fun crossing(a: Surface, b: Surface, at: Vertex, to: Vertex): Curve? {
        val simple = when {
            a is Cylinder && b is Cylinder -> (a.frame.z cross b.frame.z).length <= tolerance.angular
            a is Torus && b is Torus ->
                (a.frame.z cross b.frame.z).length <= tolerance.angular && a.frame.offAxis(b.frame.origin) <= tolerance.linear
            else -> false
        }
        if (!simple) return borders.crossing(a, b, at, to)
        val found = intersect(a, b, tolerance) as? SurfaceIntersection.Curves ?: return null
        return found.curves.singleOrNull { curve ->
            listOf(at, to).all { v -> curve.point(curve.parameter(v.position)).distanceTo(v.position) <= tolerance.linear }
        }
    }

    private fun directed(use: Coedge, rail: Coedge): Coedge? {
        val guide = rail.edge.curve
        val edge = use.edge
        val along = guide.derivative(guide.parameter(edge.midpoint)) * (if (rail.forward) 1.0 else -1.0)
        val run = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
        if ((run dot along) > 0.0) return use
        val period = edge.curve.period ?: return null
        return Coedge(Edge(edge.curve, edge.end, edge.start + period, edge.endVertex, edge.startVertex), !use.forward)
    }
}
