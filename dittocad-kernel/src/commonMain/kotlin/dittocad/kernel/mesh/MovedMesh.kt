package dittocad.kernel.mesh

import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body

/**
 * This mesh of [body]'s [motion source][Body.motion] as the mesh of [body]: each face's and edge's points moved as the
 * body was, onto its own faces and edges, which are the source's in the same order. Within the same tolerance of the
 * exact faces as this one, since a rigid motion keeps every distance; no face is meshed again. It says it is this mesh
 * moved ([BodyMesh.motion]).
 */
fun BodyMesh.movedTo(body: Body): BodyMesh {
    val motion = checkNotNull(body.motion) { "a body made by no motion has no mesh to take" }
    return movedTo(body, motion.source, motion.transform)
}

/**
 * This mesh of [source] as the mesh of [body], [source] moved by [transform]: for a body that was itself moved, whose
 * [motion][Body.motion] names the body it was first moved from, not [source].
 */
fun BodyMesh.movedTo(body: Body, source: Body, transform: Transform): BodyMesh {
    val faceAt = HashMap<Any, Int>(source.faces.size * 2).apply { source.faces.forEachIndexed { index, face -> put(face, index) } }
    val edgeAt = HashMap<Any, Int>(source.edges.size * 2).apply { source.edges.forEachIndexed { index, edge -> put(edge, index) } }
    return BodyMesh(
        faces.map { mesh ->
            FaceMesh(
                body.faces[faceAt.getValue(mesh.face)],
                mesh.positions.map(transform::point),
                mesh.normals.map(transform::direction),
                mesh.triangles,
                mesh.passing,
            )
        },
        edges.map { line -> EdgePolyline(body.edges[edgeAt.getValue(line.edge)], line.points.map(transform::point)) },
        MeshMotion(this, transform),
    )
}
