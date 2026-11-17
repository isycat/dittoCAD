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
fun BodyMesh.movedTo(body: Body, source: Body, transform: Transform): BodyMesh = BodyMesh(
    faces.mapIndexed { index, mesh ->
        FaceMesh(
            body.faces[placeOf(mesh.face, source.faces, index)],
            mesh.positions.map(transform::point),
            mesh.normals.map(transform::direction),
            mesh.triangles,
            mesh.passing,
        )
    },
    edges.mapIndexed { index, line ->
        EdgePolyline(body.edges[placeOf(line.edge, source.edges, index)], line.points.map(transform::point))
    },
    MeshMotion(this, transform),
)

/**
 * Where [item] stands in [all]: found by identity, first at [guess], where a mesh lists the faces or edges of its body in
 * their own order; then by equality. No map is made of the source's faces and edges for each body moved at each step
 * of a drag, as was (Wabeco's moved group, 2026-11-17).
 */
private fun <T : Any> placeOf(item: T, all: List<T>, guess: Int): Int {
    if (all.getOrNull(guess) === item) return guess
    val same = all.indexOfFirst { it === item }
    return if (same >= 0) same else all.indexOf(item).also { check(it >= 0) { "not one of the source's" } }
}
