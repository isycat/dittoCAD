package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

fun Rounds.resizedAtTrims(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance): Body? {
    if (faces.isEmpty()) return null
    val only = faces.singleOrNull()?.let(body::faceCalled)
    if (only?.surface is Torus) return BoreRow(body, radius, tolerance).crossing(only)
    return resizedCylinders(body, faces, radius, tolerance.over(body))
}

private fun Rounds.resizedCylinders(body: Body, faces: Set<FaceName>, radius: Double, worked: Tolerance): Body? {
    val result = faces.fold(body) { current, name ->
        val face = current.faceCalled(name)?.takeIf {
            it.surface is Cylinder && roundOf(current, name, worked)?.chain?.all(faces::contains) == true
        } ?: return null
        outcomeOf {
            RadiusSections(current, face, worked).resized(radius) ?: RoundEnd(current, face, worked).resized(radius)
        }.orNull() ?: return null
    }
    return result.takeIf { BodyCheck.soundSince(it, listOf(body), worked) }
}

private class RoundEnd(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    private val borders = RoundBorders(tolerance)
    private val rim = face.edges.toSet()

    fun resized(radius: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        if (!face.forward || radius <= surface.radius || face.loops.singleOrNull() == null) return null
        val cap = rim.singleOrNull { it.curve is Circle } ?: return null
        val rails = cap.ends().map { at ->
            val edge = body.edgesEnding(at).singleOrNull { it !== cap && it in rim } ?: return null
            val wall = across(edge, face)?.takeIf { it.surface is Plane } ?: return null
            val n = wall.normalAtMiddleOf(edge)
            if (edge.curve !is Line || n.distanceTo(face.normalAtMiddleOf(edge)) > tolerance.angular) return null
            Rail(edge, wall, at, n)
        }
        val axis = rails.firstNotNullOfOrNull { rail ->
            body.edgesEnding(rail.end).singleOrNull { it !in rim }?.curve as? Circle
        } ?: return null
        val side = rails.singleOrNull { (it.normal cross axis.frame.z).length <= tolerance.angular } ?: return null
        val top = rails.single { it !== side }
        if (abs(side.normal dot top.normal) > tolerance.angular) return null
        return Trim(top, side, axis.frame.origin, radius).cut(surface, cap)
    }

    private fun Edge.ends() = listOf(startVertex, endVertex)

    private fun across(edge: Edge, from: Face) = body.facesOn(edge).singleOrNull { it !== from }

    private class Rail(val edge: Edge, val wall: Face, val start: Vertex, val normal: Vec3) {
        val end = if (edge.startVertex === start) edge.endVertex else edge.startVertex
    }

    private class Span(val edge: Edge, val wall: Face, val from: Vertex, val to: Vertex)

    private inner class Trim(val top: Rail, val side: Rail, val center: Vec3, val radius: Double) {
        private val run = (top.end.position - top.start.position).normalized()
        private val height = (top.start.position - center) dot top.normal

        private fun depth(p: Vec3) = (side.start.position - p) dot side.normal

        private fun point(u: Double, radial: Double): Vertex? {
            if (u !in 0.0..radius) return null
            val z = if (u == radius) height else height - radius + sqrt(u * (2 * radius - u))
            if (abs(z) >= radial) return null
            val axis = center + side.normal * (depth(center) - u)
            return Vertex(axis + top.normal * z - run * sqrt(radial * radial - z * z))
        }

        private fun radial(v: Vertex, boundary: Set<Edge>): Vertex? {
            val edge = body.edgesEnding(v).singleOrNull { it !in boundary } ?: return null
            val circle = edge.curve as? Circle ?: return null
            if (!coaxial(circle.frame) || ((v.position - center) dot run) >= 0.0) return null
            val u = if (v === side.end) 0.0 else depth(circle.frame.origin)
            return point(u, circle.radius)
        }

        private fun coaxial(frame: Frame): Boolean = (frame.z cross side.normal).length <= tolerance.angular &&
            ((frame.origin - center) cross side.normal).length <= tolerance.linear

        private fun contact(last: Span): Vertex? {
            if (depth(last.to.position) == radius) return last.to
            val radial = when (val wall = last.wall.surface) {
                is Cylinder -> wall.radius.takeIf { coaxial(wall.frame) }
                is Torus -> {
                    val u = depth(wall.frame.origin) - radius
                    val p = last.edge.midpoint - wall.frame.origin
                    val branch = sign((p cross side.normal).length - wall.major)
                    if (abs(u) > wall.minor || !coaxial(wall.frame) || branch == 0.0) return null
                    wall.major + branch * sqrt(wall.minor * wall.minor - u * u)
                }
                else -> null
            }
            return point(radius, radial ?: return null)
        }

        private fun span(edge: Edge, from: Vertex): Span? {
            val to = edge.ends().singleOrNull { it !== from } ?: return null
            val wall = across(edge, top.wall) ?: return null
            val step = depth(to.position) - depth(from.position)
            val advances = when (val s = wall.surface) {
                is Plane -> abs(step) <= tolerance.linear && (s.frame.z cross side.normal).length <= tolerance.angular
                is Cylinder -> step > 0.0 && coaxial(s.frame)
                is Torus -> step > 0.0 && coaxial(s.frame)
                else -> false
            }
            return Span(edge, wall, from, to).takeIf { advances }
        }

        private val boundary = top.wall.edges.toSet()

        private fun path(): List<Span>? {
            val first = body.edgesEnding(top.end).singleOrNull { it !in rim && it in boundary } ?: return null
            val start = span(first, top.end) ?: return null
            val route = generateSequence(start) { here ->
                if (depth(here.to.position) >= radius) return@generateSequence null
                val next = body.edgesEnding(here.to).singleOrNull { it !== here.edge && it in boundary }
                next?.let { span(it, here.to) }
            }.take(boundary.size).toList()
            return route.takeIf { depth(it.last().to.position) >= radius }
        }

        fun cut(old: Cylinder, cap: Edge): Body? {
            val path = path() ?: return null
            val contact = contact(path.last()) ?: return null
            val corners = path.dropLast(1).associate { it.to to (radial(it.to, boundary) ?: return null) }
            val change = radius - old.radius
            val vertices = rim.flatMapTo(LinkedHashSet()) { it.ends() }.associateWith { v ->
                when (v) {
                    top.start -> Vertex(v.position - side.normal * change)
                    side.start -> Vertex(v.position - top.normal * change)
                    top.end -> corners[path.first().to] ?: contact
                    else -> radial(v, rim) ?: return null
                }
            }
            val shift = (top.normal + side.normal) * change
            val moved = Cylinder(old.frame.copy(origin = old.frame.origin - shift), radius)
            val circle = Circle(moved.frame.copy(origin = (cap.curve as Circle).frame.origin - shift), radius)
            return Cut(moved, cap, circle, top.edge, path, contact).made(vertices + corners)
        }
    }

    private inner class Cut(
        val surface: Cylinder,
        val cap: Edge,
        val circle: Circle,
        val rail: Edge,
        val path: List<Span>,
        val contact: Vertex,
    ) {
        private val last = path.last()
        private val swept = path.filter { it !== last || contact === last.to }.mapTo(LinkedHashSet()) { it.edge }

        fun made(vertices: Map<Vertex, Vertex>): Body? {
            val edges = vertices.keys.flatMapTo(LinkedHashSet(), body::edgesEnding)
            val uses = (edges - swept).associateWith { edge ->
                RoundWork.trimEdges++
                val (a, b) = edge.ends().map { at(edge, it, vertices) }
                replacement(edge, a, b) ?: return null
            }
            val extra = additions(vertices) ?: return null
            return rebuilt(edges, uses, extra)
        }

        private fun rebuilt(edges: Set<Edge>, uses: Map<Edge, Coedge>, extra: Map<Face, List<Edge>>): Body? {
            val changes = edges.flatMapTo(LinkedHashSet(), body::facesOn).associateWith { wall ->
                val loops = wall.loops.map { loop -> joined(loop, uses, extra[wall].orEmpty()) ?: return null }
                listOf(Face(if (wall === face) surface else wall.surface, wall.forward, loops, wall.name, wall.origins))
            }
            return carriedBody(body, changes, emptyList())
        }

        private fun additions(vertices: Map<Vertex, Vertex>): Map<Face, List<Edge>>? {
            val ends = path.dropLast(1).map { vertices.getValue(it.to) } + contact
            val added = path.drop(1).zip(ends.zipWithNext()).map { (span, pair) ->
                val (a, b) = pair
                val curve = if (span.wall.surface is Plane) {
                    line(a, b)
                } else {
                    borders.crossing(surface, span.wall.surface, a, b)
                }
                span.wall to (borders.between(curve ?: return null, a, b)?.edge ?: return null)
            }
            return added.groupBy({ it.first }, { it.second }) + (face to added.map { it.second })
        }

        private fun at(edge: Edge, v: Vertex, moved: Map<Vertex, Vertex>) = when {
            edge === last.edge && v === last.from -> contact
            edge === rail && v === path.first().from -> contact
            else -> moved[v] ?: v
        }

        private fun line(a: Vertex, b: Vertex): Line? = (b.position - a.position).takeIf { it.length > tolerance.linear }
            ?.let { Line(a.position, it.normalized()) }

        private fun replacement(edge: Edge, a: Vertex, b: Vertex): Coedge? {
            val old = edge.curve
            val curve = when {
                edge === cap -> circle
                old is Line -> line(a, b)?.takeIf { (it.direction dot old.direction) > 0.0 }
                edge === last.edge -> across(edge, last.wall)?.let { borders.crossing(it.surface, last.wall.surface, a, b) }
                edge in rim -> across(edge, face)?.let { borders.crossing(surface, it.surface, a, b) }
                else -> old
            }
            return borders.between(curve ?: return null, a, b, edge.takeIf { curve === old })
        }

        private fun joined(loop: Loop, uses: Map<Edge, Coedge>, bridges: List<Edge>): Loop? {
            val kept = loop.coedges.filter { it.edge !in swept }.map { co ->
                uses[co.edge]?.let { if (co.forward) it else it.reversed() } ?: co
            }
            if (kept.isEmpty()) return null
            return Loop(
                kept.flatMapIndexed { index, co ->
                    val to = kept[(index + 1) % kept.size].startVertex
                    if (co.endVertex === to) listOf(co) else listOf(co) + (join(co.endVertex, to, bridges) ?: return null)
                },
            )
        }

        private fun join(from: Vertex, to: Vertex, edges: List<Edge>): List<Coedge>? {
            val first = edges.firstOrNull() ?: return null
            val ordered = if (from in first.ends()) edges else edges.asReversed()
            var at = from
            return ordered.map { edge ->
                val use = Coedge(edge, at === edge.startVertex)
                if (use.startVertex !== at) return null
                at = use.endVertex
                use
            }.takeIf { at === to }
        }
    }
}
