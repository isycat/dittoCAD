package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.FaceMesh

/** The motion the source of the mesh of the body at [at] among [Scene.bodies] is drawn under ([SceneBody.meshMotion]). */
@MeshPlacing
fun Scene.drawnMotion(at: Int): Transform? = bodies[at].meshMotion.let { if (isAfter(at)) seenAfter(it) else it }

/** How a point of the body at [at] among [Scene.bodies], of its volume or mesh, is carried to where it is drawn; null: not at all. */
@MeshPlacing
fun Scene.drawnPlacement(at: Int): Transform? = bodies[at].placement.let { if (isAfter(at)) seenAfter(it) else it }

/**
 * How a point of the body of id [body], of its volume or mesh, is carried to where the scene draws it: its placement
 * ([SceneBody.placement]), then where the scene carries the bodies after its own; null where it is drawn where it stands.
 * Read only through the keys the scene gives ([current], [keyOf]), which answer where their body is drawn.
 */
internal fun Scene.placementOf(body: String): Transform? {
    val at = indexOf(body) ?: return null
    return drawnPlacement(at)
}

/**
 * [face]'s mesh as its body's mesh holds it, where its body's volume stands, and the motion that carries it to where the
 * scene draws it (null: drawn where it stands); null where the scene draws no such face. What draws a face reads it so,
 * moving nothing.
 */
@MeshPlacing
fun Scene.drawnMeshOf(face: FaceKey): Pair<FaceMesh, Transform?>? = meshOf(face)?.let { it to placementOf(face.body) }
