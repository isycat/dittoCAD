package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.atan2

internal object WideRounds {
    fun restore(body: Body, was: Body, rounds: List<Round>, radius: Double?, tolerance: Tolerance): Body =
        rounds.fold(body) { on, round -> laidAgain(on, was, round, radius ?: round.radius, tolerance) ?: on }

    fun laidAgain(
        body: Body,
        was: Body,
        round: Round,
        radius: Double,
        tolerance: Tolerance,
        incident: (Vertex) -> List<Edge> = body::edgesEnding,
    ): Body? {
        val end = body.faceCalled(Wedges.endNameOf(round.face)) ?: return null
        val old = was.faceCalled(round.face) ?: return null
        val strip = Strip.of(body, end, round, tolerance) ?: return null
        val corners = strip.corners(incident) ?: return null
        val section = strip.fit(radius, corners) ?: return null
        return strip.replace(body, old, corners, section)?.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance).isEmpty() }
    }

    fun rides(made: Body, bare: Body, rounds: List<Round>, tolerance: Tolerance): Boolean = rounds.all { round ->
        val end = bare.faceCalled(Wedges.endNameOf(round.face)) ?: return@all true
        val face = made.faceCalled(round.face) ?: return@all false
        val point = end.edges.first().midpoint
        val out = end.normalAt(point).let { if (round.arc.convex) it else -it }
        if (face.surface !is Cylinder) return@all false
        listOf(round.sides.first, round.sides.second).all { names ->
            face.edges.any { edge ->
                edge.curve is Line && ((edge.midpoint - point) dot out) <= tolerance.linear &&
                    made.facesOn(edge).any { wall -> wall !== face && names.any { it in wall.origins } }
            }
        }
    }

    private class Rail(val edge: Edge, val radial: Vec3)
    private class Corner(val rail: Rail, val vertex: Vertex, val run: Edge, val foot: Vertex)
    private class Section(val centre: Vec3, val radius: Double)

    private class Strip(
        private val end: Face,
        private val rails: List<Rail>,
        private val far: Vec3,
        private val axis: Vec3,
        private val tolerance: Tolerance,
    ) {
        private val origin = rails.first().edge.midpoint
        private val across = (axis cross far).normalized()
        private val normals = rails.map { Vec2(it.radial dot across, it.radial dot far) }
        private val levels = rails.map { (it.edge.midpoint - origin) dot it.radial }

        fun corners(incident: (Vertex) -> List<Edge>): List<Corner>? = rails.flatMap { rail ->
            listOf(rail.edge.startVertex, rail.edge.endVertex).map { vertex ->
                val run = incident(vertex).singleOrNull { it !in end.edges } ?: return null
                if (run.curve !is Line) return null
                val foot = if (run.startVertex === vertex) run.endVertex else run.startVertex
                Corner(rail, vertex, run, foot)
            }
        }

        // At fixed radius each wall offsets by that radius. At fixed end the radius is minus the centre's height.
        fun fit(radius: Double, corners: List<Corner>): Section? {
            val centre = solve(normals, levels.map { it - radius })
            if (centre != null) {
                val fixed = Section(centre, radius)
                if (holds(fixed, corners)) return fixed
            }
            val under = solve(normals.map { it - Vec2(0.0, 1.0) }, levels) ?: return null
            return Section(under, (origin - under) dot far).takeIf { it.radius > tolerance.linear && holds(it, corners) }
        }

        private fun solve(rows: List<Vec2>, distances: List<Double>): Vec3? {
            val (a, b) = rows
            val det = a cross b
            if (abs(det) <= tolerance.angular * a.length * b.length) return null
            val (p, q) = distances
            return origin + across * ((p * b.y - q * a.y) / det) + far * ((q * a.x - p * b.x) / det)
        }

        private fun contact(section: Section, corner: Corner): Vec3 =
            section.centre + corner.rail.radial * section.radius + axis * ((corner.vertex.position - origin) dot axis)

        private fun holds(section: Section, corners: List<Corner>): Boolean = corners.all { corner ->
            val at = contact(section, corner)
            corner.run.distanceTo(at) <= tolerance.linear && at.distanceTo(corner.foot.position) > tolerance.linear
        }

        fun replace(body: Body, old: Face, corners: List<Corner>, section: Section): Body? {
            val vertices = corners.associate { it.vertex to Vertex(contact(section, it)) }
            val changes = (end.edges + corners.map { it.run }).associateWith { edge ->
                val a = vertices[edge.startVertex] ?: edge.startVertex
                val b = vertices[edge.endVertex] ?: edge.endVertex
                if (edge in end.edges && rails.none { it.edge === edge }) {
                    arc(section, a, b)
                } else {
                    val delta = b.position - a.position
                    if (delta.length <= tolerance.linear) return null
                    Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
                }
            }
            val surface = Cylinder(Frame(section.centre, far, across), section.radius)
            val affected = changes.keys.flatMap(body::facesOn).distinct()
            val replaced = affected.associateWith { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> changes[use.edge]?.let { use.copy(edge = it) } ?: use })
                }
                val next = if (face === end) Face(surface, old.forward, loops, old.name, old.origins) else face.withLoops(loops)
                listOf(next)
            }
            return carriedBody(body, replaced, emptyList())
        }

        private fun arc(section: Section, a: Vertex, b: Vertex): Edge {
            val centre = section.centre + axis * ((a.position - origin) dot axis)
            val angle = { v: Vec3 -> atan2(v dot across, v dot far) }
            val start = angle(a.position - centre)
            val finish = angle(b.position - centre)
            val sign = if (finish > start) 1.0 else -1.0
            val circle = Circle(Frame(centre, far, across * sign), section.radius)
            return Edge(circle, start * sign, finish * sign, a, b)
        }

        companion object {
            fun of(body: Body, end: Face, round: Round, tolerance: Tolerance): Strip? {
                if (end.surface !is Plane || end.loops.size != 1 || end.edges.any { it.curve !is Line }) return null
                val walls = end.edges.associateWith { edge -> body.facesOn(edge).singleOrNull { it !== end } ?: return null }
                if (walls.values.any { it.surface !is Plane }) return null
                val sign = if (round.arc.convex) 1.0 else -1.0
                val rails = railsOf(round, walls, sign) ?: return null
                val axis = (rails.first().edge.curve as Line).direction
                val far = end.normalAt(rails.first().edge.midpoint) * sign
                val ends = walls.filterKeys { edge -> rails.none { it.edge === edge } }
                val square = ends.size == rails.size && ends.all { (edge, face) ->
                    (face.normalAt(edge.midpoint) cross axis).length <= tolerance.angular
                }
                val straight = abs(axis dot far) <= tolerance.angular && rails.all { abs(it.radial dot axis) <= tolerance.angular }
                return if (square && straight) Strip(end, rails, far, axis, tolerance) else null
            }

            private fun railsOf(round: Round, walls: Map<Edge, Face>, sign: Double): List<Rail>? {
                val rails = listOf(round.sides.first, round.sides.second).map { names ->
                    val edge = walls.keys.singleOrNull { edge -> names.any { it in walls.getValue(edge).origins } } ?: return null
                    Rail(edge, walls.getValue(edge).normalAt(edge.midpoint) * sign)
                }
                return rails.takeUnless { it.first().edge === it.last().edge }
            }
        }
    }
}
