package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.SPACE_DIMENSIONS
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal class PlaneCorners(private val thickness: Double, private val precision: Tolerance, private val body: Body) {
    fun joins(local: List<Face>, open: Set<FaceName>, slabs: FaceSlabs, nearby: (Edge) -> List<Edge>): List<Body>? {
        val lines = local.asSequence().filter { it.surface is Plane && it.name !in open }.flatMap { it.edges }
            .filter { it.curve is Line }.distinct()
        val steps = lines.mapNotNull { edge ->
            slabs.stepSides(edge, body.usesOf.getValue(edge), open)?.takeIf { reaches(edge, it, nearby) }?.let { edge to it }
        }.toMap()
        val vertices = steps.keys.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
        val corners = vertices.mapNotNull { corner(it, steps) }
        val miter = RimMiter(body, open, thickness, precision)
        return corners + steps.map { (edge, sides) ->
            val span = extended(edge, steps)
            miter.join(span, sides) ?: slabs.stepWall(span, sides) ?: return null
        }
    }

    private fun corner(v: Vertex, steps: Map<Edge, Pair<Face, Face>>): Body? {
        val incident = body.edgesEnding(v)
        if (incident.size != SPACE_DIMENSIONS.toInt() || !incident.all { it in steps }) return null
        if (incident.any { continues(it, v, steps) }) return null
        val faces = incident.flatMap { steps.getValue(it).toList() }.distinct()
        val normals = faces.map { it.normalAt(v.position) }
        return if (normals.size == incident.size) cell(v.position, normals) else null
    }

    // Each axis moves one wall inward by its thickness while staying on the other two planes.
    private fun cell(at: Vec3, normals: List<Vec3>): Body? {
        val (a, b, c) = normals
        val determinant = a dot (b cross c)
        if (abs(determinant) <= precision.angular || minOf(a dot b, b dot c, c dot a) < -precision.angular) return null
        val axes = listOf(b cross c, c cross a, a cross b).map { it * (-thickness / determinant) }
        val meet = axes.reduce(Vec3::plus)
        if (axes.any { (meet dot it) <= precision.linear * it.length }) return null
        val sides = axes.indices.flatMap { i ->
            val (x, y) = axes.filterIndexed { j, _ -> i != j }
            val top = listOf(at, at + x, at + x + y, at + y)
            listOf(top to normals[i], top.map { it + axes[i] } to -normals[i])
        }
        return buildPolyhedronBody(sides, precision)?.takeIf { BodyCheck.findings(it, precision).isEmpty() }
    }

    // A clipped slab can leave a rim on its end strip even when none of the original edge survives.
    private fun reaches(edge: Edge, sides: Pair<Face, Face>, nearby: (Edge) -> List<Edge>): Boolean {
        val normals = sides.toList().map { -it.normalAt(edge.midpoint) }
        val from = edge.startVertex.position
        val delta = edge.endVertex.position - from
        val along = delta.normalized()

        fun within(point: Vec3, inward: Vec3): Boolean {
            val d = point - from
            val h = (d dot along).coerceIn(0.0, delta.length)
            val depth = (d dot inward).coerceIn(0.0, thickness)
            return (d - along * h - inward * depth).length <= precision.linear
        }

        return nearby(edge).any { rim ->
            rim.curve is Line && normals.any { within(rim.startVertex.position, it) && within(rim.endVertex.position, it) }
        }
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
