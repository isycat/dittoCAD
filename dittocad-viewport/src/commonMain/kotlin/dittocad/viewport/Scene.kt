package dittocad.viewport

import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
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

/**
 * A body as the viewport shows it: its exact geometry for picking and measuring, and its display mesh, in its [color],
 * its faces named in [faceColors] in theirs.
 */
class SceneBody(val id: String, val body: Body, val mesh: BodyMesh, val color: Rgb, val faceColors: Map<FaceName, Rgb> = emptyMap()) {
    /** The colour [face] is drawn in. */
    fun colorOf(face: Face): Rgb = faceColors[face.name] ?: color
}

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
    /** The faces, corners and pieces of edges indexed and looked up, and what has been asked of them. */
    val work = Work()

    val faces: List<FaceKey> = bodies.flatMap { body -> body.mesh.faces.map { FaceKey(body.id, it.face) } }

    // Where each body's faces start among [faces]: a face's id is found from its body and its place in the body's mesh,
    // which the mesh keeps however many scenes draw it, so a scene with one body changed indexes only that body's faces.
    private val firsts = IntArray(bodies.size).also { firsts ->
        bodies.indices.fold(0) { first, at -> first.also { firsts[at] = it } + bodies[at].mesh.faces.size }
    }

    private val indexById: Map<String, Int> by lazy { bodies.indices.reversed().associateBy { bodies[it].id } }

    fun idOf(key: FaceKey): Int {
        work.add()
        val at = indexById[key.body] ?: return 0
        val face = bodies[at].mesh.faceIndex[key.face] ?: return 0
        return firsts[at] + face + 1
    }

    fun keyOf(id: Int): FaceKey? = faces.getOrNull(id - 1)

    /** The first body of id [id], or null where none is. */
    fun body(id: String): SceneBody? = indexById[id]?.let(bodies::get)

    /** The display mesh of [key], or null where the scene draws no such face. */
    fun meshOf(key: FaceKey): FaceMesh? = body(key.body)?.mesh?.let { mesh -> mesh.faceIndex[key.face]?.let(mesh.faces::get) }

    /** Each body's corners, by the body's id, each place once a body: what a pointer snaps to. */
    val corners: List<Pair<String, Vec3>> by lazy {
        bodies.flatMap { body -> body.body.vertices.map { it.position }.distinct().map { body.id to it } }.also { work.add(it.size) }
    }

    /** The pieces of each body's edges as they are drawn, by the body's id. */
    val segments: List<Pair<String, Pair<Vec3, Vec3>>> by lazy {
        bodies.flatMap { body -> body.mesh.edges.flatMap { it.points.zipWithNext() }.map { body.id to it } }.also { work.add(it.size) }
    }
}
