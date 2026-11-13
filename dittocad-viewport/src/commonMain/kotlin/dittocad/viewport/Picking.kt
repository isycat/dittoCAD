package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the face under the pointer: the nearest place a ray meets the display meshes, which is the face the viewport
 * shows there. A ray tests only the faces whose bounding boxes it passes through.
 */
class Picking(scene: Scene, previous: Picking? = null) {
    /** The mesh corners bounded, and the boxes and triangles rays were tested against. */
    val work = Work()

    // Each body's faces bounded, taken from [previous] where the body is drawn there with the same mesh: a change to one
    // body, as a move, bounds only that body's faces again.
    private val byBody: Map<String, BodyFaces> = scene.bodies.associate { body ->
        body.id to (previous?.byBody?.get(body.id)?.takeIf { it.mesh === body.mesh } ?: BodyFaces(body.mesh, facesOf(body)))
    }

    // Each body's faces once, in the scene's order: a face found at the same distance as one before it gives way to it.
    private val bodies: List<BodyFaces> = scene.bodies.map { byBody.getValue(it.id) }.distinct()

    private val faces: List<Triple<FaceKey, FaceMesh, Aabb>> = bodies.flatMap { it.faces }

    /** A body's faces, bounded, and in a tree a ray finds those it passes through by. */
    private class BodyFaces(val mesh: BodyMesh, val faces: List<Triple<FaceKey, FaceMesh, Aabb>>) {
        val tree = BoxTree(faces.map { it.third })

        // A large face's triangles in a tree of their own, made the first time a ray reaches the face.
        private val triangleTrees = arrayOfNulls<BoxTree>(faces.size)

        /** The tree of face [index]'s triangles, or null where it has too few for one to help. */
        fun trianglesOf(index: Int, work: Work): BoxTree? {
            val mesh = faces[index].second
            if (mesh.triangles.size / CORNERS <= FEW) return null
            triangleTrees[index]?.let { return it }
            val boxes = (mesh.triangles.indices step CORNERS).map { t ->
                Aabb.of((t until t + CORNERS).map { mesh.positions[mesh.triangles[it]] })
            }
            // Its triangles bounded, counted as the work it is.
            work.add(boxes.size)
            return BoxTree(boxes).also { triangleTrees[index] = it }
        }
    }

    private fun facesOf(body: SceneBody) = body.mesh.faces.filter { it.positions.isNotEmpty() }.map { face ->
        work.add(face.positions.size)
        Triple(FaceKey(body.id, face.face), face, boundsOf(face.positions))
    }

    /**
     * Makes the trees of every large face's triangles ahead of the pointer, face by face while [going] says to: the first
     * ray to reach a large face finds its tree made, rather than making it on the window's thread mid-hover. A body
     * kept from the scene before keeps its trees.
     */
    fun warm(going: () -> Boolean) {
        for (body in bodies) {
            for (index in body.faces.indices) {
                if (!going()) return
                body.trianglesOf(index, work)
            }
        }
    }

    /** The face [ray] meets first, or null where it meets none. */
    fun faceAt(ray: Ray): FaceKey? = hitAt(ray)?.first

    /** The face [ray] meets first and how far along the ray it meets it, or null where it meets none. */
    fun hitAt(ray: Ray): Pair<FaceKey, Double>? {
        var nearest = Double.POSITIVE_INFINITY
        var found: FaceKey? = null
        // The scene's order of the face found, so that of two met at the same distance the earlier is, as it always was.
        var foundAt = Int.MAX_VALUE
        var first = 0
        for (body in bodies) {
            val start = first
            val visited = body.tree.entered(ray, { nearest }) { index ->
                val (key, mesh, _) = body.faces[index]
                val distance = nearestHit(ray, mesh, tree = body.trianglesOf(index, work))
                val tieBefore = distance == nearest && start + index < foundAt
                if (distance < nearest || (tieBefore && distance.isFinite())) {
                    nearest = distance
                    found = key
                    foundAt = start + index
                }
            }
            work.add(visited)
            first += body.faces.size
        }
        return found?.let { it to nearest }
    }

    /**
     * Whether [ray] meets any face before [limit] along it: whether something hides what lies there. Stops at the first
     * it finds, and never looks past [limit].
     */
    fun meetsBefore(ray: Ray, limit: Double): Boolean {
        var met = false
        for (body in bodies) {
            val visited = body.tree.entered(ray, { if (met) Double.NEGATIVE_INFINITY else limit }) { index ->
                if (!met && nearestHit(ray, body.faces[index].second, limit, body.trianglesOf(index, work)) < limit) met = true
            }
            work.add(visited)
            if (met) return true
        }
        return false
    }

    /** Every face [ray] meets, each once where it first meets it and how far along the ray that is, nearest first. */
    fun hitsAlong(ray: Ray): List<Pair<FaceKey, Double>> = faces.also { work.add(it.size) }.mapNotNull { (key, mesh, bounds) ->
        if (entry(ray, bounds).isInfinite()) null else nearestHit(ray, mesh).takeIf { it.isFinite() }?.let { key to it }
    }.sortedBy { it.second }

    /**
     * How far along [ray] it first meets [mesh], or infinity; any distance below [enough] is answered at once. Where [tree]
     * holds the mesh's triangles, it looks only at those whose boxes the ray enters before the nearest met so far.
     */
    private fun nearestHit(ray: Ray, mesh: FaceMesh, enough: Double = Double.NEGATIVE_INFINITY, tree: BoxTree? = null): Double {
        var nearest = Double.POSITIVE_INFINITY

        // Read one by one: a triple of them would box each, for every triangle of every face a ray passes.
        fun at(t: Int) = mesh.positions[mesh.triangles[t]]
        if (tree == null) {
            work.add(mesh.triangles.size / CORNERS)
            for (t in mesh.triangles.indices step CORNERS) {
                nearest = min(nearest, hit(ray, at(t), at(t + 1), at(t + 2)))
                if (nearest < enough) return nearest
            }
            return nearest
        }
        val visited = tree.entered(ray, { if (nearest < enough) Double.NEGATIVE_INFINITY else nearest }) { triangle ->
            val t = triangle * CORNERS
            nearest = min(nearest, hit(ray, at(t), at(t + 1), at(t + 2)))
        }
        work.add(visited)
        return nearest
    }

    private companion object {
        // Rays parallel to a triangle's plane, to within this, miss it.
        const val PARALLEL = 1e-12

        /** The box about [points], found in one pass over them rather than one for each side. */
        fun boundsOf(points: List<Vec3>): Aabb {
            var (lowX, lowY, lowZ) = Triple(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
            var (highX, highY, highZ) = Triple(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)
            require(points.isNotEmpty()) { "no points to bound" }
            for (point in points) {
                lowX = minOf(lowX, point.x)
                lowY = minOf(lowY, point.y)
                lowZ = minOf(lowZ, point.z)
                highX = maxOf(highX, point.x)
                highY = maxOf(highY, point.y)
                highZ = maxOf(highZ, point.z)
            }
            return Aabb(Vec3(lowX, lowY, lowZ), Vec3(highX, highY, highZ))
        }

        /** How far along [ray] it enters [box], or infinity where it misses. */
        fun entry(ray: Ray, box: Aabb): Double {
            var near = ray.from
            var far = Double.POSITIVE_INFINITY
            for (axis in 0 until AXES) {
                val origin = ray.origin.axis(axis)
                val direction = ray.direction.axis(axis)
                val (low, high) = box.min.axis(axis) to box.max.axis(axis)
                if (abs(direction) < PARALLEL) {
                    if (origin < low || origin > high) return Double.POSITIVE_INFINITY
                } else {
                    val (a, b) = (low - origin) / direction to (high - origin) / direction
                    near = max(near, min(a, b))
                    far = min(far, max(a, b))
                    if (near > far) return Double.POSITIVE_INFINITY
                }
            }
            return near
        }

        /** How far along [ray] it meets triangle [a], [b], [c], from either side, or infinity where it misses. */
        fun hit(ray: Ray, a: Vec3, b: Vec3, c: Vec3): Double {
            val ab = b - a
            val ac = c - a
            val p = ray.direction cross ac
            val determinant = ab dot p
            if (abs(determinant) < PARALLEL) return Double.POSITIVE_INFINITY
            val toOrigin = ray.origin - a
            val u = (toOrigin dot p) / determinant
            val q = toOrigin cross ab
            val v = (ray.direction dot q) / determinant
            val distance = (ac dot q) / determinant
            val inside = u >= 0.0 && v >= 0.0 && u + v <= 1.0
            return if (inside && distance > ray.from) distance else Double.POSITIVE_INFINITY
        }

        fun Vec3.axis(axis: Int): Double = when (axis) {
            0 -> x
            1 -> y
            else -> z
        }
    }
}

/** Corners of a triangle, and axes of space. */
private const val CORNERS = 3

// Faces of no more triangles than this are tested triangle by triangle: a tree would cost more than it saves.
private const val FEW = 32
private const val AXES = 3
