package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

// When a valley rises past both ridges the two walls bound the opposite side of the same plane.
internal class CrossedRidges(
    private val body: Body,
    private val asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit by lazy { asked.over(body) }

    fun moved(name: FaceName, distance: Double): Body? {
        val strip = body.faceCalled(name)?.takeIf { it.forward } ?: return null
        val from = strip.surface as? Cylinder ?: return null
        val radius = (from.radius + distance).takeIf { it.isFinite() && it > fit.linear && abs(distance) > fit.linear } ?: return null
        val rim = strip.loops.singleOrNull()?.coedges ?: return null
        val edges = rim.filter { it.edge.curve is Line }
        val arcs = rim.filter { it.edge.curve is Circle }
        if (edges.size != 2 || arcs.size != 2 || edges.size + arcs.size != rim.size) return null
        val sides = rim.associateWith { use -> neighbours(use.edge).singleOrNull { it !== strip } ?: return null }
        val turn = Crossing(strip, from, from.copy(radius = radius))
        return if (sides.values.toSet().size == rim.size) turn.built(rim, edges, arcs, sides) else null
    }

    private inner class Crossing(val strip: Face, val start: Cylinder, val stop: Cylinder) {
        private val axis = start.frame.z
        private val grows = stop.radius > start.radius
        private val rise = (stop.radius - start.radius) * (stop.radius + start.radius)

        fun built(rim: List<Coedge>, edges: List<Coedge>, arcs: List<Coedge>, sides: Map<Coedge, Face>): Body? {
            val ends = arcs.map { sides.getValue(it) }
            if (!ends.all { face -> (face.surface as? Plane)?.let { (it.frame.z cross axis).length <= fit.angular } == true }) return null
            return across(rim, edges, sides, ends)
        }

        private fun across(rim: List<Coedge>, edges: List<Coedge>, sides: Map<Coedge, Face>, ends: List<Face>): Body? {
            val runs = edges.flatMap { use -> bridge(use, sides.getValue(use), ends) ?: return null }
                .associateBy { it.startVertex }
            if (runs.size != rim.size || rim.any { it.startVertex !in runs }) return null
            return replaced(rim, sides, runs)
        }

        private fun replaced(rim: List<Coedge>, sides: Map<Coedge, Face>, runs: Map<Vertex, Coedge>): Body? {
            val lifted = rim.associateWith { use ->
                val a = runs.getValue(use.startVertex).endVertex
                val b = runs.getValue(use.endVertex).endVertex
                if (use.edge.curve is Line) line(a, b) else arc(use, a, b) ?: return null
            }
            val top = Face(stop, strip.forward, listOf(Loop(rim.map(lifted::getValue))), strip.name, strip.origins)
            val changes = rim.associate { use ->
                val neighbour = sides.getValue(use)
                val path = listOf(runs.getValue(use.endVertex), lifted.getValue(use).reversed(), runs.getValue(use.startVertex).reversed())
                neighbour to listOf(changed(neighbour, use.edge, path))
            }
            val made = carriedBody(body, changes + (strip to listOf(top)), emptyList())
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun changed(old: Face, edge: Edge, across: List<Coedge>): Face {
            val replaced = if (grows) emptySet() else setOf(across.first().edge, across.last().edge)
            val loops = old.loops.map { loop ->
                val path = loop.coedges.flatMap { use ->
                    when (use.edge) {
                        edge -> if (grows) across else listOf(across[1])
                        in replaced -> emptyList()
                        else -> listOf(use)
                    }
                }
                Loop(path)
            }
            return if (edge.curve is Circle) old.withLoops(loops) else Face(old.surface, !old.forward, loops, old.name, old.origins)
        }

        private fun bridge(use: Coedge, wall: Face, ends: List<Face>): List<Coedge>? {
            if (!parallelWall(wall)) return null
            val ridge = wall.loops.singleOrNull()?.coedges?.singleOrNull {
                it.edge !== use.edge && axial(it.edge)
            }?.edge ?: return null
            if (!axial(use.edge) || !between(use.startVertex, use.endVertex, ridge)) return null
            val delta = displacement(use.edge.midpoint, ridge.midpoint) ?: return null
            return listOf(use.startVertex, use.endVertex).map { v ->
                val goal = v.position + delta
                if (grows) line(v, Vertex(goal)) else existing(wall, ends, v, goal) ?: return null
            }
        }

        private fun parallelWall(face: Face) = (face.surface as? Plane)?.let { abs(it.frame.z dot axis) <= fit.angular } == true

        private fun axial(edge: Edge) = (edge.curve as? Line)?.let { (it.direction cross axis).length <= fit.angular } == true

        private fun between(a: Vertex, b: Vertex, ridge: Edge): Boolean {
            val x = a.position dot axis
            val y = b.position dot axis
            return listOf(ridge.startVertex, ridge.endVertex).all { v ->
                val h = v.position dot axis
                minOf(x, y) + fit.linear < h && h < maxOf(x, y) - fit.linear
            }
        }

        // The second intersection is on the other side of the closest approach to the axis.
        private fun displacement(p: Vec3, crest: Vec3): Vec3? {
            val off = crest - p
            val transverse = off - axis * (off dot axis)
            val width = transverse.length
            if (width <= fit.linear) return null
            val direction = transverse / width
            val along = (p - start.frame.origin) dot direction
            val square = along * along + rise
            if (square <= fit.linear * fit.linear || (along > 0) != grows) return null
            val root = sqrt(square)
            val travel = rise / (along + if (grows) root else -root)
            return (direction * travel).takeIf { travel > width + fit.linear }
        }

        private fun existing(wall: Face, ends: List<Face>, vertex: Vertex, target: Vec3): Coedge? {
            val match = wall.loops.single().coedges.singleOrNull { use ->
                val v = when (vertex) {
                    use.startVertex -> use.endVertex
                    use.endVertex -> use.startVertex
                    else -> return@singleOrNull false
                }
                use.edge.curve is Line && v.position.distanceTo(target) <= fit.linear
            } ?: return null
            if (neighbours(match.edge).none { it in ends }) return null
            return if (match.startVertex === vertex) match else match.reversed()
        }

        private fun arc(use: Coedge, a: Vertex, b: Vertex): Coedge? {
            val edge = use.edge
            val circle = (edge.curve as Circle).copy(radius = stop.radius)
            val (p, q) = if (use.forward) a to b else b to a
            val lo = edge.start + turn(circle, edge.startVertex, p)
            val hi = edge.end + turn(circle, edge.endVertex, q)
            if (hi - lo <= fit.angular || circle.period - (hi - lo) <= fit.angular) return null
            if (circle.point(lo).distanceTo(p.position) > fit.linear || circle.point(hi).distanceTo(q.position) > fit.linear) return null
            return Coedge(Edge(circle, lo, hi, p, q), use.forward)
        }

        private fun turn(circle: Circle, a: Vertex, b: Vertex): Double {
            val p = a.position - circle.frame.origin
            val q = b.position - circle.frame.origin
            return atan2((p cross q) dot circle.frame.z, p dot q)
        }

        private fun line(a: Vertex, b: Vertex): Coedge {
            val d = b.position - a.position
            return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
        }
    }
}
