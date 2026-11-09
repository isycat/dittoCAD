package dittocad.kernel.topology

import dittocad.kernel.math.Transform

/**
 * The body moved by [transform], with the same topology and face names. Each surface keeps its normal on the side it
 * was, so a reflection, which turns the way round each face's boundary runs, runs every loop the other way.
 */
fun Body.transformed(transform: Transform): Body {
    val movedVertices = vertices.associateWith { Vertex(transform.point(it.position)) }
    val movedEdges = edges.associateWith { edge ->
        val (start, end) = movedVertices.getValue(edge.startVertex) to movedVertices.getValue(edge.endVertex)
        Edge(edge.curve.transformed(transform), edge.start, edge.end, start, end)
    }
    return Body(
        faces.map { face ->
            val loops = face.loops.map { loop ->
                val coedges = loop.coedges.map { Coedge(movedEdges.getValue(it.edge), it.forward) }
                Loop(if (transform.reflects) coedges.reversed().map { Coedge(it.edge, !it.forward) } else coedges)
            }
            Face(face.surface.transformed(transform), face.forward, loops, face.name, face.origins)
        },
    )
}

/** The body with every face renamed by [rename], as when a feature takes ownership of a body another made. */
fun Body.renamed(rename: (FaceName) -> FaceName): Body = Body(
    faces.map { face -> Face(face.surface, face.forward, face.loops, rename(face.name), face.origins.map(rename).toSet()) },
)
