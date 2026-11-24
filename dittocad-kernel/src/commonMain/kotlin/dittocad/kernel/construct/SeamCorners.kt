package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The seams of faces a move leaves on their surfaces, each the line along which a B-spline closes on itself ([BSplineSurface.seam]),
 * and the corners on them: the faces of each edge ([facesOf]) and at each corner ([facesAt]), the edges at each corner
 * ([edgesAt]), whether a face [stays], and each face's surface as moved ([moved]).
 */
internal class SeamCorners(
    private val facesOf: (Edge) -> List<Face>,
    private val facesAt: (Vertex) -> List<Face>,
    private val edgesAt: (Vertex) -> List<Edge>,
    private val stays: (Face) -> Boolean,
    private val moved: (Face) -> Surface,
    private val tolerance: Tolerance,
) {
    /**
     * The line a face that stays closes on itself along, where [edge] is that face's seam and lies on it: the edge's
     * own curve, a file writes, ends where the face does, and the line runs on along the surface past it. A seam runs
     * from one of the face's rims to another, so a closed edge, as a rim round the face, is none.
     */
    fun of(edge: Edge): Curve? {
        if (edge.startVertex === edge.endVertex) return null
        val face = facesOf(edge).distinct().singleOrNull()?.takeIf(stays) ?: return null
        return (face.surface as? BSplineSurface)?.seam?.takeIf { seam ->
            listOf(edge.midpoint, edge.startVertex.position, edge.endVertex.position).all { p ->
                seam.point(seam.parameter(p)).distanceTo(p) <= tolerance.linear
            }
        }
    }

    /**
     * Where the one face at [vertex] that moves crosses the seam of the one that stays ([of]): a corner on a seam slides
     * along it, as one on an edge between two faces that stay slides along that. Steps towards where the two faces meet
     * settle anywhere along the curve they meet on, off the seam. Null at any other corner, and at one the move leaves
     * on both faces, as where the moving face is made anew as it was.
     */
    fun corner(vertex: Vertex): Vec3? {
        val faces = facesAt(vertex)
        val on = { at: Vec3 -> faces.all { abs(moved(it).signedDistance(at)) <= tolerance.linear } }
        val moving = faces.singleOrNull { !stays(it) }?.takeIf { faces.size == 2 && !on(vertex.position) } ?: return null
        val (edge, seam) = edgesAt(vertex).firstNotNullOfOrNull { edge -> of(edge)?.let { edge to it } } ?: return null
        // Searched from the corner both ways, into the edge and on past its end, as far as the edge is long: the first
        // crossing each way, which a coil's seam meets again half a turn on.
        val (here, there) = seam.parameter(vertex.position) to seam.parameter(otherEnd(edge, vertex).position)
        val length = abs(there - here)
        return listOf(here + length, here - length).mapNotNull { firstCrossing(seam, here, it, moved(moving)) }
            .filter(on).minByOrNull { it.distanceTo(vertex.position) }
    }
}
