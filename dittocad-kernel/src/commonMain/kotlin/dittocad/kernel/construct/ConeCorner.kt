package dittocad.kernel.construct

import dittocad.kernel.blend.meet
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI

internal class ConeCorner(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit = asked.over(body)

    // The conical patch has one edge on the cap and one on each flat.
    private val sides = 3

    fun moved(face: Face, distance: Double): Body? {
        val cone = face.surface as? Cone ?: return null
        val triangle = face.edges.size == sides && face.loops.size == 1
        if (!face.forward || distance <= fit.linear || !triangle) return null
        return walls(face)?.let { around ->
            corner(cone, around)?.takeIf { point ->
                val reach = cone.signedDistance(point.position)
                reach > fit.linear && reach <= distance
            }?.let { joined(face, around, it) }
        }
    }

    private fun walls(face: Face): Map<Edge, Face>? {
        val walls = face.edges.associateWith { edge ->
            adjacent(edge).singleOrNull { it !== face && it.surface is Plane } ?: return null
        }
        return walls.takeIf { it.values.distinct().size == sides }
    }

    // On the triangle between the flats and the circular rim the greatest cone distance is at the sharp vertex.
    private fun corner(cone: Cone, walls: Map<Edge, Face>): Vertex? {
        val rim = walls.keys.singleOrNull { it.curve is Circle } ?: return null
        val arc = rim.curve as Circle
        if (rim.end - rim.start >= PI || (arc.frame.z cross cone.frame.z).length > fit.angular) return null
        val cap = walls.getValue(rim)
        val flats = walls.filterKeys { it !== rim }
        val facing = (cap.normalAtMiddleOf(rim) dot cone.frame.z) * cone.slope < 0.0
        if (!facing || flats.any { (edge, flat) -> !tangent(rim, edge, flat) }) return null
        val (left, right) = flats.values.toList()
        val point = meet(cap.surface as Plane, left.surface as Plane, right.surface as Plane)
        val distinct = walls.keys.none { edge ->
            listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(point) <= fit.linear }
        }
        return Vertex(point).takeIf { point.isFinite && distinct }
    }

    private fun tangent(rim: Edge, edge: Edge, wall: Face): Boolean {
        val arc = rim.curve as Circle
        val tip = listOf(edge.startVertex, edge.endVertex).singleOrNull { it === rim.startVertex || it === rim.endVertex } ?: return false
        val contact = arc.frame.origin + wall.normalAtMiddleOf(edge) * arc.radius
        return contact.distanceTo(tip.position) <= fit.linear
    }

    private fun joined(face: Face, walls: Map<Edge, Face>, apex: Vertex): Body? {
        val spokes = face.loops.single().coedges.associate { use ->
            val start = use.startVertex
            val span = apex.position - start.position
            start to Edge(Line(start.position, span.normalized()), 0.0, span.length, start, apex)
        }
        return body.withCorner(face, walls, spokes, fit)
    }
}
