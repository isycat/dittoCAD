package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.xAt
import dittocad.kernel.mesh.yAt
import dittocad.kernel.mesh.zAt
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Whether two solids, as their meshes draw them, come near enough to take up the same space: the cheap look that comes
 * before the kernel's exact intersection, so two parts whose boxes meet with no part of either near the other never
 * reach it. A mesh lies within its chord tolerance of its solid, so a point of one within twice that of the other is
 * enough: no overlap, however thin, is passed over, whatever the overlap warning threshold, as each is warned of or
 * counted.
 */
internal object MeshOverlap {
    /**
     * Whether some point of [a]'s mesh, placed by [atA], lies inside [b]'s, placed by [atB], or within [near] of it, or
     * one of [b]'s so of [a]'s.
     */
    fun mayOverlap(a: BodyMesh, atA: Transform, b: BodyMesh, atB: Transform, near: Double): Boolean =
        mayOverlap(Placed(a, atA), Placed(b, atB), near)

    /**
     * [mayOverlap] of two meshes already placed, as a search keeps them for each pair they are in: a triangle of one
     * within [near] of a triangle of the other, the two meshes' triangle trees walked together, each in its own frame,
     * and none further once one is found; else, where none is, one mesh wholly inside the other, as any one of its
     * corners tells. Every triangle near the other is looked at, never a sample of points.
     */
    fun mayOverlap(one: Placed, other: Placed, near: Double, room: Room = Room()): Boolean {
        if (!one.box.overlaps(other.box, 2 * near)) return false
        val into = other.back after one.at
        val (mine, theirs) = room.mine to room.theirs
        var met = false
        one.tree.overlapping(other.tree, near, into, room.walk) { a, b ->
            one.cornersInto(a, into, mine)
            other.cornersInto(b, Transform.IDENTITY, theirs)
            met = TriangleGap.within(mine, theirs, near)
            met
        }
        return met || other.holdsAnyOf(one) || one.holdsAnyOf(other)
    }

    /**
     * Which faces of [one]'s mesh come within [near] of which of [other]'s, by their places in each mesh's faces, the
     * first in the high half of each number: every pair of triangles the two trees hold within [near] of each other
     * looked at, but for those of a pair of faces already found.
     */
    fun facesNear(one: Placed, other: Placed, near: Double, room: Room = Room()): Set<Long> {
        val found = LinkedHashSet<Long>()
        if (!one.box.overlaps(other.box, 2 * near)) return found
        val into = other.back after one.at
        val (mine, theirs) = room.mine to room.theirs
        one.tree.overlapping(other.tree, near, into, room.walk) { a, b ->
            val pair = one.triangles.faceOf(a).toLong() shl Int.SIZE_BITS or other.triangles.faceOf(b).toLong()
            if (pair !in found) {
                one.cornersInto(a, into, mine)
                other.cornersInto(b, Transform.IDENTITY, theirs)
                if (TriangleGap.within(mine, theirs, near)) found += pair
            }
            false
        }
        return found
    }

    /**
     * Where [mayOverlap] writes its numbers, kept by whoever asks it again and again on one thread, as a search's worker
     * does for each pair of bodies: two meshes apart, asked for each pair, made their numbers anew each time.
     */
    class Room {
        internal val mine = DoubleArray(TRIANGLE)
        internal val theirs = DoubleArray(TRIANGLE)
        internal val walk = BoxTree.Room()
    }

    /**
     * Whether [proven] holds at a point the meshes show likely inside both solids: the middle of a triangle of [one]
     * within both boxes, stepped [tolerance] into [one] against its outward normal, inside [other]'s mesh further than
     * both meshes' [tolerance] from every one of its triangles, each such point asked in turn until one is proven. Each
     * mesh lies about its tolerance off its solid, so such points likely lie within both; but only [proven], the
     * kernel's answer, proves an overlap, so how far each mesh truly lies off its solid changes no result. False where
     * none is proven, and the meshes say nothing either way: the pair is then intersected exactly.
     */
    fun provenDeep(one: Placed, other: Placed, tolerance: Double, proven: (Vec3) -> Boolean): Boolean {
        if (!one.box.overlaps(other.box)) return false
        val met = one.box.intersection(other.box)
        val depth = 2 * tolerance
        val into = other.back after one.at
        return one.tree.overlapping(one.back.placed(met), 0.0).any { t ->
            val inward = one.middleInward(t, tolerance) ?: return@any false
            val placed = one.at.point(inward)
            met.contains(placed) && other.deepInside(into.point(inward), depth) && proven(placed)
        }
    }

    /**
     * A mesh's triangles in its own frame, nine numbers each, and their boxes in a tree: the same wherever the mesh is
     * placed, so every part placing the same mesh reads one ([Placed]). Each part placing its own copy held the buggy's
     * meshes over again as numbers and boxes, a part for each of its 642 placings of 198 solids.
     */
    class Triangles(mesh: BodyMesh) {
        private val corners: DoubleArray
        private val count: Int

        /** The mesh's box in its own frame. */
        val own: Aabb

        /** The triangles' boxes, in the mesh's own frame. */
        val tree: BoxTree

        /** The mesh's first corner in its own frame, where it has one. */
        val first: Vec3?

        /** The face of each triangle, by its place in the mesh's faces. */
        private val faceOf: IntArray

        /** The names of the faces of the mesh, by their places in its faces. */
        val names: List<FaceName> = mesh.faces.map { it.face.name }

        /** The faces the mesh has triangles of. */
        val shown: Set<Face> = mesh.faces.filter { it.triangles.isNotEmpty() }.mapTo(LinkedHashSet()) { it.face }

        init {
            val all = mesh.faces.sumOf { it.triangles.size }
            corners = DoubleArray(all * AXES)
            faceOf = IntArray(all / CORNERS)
            var next = 0
            var triangle = 0
            mesh.faces.forEachIndexed { at, face ->
                repeat(face.triangles.size / CORNERS) { faceOf[triangle++] = at }
                val points = face.positions
                face.triangles.forEach { index ->
                    corners[next++] = points.xAt(index)
                    corners[next++] = points.yAt(index)
                    corners[next++] = points.zAt(index)
                }
            }
            count = all / CORNERS
            own = boxOf(corners)
            tree = BoxTree(List(count) { triangleBox(it) })
            first = if (count == 0) null else Vec3(corners[0], corners[1], corners[2])
        }

        /** The place in the mesh's faces of the face triangle [t] is of. */
        fun faceOf(t: Int): Int = faceOf[t]

        private fun triangleBox(t: Int): Aabb {
            val base = t * TRIANGLE
            return Aabb(
                Vec3(lowest(base, 0), lowest(base, 1), lowest(base, 2)),
                Vec3(highest(base, 0), highest(base, 1), highest(base, 2)),
            )
        }

        private fun lowest(base: Int, axis: Int): Double =
            min(corners[base + axis], min(corners[base + AXES + axis], corners[base + 2 * AXES + axis]))

        private fun highest(base: Int, axis: Int): Double =
            max(corners[base + axis], max(corners[base + AXES + axis], corners[base + 2 * AXES + axis]))

        /** Triangle [t]'s nine numbers carried by [into], written into [out]. */
        fun cornersInto(t: Int, into: Transform, out: DoubleArray) {
            val base = t * TRIANGLE
            for (k in 0 until CORNERS) {
                val from = base + k * AXES
                val p = if (into == Transform.IDENTITY) null else into.point(Vec3(corners[from], corners[from + 1], corners[from + 2]))
                out[k * AXES] = p?.x ?: corners[from]
                out[k * AXES + 1] = p?.y ?: corners[from + 1]
                out[k * AXES + 2] = p?.z ?: corners[from + 2]
            }
        }

        /** The middle of triangle [t] stepped [by] against its outward normal, in the mesh's own frame; null where it has no area. */
        fun middleInward(t: Int, by: Double): Vec3? {
            val base = t * TRIANGLE
            val a = Vec3(corners[base], corners[base + 1], corners[base + 2])
            val b = Vec3(corners[base + AXES], corners[base + AXES + 1], corners[base + AXES + 2])
            val c = Vec3(corners[base + 2 * AXES], corners[base + 2 * AXES + 1], corners[base + 2 * AXES + 2])
            val across = (b - a) cross (c - a)
            return across.length.takeIf { it > 0.0 }?.let { (a + b + c) / CORNERS.toDouble() - across * (by / it) }
        }

        /** Whether [p], in the mesh's own frame, is inside the mesh and further than [depth] from every one of its triangles. */
        fun deepInside(p: Vec3, depth: Double): Boolean = inside(p) &&
            tree.overlapping(Aabb(p, p), depth).none { TriangleGap.squaredDistance(corners, it * TRIANGLE, p.x, p.y, p.z) <= depth * depth }

        /**
         * Whether [p], in the mesh's own frame, is inside the mesh: a ray up Z from it, nudged off the mesh's edges,
         * crosses it an odd number of times. Only the triangles whose boxes the ray meets are asked, and none is listed.
         */
        fun inside(p: Vec3): Boolean {
            if (!own.contains(p)) return false
            val x = p.x + NUDGE
            val y = p.y + NUDGE * NUDGE_Y
            return tree.countMeeting(Vec3(x, y, p.z), UP, own.maxZ - p.z) { crossedAbove(it, x, y, p.z) } % 2 == 1
        }

        /** Whether triangle [t] lies over the point at [x], [y] across X and Y, higher than [z] there. */
        private fun crossedAbove(t: Int, x: Double, y: Double, z: Double): Boolean {
            val base = t * TRIANGLE
            val ax = corners[base]
            val ay = corners[base + 1]
            val bx = corners[base + AXES]
            val by = corners[base + AXES + 1]
            val cx = corners[base + 2 * AXES]
            val cy = corners[base + 2 * AXES + 1]
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (area == 0.0) return false
            val u = ((bx - x) * (cy - y) - (cx - x) * (by - y)) / area
            val v = ((cx - x) * (ay - y) - (ax - x) * (cy - y)) / area
            val w = 1.0 - u - v
            return u >= 0.0 && v >= 0.0 && w >= 0.0 &&
                u * corners[base + 2] + v * corners[base + AXES + 2] + w * corners[base + 2 * AXES + 2] > z
        }
    }

    /**
     * A mesh's [triangles], in its own frame, and where the mesh is placed ([at]): a point or triangle of another mesh is
     * carried into this one's frame to be asked about, never this mesh into another's.
     */
    class Placed(val triangles: Triangles, val at: Transform) {
        constructor(mesh: BodyMesh, at: Transform) : this(Triangles(mesh), at)

        /** How a point where the mesh is placed is carried into its own frame. */
        val back: Transform = at.inverse()

        /** The triangles' boxes, in the mesh's own frame. */
        val tree: BoxTree get() = triangles.tree

        /** The mesh's box where it is placed. */
        val box: Aabb = if (at == Transform.IDENTITY) triangles.own else at.placed(triangles.own)

        /** The mesh's first corner where it is placed: whether it lies inside another mesh tells whether all of it does, where none of their triangles meet. */
        private val first: Vec3? = triangles.first?.let(at::point)

        /** Triangle [t]'s nine numbers carried by [into], written into [out]. */
        fun cornersInto(t: Int, into: Transform, out: DoubleArray) = triangles.cornersInto(t, into, out)

        /** Whether a corner of [other]'s mesh lies inside this one: where no triangle of either comes near the other, all of it does, or none. */
        fun holdsAnyOf(other: Placed): Boolean = other.first?.let { back.point(it) }?.let { triangles.inside(it) } ?: false

        /** The middle of triangle [t] stepped [by] against its outward normal, in the mesh's own frame; null where it has no area. */
        fun middleInward(t: Int, by: Double): Vec3? = triangles.middleInward(t, by)

        /** Whether [p], in the mesh's own frame, is inside the mesh and further than [depth] from every one of its triangles. */
        fun deepInside(p: Vec3, depth: Double): Boolean = triangles.deepInside(p, depth)
    }

    private fun boxOf(corners: DoubleArray): Aabb {
        if (corners.isEmpty()) return Aabb(Vec3.ZERO, Vec3.ZERO)
        val low = DoubleArray(AXES) { Double.POSITIVE_INFINITY }
        val high = DoubleArray(AXES) { Double.NEGATIVE_INFINITY }
        corners.forEachIndexed { index, value ->
            low[index % AXES] = min(low[index % AXES], value)
            high[index % AXES] = max(high[index % AXES], value)
        }
        return Aabb(Vec3(low[0], low[1], low[2]), Vec3(high[0], high[1], high[2]))
    }

    internal const val AXES = 3

    internal const val CORNERS = 3

    // The numbers of a triangle: three corners of three each.
    private const val TRIANGLE = AXES * CORNERS

    private val UP = Vec3(0.0, 0.0, 1.0)

    // How far a ray is nudged off the point it starts from, so it never runs along an edge the triangles share.
    private const val NUDGE = 1.234_567e-7
    private const val NUDGE_Y = 0.7_654_321
}
