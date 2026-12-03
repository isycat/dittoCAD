package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/* Keys as a scene draws them ([FaceKey]). */

/** [key] as this scene draws its body; null where it draws no such face. */
fun Scene.current(key: FaceKey): FaceKey? = body(key.body)?.takeIf { key.face in it.mesh.faceIndex }?.let { body ->
    placementOf(key.body).let { drawn ->
        if (drawn == key.drawn && body.own == key.own) key else FaceKey(key.body, key.face, drawn, body.own)
    }
}

/** [key] as this scene draws its body; null where it draws no body of its id. */
fun Scene.current(key: EdgeKey): EdgeKey? {
    val at = indexOf(key.body) ?: return null
    val (drawn, own) = drawnPlacement(at) to bodies[at].own
    return if (drawn == key.drawn && own == key.own) key else EdgeKey(key.body, key.edge, key.faces, drawn, own)
}

/** [key] as this scene draws its body; null where it draws no body of its id. */
fun Scene.current(key: VertexKey): VertexKey? {
    val at = indexOf(key.body) ?: return null
    val (drawn, own) = drawnPlacement(at) to bodies[at].own
    return if (drawn == key.drawn && own == key.own) key else VertexKey(key.body, key.vertex, key.faces, drawn, own)
}

/** The key of [face] of the body of id [body], drawn where this scene draws that body. */
fun Scene.keyOf(body: String, face: Face): FaceKey = FaceKey(body, face, placementOf(body), ownOf(body))

/** The key of [edge] of the body of id [body], bounding [faces], drawn where this scene draws that body. */
fun Scene.keyOf(body: String, edge: Edge, faces: Set<FaceName>): EdgeKey = EdgeKey(body, edge, faces, placementOf(body), ownOf(body))

/** The key of [vertex] of the body of id [body], where [faces] meet, drawn where this scene draws that body. */
fun Scene.keyOf(body: String, vertex: Vertex, faces: Set<FaceName>): VertexKey =
    VertexKey(body, vertex, faces, placementOf(body), ownOf(body))

// How the solid of the body of id [body] is carried into its part's frame ([SceneBody.own]).
private fun Scene.ownOf(body: String): Transform? = body(body)?.own
