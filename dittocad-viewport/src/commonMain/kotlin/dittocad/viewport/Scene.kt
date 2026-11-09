package dittocad.viewport

import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/** A colour as 8-bit red, green and blue. */
data class Rgb(val red: Int, val green: Int, val blue: Int) {
    fun argb(shade: Double = 1.0): Int {
        fun channel(value: Int) = (value * shade).toInt().coerceIn(0, MAX_CHANNEL)
        return (OPAQUE shl ALPHA_SHIFT) or (channel(red) shl RED_SHIFT) or (channel(green) shl GREEN_SHIFT) or
            channel(blue)
    }

    private companion object {
        const val MAX_CHANNEL = 255
        const val OPAQUE = 0xFF
        const val ALPHA_SHIFT = 24
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
    }
}

/** A body as the viewport shows it: its exact geometry for picking and measuring, and its display mesh. */
class SceneBody(val id: String, val body: Body, val mesh: BodyMesh, val color: Rgb)

/** One face of one scene body: what a pick returns and a selection holds. */
data class FaceKey(val body: String, val face: Face)

/**
 * One edge of one scene body, as a pick of an edge returns it and a selection holds it, with the names of the [faces]
 * it bounds: by them it is found again once an edit has made the body anew.
 */
data class EdgeKey(val body: String, val edge: Edge, val faces: Set<FaceName>)

/** One vertex of one scene body, as a pick of a vertex returns it and a selection holds it, with the [faces] that meet there. */
data class VertexKey(val body: String, val vertex: Vertex, val faces: Set<FaceName>)

/** Everything the viewport draws, with every face numbered for the identity buffer (0 is the background). */
class Scene(val bodies: List<SceneBody>) {
    val faces: List<FaceKey> = bodies.flatMap { body -> body.mesh.faces.map { FaceKey(body.id, it.face) } }

    fun idOf(key: FaceKey): Int = faces.indexOf(key) + 1

    fun keyOf(id: Int): FaceKey? = faces.getOrNull(id - 1)
}
