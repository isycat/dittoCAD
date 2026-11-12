package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import kotlin.math.abs

/**
 * A group of bodies no plane square to the axes keeps apart, with the order its own partition gives them. Its faces'
 * ids run from 1 in the order of [bodies] and of each one's faces.
 */
internal class Piece(val bodies: List<SceneBody>, val order: DepthOrder) {
    /** Whether [others] are these bodies as they were: the same meshes, in the same colours. */
    fun isOf(others: List<SceneBody>): Boolean = others.size == bodies.size &&
        others.indices.all {
            others[it].mesh === bodies[it].mesh && others[it].color == bodies[it].color && others[it].faceColors == bodies[it].faceColors
        }

    /**
     * This group as [others], where they are these bodies all moved by one rigid motion, as a group moved whole is, in
     * the same colours: its order moved with them, nothing partitioned again. Null where they are not.
     */
    fun movedTo(others: List<SceneBody>): Piece? {
        if (others.size != bodies.size) return null
        val motions = others.indices.map { index ->
            val (was, now) = bodies[index] to others[index]
            if (was.color == now.color && was.faceColors == now.faceColors) motionBetween(was.mesh, now.mesh) else null
        }
        val common = motions.firstOrNull()?.takeIf { first -> motions.all { it != null && first.near(it) } }
        return common?.let { Piece(others, order.moved(it)) }
    }
}

/** The rigid motion that takes [from] to [to] where both are one mesh moved; null where they are not. */
private fun motionBetween(from: BodyMesh, to: BodyMesh): Transform? {
    val source = from.motion?.source ?: from
    if ((to.motion?.source ?: to) !== source) return null
    val there = to.motion?.transform ?: Transform.IDENTITY
    return from.motion?.transform?.let { there after it.inverse() } ?: there
}

/** Whether [other] moves every point as this does, to far below anything drawn. */
private fun Transform.near(other: Transform): Boolean =
    listOf(row0 to other.row0, row1 to other.row1, row2 to other.row2).all { (a, b) -> a.distanceTo(b) <= SAME_TURN } &&
        translation.distanceTo(other.translation) <= SAME_MOVE * maxOf(1.0, translation.length)

// How near two motions' rows and moves must be to be one motion, worked out along different bodies' placings.
private const val SAME_TURN = 1e-9
private const val SAME_MOVE = 1e-9

/**
 * Orders [scene] by keeping its bodies apart: planes square to the axes that no body crosses divide them into groups,
 * each ordered by a partition of its own, or taken from [kept] where its bodies are unchanged; under those planes the
 * groups' orders become one. Painted from either side of such a plane, what is behind it is painted first, so the
 * order is as exact as one partition of everything. A body's faces keep the ids the scene gives them.
 */
internal class Stitching(private val scene: Scene, private val kept: List<Piece>) {
    private val size = sceneSize(scene)

    // How far apart two bodies must be for a plane between them to keep them apart: well clear of the hair edges are
    // set off by, so none crosses it.
    private val gap = size * GAP

    private val firstFace = IntArray(scene.bodies.size).also { first ->
        var next = 1
        scene.bodies.forEachIndexed { index, body ->
            first[index] = next
            next += body.mesh.faces.size
        }
    }
    private val indexOf = scene.bodies.withIndex().associate { (index, body) -> body to index }

    private val mesh = PaintMesh()
    private val strokes = mutableListOf<Stroke>()
    private val planes = mutableListOf<PlaneOf?>()
    private val front = Ints()
    private val back = Ints()
    private val starts = Ints()
    private val ends = Ints()
    private val items = Ints()
    private val pieces = mutableListOf<Piece>()

    fun build(): DepthOrder {
        // An empty scene is one empty leaf: a tree always has its root.
        if (scene.bodies.isNotEmpty()) group(scene.bodies) else node(null)
        val colors = listOf(Rgb(0, 0, 0)) + scene.bodies.flatMap { body -> body.mesh.faces.map { body.colorOf(it.face) } }
        val tree = Tree(planes.toList(), front.toArray(), back.toArray(), starts.toArray(), ends.toArray(), items.toArray())
        return DepthOrder(mesh, strokes.toList(), colors, tree, size, pieces = pieces.toList())
    }

    /** Adds [bodies] as the next node, and returns its index: a plane keeping two groups of them apart, or one group. */
    private fun group(bodies: List<SceneBody>): Int {
        val apart = apart(bodies) ?: return piece(bodies)
        val node = node(apart.plane)
        val (behind, before) = apart.sides
        val backNode = group(behind)
        val frontNode = group(before)
        back[node] = backNode
        front[node] = frontNode
        return node
    }

    private fun node(plane: PlaneOf?): Int {
        planes.add(plane)
        front.add(-1)
        back.add(-1)
        starts.add(items.size)
        ends.add(items.size)
        return planes.size - 1
    }

    /** A plane square to an axis that keeps [bodies] apart, the ones behind it and those in front; the most even one. */
    private fun apart(bodies: List<SceneBody>): Apart? {
        if (bodies.size < 2) return null
        return (0 until AXES).mapNotNull { axis ->
            val sorted = bodies.sortedBy { it.body.bounds.min[axis] }
            var reach = Double.NEGATIVE_INFINITY
            (1 until sorted.size).mapNotNull { count ->
                reach = maxOf(reach, sorted[count - 1].body.bounds.max[axis])
                val start = sorted[count].body.bounds.min[axis]
                if (start - reach > 2 * gap) Triple(axis, (reach + start) / 2, count) else null
            }.minByOrNull { abs(2 * it.third - sorted.size) }?.let { (axis, at, count) ->
                val normal = Vec3(if (axis == 0) 1.0 else 0.0, if (axis == 1) 1.0 else 0.0, if (axis == 2) 1.0 else 0.0)
                Apart(PlaneOf(normal, at), sorted.take(count) to sorted.drop(count), abs(2 * count - sorted.size))
            }
        }.minByOrNull { it.uneven }
    }

    private class Apart(val plane: PlaneOf, val sides: Pair<List<SceneBody>, List<SceneBody>>, val uneven: Int)

    /** [bodies] as one group, its order kept from before where they are unchanged, under a node of its own. */
    private fun piece(bodies: List<SceneBody>): Int {
        val piece = kept.firstOrNull { it.isOf(bodies) } ?: kept.firstNotNullOfOrNull { it.movedTo(bodies) }
            ?: Piece(bodies, Partition(Scene(bodies)).build())
        pieces += piece
        // Its face ids, from its own to the scene's.
        val ids = IntArray(piece.order.colors.size)
        var local = 1
        bodies.forEach { body ->
            val first = firstFace[indexOf.getValue(body)]
            repeat(body.mesh.faces.size) { ids[local++] = first + it }
        }
        val order = piece.order
        val firstTriangle = PaintMesh.append(mesh, order.mesh) { ids[it] }
        val firstStroke = strokes.size
        val firstNode = planes.size
        order.strokes.forEach { stroke ->
            strokes += Stroke(
                stroke.from,
                stroke.to,
                stroke.capsFrom,
                stroke.capsTo,
                IntArray(stroke.faces.size) { ids[stroke.faces[it]] },
                stroke.turning,
                IntArray(stroke.along.size) { stroke.along[it] + Along.lying(firstNode, false) },
            )
        }
        val tree = order.tree
        for (node in 0 until tree.nodes) {
            planes.add(tree.planes[node])
            front.add(tree.front[node].let { if (it < 0) it else it + firstNode })
            back.add(tree.back[node].let { if (it < 0) it else it + firstNode })
            starts.add(items.size)
            for (item in tree.starts[node] until tree.ends[node]) {
                val code = tree.items[item]
                items.add(if (code >= 0) code + firstTriangle else code - firstStroke)
            }
            ends.add(items.size)
        }
        return firstNode
    }

    private operator fun Vec3.get(axis: Int): Double = when (axis) {
        0 -> x
        1 -> y
        else -> z
    }

    private companion object {
        const val AXES = 3
        const val GAP = 1e-4

        fun sceneSize(scene: Scene): Double {
            val bounds = scene.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union) ?: return 1.0
            return (bounds.max - bounds.min).length.coerceAtLeast(1.0)
        }
    }
}
