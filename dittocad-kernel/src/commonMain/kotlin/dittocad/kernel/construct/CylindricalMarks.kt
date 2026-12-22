package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.binomials
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.sqrt

internal class CylindricalMarks(
    private val body: Body,
    private val face: Face,
    private val asked: Tolerance,
    private val nearby: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val fit = asked.over(body)

    fun moved(distance: Double): Body? {
        val source = face.surface as? Cylinder ?: return null
        val radius = source.radius + if (face.forward) distance else -distance
        if (radius <= fit.linear || !radius.isFinite() || abs(distance) <= fit.linear) return null
        return outline()?.project(source, source.copy(radius = radius))
    }

    private class Wall(val side: Face, val foot: Face, val profile: BSplineCurve?, val rails: List<Edge>)

    private fun outline(): Outline? {
        val walls = face.edges.associateWith { wall(it) ?: return null }
        val sides = walls.values.map { it.side }.toSet()
        val rails = walls.values.flatMap { it.rails }.toSet()
        val closed = rails.size == walls.size && rails.all { body.facesOn(it).all(sides::contains) }
        val marked = walls.values.any { it.profile != null }
        return if (closed && marked && sides.size == walls.size) Outline(walls, sides, rails) else null
    }

    private fun wall(edge: Edge): Wall? {
        val side = body.facesOn(edge).singleOrNull { it !== face } ?: return null
        val loop = side.loops.singleOrNull()?.coedges ?: return null
        return when (val surface = side.surface) {
            is Plane -> swept(side, edge, loop, null)
            is BSplineSurface -> profile(surface)?.let { swept(side, edge, loop, it) }
            else -> null
        }
    }

    private fun profile(surface: BSplineSurface): BSplineCurve? {
        val straight = surface.degreeV == 1 && surface.net.first().size == 2
        return if (straight && surface.degreeU <= 2 && surface.weights == null) {
            BSplineCurve(surface.degreeU, surface.knotsU, surface.net.map { it.first() })
        } else {
            null
        }
    }

    private fun swept(side: Face, edge: Edge, loop: List<Coedge>, profile: BSplineCurve?): Wall? {
        val ends = setOf(edge.startVertex, edge.endVertex)
        val rails = side.edges.filter { it !== edge && (it.startVertex in ends || it.endVertex in ends) }
        val rim = side.edges.singleOrNull { it !== edge && it !in rails } ?: return null
        val foot = body.facesOn(rim).singleOrNull { it !== side } ?: return null
        val simple = rails.size == 2 && rails.all { it.curve is Line } && loop.size == side.edges.size
        val cylinders = foot.surface is Cylinder && foot.forward == face.forward
        val starts = setOf(rim.startVertex, rim.endVertex)
        val joined = rails.all { it.startVertex in starts || it.endVertex in starts }
        return if (simple && cylinders && joined) Wall(side, foot, profile, rails) else null
    }

    private inner class Outline(val walls: Map<Edge, Wall>, val sides: Set<Face>, val rails: Set<Edge>) {
        private val first = walls.values.first { it.profile != null }
        private val base = first.foot.surface as Cylinder
        private val vector = (first.side.surface as BSplineSurface).net.first().let { (it.last() - it.first()).normalized() }
        private val along = if (((face.bounds.center - base.frame.origin) dot vector) > 0) vector else -vector

        fun project(source: Cylinder, target: Cylinder): Body? {
            if (abs(along dot source.frame.z) > asked.angular || walls.values.any { !valid(it, source, target) }) return null
            // Crossing the common support turns a raised mark into a recess without changing the boundary order.
            val flipped = (source.radius > base.radius) != (target.radius > base.radius)
            val trim = CylinderTrim(target, along, asked.linear)
            val ends = walls.keys.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            if (ends.any { !trim.reaches(it.position) }) return null
            val vertices = ends.associateWith { Vertex(trim.point(it.position)) }
            val caps = walls.mapValues { (edge, wall) ->
                val a = vertices.getValue(edge.startVertex)
                val b = vertices.getValue(edge.endVertex)
                val part = if (wall.profile != null) {
                    trim.trim(wall.profile)?.let { align(it, a, b) }
                } else {
                    planar(wall.side.surface as Plane, target, a, b)
                }
                part ?: return null
            }
            return replace(target, flipped, caps + rails.associateWith { rail(it, vertices) })
        }

        private fun valid(wall: Wall, source: Cylinder, target: Cylinder): Boolean {
            val foot = wall.foot.surface as Cylinder
            val axis = source.frame.z
            val origin = source.frame.origin
            val gap = minOf(abs(source.radius - foot.radius), abs(target.radius - foot.radius))
            if (gap <= fit.linear || abs(foot.radius - base.radius) > asked.linear) return false
            val parallel = (axis cross foot.frame.z).length <= asked.angular
            val coaxial = ((foot.frame.origin - origin) cross axis).length <= asked.linear
            return parallel && coaxial && reaches(wall, source, target)
        }

        private fun reaches(wall: Wall, source: Cylinder, target: Cylinder): Boolean {
            val foot = wall.foot.surface as Cylinder
            val origin = source.frame.origin
            val across = source.frame.z cross along
            val radius = minOf(source.radius, target.radius, foot.radius)
            if (!straight(wall.rails, origin)) return false
            val profile = wall.profile ?: return abs((wall.side.surface as Plane).frame.z dot along) <= asked.angular
            val width = profile.points.maxOf { abs((it - origin) dot across) }
            val height = maxOf(source.radius, target.radius, foot.radius)
            val depth = sqrt((radius - width) * (radius + width))
            return depth > fit.linear && (wall.side.surface as BSplineSurface).net.all { row ->
                val a = row.first() - origin
                val b = row.last() - origin
                val covers = minOf(a dot along, b dot along) <= depth && maxOf(a dot along, b dot along) >= height
                covers && ((a - b) cross along).length <= asked.linear
            }
        }

        private fun straight(edges: List<Edge>, origin: Vec3): Boolean = edges.all { rail ->
            val a = rail.startVertex.position - origin
            val b = rail.endVertex.position - origin
            ((a - b) cross along).length <= asked.linear && minOf(a dot along, b dot along) > fit.linear
        }

        private fun replace(target: Cylinder, flipped: Boolean, changes: Map<Edge, Coedge>): Body? {
            fun loops(f: Face) = f.loops.map { loop ->
                val uses = loop.coedges.map { use ->
                    changes[use.edge]?.let { if (use.forward) it else it.reversed() } ?: use
                }
                Loop(uses)
            }
            val cap = Face(target, face.forward, loops(face), face.name, face.origins)
            val scope = sides + walls.values.map { it.foot } + face
            if (nearby(face.bounds.union(cap.bounds), fit.linear).any { it !in scope }) return null
            val replaced = sides.associateWith { listOf(Face(it.surface, it.forward != flipped, loops(it), it.name, it.origins)) }
            val made = carriedBody(body, replaced + (face to listOf(cap)), emptyList())
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), asked) }
        }
    }

    private fun planar(plane: Plane, target: Cylinder, a: Vertex, b: Vertex): Coedge? {
        val cut = intersect(plane, target, asked) as? SurfaceIntersection.Curves ?: return null
        return cut.curves.mapNotNull { between(it, a, b) }.singleOrNull()
    }

    private fun between(curve: Curve, a: Vertex, b: Vertex): Coedge? {
        val start = curve.parameter(a.position)
        val at = curve.parameter(b.position)
        val end = curve.period?.let { wrapped(at, start - it / 2, it) } ?: at
        val gap = maxOf(curve.point(start).distanceTo(a.position), curve.point(end).distanceTo(b.position))
        if (gap > asked.linear || start == end) return null
        return if (start < end) Coedge(Edge(curve, start, end, a, b), true) else Coedge(Edge(curve, end, start, b, a), false)
    }

    private fun align(curve: BSplineCurve, start: Vertex, end: Vertex): Coedge? {
        val reverse = curve.points.first().distanceTo(end.position) < curve.points.first().distanceTo(start.position)
        val a = if (reverse) end else start
        val b = if (reverse) start else end
        val gap = maxOf(curve.points.first().distanceTo(a.position), curve.points.last().distanceTo(b.position))
        return if (gap <= asked.linear) Coedge(Edge(curve, curve.from, curve.to, a, b), !reverse) else null
    }

    private fun rail(edge: Edge, vertices: Map<Vertex, Vertex>): Coedge {
        val a = vertices[edge.startVertex] ?: edge.startVertex
        val b = vertices[edge.endVertex] ?: edge.endVertex
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }
}

internal class CylinderTrim(cylinder: Cylinder, private val along: Vec3, private val fit: Double) {
    private val axis = cylinder.frame.z
    private val across = axis cross along
    private val origin = cylinder.frame.origin
    private val radius = cylinder.radius

    fun reaches(p: Vec3) = abs((p - origin) dot across) < radius - fit

    fun point(p: Vec3): Vec3 {
        val delta = p - origin
        val u = delta dot across
        return origin + axis * (delta dot axis) + across * u + along * sqrt((radius - u) * (radius + u))
    }

    private fun tangent(p: Vec3, d: Vec3): Vec3 {
        val delta = p - origin
        val u = d dot across
        return axis * (d dot axis) + across * u - along * (u * (delta dot across) / (delta dot along))
    }

    fun trim(curve: BSplineCurve): BSplineCurve? {
        if (curve.degree > 2 || curve.weights != null || !curve.points.all(::reaches)) return null
        val spans = curve.pieces(curve.from, curve.to).zipWithNext().flatMap { (a, b) -> spans(curve, a, b) ?: return null }
        val degree = spans.first().points.lastIndex
        val knots = listOf(curve.from) + spans.flatMap { span -> List(degree) { span.start } } + List(degree + 1) { curve.to }
        return BSplineCurve(degree, knots, listOf(spans.first().points.first()) + spans.flatMap { it.points.drop(1) })
    }

    private class Span(val start: Double, val points: List<Vec3>)

    private fun spans(curve: BSplineCurve, a: Double, b: Double): List<Span>? {
        val middle = (a + b) / 2
        val start = curve.point(a)
        val end = curve.point(b)
        // Elevating the transverse quadratic to a cubic preserves it exactly while the depth matches both tangents.
        val control = curve.point(middle) * 2.0 - (start + end) / 2.0
        val p = point(start)
        val q = point(end)
        val share = 2.0 / 3
        val points = listOf(p, p + tangent(p, control - start) * share, q + tangent(q, control - end) * share, q)
        if (fits(points)) return listOf(Span(a, points))
        if (middle <= a || middle >= b) return null
        return spans(curve, a, middle)?.let { before -> spans(curve, middle, b)?.let { before + it } }
    }

    // The squared distance to the axis lies in the hull of these Bernstein coefficients over the whole span.
    private fun fits(points: List<Vec3>): Boolean {
        val radial = points.map { (it - origin) cross axis }
        val weights = binomials(points.lastIndex)
        val product = binomials(points.lastIndex * 2)
        val lower = (radius - fit) * (radius - fit)
        val upper = (radius + fit) * (radius + fit)
        return product.indices.all { k ->
            val range = maxOf(0, k - points.lastIndex)..minOf(k, points.lastIndex)
            range.sumOf { i -> (radial[i] dot radial[k - i]) * weights[i] * weights[k - i] } / product[k] in lower..upper
        }
    }
}
