package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

// When a blade moves past the widest circle of its hub, its straight wall continues underneath the two tapers.
internal class TaperedHub(
    private val body: Body,
    private val face: Face,
    private val fit: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val normal = face.normalAt(face.edges.first().midpoint)

    fun moved(distance: Double): Body? {
        val profile = outline(distance) ?: return null
        val raised = Prisms.of(face.withLoops(listOf(profile)), distance, face.name.value, fit).orNull() ?: return null
        val joined = Booleans.union(body, raised, fit).orNull() ?: return null
        return named(joined, distance)?.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    fun outline(distance: Double): Loop? {
        val loop = face.loops.singleOrNull()?.takeIf { distance > fit.linear && face.surface is Plane } ?: return null
        return across(loop, distance) ?: across(loop.reversed(), distance)?.reversed()
    }

    private fun across(loop: Loop, distance: Double): Loop? {
        val uses = loop.coedges
        val walls = uses.map { use -> neighbours(use.edge).singleOrNull { it !== face } ?: return null }
        val candidates = uses.indices.filter { i ->
            walls[i].surface is Cone && walls[(i + 1) % uses.size].surface is Cone && walls[(i + 2) % uses.size].surface is Plane
        }
        return candidates.singleOrNull()?.let { over(uses, walls, it, distance) }
    }

    private fun over(uses: List<Coedge>, walls: List<Face>, i: Int, distance: Double): Loop? {
        val previous = (i + uses.lastIndex) % uses.size
        val rim = uses.drop(previous) + uses.take(previous)
        val tapers = listOf(walls[i], walls[(i + 1) % uses.size])
        val replaced = tapers.size + 2
        if (rim.size <= replaced) return null
        val (side, first, second, straight) = rim
        val wall = walls[(i + 2) % uses.size].surface as Plane
        val upright = straight.edge.curve is Line && abs(wall.frame.z dot normal) <= fit.angular
        val cuts = tapers.zip(listOf(first, second)).toMap()
        if (!upright || !passed(cuts, wall, distance)) return null
        return clipped(side, wall)?.let { cut -> continued(cut, straight, rim.drop(replaced)) }
    }

    private fun continued(cut: Coedge, straight: Coedge, rest: List<Coedge>): Loop? {
        val from = cut.endVertex
        val to = straight.endVertex
        val along = to.position - from.position
        val leg = to.position - straight.startVertex.position
        if ((leg dot along) <= (leg dot leg) || (leg.normalized() cross along.normalized()).length > fit.angular) return null
        val run = Coedge(Edge(Line(from.position, along.normalized()), 0.0, along.length, from, to), true)
        return Loop(listOf(cut, run) + rest)
    }

    private fun passed(tapers: Map<Face, Coedge>, wall: Plane, distance: Double): Boolean {
        val at = tapers.values.first().endVertex
        val edge = body.edgesEnding(at).singleOrNull { neighbours(it).containsAll(tapers.keys) } ?: return false
        val circle = edge.curve as? Circle ?: return false
        return coaxial(circle, tapers, wall) && pastRim(circle, edge, wall, at.position, distance)
    }

    private fun coaxial(circle: Circle, tapers: Map<Face, Coedge>, wall: Plane): Boolean {
        val axis = circle.frame.z
        val centre = circle.frame.origin
        val aligned = abs(normal dot axis) <= fit.angular && abs(wall.frame.z dot axis) <= fit.angular
        val heights = tapers.values.map { (it.edge.midpoint - centre) dot axis }
        val straddles = heights.first() * heights.last() < 0.0
        return aligned && straddles && tapers.all { (taper, use) ->
            val cone = taper.surface as Cone
            val offset = cone.frame.origin - centre
            val concentric = (cone.frame.z cross axis).length <= fit.angular && (offset cross axis).length <= fit.linear
            val into = use.edge.midpoint - centre
            taper.forward && concentric && (into dot cone.frame.z) * cone.slope < 0.0
        }
    }

    private fun pastRim(circle: Circle, edge: Edge, wall: Plane, at: Vec3, distance: Double): Boolean {
        val centre = circle.frame.origin
        val gap = wall.signedDistance(centre)
        if (abs(gap) >= circle.radius) return false
        val along = (at - centre) dot normal
        val reach = sqrt((circle.radius - abs(gap)) * (circle.radius + abs(gap)))
        if (along <= 0.0 || reach <= along + fit.linear || reach >= along + distance - fit.linear) return false
        val stop = centre + normal * reach - wall.frame.z * gap
        return edge.passing(stop, fit.linear) != null
    }

    private fun clipped(use: Coedge, wall: Plane): Coedge? {
        val edge = use.edge
        val contact = curveSurfaceContact(edge.curve, edge.start, edge.end, wall, Tolerance.DEFAULT)
        val t = contact.parameters.singleOrNull() ?: return null
        val tip = Vertex(edge.curve.point(t))
        if (edge.passing(tip.position, fit.linear) == null) return null
        val short = if (use.forward) {
            Edge(edge.curve, edge.start, t, edge.startVertex, tip)
        } else {
            Edge(edge.curve, t, edge.end, tip, edge.endVertex)
        }
        return Coedge(short, use.forward)
    }

    private fun named(joined: Body, distance: Double): Body? {
        val role = FaceName("${face.name.value}.${ExtrusionRoles.TOP}")
        val cap = joined.facesAnswering(role).singleOrNull() ?: return null
        val from = face.edges.first().midpoint
        val height = (cap.edges.first().midpoint - from) dot normal
        val raised = Face(cap.surface, cap.forward, cap.loops, face.name, cap.origins - role + face.origins)
        val remnants = joined.facesAnswering(face.name).filterNot { it === cap }
        val changed = remnants.mapIndexed { i, part ->
            val name = FaceName("${face.name.value}~base$i")
            if (joined.faceNamed(name) != null) return null
            part to listOf(Face(part.surface, part.forward, part.loops, name, part.origins - face.origins))
        }.toMap()
        return if (abs(height - distance) <= fit.linear) carriedBody(joined, changed + (cap to listOf(raised)), emptyList()) else null
    }
}
