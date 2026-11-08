package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.position
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.numbers.Notation
import kotlin.math.atan2

/**
 * Where solids of a result touch along an edge, more than two faces share it. Sorting those faces around the edge pairs
 * each with the face across the material it bounds, and each pair gets its own copy of the edge, so every shell stays
 * a closed two-manifold and touching solids become separate shells.
 */
internal fun separateAtSharedEdges(faces: List<Face>): List<Face> {
    val crowded = usesOf(faces).filterValues { it.size > 2 }
    if (crowded.isEmpty()) return faces
    val replacement = crowded.flatMap { (edge, uses) ->
        pairAround(edge, uses).flatMap { pair ->
            val copy = Edge(edge.curve, edge.start, edge.end, edge.startVertex, edge.endVertex)
            pair.toList().map { use -> use to Coedge(copy, use.second.forward) }
        }
    }.toMap()
    return faces.map { face ->
        val loops = face.loops.map { loop -> Loop(loop.coedges.map { replacement[face to it] ?: it }) }
        Face(face.surface, face.forward, loops, face.name, face.origins)
    }
}

private fun pairAround(edge: Edge, uses: List<Pair<Face, Coedge>>): List<Pair<Pair<Face, Coedge>, Pair<Face, Coedge>>> {
    val point = edge.midpoint
    val t = edge.curve.derivative((edge.start + edge.end) / 2).normalized()
    val reference = t.anyPerpendicular()
    val across = t cross reference
    val reach = maxOf(uses.minOf { it.first.bounds.size.length } * REACH, MIN_REACH)
    class Around(val use: Pair<Face, Coedge>, val angle: Double, val opens: Boolean)
    val sorted = uses.map { use ->
        val (face, coedge) = use
        val normal = face.normalAt(point)
        val travel = if (coedge.forward) t else -t
        val into = normal cross travel
        val sample = face.surface.point(face.surface.parameters(point + into * reach)) - point
        val flat = sample - t * (sample dot t)
        Around(use, atan2(flat dot across, flat dot reference), (normal dot (t cross into)) < 0.0)
    }.sortedBy { it.angle }
    val start = sorted.indexOfFirst { it.opens }
    if (start < 0 || sorted.size % 2 != 0) nonManifold(edge, uses)
    return (0 until sorted.size / 2).map { pair ->
        val opener = sorted[(start + 2 * pair) % sorted.size]
        val closer = sorted[(start + 2 * pair + 1) % sorted.size]
        if (!opener.opens || closer.opens) nonManifold(edge, uses)
        opener.use to closer.use
    }
}

/**
 * How far into each face, as a share of the smallest face's size, the faces are sampled to order them around the edge:
 * far enough that faces tangent along the edge already part by their curvature, near enough that no other edge
 * intervenes.
 */
private const val REACH = 1e-3

/** The least sampling distance, in millimetres, well above the rounding noise of model coordinates. */
private const val MIN_REACH = 1e-5

private fun nonManifold(edge: Edge, uses: List<Pair<Face, Coedge>>): Nothing = fail(
    FailureKind.NON_MANIFOLD_RESULT,
    "the ${uses.size} face sides meeting at the edge from ${Notation.DEFAULT.position(edge.startVertex.position)} " +
        "to ${Notation.DEFAULT.position(edge.endVertex.position)} do not pair into closed shells",
    at = listOf(edge.midpoint),
    faces = uses.map { it.first.name }.distinct(),
)

/** Gives each shell its own vertices where shells only touch, so no vertex belongs to two shells. */
internal fun separateShellVertices(body: Body): Body {
    val shells = body.shells
    if (shells.size < 2) return body
    val vertices = shells.map { shell -> shell.flatMap(Face::edges).flatMap { listOf(it.startVertex, it.endVertex) }.distinct() }
    val owner = vertices.flatMapIndexed { index, used -> used.map { it to index } }.distinctBy { it.first }.toMap()
    return Body(
        shells.flatMapIndexed { index, shell ->
            val renamed = vertices[index].filter { owner.getValue(it) != index }.associateWith { Vertex(it.position) }
            if (renamed.isEmpty()) shell else rebuilt(shell, renamed)
        },
    )
}

private fun rebuilt(shell: List<Face>, renamed: Map<Vertex, Vertex>): List<Face> {
    val moved = shell.flatMap(Face::edges).distinct().associateWith { edge ->
        val start = renamed[edge.startVertex] ?: edge.startVertex
        val end = renamed[edge.endVertex] ?: edge.endVertex
        if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
    }
    return shell.map { face ->
        val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(moved.getValue(it.edge), it.forward) }) }
        Face(face.surface, face.forward, loops, face.name, face.origins)
    }
}
