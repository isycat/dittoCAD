package dittocad.kernel.mesh

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body

/**
 * This mesh of [body]'s [motion source][Body.motion] as the mesh of [body]: each face's and edge's points moved as the
 * body was, onto its own faces and edges, which are the source's in the same order. Within the same tolerance of the
 * exact faces as this one, since a rigid motion keeps every distance; no face is meshed again. It says it is this mesh
 * moved ([BodyMesh.motion]), its edges divided as the source's were, so a mesh of [body] edited keeps what the edit left.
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
    val facePlaces = Indexer(source.faces)
    val edgePlaces = Indexer(source.edges)
    return BodyMesh(
        faces.mapIndexed { index, mesh ->
            val first = from.faces[index]
            FaceMesh(
                body.faces[facePlaces.placeOf(mesh.face, index)],
                MovedPoints(first.positions, by, points = true),
                MovedPoints(first.normals, by, points = false),
                mesh.triangles,
                mesh.passing,
            )
        },
        edges.mapIndexed { index, line ->
            EdgePolyline(body.edges[edgePlaces.placeOf(line.edge, index)], MovedPoints(from.edges[index].points, by, points = true))
        },
        MeshMotion(from, by),
    ).also { moved -> from.divided?.let { moved.divided = Divided(body, it.rule) } }
}

/**
 * Where an item stands in [all]: found by identity, first at [guess], where a mesh lists the faces or edges of its body
 * in their own order (making no map for each body moved at each step of a drag, Wabeco's moved group, 2026-11-17), and
 * only on a first miss indexed in one pass so an out-of-order mesh stays O(n) instead of O(n²).
 */
private class Indexer<T : Any>(private val all: List<T>) {
    private var places: LinkedHashMap<T, Int>? = null

    fun placeOf(item: T, guess: Int): Int {
        if (all.getOrNull(guess) === item) return guess
        val map = places ?: LinkedHashMap<T, Int>(all.size).also { built ->
            all.forEachIndexed { index, element ->
                MeshWork.movedIndexScanned()
                if (element !in built) built[element] = index
            }
            places = built
        }
        val at = map[item]
        if (at != null && all[at] === item) return at
        val same = all.indexOfFirst { it === item }
        return if (same >= 0) same else checkNotNull(at) { "not one of the source's" }
    }
}

/**
 * [source]'s points moved by [move], each worked out as it is read: the GPU draws a moved mesh as its source under the
 * motion, so a drag step moves no point that nothing on the CPU reads, and what reads one, as picking's and a collision
 * search's boxes do, keeps what it needs of it. A number of a point moved is three products and three sums, no more
 * than reading one kept; kept, the moved numbers of the RC buggy's placed parts held 41 MB at rest (2026-12-01).
 */
internal class MovedPoints(private val source: List<Vec3>, private val move: Transform, private val points: Boolean) :
    AbstractList<Vec3>(),
    RandomAccess {
    override val size: Int get() = source.size

    override fun get(index: Int): Vec3 = source[index].let { if (points) move.point(it) else move.direction(it) }

    fun x(index: Int): Double = along(move.row0, index).let { if (points) it + move.translation.x else it }

    fun y(index: Int): Double = along(move.row1, index).let { if (points) it + move.translation.y else it }

    fun z(index: Int): Double = along(move.row2, index).let { if (points) it + move.translation.z else it }

    // A row of the motion's matrix times the point, in the order Transform.direction works it, so each number is the same.
    private fun along(row: Vec3, index: Int): Double = row.x * source.xAt(index) + row.y * source.yAt(index) + row.z * source.zAt(index)
}

/**
 * This mesh of [source] as the mesh of [body], whose faces and edges are [source]'s in the same order, unmoved: the
 * same points, on [body]'s own faces and edges. A body kept long after it is meshed, as a collision's overlap is, is
 * meshed on a copy of itself ([dittocad.kernel.topology.unsearched]), so what meshing searched and kept stays with
 * the copy, and is let go with it.
 */
fun BodyMesh.onto(body: Body, source: Body): BodyMesh {
    val facePlaces = Indexer(source.faces)
    val edgePlaces = Indexer(source.edges)
    return BodyMesh(
        faces.mapIndexed { index, mesh ->
            FaceMesh(body.faces[facePlaces.placeOf(mesh.face, index)], mesh.positions, mesh.normals, mesh.triangles, mesh.passing)
        },
        edges.mapIndexed { index, line -> EdgePolyline(body.edges[edgePlaces.placeOf(line.edge, index)], line.points) },
    )
}
