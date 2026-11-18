package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Whether two solids, as their meshes draw them, may take up the same space deeper than a depth: the cheap look that
 * comes before the kernel's exact intersection, so two parts that only touch, or whose boxes meet with no part of either
 * in the other, never reach it (on Support Wabeco the exact B-spline intersections of touching parts held a core for
 * 26 s from opening, owner report 572). A mesh lies within its chord tolerance of its solid, so the depth asked is
 * the document's overlap warning threshold less twice that, never more: no overlap that is to be warned of is passed
 * over. Below twice the chord tolerance, parts that touch are intersected exactly.
 */
internal object MeshOverlap {
    /**
     * Whether some point of [a]'s mesh, placed by [atA], lies inside [b]'s, placed by [atB], deeper than [depth], or one
     * of [b]'s inside [a]'s: points at the mesh's corners and along its edges, where the two boxes meet. A [depth] of
     * nothing or less asks for a point inside, or within that much outside.
     */
    fun mayOverlap(a: BodyMesh, atA: Transform, b: BodyMesh, atB: Transform, depth: Double): Boolean =
        mayOverlap(Placed(a, atA), Placed(b, atB), depth)

    /** [mayOverlap] of two meshes already placed, as a search keeps them for each pair they are in. */
    fun mayOverlap(one: Placed, other: Placed, depth: Double): Boolean {
        // At no depth or less, a point within that much outside the other mesh is enough: the meshes may each lie off
        // their solids, and an overlap however thin is wanted.
        val near = max(0.0, -depth)
        val met = meeting(grown(one.box, near), grown(other.box, near)) ?: return false
        val size = met.max - met.min
        val narrowest = min(size.x, min(size.y, size.z))
        // Boxes that meet by less than the depth across one axis hold no overlap that deep.
        if (depth > 0.0 && narrowest <= depth) return false
        val spacing = max(narrowest / SAMPLES_ACROSS, max(depth, near))
        val within = { mesh: Placed, p: Vec3 -> if (depth > 0.0) mesh.deepInside(p, depth) else mesh.nearInside(p, near) }
        return one.pointsWithin(met, spacing).any { within(other, it) } || other.pointsWithin(met, spacing).any { within(one, it) }
    }

    /** [box] grown by [by] on every side. */
    private fun grown(box: Aabb, by: Double): Aabb = if (by == 0.0) box else Aabb(box.min - Vec3(by, by, by), box.max + Vec3(by, by, by))

    /** Where boxes [a] and [b] meet; null where they do not. */
    private fun meeting(a: Aabb, b: Aabb): Aabb? {
        val low = Vec3(max(a.min.x, b.min.x), max(a.min.y, b.min.y), max(a.min.z, b.min.z))
        val high = Vec3(min(a.max.x, b.max.x), min(a.max.y, b.max.y), min(a.max.z, b.max.z))
        return if (low.x <= high.x && low.y <= high.y && low.z <= high.z) Aabb(low, high) else null
    }

    /** A mesh's triangles placed, nine numbers each, and a grid of them across X and Y for rays up Z. */
    class Placed(mesh: BodyMesh, at: Transform) {
        val corners: DoubleArray
        val box: Aabb
        private val count: Int
        private val cells: Int
        private val grid: Array<IntArray>

        init {
            val all = mesh.faces.sumOf { it.triangles.size }
            corners = DoubleArray(all * AXES)
            var next = 0
            mesh.faces.forEach { face ->
                val placed = face.positions.map { if (at == Transform.IDENTITY) it else at.point(it) }
                face.triangles.forEach { index ->
                    val p = placed[index]
                    corners[next++] = p.x
                    corners[next++] = p.y
                    corners[next++] = p.z
                }
            }
            count = all / CORNERS
            box = boxOf(corners)
            cells = sqrt(count.toDouble() / PER_CELL).toInt().coerceIn(1, MOST_CELLS)
            val lists = Array(cells * cells) { ArrayList<Int>() }
            for (t in 0 until count) {
                val (x0, x1) = span(t, 0)
                val (y0, y1) = span(t, 1)
                for (i in cellOf(x0, box.min.x, box.max.x)..cellOf(x1, box.min.x, box.max.x)) {
                    for (j in cellOf(y0, box.min.y, box.max.y)..cellOf(y1, box.min.y, box.max.y)) lists[i * cells + j] += t
                }
            }
            grid = Array(lists.size) { lists[it].toIntArray() }
        }

        private fun span(triangle: Int, axis: Int): Pair<Double, Double> {
            val base = triangle * CORNERS * AXES + axis
            val (a, b, c) = Triple(corners[base], corners[base + AXES], corners[base + 2 * AXES])
            return min(a, min(b, c)) to max(a, max(b, c))
        }

        private fun cellOf(value: Double, low: Double, high: Double): Int =
            if (high <= low) 0 else ((value - low) / (high - low) * cells).toInt().coerceIn(0, cells - 1)

        /** The corners of the triangles within [met], and points along their edges no further apart than [spacing]. */
        fun pointsWithin(met: Aabb, spacing: Double): Sequence<Vec3> = sequence {
            var taken = 0
            for (t in 0 until count) {
                for (edge in 0 until CORNERS) {
                    val from = corner(t, edge)
                    val to = corner(t, (edge + 1) % CORNERS)
                    val steps = ((to - from).length / spacing).toInt().coerceIn(1, MOST_STEPS)
                    for (step in 0 until steps) {
                        val p = from + (to - from) * (step.toDouble() / steps)
                        if (met.contains(p)) {
                            yield(p)
                            if (++taken >= MOST_POINTS) return@sequence
                        }
                    }
                }
            }
        }

        private fun corner(triangle: Int, which: Int): Vec3 {
            val base = (triangle * CORNERS + which) * AXES
            return Vec3(corners[base], corners[base + 1], corners[base + 2])
        }

        /** Whether [p] is inside the mesh and so is each point [depth] from it along each axis either way. */
        fun deepInside(p: Vec3, depth: Double): Boolean = inside(p) && AROUND.all { inside(p + it * depth) }

        /** Whether [p] is inside the mesh, or within [near] of it along an axis. */
        fun nearInside(p: Vec3, near: Double): Boolean = inside(p) || (near > 0.0 && AROUND.any { inside(p + it * near) })

        /** Whether [p] is inside the mesh: a ray up Z from it, nudged off the mesh's edges, crosses it an odd number of times. */
        private fun inside(p: Vec3): Boolean {
            if (!box.contains(p)) return false
            val x = p.x + NUDGE
            val y = p.y + NUDGE * NUDGE_Y
            var crossings = 0
            for (t in grid[cellOf(x, box.min.x, box.max.x) * cells + cellOf(y, box.min.y, box.max.y)]) {
                val (ax, ay, az) = corner(t, 0).let { Triple(it.x, it.y, it.z) }
                val (bx, by, bz) = corner(t, 1).let { Triple(it.x, it.y, it.z) }
                val (cx, cy, cz) = corner(t, 2).let { Triple(it.x, it.y, it.z) }
                val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
                if (area == 0.0) continue
                val u = ((bx - x) * (cy - y) - (cx - x) * (by - y)) / area
                val v = ((cx - x) * (ay - y) - (ax - x) * (cy - y)) / area
                val w = 1.0 - u - v
                if (u < 0.0 || v < 0.0 || w < 0.0) continue
                if (u * az + v * bz + w * cz > p.z) crossings++
            }
            return crossings % 2 == 1
        }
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

    private const val AXES = 3
    private const val CORNERS = 3

    // About how many triangles a cell of the grid holds, and the most cells along a side.
    private const val PER_CELL = 8.0
    private const val MOST_CELLS = 256

    // Points along an edge: as many as the meeting box's narrowest side over this, at most so many an edge and a mesh.
    private const val SAMPLES_ACROSS = 4.0
    private const val MOST_STEPS = 64
    private const val MOST_POINTS = 200_000

    // How far a ray is nudged off the point it starts from, so it never runs along an edge the triangles share.
    private const val NUDGE = 1.234_567e-7
    private const val NUDGE_Y = 0.7_654_321

    private val AROUND = listOf(Vec3.X, -Vec3.X, Vec3.Y, -Vec3.Y, Vec3.Z, -Vec3.Z)
}
