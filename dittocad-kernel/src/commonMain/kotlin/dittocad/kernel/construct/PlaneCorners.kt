package dittocad.kernel.construct

import dittocad.kernel.check.SPACE_DIMENSIONS
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

internal class PlaneCorners(private val thickness: Double, private val precision: Tolerance, private val body: Body) {
    fun joins(local: List<Face>, open: Set<FaceName>, slabs: FaceSlabs, nearby: (Edge) -> List<Edge>): List<Body>? {
        val lines = local.asSequence().filter { it.surface is Plane && it.name !in open }.flatMap { it.edges }
            .filter { it.curve is Line }.distinct()
        val steps = lines.mapNotNull { edge ->
            slabs.stepSides(edge, body.usesOf.getValue(edge), open)?.takeIf { reaches(edge, nearby) }?.let { edge to it }
        }.toMap()
        return steps.map { (edge, sides) ->
            slabs.stepWall(extended(edge, steps), sides) ?: return null
        }
    }

    private fun reaches(edge: Edge, nearby: (Edge) -> List<Edge>): Boolean = nearby(edge).any { rim ->
        rim.curve is Line && edge.distanceTo(rim.startVertex.position) <= precision.linear &&
            edge.distanceTo(rim.endVertex.position) <= precision.linear
    }

    private fun extended(edge: Edge, steps: Map<Edge, Pair<Face, Face>>): Edge {
        val line = edge.curve as Line
        val shift = thickness / line.direction.length
        val from = if (continues(edge, edge.startVertex, steps)) edge.start - shift else edge.start
        val to = if (continues(edge, edge.endVertex, steps)) edge.end + shift else edge.end
        return if (from == edge.start && to == edge.end) edge else Edge(line, from, to, Vertex(line.point(from)), Vertex(line.point(to)))
    }

    // Where three walls meet, only the edge normal to the floor sweeps its join as far as the inset floor.
    private fun continues(edge: Edge, vertex: Vertex, steps: Map<Edge, Pair<Face, Face>>): Boolean {
        val incident = body.edgesEnding(vertex)
        if (incident.size != SPACE_DIMENSIONS.toInt() || !incident.all { it in steps }) return false
        return incident.firstOrNull { candidate ->
            val sides = steps.getValue(candidate)
            val pair = steps.getValue(incident.first { it !== candidate })
            val floor = if (pair.first === sides.first || pair.first === sides.second) pair.second else pair.first
            val normal = floor.normalAt(vertex.position)
            val line = candidate.curve as Line
            val into = if (candidate.startVertex === vertex) line.direction else -line.direction
            (normal dot into) > 0.0 && (normal cross into).length <= precision.angular * into.length
        } === edge
    }
}
