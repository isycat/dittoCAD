package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

internal class RadialEnds(
    private val face: Face,
    private val landing: Cylinder,
    private val walls: Map<Edge, Face>,
    private val tolerance: Tolerance,
) {
    private val axis = landing.frame.z
    private val radius = landing.radius
    private val change = radius - (face.surface as Cylinder).radius
    private val panels = mutableListOf<Face>()
    private val paths = mutableMapOf<Edge, List<Coedge>>()

    fun moved(join: (Face, List<Face>, Map<Edge, List<Coedge>>) -> Body?): Body? {
        val loops = face.loops.map { loop ->
            val single = loop.coedges.singleOrNull()
            if (single == null) strip(loop.coedges) ?: return null else ring(single) ?: return null
        }
        val cap = Face(landing, face.forward, loops, face.name, face.origins)
        return join(cap, panels, paths)
    }

    private fun ring(use: Coedge): Loop? {
        val edge = use.edge
        val circle = edge.curve as? Circle ?: return null
        if (!edge.isClosed || !parallel(circle.frame.z) || landing.frame.offAxis(circle.frame.origin) > tolerance.linear) return null
        val moved = circle.copy(radius = radius)
        val corner = Vertex(moved.point(edge.start))
        val top = Coedge(Edge(moved, edge.start, edge.end, corner, corner), use.forward)
        return if (edge in walls) {
            carriedRing(edge, top)
        } else {
            val loops = listOf(Loop(listOf(use)), Loop(listOf(top.reversed())))
            panel(use, if (change > 0) loops.asReversed() else loops)
            Loop(listOf(top))
        }
    }

    private fun carriedRing(edge: Edge, top: Coedge): Loop? {
        val plane = walls.getValue(edge).surface as? Plane ?: return null
        if (!parallel(plane.frame.z)) return null
        paths[edge] = listOf(top.reversed())
        return Loop(listOf(top))
    }

    private fun strip(uses: List<Coedge>): Loop? {
        val links = uses.mapIndexed { index, use ->
            val previous = uses[(index + uses.lastIndex) % uses.size]
            val wall = listOfNotNull(walls[use.edge], walls[previous.edge])
            val link = if (wall.size > 1) null else link(use.startVertex, wall.singleOrNull())
            link ?: return null
        }
        val top = uses.mapIndexed { index, use ->
            val next = links[(index + 1) % uses.size]
            val lifted = lifted(use, links[index].endVertex, next.endVertex) ?: return null
            val path = listOf(next, lifted.reversed(), links[index].reversed())
            if (use.edge in walls) paths[use.edge] = path else panel(use, listOf(Loop(listOf(use) + path)))
            lifted
        }
        return Loop(top)
    }

    private fun panel(use: Coedge, loops: List<Loop>) {
        val edge = use.edge
        val along = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
        val plane = Plane(Frame.fromZ(edge.midpoint, along cross face.normalAt(edge.midpoint)))
        val out = (change > 0.0) == face.forward
        panels += Face(plane, out, loops, FaceName("${face.name.value}~step${panels.size}"))
    }

    private fun parallel(direction: Vec3): Boolean = (axis cross direction).length <= tolerance.angular

    private fun link(start: Vertex, wall: Face?): Coedge? {
        val p = start.position
        val centre = landing.frame.origin + axis * ((p - landing.frame.origin) dot axis)
        val radial = centre + (p - centre).normalized() * radius
        val end = when (val surface = wall?.surface) {
            null -> radial
            is Plane -> if (parallel(surface.frame.z)) radial else onPlane(surface, p, centre)
            is Cone -> onCone(surface, centre, radial)
            else -> null
        } ?: return null
        val delta = end - p
        if (delta.length <= tolerance.linear) return null
        return Coedge(Edge(Line(p, delta.normalized()), 0.0, delta.length, start, Vertex(end)), true)
    }

    private fun onCone(cone: Cone, centre: Vec3, radial: Vec3): Vec3? {
        if (!parallel(cone.frame.z) || cone.frame.offAxis(centre) > tolerance.linear || cone.slope == 0.0) return null
        return radial + cone.frame.z * (change / cone.slope)
    }

    private fun onPlane(plane: Plane, point: Vec3, centre: Vec3): Vec3? {
        val normal = plane.frame.z
        val offset = plane.signedDistance(centre)
        if (abs(normal dot axis) > tolerance.angular || abs(offset) >= radius) return null
        val foot = centre - normal * offset
        val along = axis cross normal
        val branch = sign((point - foot) dot along)
        return foot + along * (branch * sqrt((radius - offset) * (radius + offset)))
    }

    private fun lifted(use: Coedge, a: Vertex, b: Vertex): Coedge? {
        val (start, end) = if (use.forward) a to b else b to a
        val edge = use.edge
        val curve = when (val original = edge.curve) {
            is Line -> Line(start.position, original.direction)
            is Circle -> {
                val frame = original.frame
                val shift = axis * ((start.position - frame.origin) dot axis)
                original.copy(frame = frame.copy(origin = frame.origin + shift), radius = radius)
            }
            else -> return null
        }
        val from = curve.parameter(start.position)
        val raw = curve.parameter(end.position)
        val to = curve.period?.let { wrapped(raw, from, it) } ?: raw
        val turnsBack = curve is Circle && abs(to - from - (edge.end - edge.start)) >= PI
        if (to <= from || turnsBack) return null
        return Coedge(Edge(curve, from, to, start, end), use.forward)
    }
}
