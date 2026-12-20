package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.sqrt

// When a tip sinks beneath its two bevels, the adjoining walls continue across the cap to the new cylinder.
internal class LoweredTip(body: Body, asked: Tolerance, adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }
    private val edges by lazy { SectorEdges(body, fit, adjacent) }

    fun moved(tip: Face, distance: Double): Body? {
        val surface = tip.surface as? Cylinder ?: return null
        if (!tip.forward || distance >= -fit.linear || !distance.isFinite()) return null
        val radius = surface.radius + distance
        if (radius <= fit.linear) return null
        return outcomeOf { Tooth(tip, surface.copy(radius = radius)).moved() }.orNull()
    }

    private class End(val bevel: Face, val cap: SectorSide, val inside: Map<Face, Vertex>) {
        val rim = cap.edge.curve as Circle
    }

    private class Step(val at: Vertex, val low: Vertex, val edge: Edge)
    private class Flank(val mate: Face, val replacement: Face, val post: Edge, val steps: Map<End, Step>)
    private class Cap(val old: Face, val replacement: Face, val arc: Edge)

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private inner class Tooth(val tip: Face, val target: Cylinder) {
        private val axis = target.frame.z

        fun moved(): Body? {
            val around = edges.around(tip) ?: return null
            val sides = around.filter { it.face.surface is Plane && axial(it.edge) }
            val ends = around.filter { it.face.surface is Cone && it.edge.curve is Circle }
            if (sides.size != 2 || ends.size != 2 || sides.size + ends.size != around.size) return null
            val walls = sides.map { it.face }
            val bounds = ends.mapNotNull { end(it, walls) }
            return if (bounds.size == ends.size) lowered(walls, bounds) else null
        }

        private fun axial(edge: Edge) = (edge.curve as? Line)?.let { (it.direction cross axis).length <= fit.angular } == true

        private fun end(side: SectorSide, walls: List<Face>): End? {
            val cone = side.face.surface as Cone
            if (!side.face.forward || !edges.coaxial(tip, cone) || !walls.all { edges.flatWall(it, cone) }) return null
            val around = edges.around(side.face) ?: return null
            return around.singleOrNull { edges.cap(it, cone) }?.let { bounded(side.face, walls, around, it) }
        }

        private fun bounded(bevel: Face, walls: List<Face>, around: List<SectorSide>, cap: SectorSide): End? {
            val inner = around.filter { it.face in walls }
            if (inner.size != walls.size || around.size != walls.size + 2) return null
            val roots = inner.mapNotNull { wall -> edges.shared(wall.edge, cap.edge)?.let { wall.face to it } }.toMap()
            return End(bevel, cap, roots).takeIf { roots.size == walls.size && it.rim.radius > target.radius + fit.linear }
        }

        private fun lowered(walls: List<Face>, bounds: List<End>): Body? {
            val flanks = walls.map { flank(it, bounds) ?: return null }
            val caps = bounds.map { cap(it, flanks) ?: return null }
            return assembled(walls + bounds.map { it.bevel }, flanks, caps)
        }

        private fun assembled(removed: List<Face>, flanks: List<Flank>, caps: List<Cap>): Body? {
            val changes = flanks.associate { it.mate to listOf(it.replacement) } + caps.associate { it.old to listOf(it.replacement) }
            if (changes.size != removed.size || removed.any { it in changes }) return null
            val border = flanks.map { it.post } + caps.map { it.arc }
            val band = Face(target, true, listOf(closedLoop(border, target, true)), tip.name, tip.origins)
            return edges.built(changes + removed.associateWith { emptyList<Face>() } + (tip to listOf(band)), emptyList())
        }

        private fun flank(wall: Face, bounds: List<End>): Flank? {
            val simple = wall.loops.size == 1 && wall.edges.size == 4
            if (!simple) return null
            val corners = bounds.map { it.inside.getValue(wall) }.toSet()
            val old = wall.edges.singleOrNull { it.startVertex in corners && it.endVertex in corners && axial(it) } ?: return null
            return edges.beside(wall, old)?.let { extended(wall, bounds, old, it) }
        }

        private fun extended(wall: Face, bounds: List<End>, old: Edge, mate: Face): Flank? {
            val normal = (mate.surface as? Plane)?.frame?.z ?: return null
            if (abs(normal dot axis) > fit.angular) return null
            val direction = (normal cross axis).normalized()
            val steps = bounds.associateWith { step(it, wall, direction) ?: return null }
            val post = line(steps.getValue(bounds.first()).low, steps.getValue(bounds.last()).low)
            val added = steps.values.map { it.edge } + post
            return edges.change(mate, setOf(old), added)?.let { Flank(mate, it, post, steps) }
        }

        private fun step(end: End, wall: Face, direction: Vec3): Step? {
            val at = end.inside.getValue(wall)
            val radial = at.position - end.rim.frame.origin
            val inward = if ((direction dot radial) > 0) -direction else direction
            val depth = -(inward dot radial)
            val change = (radial.length - target.radius) * (radial.length + target.radius)
            val remaining = depth * depth - change
            if (remaining <= fit.linear * fit.linear || change <= 0.0) return null
            val length = change / (depth + sqrt(remaining))
            val low = Vertex(at.position + inward * length)
            return Step(at, low, line(at, low))
        }

        // The new corners stay inside the old sector and keep the order of its endpoints.
        private fun ordered(a: Step, b: Step, origin: Vec3): Boolean {
            fun turn(u: Vertex, v: Vertex) = ((u.position - origin) cross (v.position - origin)) dot axis
            val span = turn(a.at, b.at)
            return span * turn(a.at, a.low) >= 0.0 && span * turn(a.low, b.low) > 0.0 && span * turn(b.low, b.at) >= 0.0
        }

        private fun cap(end: End, flanks: List<Flank>): Cap? {
            val (a, b) = flanks.map { it.steps.getValue(end) }
            if (!ordered(a, b, end.rim.frame.origin)) return null
            val rim = end.rim.copy(radius = target.radius)
            val arc = edges.borders.between(rim, a.low, b.low)?.edge ?: return null
            val next = edges.change(end.cap.face, setOf(end.cap.edge), listOf(a.edge, b.edge, arc))
            return next?.let { Cap(end.cap.face, it, arc) }
        }
    }
}
