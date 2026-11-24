package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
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
     * Whether some point of [a]'s mesh, placed by [atA], lies inside [b]'s, placed by [atB], or within [near] outside it,
     * or one of [b]'s so of [a]'s: points at the mesh's corners and along its edges, where the two boxes meet.
     */
    fun mayOverlap(a: BodyMesh, atA: Transform, b: BodyMesh, atB: Transform, near: Double): Boolean =
        mayOverlap(Placed(a, atA), Placed(b, atB), near)

    /** [mayOverlap] of two meshes already placed, as a search keeps them for each pair they are in. */
    fun mayOverlap(one: Placed, other: Placed, near: Double): Boolean {
        val met = meeting(grown(one.box, near), grown(other.box, near)) ?: return false
        val size = met.max - met.min
        val narrowest = min(size.x, min(size.y, size.z))
        val spacing = max(narrowest / SAMPLES_ACROSS, near)
        return one.anyPointWithin(met, spacing) { x, y, z -> other.nearInside(x, y, z, near) } ||
            other.anyPointWithin(met, spacing) { x, y, z -> one.nearInside(x, y, z, near) }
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
            // Each cell's triangles in order, counted first and then laid in arrays of their own: no number boxed.
            val counts = IntArray(cells * cells)
            forEachCell { _, cell -> counts[cell]++ }
            grid = Array(counts.size) { IntArray(counts[it]) }
            counts.fill(0)
            forEachCell { t, cell -> grid[cell][counts[cell]++] = t }
        }

        /** Each triangle, in order, with each cell of the grid its box across X and Y covers. */
        private inline fun forEachCell(each: (Int, Int) -> Unit) {
            for (t in 0 until count) {
                val i1 = cellOf(highest(t, 0), box.min.x, box.max.x)
                val j1 = cellOf(highest(t, 1), box.min.y, box.max.y)
                for (i in cellOf(lowest(t, 0), box.min.x, box.max.x)..i1) {
                    for (j in cellOf(lowest(t, 1), box.min.y, box.max.y)..j1) each(t, i * cells + j)
                }
            }
        }

        private fun lowest(triangle: Int, axis: Int): Double {
            val base = triangle * CORNERS * AXES + axis
            return min(corners[base], min(corners[base + AXES], corners[base + 2 * AXES]))
        }

        private fun highest(triangle: Int, axis: Int): Double {
            val base = triangle * CORNERS * AXES + axis
            return max(corners[base], max(corners[base + AXES], corners[base + 2 * AXES]))
        }

        private fun cellOf(value: Double, low: Double, high: Double): Int =
            if (high <= low) 0 else ((value - low) / (high - low) * cells).toInt().coerceIn(0, cells - 1)

        /**
         * Whether [test] holds at any of the corners of the triangles within [met], or of the points along their edges
         * no further apart than [spacing]: each point tested as it is reached, in order, and no point made an object.
         * Every pair of parts whose boxes meet tests thousands, on the RC buggy millions as its search went on.
         */
        fun anyPointWithin(met: Aabb, spacing: Double, test: PointTest): Boolean {
            var taken = 0
            for (t in 0 until count) {
                for (edge in 0 until CORNERS) {
                    val tested = alongEdge(t * CORNERS + edge, met, spacing, test, MOST_POINTS - taken)
                    if (tested == FOUND) return true
                    taken += tested
                    if (taken >= MOST_POINTS) return false
                }
            }
            return false
        }

        /**
         * The points from triangle corner [corner] towards the next corner round no further apart than [spacing], those
         * within [met] tested in order, at most [room] of them: [FOUND] where [test] holds at one, else how many were
         * tested.
         */
        private fun alongEdge(corner: Int, met: Aabb, spacing: Double, test: PointTest, room: Int): Int {
            val from = corner * AXES
            val to = (corner - corner % CORNERS + (corner % CORNERS + 1) % CORNERS) * AXES
            var tested = 0
            val fx = corners[from]
            val fy = corners[from + 1]
            val fz = corners[from + 2]
            val dx = corners[to] - fx
            val dy = corners[to + 1] - fy
            val dz = corners[to + 2] - fz
            val steps = (sqrt(dx * dx + dy * dy + dz * dz) / spacing).toInt().coerceIn(1, MOST_STEPS)
            for (step in 0 until steps) {
                val share = step.toDouble() / steps
                val x = fx + dx * share
                val y = fy + dy * share
                val z = fz + dz * share
                if (!met.holds(x, y, z)) continue
                if (test.at(x, y, z)) return FOUND
                if (++tested >= room) break
            }
            return tested
        }

        /** Whether the point at [x], [y], [z] is inside the mesh, or within [near] of it along an axis. */
        fun nearInside(x: Double, y: Double, z: Double, near: Double): Boolean = inside(x, y, z) ||
            (
                near > 0.0 && (
                    inside(x + near, y, z) || inside(x - near, y, z) || inside(x, y + near, z) ||
                        inside(x, y - near, z) || inside(x, y, z + near) || inside(x, y, z - near)
                    )
                )

        /**
         * Whether the point at [px], [py], [pz] is inside the mesh: a ray up Z from it, nudged off the mesh's edges,
         * crosses it an odd number of times.
         */
        private fun inside(px: Double, py: Double, pz: Double): Boolean {
            if (!box.holds(px, py, pz)) return false
            val x = px + NUDGE
            val y = py + NUDGE * NUDGE_Y
            var crossings = 0
            for (t in grid[cellOf(x, box.min.x, box.max.x) * cells + cellOf(y, box.min.y, box.max.y)]) {
                if (crossedAbove(t, x, y, pz)) crossings++
            }
            return crossings % 2 == 1
        }

        /** Whether triangle [t] lies over the point at [x], [y] across X and Y, higher than [z] there. */
        private fun crossedAbove(t: Int, x: Double, y: Double, z: Double): Boolean {
            val base = t * CORNERS * AXES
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

    /** Whether the point at [x], [y], [z] is within this box, its sides included. */
    private fun Aabb.holds(x: Double, y: Double, z: Double): Boolean = x in min.x..max.x && y in min.y..max.y && z in min.z..max.z

    /** A test of a point, given as its three coordinates: no point made an object to be asked. */
    fun interface PointTest {
        fun at(x: Double, y: Double, z: Double): Boolean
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

    // What a walk along an edge gives where a point passed the test: no count of points tested is below nothing.
    private const val FOUND = -1

    // How far a ray is nudged off the point it starts from, so it never runs along an edge the triangles share.
    private const val NUDGE = 1.234_567e-7
    private const val NUDGE_Y = 0.7_654_321
}
