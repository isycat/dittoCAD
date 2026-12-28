package dittocad.kernel.construct

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The corners and edges a file drew loosely that stay where they are in a move giving each face its [surfaces], though a
 * face there changes: as at the end of a fillet rolled again between walls that stay. Where the faces truly meet lies as
 * far from them as the file is loose, and further where they cross at a shallow angle, and what lies beside them ends
 * there. An edge a change has [remade] is none of the file's.
 */
internal class LooseKept(
    private val given: Began,
    private val surfaces: Map<Face, Surface>,
    private val remade: Set<Edge>,
    private val tolerance: Tolerance,
) {
    /**
     * Whether every surface that changes at the loose corner [vertex] of [faces] still passes it. Surfaces that all but
     * touch pass near it wherever the corner slides to: the less squarely three of them cross, the nearer they have to pass.
     */
    fun at(vertex: Vertex, faces: List<Face>): Boolean {
        if (vertex !in given.loose) return false
        val normals = faces.map { surfaces.getValue(it).gradient(vertex.position).normalized() }
        val square = normals.maxOf { a -> normals.maxOf { b -> normals.maxOf { c -> a dot (b cross c) } } }
        return changed(faces).all { abs(it.signedDistance(vertex.position)) < tolerance.linear * square }
    }

    /**
     * Whether [edge] between [a] and [b], its corners where they were, is kept as it is: where both faces are [staying],
     * one the move began with, or one that ends on its corners; else one that lies as near the surfaces that change as the
     * file drew it to those they had.
     */
    fun rests(edge: Edge, a: Face, b: Face, staying: Boolean): Boolean {
        if (staying) return edge.endGap <= tolerance.linear || edge in given.edges
        val loose = if (edge in remade) 0.0 else given.looseOf(edge.curve)
        val points = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
        return loose > 0.0 && changed(listOf(a, b)).all { surface -> points.all { abs(surface.signedDistance(it)) <= loose } }
    }

    /** The surfaces of those of [faces] that change. */
    private fun changed(faces: List<Face>): List<Surface> =
        faces.mapNotNull { face -> surfaces.getValue(face).takeIf { it != face.surface } }
}
