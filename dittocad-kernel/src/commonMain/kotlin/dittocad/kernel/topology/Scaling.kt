package dittocad.kernel.topology

import dittocad.kernel.geometry.Similarity
import dittocad.kernel.math.Vec3

/**
 * The body grown [factor] times about [about], the same in every direction, with the same topology and face names: every
 * length times [factor], every angle as it was, every surface and curve grown in closed form by what defines it
 * ([Similarity]). Null only where a face is ruled between two curves whose parameters would no longer run together.
 * [factor] is positive.
 */
fun Body.scaled(factor: Double, about: Vec3): Body? {
    require(factor > 0.0) { "a body is scaled by a positive factor" }
    val scaling = Similarity(factor, about)
    val surfaces = faces.associateWith { scaling.surface(it.surface) ?: return null }
    val vertices = vertices.associateWith { Vertex(scaling.point(it.position)) }
    val scaledEdges = edges.associateWith { edge ->
        val grown = scaling.curve(edge.curve) ?: return null
        Edge(
            grown.curve,
            edge.start * grown.rate,
            edge.end * grown.rate,
            vertices.getValue(edge.startVertex),
            vertices.getValue(edge.endVertex),
        )
    }
    return Body(
        faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(scaledEdges.getValue(it.edge), it.forward) }) }
            Face(surfaces.getValue(face), face.forward, loops, face.name, face.origins)
        },
    )
}
