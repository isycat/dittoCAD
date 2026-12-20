package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * Whether [this] is a face of no area, as a file writes one where a chamfer or a cut along an edge came to nothing: each
 * of its loops one edge on a line that starts and ends at one corner. It touches its body at those corners alone, and
 * takes no part in where they are: the faces round each place it, and the face goes with them, still of no area.
 */
internal fun Face.ofNoArea(): Boolean = loops.isNotEmpty() && loops.all { loop ->
    val point = loop.coedges.singleOrNull()?.edge
    point != null && point.isClosed && point.curve is Line
}

/**
 * The faces of no area of [body] that a move leaves on their [surfaces]: they take no part in placing the corners they
 * touch, and each goes with those corners once placed.
 */
internal class NoAreaFaces(body: Body, private val surfaces: Map<Face, Surface>) {
    private val faces: Set<Face> = body.faces.filter { it.ofNoArea() && surfaces.getValue(it) == it.surface }.toSet()

    /** The faces at each corner, those of no area left out. */
    fun without(facesAt: Map<Vertex, List<Face>>): Map<Vertex, List<Face>> =
        if (faces.isEmpty()) facesAt else facesAt.mapValues { (_, at) -> at.filterNot(faces::contains) }

    /** Whether either face of an edge is one of no area: the edge is the point it touches a corner at. */
    fun touches(a: Face, b: Face): Boolean = a in faces || b in faces

    /** The surface [face] is moved onto: one of no area carried onto its corners as the move placed them, its edges now [edges]. */
    fun surfaceOf(face: Face, edges: Map<Edge, Edge>, tolerance: Tolerance): Surface = if (face in faces) {
        carriedOnto(face, face.edges.map { edges.getValue(it).startVertex.position }, tolerance)
    } else {
        surfaces.getValue(face)
    }
}

/**
 * Fails unless [face] is a face of [body] a move can take: one of no area moved in or out would grow from its points into
 * a face of some size, a cut or a chamfer anew, which is not built yet.
 */
internal fun movable(body: Body, face: FaceName) {
    val found = body.faceCalled(face)
        ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
    if (found.ofNoArea()) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "$face has no area, touching its body at points alone: moving it, which grows it, is not built yet",
        )
    }
}

/**
 * The surface of [face], a face of no area, carried along its normal onto [corners], where they now lie: a chamfer
 * keeps its width when the faces either side move, and one of none keeps none. A failure where no one step along the
 * normal puts it through them all, as where its corners move apart across it.
 */
private fun carriedOnto(face: Face, corners: List<Vec3>, tolerance: Tolerance): Surface {
    val surface = face.surface
    val normal = surface.gradient(corners.first()).normalized()
    val by = corners.map(surface::signedDistance).average()
    val carried = surface.transformed(Transform.translation(normal * by))
    if (corners.any { abs(carried.signedDistance(it)) > tolerance.linear }) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "${face.name}, a face of no area, would need to turn or bend to stay at its corners; that is not built yet",
            corners,
            listOf(face.name),
        )
    }
    return carried
}

/** [edge], a point a face of no area touches its body at ([ofNoArea]), at [corner] where that now lies. */
internal fun pointAt(edge: Edge, corner: Vertex): Edge =
    if (corner === edge.startVertex) edge else Edge(Line(corner.position, (edge.curve as Line).direction), 0.0, 0.0, corner, corner)
