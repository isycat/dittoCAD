package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.hermiteThrough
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
import kotlin.math.sqrt

internal class SphericalRim(
    private val body: Body,
    private val face: Face,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private fun across(edge: Edge, from: Face): Face? = neighbours(edge).singleOrNull { it !== from }

    fun moved(distance: Double): Body? {
        if (face.surface !is Plane || distance <= tolerance.linear || face.loops.size < 2) return null
        val outline = face.loops.singleOrNull { it.coedges.size > 1 } ?: return null
        val arc = outline.coedges.singleOrNull { it.edge.curve is Circle }?.edge ?: return null
        val wall = across(arc, face)?.takeIf { it.forward && it.surface is Sphere } ?: return null
        val normal = face.normalAt(arc.midpoint)
        val rim = latitude(wall.surface as Sphere, arc.curve as Circle, normal, distance) ?: return null
        val lip = rolled(outline, normal, distance) ?: return null
        return rim.cut(outline, arc)?.let { joined(outline, arc, wall, lip, it) }
    }

    private fun joined(outline: Loop, arc: Edge, wall: Face, lip: Lip, cut: Cut): Body? {
        val added = cut.steps.mapIndexed { index, side -> side.face(FaceName("${face.name.value}~step$index")) }
        if (added.any { body.faceCalled(it.name) != null }) return null
        val changed = (lip.walls + face + wall).associateWith { old ->
            val loops = old.loops.map { loop ->
                if (loop === outline) {
                    cut.end
                } else {
                    Loop(loop.coedges.flatMap { use -> if (use.edge === arc) cut.back else listOf(lip.updated(use)) })
                }
            }
            listOf(Face(lip.shift.surfaceOf(old), old.forward, loops, old.name, old.origins))
        }
        return carriedBody(body, changed, added).takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun latitude(ball: Sphere, circle: Circle, normal: Vec3, distance: Double): Latitude? {
        val origin = ball.frame.origin
        val height = (circle.frame.origin - origin) dot normal
        if (height <= tolerance.linear || height + distance >= ball.radius - tolerance.linear) return null
        if (circle.frame.origin.distanceTo(origin + normal * height) > tolerance.linear) return null
        return Latitude(origin, normal, ball.radius, height, distance)
    }

    private class Lip(val walls: Set<Face>, val shift: ShiftMove, val edges: Map<Edge, Edge>) {
        fun updated(use: Coedge): Coedge = edges[use.edge]?.let { Coedge(it, use.forward) } ?: use
    }

    private fun rolled(outline: Loop, normal: Vec3, distance: Double): Lip? {
        val rings = face.loops.filterNot { it === outline }.map { loop -> ringOf(loop) ?: return null }
        val carried = carriedWith(body, face, normal, tolerance)
        if (carried.whole != setOf(face) || carried.anew.map { it.face }.toSet() != rings.map { it.name }.toSet()) return null
        val shift = ShiftMove(setOf(face.name), normal * distance, tolerance, body.bounds.size.length, anew = carried.anew)
        val contacts = rings.flatMap { ring -> ring.edges.map { contact(it, ring, shift) ?: return null } }
        return Lip((rings + contacts.map { it.first }).toSet(), shift, contacts.map { it.second }.toMap())
    }

    private fun ringOf(loop: Loop): Face? = loop.coedges.singleOrNull()?.let { across(it.edge, face) }
        ?.takeIf { it.surface is Torus && it.edges.size == 2 }

    private fun contact(edge: Edge, ring: Face, shift: ShiftMove): Pair<Face, Pair<Edge, Edge>>? {
        if (!edge.isClosed || edge.curve !is Circle) return null
        val other = across(edge, ring)?.takeIf { it === face || it.surface is Sphere } ?: return null
        val point = edge.startVertex.position
        val circle = shift.smooth(edge, ring, other, point, point) as? Circle ?: return null
        val at = Vertex(circle.point(edge.start))
        return other to (edge to Edge(circle, edge.start, edge.end, at, at))
    }

    private class Step(val surface: Surface, val forward: Boolean, val sides: List<Coedge>, val upper: List<Coedge>) {
        fun face(name: FaceName) = Face(surface, forward, listOf(Loop(sides)), name)
    }

    private class Cut(val steps: List<Step>, val end: Loop, val back: List<Coedge>)

    private inner class Latitude(
        val origin: Vec3,
        val normal: Vec3,
        radius: Double,
        val height: Double,
        val distance: Double,
    ) {
        private val square = radius * radius
        private val level = height + distance
        private val outer = sqrt(square - height * height)
        private val inner = sqrt(square - level * level)

        private fun radial(p: Vec3): Vec3 {
            val r = p - origin
            return r - normal * (r dot normal)
        }

        private fun lifted(p: Vec3): Vec3 {
            val r = radial(p)
            return origin + r + normal * sqrt(square - (r dot r))
        }

        fun cut(loop: Loop, arc: Edge): Cut? {
            val i = loop.coedges.indexOfFirst { it.edge === arc }
            val chain = loop.coedges.drop(i + 1) + loop.coedges.take(i)
            val front = chain.singleOrNull { it.edge.curve is Line } ?: return null
            val junctions = rails(chain) ?: return null
            return clipped(front, junctions)?.let { (step, end) ->
                assembled(chain, junctions, step, end)
            }
        }

        private fun assembled(chain: List<Coedge>, junctions: Map<Vertex, Coedge>, front: Step, end: Loop): Cut? {
            val steps = chain.map { use ->
                if (use.edge.curve is Line) front else shoulder(use, junctions) ?: return null
            }
            return Cut(steps, end, steps.flatMap { it.upper })
        }

        private fun rails(chain: List<Coedge>): Map<Vertex, Coedge>? = chain.drop(1).associate { use ->
            val v = use.startVertex
            val r = radial(v.position).length
            if (r <= inner || r >= outer) return null
            val top = lifted(v.position)
            if (top.distanceTo(v.position) <= tolerance.linear) return null
            v to line(v, Vertex(top))
        }

        private fun line(a: Vertex, b: Vertex): Coedge {
            val d = b.position - a.position
            return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
        }

        private fun arc(a: Vertex, b: Vertex, centre: Vec3, axis: Vec3): Coedge {
            val x = a.position - centre
            val circle = Circle(Frame.fromZ(centre, axis, x), x.length)
            return Coedge(Edge(circle, 0.0, circle.parameter(b.position), a, b), true)
        }

        private fun strip(use: Coedge, rails: Map<Vertex, Coedge>, upper: List<Coedge>): List<Coedge> =
            listOfNotNull(use, rails[use.endVertex]) + upper.asReversed().map(Coedge::reversed) +
                listOfNotNull(rails[use.startVertex]?.reversed())

        private fun clipped(use: Coedge, rails: Map<Vertex, Coedge>): Pair<Step, Loop>? {
            val a = rails[use.startVertex]?.endVertex ?: use.startVertex
            val b = rails[use.endVertex]?.endVertex ?: use.endVertex
            val along = radial(b.position) - radial(a.position)
            return along.takeIf { it.length > tolerance.linear }?.normalized()?.let { direction ->
                chord(use, rails, a, b, direction)
            }
        }

        private fun chord(use: Coedge, rails: Map<Vertex, Coedge>, a: Vertex, b: Vertex, direction: Vec3): Pair<Step, Loop>? {
            val out = direction cross normal
            val offset = radial(a.position) dot out
            if (offset <= tolerance.linear || offset >= inner - tolerance.linear) return null
            val centre = origin + out * offset
            val half = sqrt(inner * inner - offset * offset)
            if ((radial(a.position) dot direction) >= -half || (radial(b.position) dot direction) <= half) return null
            val first = Vertex(centre + normal * level - direction * half)
            val last = Vertex(centre + normal * level + direction * half)
            val edge = line(first, last)
            val top = arc(last, first, origin + normal * level, normal)
            val left = arc(a, first, centre, -out)
            val right = arc(last, b, centre, -out)
            val side = strip(use, rails, listOf(left, edge, right))
            return Step(Plane(Frame.fromZ(centre, out)), true, side, listOf(left, top.reversed(), right)) to Loop(listOf(edge, top))
        }

        private fun shoulder(use: Coedge, rails: Map<Vertex, Coedge>): Step? {
            val edge = use.edge
            if (edge.curve !is BSplineCurve) return null
            val low = minOf(edge.start, edge.end)
            val high = maxOf(edge.start, edge.end)
            val base = edge.curve.asSpline(low, high, tolerance.linear)
            val forward = use.startParameter < use.endParameter
            val a = if (forward) use.startVertex else use.endVertex
            val b = if (forward) use.endVertex else use.startVertex
            val path = onVertices(base, a, b) ?: return null
            return path.takeIf { betweenRims(it, radial(a.position) + radial(b.position)) }?.let {
                raised(use, rails, it, a, b)
            }
        }

        private fun raised(use: Coedge, rails: Map<Vertex, Coedge>, path: BSplineCurve, a: Vertex, b: Vertex): Step {
            val forward = use.startParameter < use.endParameter
            val net = path.points.map { listOf(it, it + normal * distance) }
            val weights = path.weights?.map { listOf(it, it) }
            val wall = BSplineSurface(path.degree, 1, path.knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
            val highEdge = onBall(path, rails[a]?.endVertex ?: a, rails[b]?.endVertex ?: b)
            val top = listOf(Coedge(highEdge, forward))
            return Step(wall, forward, strip(use, rails, top), top)
        }

        // The entire control hull stays inside the old latitude and beyond a tangent to the new one.
        private fun betweenRims(path: BSplineCurve, axis: Vec3): Boolean {
            if (axis.length <= tolerance.linear) return false
            val away = axis.normalized()
            return path.points.all {
                val r = radial(it)
                r.length <= outer + tolerance.linear && (r dot r) < square && (r dot away) >= inner
            }
        }

        private fun onVertices(base: BSplineCurve, a: Vertex, b: Vertex): BSplineCurve? {
            val start = a.position - base.points.first()
            val end = b.position - base.points.last()
            // The Greville abscissae interpolate the endpoint corrections without moving either adjoining wall.
            val points = base.points.mapIndexed { i, p ->
                val t = (1..base.degree).sumOf { base.knots[i + it] } / base.degree
                val u = (t - base.from) / (base.to - base.from)
                origin + radial(p + start * (1.0 - u) + end * u) + normal * height
            }
            val allowance = maxOf(start.length, end.length) + tolerance.linear
            if (points.indices.any { points[it].distanceTo(base.points[it]) > allowance }) return null
            return base.copy(points = points)
        }

        private fun onBall(path: BSplineCurve, a: Vertex, b: Vertex): Edge {
            fun tangent(t: Double): Vec3 {
                val r = radial(path.point(t))
                val v = path.derivative(t)
                return v - normal * ((r dot v) / sqrt(square - (r dot r)))
            }
            val accuracy = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
            val curve = hermiteThrough({ lifted(path.point(it)) }, ::tangent, path.from, path.to, accuracy)
            return Edge(curve, curve.from, curve.to, a, b)
        }
    }
}
