package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

private typealias Rails = Set<Edge>

internal class FoldedRounds(
    private val body: Body,
    private val wall: Double,
    private val part: Set<Face>,
    move: OffsetMove,
    private val fit: Tolerance,
) {
    private val closing = part.filter(move::closesUp).toSet()

    fun reduced(): Body? {
        val lost = part.asSequence().filterNot { it in closing }.mapNotNull { face -> rails(face)?.let { face to it } }.toMap()
        if (lost.isEmpty()) return null
        val byName = lost.mapKeys { it.key.name }
        return Collapse(body, closing + lost.keys, fit.linear) { f, e -> byName[f.name]?.let { e in it } }.result()
    }

    private fun rails(face: Face): Rails? {
        if (face.loops.size != 1) return null
        return when (val surface = face.surface) {
            is BSplineSurface -> {
                val supports = continued(face) ?: joined(face)
                supports?.takeIf { surface.foldsOffset(if (face.forward) -wall else wall) }
            }
            is Torus -> spindle(face, surface)
            else -> null
        }
    }

    private fun side(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    private fun continued(face: Face): Rails? {
        val edges = face.loops.single().coedges.map { it.edge }
        val simple = edges.size == 4 && edges.toSet().size == edges.size
        if (!simple) return null
        val end = edges.indexOfFirst { e ->
            val arc = e.curve as? Circle
            val closes = arc != null && arc.radius < wall && side(face, e) in closing
            closes && (face.normalAt(e.midpoint) dot (e.midpoint - arc.frame.origin)) > 0
        }
        if (end < 0) return null
        val guide = edges[end].curve as Circle
        val far = edges[(end + 2) % edges.size]
        val rails = edges.filterIndexed { i, _ -> i % 2 != end % 2 }.toSet()
        val walls = rails.mapNotNull { side(face, it) }.toSet()
        val across = opposite(guide, far, face, walls)
        return rails.takeIf { walls.size == 2 && across && touches(guide, walls) }
    }

    private fun touches(arc: Circle, walls: Set<Face>): Boolean = walls.all { side ->
        val sign = if (side.forward) 1.0 else -1.0
        abs(side.surface.signedDistance(arc.frame.origin) * sign + arc.radius) <= fit.linear
    }

    private fun opposite(arc: Circle, far: Edge, face: Face, walls: Set<Face>): Boolean {
        val other = far.curve as? Circle
        if (other != null) return abs(other.radius - arc.radius) <= fit.linear && touches(other, walls)
        val next = side(face, far) ?: return false
        return when (val support = next.surface) {
            is Torus -> next in closing && abs(support.minor - arc.radius) <= fit.linear
            is Cylinder -> next.forward && walls.any { end ->
                val turn = end.surface as? Torus
                val matching = turn != null && !end.forward && abs(turn.minor - arc.radius) <= fit.linear
                matching && abs(turn.major - turn.minor - support.radius) <= fit.linear
            }
            else -> false
        }
    }

    // Opposite concave sides meet on the surviving barrel when the smaller convex cylinder closes.
    private fun joined(face: Face): Rails? {
        val links = face.edges.associateWith { side(face, it) }
        val rails = links.filter { (edge, side) ->
            val radius = (edge.curve as? Circle)?.radius
            val concave = side != null && !side.forward && (side.surface is Cylinder || side.surface is Torus)
            concave && radius != null && radius < wall
        }
        val supports = (links - rails.keys).values.filterNotNull().toSet()
        val closed = supports.singleOrNull { it in closing }?.surface as? Cylinder
        if (rails.size != 2 || supports.size != 2 || closed == null) return null
        val rest = supports.single { it !in closing }
        val shaft = rest.surface as? Cylinder
        val torus = rails.values.singleOrNull { it?.surface is Torus }?.surface as? Torus
        val cove = rails.values.singleOrNull { it?.surface is Cylinder }?.surface as? Cylinder
        if (shaft == null || torus == null || cove == null) return null
        val arcs = rails.keys.map { it.curve as Circle }
        val same = arcs.all { abs(it.radius - closed.radius) <= fit.linear }
        return rails.keys.takeIf { same && rest.forward && torus.commonContact(shaft, cove, fit) != null }
    }

    // As the offset pin closes, its concave return would extend through its axis.
    private fun spindle(face: Face, ring: Torus): Rails? {
        val turns = !face.forward && ring.major < ring.minor + wall && face.edges.size == 4
        if (!turns) return null
        val sides = face.edges.associateWith { side(face, it) }
        val pin = sides.values.singleOrNull { it in closing && it?.surface is Cylinder } ?: return null
        val bowl = sides.filterValues { it != null && it.surface is Cylinder && !it.forward }.keys.singleOrNull()
        val cap = sides.filterValues { it?.surface is Plane && it in body.facesBeside(pin) }.keys.singleOrNull()
        val end = cap?.let { sides[it] }
        val beyond = end != null && movedPast(end, ring)
        val holds = beyond && touches(pin.surface as Cylinder, ring)
        return if (holds && bowl != null) setOf(cap, bowl) else null
    }

    private fun touches(cylinder: Cylinder, ring: Torus): Boolean {
        val aligned = (cylinder.frame.z cross ring.frame.z).length <= fit.angular
        val centered = ((cylinder.frame.origin - ring.frame.origin) cross ring.frame.z).length <= fit.linear
        return aligned && centered && abs(cylinder.radius + ring.minor - ring.major) <= fit.linear
    }

    private fun movedPast(end: Face, ring: Torus): Boolean {
        val normal = end.normalAt(ring.frame.origin)
        val plane = end.surface as Plane
        val extent = (plane.frame.origin - ring.frame.origin) dot normal
        return abs(normal dot ring.frame.z) <= fit.angular && extent > fit.linear && extent < wall - fit.linear
    }
}
