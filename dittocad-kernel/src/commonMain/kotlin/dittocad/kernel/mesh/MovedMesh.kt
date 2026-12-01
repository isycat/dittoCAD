package dittocad.kernel.mesh

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.concurrent.Volatile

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
 * [motion][Body.motion] names the body it was first moved from, not [source]. A mesh moved already is moved again from
 * the one it was moved from, the two motions as one, as a body moved twice is ([Body.transformed]): what is read of the
 * mesh moves the first one's points once, and no point of the one between is moved to be read (a part's placed meshes
 * moved again outside its context moved every point of every part on the window's thread to bound its faces for picking).
 */
fun BodyMesh.movedTo(body: Body, source: Body, transform: Transform): BodyMesh {
    val (from, by) = motion?.let { it.source to (transform after it.transform) } ?: (this to transform)
    return BodyMesh(
        faces.mapIndexed { index, mesh ->
            val first = from.faces[index]
            FaceMesh(
                body.faces[placeOf(mesh.face, source.faces, index)],
                MovedPoints(first.positions, by, points = true),
                MovedPoints(first.normals, by, points = false),
                mesh.triangles,
                mesh.passing,
            )
        },
        edges.mapIndexed { index, line ->
            EdgePolyline(body.edges[placeOf(line.edge, source.edges, index)], MovedPoints(from.edges[index].points, by, points = true))
        },
        MeshMotion(from, by),
    )
}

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

/**
 * [source]'s points moved by [move], worked out all at once the first time one is read: the GPU draws a moved mesh as
 * its source under the motion, so a drag step moves no point that nothing on the CPU reads. Kept as their numbers, x, y
 * and z of each in turn, each read made a vector anew: a moved point kept as a vector took 44 bytes for its 24 of
 * numbers, 1.9 million of them on the RC buggy at rest (2026-12-01).
 */
internal class MovedPoints(private val source: List<Vec3>, private val move: Transform, private val points: Boolean) :
    AbstractList<Vec3>(),
    RandomAccess {
    // Kept in a field of its own, not a lazy value with its own work to run: a moved mesh is made for each body a part
    // places, 210 thousand of these on the RC buggy, and each lazy value held its work and itself, 40 bytes, till read.
    // Two threads that read it first at once each move the points, alike.
    @Volatile private var moved: DoubleArray? = null

    override val size: Int get() = source.size

    override fun get(index: Int): Vec3 {
        val numbers = moved ?: movedNow()
        val at = index * AXES
        return Vec3(numbers[at], numbers[at + 1], numbers[at + 2])
    }

    fun x(index: Int): Double = (moved ?: movedNow())[index * AXES]

    fun y(index: Int): Double = (moved ?: movedNow())[index * AXES + 1]

    fun z(index: Int): Double = (moved ?: movedNow())[index * AXES + 2]

    private fun movedNow(): DoubleArray = DoubleArray(source.size * AXES).also { numbers ->
        source.forEachIndexed { index, point ->
            val to = if (points) move.point(point) else move.direction(point)
            numbers[index * AXES] = to.x
            numbers[index * AXES + 1] = to.y
            numbers[index * AXES + 2] = to.z
        }
        moved = numbers
    }

    private companion object {
        const val AXES = 3
    }
}

/**
 * This mesh of [source] as the mesh of [body], whose faces and edges are [source]'s in the same order, unmoved: the
 * same points, on [body]'s own faces and edges. A body kept long after it is meshed, as a collision's overlap is, is
 * meshed on a copy of itself ([dittocad.kernel.topology.unsearched]), so what meshing searched and kept stays with
 * the copy, and is let go with it.
 */
fun BodyMesh.onto(body: Body, source: Body): BodyMesh = BodyMesh(
    faces.mapIndexed { index, mesh ->
        FaceMesh(body.faces[placeOf(mesh.face, source.faces, index)], mesh.positions, mesh.normals, mesh.triangles, mesh.passing)
    },
    edges.mapIndexed { index, line -> EdgePolyline(body.edges[placeOf(line.edge, source.edges, index)], line.points) },
)
