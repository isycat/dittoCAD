package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.floatBoxTree
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.MeshCorners
import dittocad.kernel.mesh.xAt
import dittocad.kernel.mesh.yAt
import dittocad.kernel.mesh.zAt
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.max
import kotlin.math.min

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
     * A mesh's triangles in its own frame and their boxes in a tree: the same wherever the mesh is placed, so every part
     * placing the same mesh reads one ([Placed]). A triangle's nine numbers are read from the mesh's own points through
     * its corners, never kept again: beside the tree this keeps one number a triangle, its face, and one a face. Kept
     * over again, nine numbers a triangle, they held 71 MB of the RC buggy's meshes a second time while a search ran
     * (2026-12-23).
     */
    class Triangles(mesh: BodyMesh) {
        private val points: List<List<Vec3>> = mesh.faces.map { it.positions }
        private val cornersOf: List<MeshCorners> = mesh.faces.map { it.triangles }

        /** The face of each triangle, by its place in the mesh's faces. */
        private val faceOf: IntArray

        /** How many triangles come before each face's first. */
        private val before: IntArray = IntArray(cornersOf.size)

        private val count: Int

        /** The mesh's box in its own frame. */
        val own: Aabb

        /** The triangles' boxes, in the mesh's own frame. */
        val tree: BoxTree

        /** The mesh's first corner in its own frame, where it has one. */
        val first: Vec3?

        /** The names of the faces of the mesh, by their places in its faces. */
        val names: List<FaceName> = mesh.faces.map { it.face.name }

        /** The faces the mesh has triangles of. */
        val shown: Set<Face> = mesh.faces.filter { it.triangles.isNotEmpty() }.mapTo(LinkedHashSet()) { it.face }

        /** How many numbers this keeps of its own beside the tree and the mesh's: what a test counts. */
        val numbersKept: Int get() = faceOf.size + before.size

        init {
            var triangle = 0
            cornersOf.forEachIndexed { at, corners -> before[at] = triangle.also { triangle += corners.size / CORNERS } }
            count = triangle
            faceOf = IntArray(count)
            cornersOf.forEachIndexed { at, corners -> faceOf.fill(at, before[at], before[at] + corners.size / CORNERS) }
            val numbers = DoubleArray(TRIANGLE)
            val lows = DoubleArray(count * AXES)
            val highs = DoubleArray(count * AXES)
            var minX = Double.POSITIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var minZ = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            var maxZ = Double.NEGATIVE_INFINITY
            for (t in 0 until count) {
                read(t, numbers)
                val lx = lowest(numbers, 0)
                val ly = lowest(numbers, 1)
                val lz = lowest(numbers, 2)
                val hx = highest(numbers, 0)
                val hy = highest(numbers, 1)
                val hz = highest(numbers, 2)
                val at = t * AXES
                lows[at] = lx
                lows[at + 1] = ly
                lows[at + 2] = lz
                highs[at] = hx
                highs[at + 1] = hy
                highs[at + 2] = hz
                minX = min(minX, lx)
                minY = min(minY, ly)
                minZ = min(minZ, lz)
                maxX = max(maxX, hx)
                maxY = max(maxY, hy)
                maxZ = max(maxZ, hz)
            }
            own = if (count == 0) Aabb(Vec3.ZERO, Vec3.ZERO) else Aabb(minX, minY, minZ, maxX, maxY, maxZ)
            tree = floatBoxTree(lows, highs)
            first = if (count == 0) null else numbers.also { read(0, it) }.let { Vec3(it[0], it[1], it[2]) }
        }

        /** The place in the mesh's faces of the face triangle [t] is of. */
        fun faceOf(t: Int): Int = faceOf[t]

        /** Triangle [t]'s nine numbers in the mesh's own frame, read from the mesh's points into [out]. */
        private fun read(t: Int, out: DoubleArray) {
            val face = faceOf[t]
            val corners = cornersOf[face]
            val from = points[face]
            val base = (t - before[face]) * CORNERS
            for (k in 0 until CORNERS) {
                val index = corners[base + k]
                out[k * AXES] = from.xAt(index)
                out[k * AXES + 1] = from.yAt(index)
                out[k * AXES + 2] = from.zAt(index)
            }
        }

        private fun lowest(numbers: DoubleArray, axis: Int): Double =
            min(numbers[axis], min(numbers[AXES + axis], numbers[2 * AXES + axis]))

        private fun highest(numbers: DoubleArray, axis: Int): Double =
            max(numbers[axis], max(numbers[AXES + axis], numbers[2 * AXES + axis]))

        /** Triangle [t]'s nine numbers carried by [into], written into [out]. */
        fun cornersInto(t: Int, into: Transform, out: DoubleArray) {
            read(t, out)
            if (into == Transform.IDENTITY) return
            for (k in 0 until CORNERS) {
                val p = into.point(Vec3(out[k * AXES], out[k * AXES + 1], out[k * AXES + 2]))
                out[k * AXES] = p.x
                out[k * AXES + 1] = p.y
                out[k * AXES + 2] = p.z
            }
        }

        /** The middle of triangle [t] stepped [by] against its outward normal, in the mesh's own frame; null where it has no area. */
        fun middleInward(t: Int, by: Double): Vec3? {
            val n = DoubleArray(TRIANGLE).also { read(t, it) }
            val a = Vec3(n[0], n[1], n[2])
            val b = Vec3(n[AXES], n[AXES + 1], n[AXES + 2])
            val c = Vec3(n[2 * AXES], n[2 * AXES + 1], n[2 * AXES + 2])
            val across = (b - a) cross (c - a)
            return across.length.takeIf { it > 0.0 }?.let { (a + b + c) / CORNERS.toDouble() - across * (by / it) }
        }

        /** Whether [p], in the mesh's own frame, is inside the mesh and further than [depth] from every one of its triangles. */
        fun deepInside(p: Vec3, depth: Double): Boolean {
            if (!inside(p)) return false
            val numbers = DoubleArray(TRIANGLE)
            return tree.overlapping(Aabb(p, p), depth).none {
                read(it, numbers)
                TriangleGap.squaredDistance(numbers, 0, p.x, p.y, p.z) <= depth * depth
            }
        }

        /**
         * Whether [p], in the mesh's own frame, is inside the mesh: a ray up Z from it, nudged off the mesh's edges,
         * crosses it an odd number of times. Only the triangles whose boxes the ray meets are asked, and none is listed.
         */
        fun inside(p: Vec3): Boolean {
            if (!own.contains(p)) return false
            val x = p.x + NUDGE
            val y = p.y + NUDGE * NUDGE_Y
            val numbers = DoubleArray(TRIANGLE)
            val crossed = tree.countMeeting(Vec3(x, y, p.z), UP, own.maxZ - p.z) {
                read(it, numbers)
                crossedAbove(numbers, x, y, p.z)
            }
            return crossed % 2 == 1
        }

        /** Whether the triangle of [n] lies over the point at [x], [y] across X and Y, higher than [z] there. */
        private fun crossedAbove(n: DoubleArray, x: Double, y: Double, z: Double): Boolean {
            val ax = n[0]
            val ay = n[1]
            val bx = n[AXES]
            val by = n[AXES + 1]
            val cx = n[2 * AXES]
            val cy = n[2 * AXES + 1]
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (area == 0.0) return false
            val u = ((bx - x) * (cy - y) - (cx - x) * (by - y)) / area
            val v = ((cx - x) * (ay - y) - (ax - x) * (cy - y)) / area
            val w = 1.0 - u - v
            return u >= 0.0 && v >= 0.0 && w >= 0.0 && u * n[2] + v * n[AXES + 2] + w * n[2 * AXES + 2] > z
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

    internal const val AXES = 3

    internal const val CORNERS = 3

    // The numbers of a triangle: three corners of three each.
    private const val TRIANGLE = AXES * CORNERS

    private val UP = Vec3(0.0, 0.0, 1.0)

    // How far a ray is nudged off the point it starts from, so it never runs along an edge the triangles share.
    private const val NUDGE = 1.234_567e-7
    private const val NUDGE_Y = 0.7_654_321
}
