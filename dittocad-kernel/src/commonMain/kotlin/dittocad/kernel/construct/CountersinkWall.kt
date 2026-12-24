package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class CountersinkWall(private val thickness: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    class Wall(val original: Face, val extended: Face)

    fun wall(face: Face): Wall? {
        val cone = face.surface as? Cone ?: return null
        if (face.forward || face.loops.size != 1) return null
        val (arcs, sides) = face.edges.partition { it.curve is Circle }
        if (arcs.size != 2 || sides.size != 2) return null
        return continued(face, cone, arcs, sides)
    }

    private fun continued(face: Face, cone: Cone, arcs: List<Edge>, sides: List<Edge>): Wall? {
        val wall = sides.map { opposite(it, face) }.distinct().singleOrNull() ?: return null
        val (lower, upper) = arcs.sortedBy { (it.curve as Circle).radius }
        return continued(face, wall, Rims(cone, lower, upper), sides)
    }

    private fun continued(face: Face, wall: Face, rims: Rims, sides: List<Edge>): Wall? {
        val floor = opposite(rims.lower, face) ?: return null
        val top = opposite(rims.upper, face) ?: return null
        val chord = floor.edges.singleOrNull { it !== rims.lower } ?: return null
        val flat = chord.curve is Line && opposite(chord, floor) === wall
        return if (flat && rims.aligned(floor, top) && rims.clear(wall)) {
            bridge(wall, top, sides.toSet() + chord)?.let { Wall(wall, it) }
        } else {
            null
        }
    }

    private fun opposite(edge: Edge, face: Face) = incident(edge).singleOrNull { it !== face && it.surface is Plane }

    private inner class Rims(private val cone: Cone, val lower: Edge, val upper: Edge) {
        private val small = lower.curve as Circle
        private val large = upper.curve as Circle
        private val rise = large.frame.origin - small.frame.origin
        private val axis = if (cone.slope > 0) cone.frame.z else -cone.frame.z

        fun aligned(floor: Face, top: Face): Boolean {
            if ((rise dot axis) <= thickness || (rise cross axis).length > fit.linear) return false
            return listOf(lower to floor, upper to top).all { (edge, plane) ->
                val rim = edge.curve as Circle
                val offset = rim.frame.origin - cone.frame.origin
                val radius = cone.radius + cone.slope * (offset dot cone.frame.z)
                val straight = (offset cross axis).length <= fit.linear && abs(radius - rim.radius) <= fit.linear
                val short = edge.end - edge.start < PI && (rim.frame.z cross axis).length <= fit.angular
                short && straight && (axis - plane.normalAtMiddleOf(edge)).length <= fit.angular
            }
        }

        // The shifted side covers the bottom segment but still cuts a chord at the shifted top.
        fun clear(wall: Face): Boolean {
            val normal = wall.normalAt(lower.midpoint)
            val radial = (axis cross normal).length
            val base = lower.startVertex.position
            val depth = small.radius * radial - (normal dot (small.frame.origin - base))
            val room = (large.radius - thickness * abs(cone.slope)) * radial
            val shift = normal dot (large.frame.origin - axis * thickness - base)
            return depth > fit.linear && depth < thickness - fit.linear && room > shift + thickness + fit.linear
        }
    }

    private fun bridge(wall: Face, top: Face, removed: Set<Edge>): Face? {
        val loop = wall.loops.singleOrNull() ?: return null
        val kept = loop.coedges.filter { it.edge !in removed }
        if (kept.size < 2 || loop.coedges.size != kept.size + removed.size) return null
        val gaps = kept.indices.filter { kept[it].endVertex !== kept[(it + 1) % kept.size].startVertex }
        val index = gaps.singleOrNull() ?: return null
        val left = kept[index]
        val right = kept[(index + 1) % kept.size]
        val a = left.endVertex
        val b = right.startVertex
        val step = b.position - a.position
        val stays = listOf(left, right).all { side ->
            val run = side.endVertex.position - side.startVertex.position
            side.edge.curve is Line && opposite(side.edge, wall) === top && (run dot step) > 0
        }
        return if (stays && step.length > fit.linear) {
            val span = Edge(Line(a.position, step.normalized()), 0.0, step.length, a, b)
            val joined = kept.take(index + 1) + Coedge(span, true) + kept.drop(index + 1)
            wall.withLoops(listOf(Loop(joined)))
        } else {
            null
        }
    }
}
