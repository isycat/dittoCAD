package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs

// Each wall runs outwards from a shaft generator to a ridge inside the two end planes.
internal class BevelledValley(
    val strip: Face,
    val shaft: Cylinder,
    private val fit: Tolerance,
    private val adjacent: (Edge) -> List<Face>,
) {
    class Border(val edge: Edge, val owner: Face, val ridge: Edge? = null)
    class Corner(val start: Vertex, val tip: Vertex, val edge: Edge, val bevel: Face)

    class Bounds(val ends: List<Border>, val sides: List<Border>) {
        val around = ends + sides
    }

    private val axis = shaft.frame.z

    private fun Edge.touches(point: Vertex) = startVertex === point || endVertex === point

    fun bounds(): Bounds? {
        val rim = strip.loops.singleOrNull()?.coedges ?: return null
        val walls = rim.filter { it.edge.curve is Line }
        val caps = rim.filter { it.edge.curve is Circle }
        if (walls.size != 2 || caps.size != 2 || walls.size + caps.size != rim.size) return null
        val sides = walls.mapNotNull { flank(it.edge) }
        val ends = caps.mapNotNull { cap(it.edge) }
        val bounds = Bounds(ends, sides)
        return bounds.takeIf { it.around.map { border -> border.owner }.toSet().size == rim.size }
    }

    private fun cap(edge: Edge): Border? {
        val cap = adjacent(edge).singleOrNull { it !== strip && it.surface is Plane } ?: return null
        val normal = (cap.surface as Plane).frame.z
        val circle = edge.curve as Circle
        val centered = (axis cross normal).length <= fit.angular && shaft.frame.offAxis(circle.frame.origin) <= fit.linear
        return if (centered && edge.end - edge.start < PI) Border(edge, cap) else null
    }

    private fun axial(edge: Edge) = (edge.curve as? Line)?.let { (it.direction cross axis).length <= fit.angular } == true

    private fun flank(edge: Edge): Border? {
        val wall = adjacent(edge).singleOrNull { it !== strip && it.surface is Plane } ?: return null
        val normal = (wall.surface as Plane).frame.z
        if (!axial(edge) || abs(normal dot axis) > fit.angular || !quadrilateral(wall)) return null
        val ridge = wall.edges.singleOrNull { it !== edge && axial(it) } ?: return null
        return if (inside(edge, ridge)) Border(edge, wall, ridge) else null
    }

    private fun inside(edge: Edge, ridge: Edge): Boolean {
        val a = edge.startVertex.position dot axis
        val b = edge.endVertex.position dot axis
        return listOf(ridge.startVertex, ridge.endVertex).all {
            val value = it.position dot axis
            value > minOf(a, b) + fit.linear && value < maxOf(a, b) - fit.linear
        }
    }

    fun corner(end: Border, side: Border): Corner? {
        val start = listOf(end.edge.startVertex, end.edge.endVertex).singleOrNull { side.edge.touches(it) } ?: return null
        val edge = side.owner.edges.singleOrNull { it !== side.edge && it.touches(start) } ?: return null
        val bevel = adjacent(edge).singleOrNull { it !== side.owner && it.surface is Cone } ?: return null
        val tip = if (edge.startVertex === start) edge.endVertex else edge.startVertex
        val corner = Corner(start, tip, edge, bevel)
        return corner.takeIf { side.ridge?.touches(tip) == true && bevelled(end, it) }
    }

    private fun bevelled(end: Border, corner: Corner): Boolean {
        val cone = corner.bevel.surface as Cone
        val origin = (end.edge.curve as Circle).frame.origin
        if ((axis cross cone.frame.z).length > fit.angular || cone.frame.offAxis(origin) > fit.linear) return false
        val offset = corner.tip.position - corner.start.position
        val radial = corner.start.position - origin
        val outward = (offset dot radial.normalized()) > fit.linear
        return outward && corner.bevel.forward && triangular(corner.bevel)
    }

    fun ordered(end: Border, first: Vertex, second: Vertex, start: Vertex, finish: Vertex): Boolean {
        val origin = (end.edge.curve as Circle).frame.origin
        fun turn(a: Vertex, b: Vertex) = ((a.position - origin) cross (b.position - origin)) dot axis
        return turn(first, second) * turn(start, finish) > 0.0
    }

    fun quadrilateral(face: Face): Boolean {
        val fourEdges = face.edges.size == 4
        return fourEdges && face.loops.size == 1
    }

    private fun triangular(face: Face): Boolean {
        val threeEdges = face.edges.size == 3
        return threeEdges && face.loops.size == 1
    }
}
