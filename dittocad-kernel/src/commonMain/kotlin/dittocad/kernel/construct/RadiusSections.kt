package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs

// Where a round shrinks between two bevels, each rail leaves its old corner and ends partway across a cone.
internal class RadiusSections(
    private val body: Body,
    private val face: Face,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val borders = RoundBorders(tolerance)

    fun resized(radius: Double): Body? {
        val old = face.surface as? Cylinder ?: return null
        if (!radius.isFinite() || radius <= tolerance.linear || radius >= old.radius) return null
        val rails = face.edges.filter { it.curve is Line }
        val sections = face.edges.filter { it.curve is Circle }
        if (rails.size != 2 || sections.size != 2 || face.edges.size != rails.size + sections.size) return null
        return walls()?.let { walls ->
            shifted(old, rails, walls, radius)?.let { moved -> Patch(old, moved, walls).made(sections) }
        }
    }

    private fun walls(): Map<Edge, Face>? {
        val walls = face.edges.associateWith { edge -> neighbours(edge).singleOrNull { it !== face } ?: return null }
        return walls.takeIf { it.values.toSet().size == it.size }
    }

    private fun shifted(old: Cylinder, rails: List<Edge>, walls: Map<Edge, Face>, radius: Double): Cylinder? {
        val (a, b) = rails.map { rail ->
            val plane = walls.getValue(rail).surface as? Plane ?: return null
            val normal = old.normal(old.parameters(rail.midpoint))
            if ((normal cross plane.frame.z).length > tolerance.angular) return null
            normal
        }
        val sum = a + b
        if (sum.length <= tolerance.angular) return null
        // At both contacts n·shift = old radius minus new radius. The axis stays in the section's bisector plane.
        val shift = sum * (2.0 * (old.radius - radius) / (sum dot sum))
        return Cylinder(old.frame.copy(origin = old.frame.origin + shift), radius)
    }

    private inner class Patch(val old: Cylinder, val moved: Cylinder, val walls: Map<Edge, Face>) {
        fun made(sections: List<Edge>): Body? {
            val joined = sections.flatMap { edge ->
                val cone = walls.getValue(edge).surface as? Cone ?: return null
                if (!conicalEnd(cone, edge)) return null
                listOf(edge.startVertex, edge.endVertex).map { v ->
                    v to (connect(v, edge, cone) ?: return null)
                }
            }.toMap()
            val uses = walls.mapValues { (edge, wall) ->
                val from = joined[edge.startVertex]?.endVertex ?: return null
                val to = joined[edge.endVertex]?.endVertex ?: return null
                changed(edge, wall, from, to) ?: return null
            }
            val changed = (walls.values + face).associateWith { side ->
                val loops = side.loops.map { loop ->
                    val usesOnLoop = loop.coedges.flatMap { use ->
                        val next = uses[use.edge] ?: return@flatMap listOf(use)
                        val middle = if (use.forward) next else next.reversed()
                        if (side === face) {
                            listOf(middle)
                        } else {
                            listOf(joined.getValue(use.startVertex), middle, joined.getValue(use.endVertex).reversed())
                        }
                    }
                    Loop(usesOnLoop)
                }
                listOf(Face(if (side === face) moved else side.surface, side.forward, loops, side.name, side.origins))
            }
            return carriedBody(body, changed, emptyList())
        }

        private fun conicalEnd(cone: Cone, edge: Edge): Boolean {
            val axis = old.frame.z
            return abs(cone.slope) > tolerance.angular && (cone.frame.z cross axis).length <= tolerance.angular &&
                ((cone.frame.origin - old.frame.origin) cross axis).length <= tolerance.linear && edge.end - edge.start < PI
        }

        // The new end is the unique point of the new ruling on the cone's positive nappe.
        private fun connect(v: Vertex, section: Edge, cone: Cone): Coedge? {
            val rail = body.edgesEnding(v).singleOrNull { it in walls && it.curve is Line } ?: return null
            val p = v.position
            val foot = moved.point(old.parameters(p))
            if (((foot - p) dot (section.midpoint - p)) <= 0.0) return null
            val offset = foot - cone.frame.origin
            val along = (((offset cross cone.frame.z).length - cone.radius) / cone.slope) - (offset dot cone.frame.z)
            val end = Vertex(foot + cone.frame.z * along)
            val crossing = borders.crossing(walls.getValue(rail).surface, cone, v, end) ?: return null
            return borders.between(crossing, v, end)
        }

        private fun changed(edge: Edge, wall: Face, from: Vertex, to: Vertex): Coedge? {
            val line = edge.curve as? Line
            val curve = if (line == null) {
                borders.crossing(moved, wall.surface, from, to) ?: return null
            } else {
                if (((to.position - from.position) dot line.direction) <= tolerance.linear) return null
                Line(from.position, line.direction)
            }
            return borders.between(curve, from, to)
        }
    }
}
