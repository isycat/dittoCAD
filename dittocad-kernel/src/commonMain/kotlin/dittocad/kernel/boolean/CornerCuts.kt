package dittocad.kernel.boolean

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

internal class CornerCuts(private val own: Tolerance, private val tolerance: Tolerance, private val canonical: Map<Vertex, Vertex>) {
    private val cornersBeyond = LinkedHashMap<Face, MutableSet<Vertex>>()
    private val missedLines = linkedSetOf<Vertex>()

    operator fun get(face: Face): Set<Vertex> = cornersBeyond[face].orEmpty()

    // A cut on an edge and its corner beyond the file's fit are distinct even at a shallow crossing.
    fun crossing(edge: Edge, wall: Face, at: Vertex, along: Double) {
        if (tolerance.linear <= LOOSEST_FIT || own.linear >= tolerance.linear) return
        if (wall.surface !is Plane && wall.surface !is Cylinder) return
        if (abs(wall.surface.signedDistance(at.position)) > own.linear) return
        val ends = listOf(edge.startVertex, edge.endVertex).map(canonical::getValue)
        ends.filter { it.position.distanceTo(at.position) <= along }.forEach { corner ->
            val gap = abs(wall.surface.signedDistance(corner.position))
            if (gap > LOOSEST_FIT && gap <= tolerance.linear && wall.locate(at.position, tolerance) == Containment.INSIDE) {
                cornersBeyond.getOrPut(wall) { LinkedHashSet() } += corner
            }
        }
    }

    fun stop(face: Face, other: Face, vertex: Vertex, gap: Double?) {
        if (gap == null || gap > own.linear) return
        if (face.surface is Plane && other.surface is Plane) missedLines += vertex
    }

    fun renamed(vertices: Map<Vertex, Vertex>) {
        vertices.forEach { (old, new) -> if (missedLines.remove(old)) missedLines += new }
    }

    // A fitted stop survives only if the result keeps its vertex on a new straight section.
    fun missesPlane(body: Body): Boolean = missedLines.any { vertex ->
        val edges = body.edgesEnding(vertex)
        edges.isNotEmpty() && edges.all { it.curve is Line } && edges.any { edge ->
            val t = if (edge.startVertex === vertex) edge.start else edge.end
            edge.curve.point(t).distanceTo(vertex.position) > own.linear &&
                body.facesOn(edge).all { it.surface is Plane }
        }
    }
}
