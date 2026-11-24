package dittocad.viewport

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
 * How a surface answers light besides its colour, each from 0 to 1: how [metallic] it is, a metal mirroring what is
 * round it in its own colour; its [roughness], from polished to matt; the colour it glows in whatever the light
 * ([emissive], black for none) and how strongly, [glowIntensity] times that colour, up to [MOST_GLOW]; and its
 * [opacity], how much of what is behind it it hides. [PLAIN] is a colour's alone.
 */
data class Finish(
    val metallic: Double = 0.0,
    val roughness: Double = ROUGHNESS,
    val emissive: Rgb = NO_GLOW,
    val opacity: Double = 1.0,
    val glowIntensity: Double = 1.0,
) {
    companion object {
        /** The most a glow's intensity goes to: ten times its colour, past which it is white whatever the colour. */
        const val MOST_GLOW = 10.0

        /** How rough a surface is where nothing says: as the view has always lit volumes. */
        const val ROUGHNESS = 0.5
        val NO_GLOW = Rgb(0, 0, 0)
        val PLAIN = Finish()
    }
}

/**
 * A body as the viewport shows it: its exact geometry for picking and measuring, and its display mesh, in its [color]
 * and [finish], its faces named in [faceColors] in theirs and those named in [faceFinishes] finished as they say, each
 * of its mesh's faces as much shown as [shown] says.
 */
class SceneBody(
    val id: String,
    val body: Body,
    val mesh: BodyMesh,
    val color: Rgb,
    val faceColors: Map<FaceName, Rgb> = emptyMap(),
    val finish: Finish = Finish.PLAIN,
    val faceFinishes: Map<FaceName, Finish> = emptyMap(),
    /**
     * How much of each of [mesh]'s faces shows, by its place there, as a volume without end fades out past where it acts
     * ([faded]); all of each where empty.
     */
    val shown: List<Double> = emptyList(),
) {
    /** How much of the face at [index] in [mesh] shows, besides its finish: all of it but where it fades. */
    fun shownAt(index: Int): Double = shown.getOrNull(index) ?: 1.0

    /** The colour [face] is drawn in. */
    fun colorOf(face: Face): Rgb = faceColors[face.name] ?: color

    /** How [face] answers light. */
    fun finishOf(face: Face): Finish = faceFinishes[face.name] ?: finish

    /** Whether any of it is seen through by its own finish, whatever marks it. */
    val seenThrough: Boolean = finish.opacity < 1.0 || faceFinishes.values.any { it.opacity < 1.0 } || shown.any { it < 1.0 }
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

    /** Every face, in id order: listed only when asked, so a scene made each step of a drag indexes no face it does not draw anew. */
    val faces: List<FaceKey> by lazy { facesOf(bodies, work) }

    // Where each body's faces start among [faces]: a face's id is found from its body and its place in the body's mesh,
    // which the mesh keeps however many scenes draw it, so a scene with one body changed indexes only that body's faces.
    private val firsts = IntArray(bodies.size).also { firsts ->
        bodies.indices.fold(0) { first, at -> first.also { firsts[at] = it } + bodies[at].mesh.faces.size }
    }

    /** How many faces the scene draws: the highest id a face has. */
    val faceCount: Int = bodies.sumOf { it.mesh.faces.size }

    private val indexById: Map<String, Int> by lazy { bodies.indices.reversed().associateBy { bodies[it].id } }

    fun idOf(key: FaceKey): Int {
        work.add()
        val at = indexById[key.body] ?: return 0
        val face = bodies[at].mesh.faceIndex[key.face] ?: return 0
        return firsts[at] + face + 1
    }

    fun keyOf(id: Int): FaceKey? {
        if (id < 1 || id > faceCount) return null
        val face = id - 1
        // The last body whose faces start at or before the face holds it: every body after that one starts past it.
        var low = 0
        var high = firsts.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (firsts[middle] <= face) low = middle else high = middle - 1
        }
        return FaceKey(bodies[low].id, bodies[low].mesh.faces[face - firsts[low]].face)
    }

    // Each body id's places among [bodies], in order.
    private val placesById: Map<String, List<Int>> by lazy { bodies.indices.groupBy { bodies[it].id } }

    /** The faces of the bodies of id [body], in order: looked up, never found by asking every face of the scene. */
    fun facesOf(body: String): List<FaceKey> {
        val places = placesById[body].orEmpty()
        // A body drawn once, as nearly every one is, gives its mesh's keys themselves, never a copy of them.
        return places.singleOrNull()?.let { keysAt(it, body) } ?: places.flatMap { keysAt(it, body) }
    }

    private fun keysAt(at: Int, body: String): List<FaceKey> {
        val mesh = bodies[at].mesh
        // The body's own keys, never every face of the scene's named to find them: a size drawn on a picked edge asked
        // after one volume's faces each frame of a turning view, and the RC buggy's every face was named for each new
        // drawing, 9 MB over sixty frames of a chamfer's drag (2026-11-20).
        return keysOfMeshes[mesh]?.takeIf { it.size == mesh.faces.size && (it.isEmpty() || it.first().body == body) }
            ?: mesh.faces.map { FaceKey(body, it.face) }.also { work.add(it.size) }
    }

    /** The first body of id [id], or null where none is. */
    fun body(id: String): SceneBody? = indexById[id]?.let(bodies::get)

    /** The display mesh of [key], or null where the scene draws no such face. */
    fun meshOf(key: FaceKey): FaceMesh? = body(key.body)?.mesh?.let { mesh -> mesh.faceIndex[key.face]?.let(mesh.faces::get) }

    /** Each body's corners, by the body's id, each place once a body: what a pointer snaps to. */
    val corners: List<Pair<String, Vec3>> by lazy {
        bodies.flatMap { body -> body.body.vertices.map { it.position }.distinct().map { body.id to it } }.also { work.add(it.size) }
    }

    /** The middle of each body's straight edges, by the body's id, each place once a body: what a pointer snaps to. */
    val midpoints: List<Pair<String, Vec3>> by lazy {
        bodies.flatMap { body ->
            body.body.edges.filter { it.curve is Line }.map { (it.startVertex.position + it.endVertex.position) / 2.0 }.distinct()
                .map { body.id to it }
        }.also { work.add(it.size) }
    }

    /**
     * The centres of each body's round edges and of its flat faces, by the body's id, each place once a body: what a
     * pointer snaps to.
     */
    val centres: List<Pair<String, Vec3>> by lazy {
        bodies.flatMap { body ->
            val round = body.body.edges.mapNotNull { (it.curve as? Circle)?.frame?.origin }
            val flat = body.mesh.faces.filter { it.face.surface is Plane }.mapNotNull { it.centroid }
            (round + flat).distinct().map { body.id to it }
        }.also { work.add(it.size) }
    }

    /** The pieces of each body's edges as they are drawn, by the body's id. */
    val segments: List<Pair<String, Pair<Vec3, Vec3>>> by lazy {
        bodies.flatMap { body -> body.mesh.edges.flatMap { it.points.zipWithNext() }.map { body.id to it } }.also { work.add(it.size) }
    }
}

// Each mesh's faces as keys, as the scene listed last named them. A body drawn as it was, in a scene made anew by each
// evaluation, keeps its keys: only a changed body's faces are named again, however many faces the model has.
private var keysOfMeshes: Map<BodyMesh, List<FaceKey>> = emptyMap()

private fun facesOf(bodies: List<SceneBody>, work: Work): List<FaceKey> {
    val kept = keysOfMeshes
    val named = HashMap<BodyMesh, List<FaceKey>>(bodies.size)
    val faces = ArrayList<FaceKey>(bodies.sumOf { it.mesh.faces.size })
    for (body in bodies) {
        val keys = (named[body.mesh] ?: kept[body.mesh])?.takeIf { it.isEmpty() || it.first().body == body.id }
            ?: body.mesh.faces.map { FaceKey(body.id, it.face) }.also { work.add(it.size) }
        named[body.mesh] = keys
        faces.addAll(keys)
    }
    keysOfMeshes = named
    return faces
}
