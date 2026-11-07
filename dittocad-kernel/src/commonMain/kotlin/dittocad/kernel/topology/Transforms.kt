package dittocad.kernel.topology

import dittocad.kernel.math.Transform

/** The body moved rigidly by [transform], with the same topology and face names. */
fun Body.transformed(transform: Transform): Body {
    val vertices = HashMap<Vertex, Vertex>()
    val edges = HashMap<Edge, Edge>()
    fun moved(vertex: Vertex) = vertices.getOrPut(vertex) { Vertex(transform.point(vertex.position)) }
    fun moved(edge: Edge) = edges.getOrPut(edge) {
        Edge(edge.curve.transformed(transform), edge.start, edge.end, moved(edge.startVertex), moved(edge.endVertex))
    }
    return Body(
        faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(moved(it.edge), it.forward) }) }
            Face(face.surface.transformed(transform), face.forward, loops, face.name, face.origins)
        },
    )
}

/** The body with every face renamed by [rename], as when a feature takes ownership of a body another made. */
fun Body.renamed(rename: (FaceName) -> FaceName): Body = Body(
    faces.map { face ->
        Face(face.surface, face.forward, face.loops, rename(face.name), face.origins.map(rename).toSet())
    },
)
