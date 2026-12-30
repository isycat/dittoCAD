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
import dittocad.kernel.topology.localUses
import kotlin.math.abs

internal class PlaneCorners(private val thickness: Double, private val precision: Tolerance, private val body: Body) {
    /** The fills at the corners of [local]: [nearby] gives the hollow's edges between flat walls, [inside] whether it holds a point. */
    fun joins(
        local: List<Face>,
        open: Set<FaceName>,
        slabs: FaceSlabs,
        inside: (Vec3) -> Boolean = { false },
        nearby: (Edge) -> List<Edge>,
    ): List<Body>? {
        val lines = local.asSequence().filter { it.surface is Plane && it.name !in open }.flatMap { it.edges }
            .filter { it.curve is Line }.distinct()
        val sides = lines.mapNotNull { edge -> slabs.stepSides(edge, body.localUses(edge), open)?.let { edge to it } }.toMap()
        val reached = sides.filter { (edge, pair) -> reaches(edge, pair, nearby) }
        val vertices = reached.keys.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
        // The hollow can reach the corner three walls make and none of the slabs along one of its edges.
        val steps = reached + vertices.filter { entered(it, sides, inside) }.flatMap(body::edgesEnding).associateWith(sides::getValue)
        val corners = vertices.mapNotNull { v -> corner(v, steps)?.let { v to it } }.toMap()
        val miter = RimMiter(body, open, thickness, precision)
        return corners.values + steps.map { (edge, sides) ->
            val span = extended(edge, steps, corners.keys)
            miter.join(span, sides) ?: slabs.stepWall(span, sides) ?: return null
        }
    }

    private fun corner(v: Vertex, steps: Map<Edge, Pair<Face, Face>>): Body? {
        val incident = body.edgesEnding(v)
        if (!threeSided(incident, steps)) return null
        if (incident.any { continues(it, v, steps) }) return null
        val faces = incident.flatMap { steps.getValue(it).toList() }.distinct()
        val normals = faces.map { it.normalAt(v.position) }
        return if (normals.size == incident.size && incident.all { sunk(it, v, steps) }) cell(v.position, normals) else null
    }

    /** Whether the point where the insides of the three walls at [vertex] meet lies in the hollow still. */
    private fun entered(vertex: Vertex, sides: Map<Edge, Pair<Face, Face>>, hollow: (Vec3) -> Boolean): Boolean {
        val incident = body.edgesEnding(vertex)
        if (!threeSided(incident, sides)) return false
        val axes = axes(incident.map { floorOf(it, vertex, sides).normalAt(vertex.position) }) ?: return false
        return hollow(axes.fold(vertex.position, Vec3::plus))
    }

    /** The third of the walls that meet at [vertex], beside the two along [edge]. */
    private fun floorOf(edge: Edge, vertex: Vertex, steps: Map<Edge, Pair<Face, Face>>): Face {
        val sides = steps.getValue(edge).toList()
        val pair = steps.getValue(body.edgesEnding(vertex).first { it !== edge })
        return if (pair.first in sides) pair.second else pair.first
    }

    private fun threeSided(incident: List<Edge>, steps: Map<Edge, Pair<Face, Face>>): Boolean =
        incident.size == SPACE_DIMENSIONS.toInt() && incident.all { it in steps }

    // Each axis moves one wall inward by its thickness while staying on the other two planes.
    private fun axes(normals: List<Vec3>): List<Vec3>? {
        val (a, b, c) = normals
        val determinant = a dot (b cross c)
        return if (abs(determinant) <= precision.angular) {
            null
        } else {
            listOf(b cross c, c cross a, a cross b).map { it * (-thickness / determinant) }
        }
    }

    private fun cell(at: Vec3, normals: List<Vec3>): Body? {
        val axes = axes(normals) ?: return null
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

    /** How high the corners of the join's section along [edge], square to it at [vertex], stand over the third wall's face there. */
    private fun rises(edge: Edge, vertex: Vertex, steps: Map<Edge, Pair<Face, Face>>): List<Double> {
        val floor = floorOf(edge, vertex, steps).normalAt(vertex.position)
        val (a, b) = steps.getValue(edge).toList().map { it.normalAt(vertex.position) }
        return listOf(a, b, (a + b) / (1.0 + (a dot b))).map { -(it dot floor) * thickness }
    }

    // A join run on until its whole section lies under the third face must end within that face's wall.
    private fun sunk(edge: Edge, vertex: Vertex, steps: Map<Edge, Pair<Face, Face>>): Boolean =
        rises(edge, vertex, steps).let { it.max() <= precision.linear || it.max() - minOf(it.min(), 0.0) <= thickness + precision.linear }

    /** How far the join along [edge] runs on past [vertex], as a share of its line's direction. */
    private fun beyond(edge: Edge, vertex: Vertex, steps: Map<Edge, Pair<Face, Face>>, corners: Set<Vertex>): Double {
        val line = edge.curve as Line
        return when {
            continues(edge, vertex, steps) -> thickness / line.direction.length
            vertex !in corners -> 0.0
            else -> {
                val slope = abs(floorOf(edge, vertex, steps).normalAt(vertex.position) dot line.direction)
                rises(edge, vertex, steps).max().takeIf { it > precision.linear }?.div(slope) ?: 0.0
            }
        }
    }

    private fun extended(edge: Edge, steps: Map<Edge, Pair<Face, Face>>, corners: Set<Vertex>): Edge {
        val line = edge.curve as Line
        val from = edge.start - beyond(edge, edge.startVertex, steps, corners)
        val to = edge.end + beyond(edge, edge.endVertex, steps, corners)
        return if (from == edge.start && to == edge.end) edge else Edge(line, from, to, Vertex(line.point(from)), Vertex(line.point(to)))
    }

    // Where three walls meet, only the edge normal to the floor sweeps its join as far as the inset floor.
    private fun continues(edge: Edge, vertex: Vertex, steps: Map<Edge, Pair<Face, Face>>): Boolean {
        val incident = body.edgesEnding(vertex)
        if (!threeSided(incident, steps)) return false
        return incident.firstOrNull { candidate ->
            val normal = floorOf(candidate, vertex, steps).normalAt(vertex.position)
            val line = candidate.curve as Line
            val into = if (candidate.startVertex === vertex) line.direction else -line.direction
            (normal dot into) > 0.0 && (normal cross into).length <= precision.angular * into.length
        } === edge
    }
}
