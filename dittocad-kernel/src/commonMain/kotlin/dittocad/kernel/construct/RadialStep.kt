package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.abs

internal class RadialStep(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val tolerance = asked.over(body)

    fun moved(distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        val radius = surface.radius + if (face.forward) distance else -distance
        if (abs(distance) <= tolerance.linear || radius <= tolerance.linear) return null
        val walls = face.edges.associateWith { edge -> neighbours(edge).singleOrNull { it !== face } ?: return null }
        val sharp = walls.filterNot { (edge, wall) -> smoothAlong(edge, face, wall, tolerance) }
        return if (sharp.size == walls.size) null else offset(surface, distance, radius, sharp)
    }

    // Keep the end planes and supply the sides where the other walls cannot reach the new radius.
    fun carried(distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        val radius = surface.radius + if (face.forward) distance else -distance
        if (!radius.isFinite() || radius <= tolerance.linear || abs(distance) <= tolerance.linear) return null
        val ends = face.edges.mapNotNull { edge ->
            val other = neighbours(edge).singleOrNull { it !== face } ?: return null
            val plane = other.surface as? Plane ?: return@mapNotNull null
            (edge to other).takeIf { (plane.frame.z cross surface.frame.z).length <= tolerance.angular }
        }.toMap()
        val walls = RadialWalls(body, face, ends, tolerance)
        return if (ends.isEmpty()) null else RadialEnds(face, surface.copy(radius = radius), ends, tolerance).moved(walls::join)
    }

    // Beyond the radial reach of both side walls the moved patch has to supply its own sides.
    fun pastGrooves(distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        if (!face.forward || !distance.isFinite() || distance <= tolerance.linear) return null
        val radius = surface.radius + distance
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        return if (betweenGrooves(uses, surface.frame, radius)) swept(uses, distance, surface, radius) else null
    }

    private fun betweenGrooves(uses: List<Coedge>, axis: Frame, radius: Double): Boolean {
        val sides = uses.filter { it.edge.curve is Line }
        val ends = uses.filter { it.edge.curve is Circle }
        return sides.size == 2 && ends.size == 2 && uses.size == sides.size + ends.size &&
            sides.all { beyond(it.edge, axis, radius) } && ends.all { bevelled(it.edge, axis) }
    }

    private fun beyond(edge: Edge, axis: Frame, radius: Double): Boolean {
        val neighbour = neighbours(edge).singleOrNull { it !== face } ?: return false
        val groove = neighbour.surface as? Cylinder ?: return false
        val centre = axis.offAxis(groove.frame.origin)
        return !neighbour.forward && (groove.frame.z cross axis.z).length <= tolerance.angular &&
            radius > centre + groove.radius + tolerance.linear
    }

    private fun bevelled(edge: Edge, axis: Frame): Boolean {
        val neighbour = neighbours(edge).singleOrNull { it !== face } ?: return false
        val end = neighbour.surface as? Cone ?: return false
        return neighbour.forward && (end.frame.z cross axis.z).length <= tolerance.angular &&
            axis.offAxis(end.frame.origin) <= tolerance.linear
    }

    private fun offset(surface: Cylinder, distance: Double, radius: Double, sharp: Map<Edge, Face>): Body? {
        if (sharp.isNotEmpty() || face.loops.size > 1) {
            outcomeOf {
                val walls = RadialWalls(body, face, sharp, tolerance)
                RadialEnds(face, surface.copy(radius = radius), sharp, tolerance).moved(walls::join)
            }.orNull()?.let { return it }
        }
        // Cut in, a wall on an edge the face met at an angle would lie on the face beside it: a lid of no thickness over the cut.
        val uses = face.loops.singleOrNull()?.coedges?.takeIf { sharp.isEmpty() || distance > 0.0 } ?: return null
        return swept(uses, distance, surface, radius)
    }

    private fun swept(uses: List<Coedge>, distance: Double, surface: Cylinder, radius: Double): Body? {
        val rails = uses.map { use ->
            val start = use.startVertex
            val delta = face.normalAt(start.position) * distance
            val tip = Vertex(start.position + delta)
            Coedge(Edge(Line(start.position, delta.normalized()), 0.0, delta.length, start, tip), true)
        }
        val top = uses.mapIndexed { i, use ->
            val a = rails[i].endVertex
            val b = rails[(i + 1) % rails.size].endVertex
            lifted(use, a, b, radius) ?: return null
        }
        val panels = panels(uses, rails, top, distance) ?: return null
        val cap = Face(surface.copy(radius = radius), face.forward, listOf(Loop(top)), face.name, face.origins)
        return CrossingWalls(body, face, tolerance).join(listOf(cap), panels, emptyMap(), distance > 0.0)
    }

    private fun panels(uses: List<Coedge>, rails: List<Coedge>, top: List<Coedge>, distance: Double): List<Face>? {
        val panels = uses.mapIndexed { i, use ->
            val edge = use.edge
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
            val direction = tangent cross face.normalAt(edge.midpoint)
            if (direction.length <= tolerance.angular * tangent.length) return null
            val plane = Plane(Frame.fromZ(edge.midpoint, direction))
            val loop = Loop(listOf(use, rails[(i + 1) % rails.size], top[i].reversed(), rails[i].reversed()))
            Face(plane, distance > 0.0, listOf(loop), FaceName("${face.name.value}~step$i"))
        }
        return panels
    }

    private fun lifted(use: Coedge, a: Vertex, b: Vertex, radius: Double): Coedge? {
        val edge = use.edge
        val curve = when (val c = edge.curve) {
            is Line -> c.copy(origin = c.origin + (a.position - use.startVertex.position))
            is Circle -> c.copy(radius = radius)
            else -> return null
        }
        val ends = if (use.forward) a to b else b to a
        return Coedge(Edge(curve, edge.start, edge.end, ends.first, ends.second), use.forward)
    }
}
