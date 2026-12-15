package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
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

internal class RadialStep(private val body: Body, private val face: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)

    fun moved(distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        val radius = surface.radius + if (face.forward) distance else -distance
        if (abs(distance) <= tolerance.linear || radius <= tolerance.linear) return null
        val walls = face.edges.associateWith { edge -> body.facesOn(edge).singleOrNull { it !== face } ?: return null }
        val sharp = walls.filterNot { (edge, wall) -> smoothAlong(edge, face, wall, tolerance) }
        return if (sharp.size == walls.size) null else offset(surface, distance, radius, sharp)
    }

    private fun offset(surface: Cylinder, distance: Double, radius: Double, sharp: Map<Edge, Face>): Body? {
        if (sharp.isNotEmpty() || face.loops.size > 1) {
            outcomeOf {
                val walls = RadialWalls(body, face, sharp, tolerance)
                RadialEnds(face, surface.copy(radius = radius), sharp, tolerance).moved(walls::join)
            }.orNull()?.let { return it }
        }
        val uses = face.loops.singleOrNull()?.coedges ?: return null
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
