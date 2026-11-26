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

    /**
     * Whether [proven] holds at a point the meshes show likely inside both solids: a point of [one]'s mesh inside
     * [other]'s further than both meshes' [tolerance] from every one of its triangles, stepped [tolerance] into [one]
     * against its triangle's outward normal, each such point asked in turn until one is proven. Each mesh lies about its
     * tolerance off its solid, so such points likely lie within both; but only [proven], the kernel's answer, proves an
     * overlap, so how far each mesh truly lies off its solid changes no result. False where none is proven, and the meshes
     * say nothing either way.
     */
    fun provenDeep(one: Placed, other: Placed, tolerance: Double, proven: (Vec3) -> Boolean): Boolean {
        val met = meeting(one.box, other.box) ?: return false
        val depth = 2 * tolerance
        val size = met.max - met.min
        val spacing = max(min(size.x, min(size.y, size.z)) / SAMPLES_ACROSS, tolerance)
        return one.anyPointInward(met, spacing, tolerance) { x, y, z -> other.deepInside(x, y, z, depth) && proven(Vec3(x, y, z)) }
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

        /**
         * Whether [test] holds at any point within [met] of the triangles that reach into it, of their corners and points
         * across them no further apart than [spacing], each stepped [by] against its triangle's outward normal, at most
         * so many in all. Triangles of no area have no normal and are passed over.
         */
        fun anyPointInward(met: Aabb, spacing: Double, by: Double, test: PointTest): Boolean {
            val step = DoubleArray(AXES)
            val stepped = PointTest { x, y, z -> test.at(x - step[0], y - step[1], z - step[2]) }
            var taken = 0
            for (t in 0 until count) {
                if (!reaches(t, met)) continue
                val normal = normalOf(t * CORNERS * AXES) ?: continue
                step[0] = normal.x * by
                step[1] = normal.y * by
                step[2] = normal.z * by
                val tested = pointsOn(t, met, spacing, stepped, MOST_POINTS - taken)
                if (tested == FOUND) return true
                taken += tested
                if (taken >= MOST_POINTS) return false
            }
            return false
        }

        /**
         * The corners of triangle [t] and points across it no further apart than [spacing], those within [met] tested in
         * order, at most [room] of them: [FOUND] where [test] holds at one, else how many were tested.
         */
        private fun pointsOn(t: Int, met: Aabb, spacing: Double, test: PointTest, room: Int): Int {
            val base = t * CORNERS * AXES
            val ax = corners[base]
            val ay = corners[base + 1]
            val az = corners[base + 2]
            val ux = corners[base + AXES] - ax
            val uy = corners[base + AXES + 1] - ay
            val uz = corners[base + AXES + 2] - az
            val vx = corners[base + 2 * AXES] - ax
            val vy = corners[base + 2 * AXES + 1] - ay
            val vz = corners[base + 2 * AXES + 2] - az
            val longest = sqrt(max(ux * ux + uy * uy + uz * uz, vx * vx + vy * vy + vz * vz))
            val steps = (longest / spacing).toInt().coerceIn(1, MOST_STEPS)
            var tested = 0
            for (i in 0..steps) {
                for (j in 0..steps - i) {
                    val x = ax + (ux * i + vx * j) / steps
                    val y = ay + (uy * i + vy * j) / steps
                    val z = az + (uz * i + vz * j) / steps
                    if (!met.holds(x, y, z)) continue
                    if (test.at(x, y, z)) return FOUND
                    if (++tested >= room) return tested
                }
            }
            return tested
        }

        // Whether triangle [t]'s box meets [met].
        private fun reaches(t: Int, met: Aabb): Boolean =
            lowest(t, 0) <= met.max.x && highest(t, 0) >= met.min.x && lowest(t, 1) <= met.max.y &&
                highest(t, 1) >= met.min.y && lowest(t, 2) <= met.max.z && highest(t, 2) >= met.min.z

        // The unit normal of the triangle whose nine numbers start at [base], wound counterclockwise about it; null where it has no area.
        private fun normalOf(base: Int): Vec3? {
            val a = Vec3(corners[base], corners[base + 1], corners[base + 2])
            val across = (Vec3(corners[base + AXES], corners[base + AXES + 1], corners[base + AXES + 2]) - a) cross
                (Vec3(corners[base + 2 * AXES], corners[base + 2 * AXES + 1], corners[base + 2 * AXES + 2]) - a)
            return across.length.takeIf { it > 0.0 }?.let { across / it }
        }

        /** Whether the point at [x], [y], [z] is inside the mesh and further than [depth] from every one of its triangles. */
        fun deepInside(x: Double, y: Double, z: Double, depth: Double): Boolean {
            if (!inside(x, y, z)) return false
            val i0 = cellOf(x - depth, box.min.x, box.max.x)
            val i1 = cellOf(x + depth, box.min.x, box.max.x)
            val j0 = cellOf(y - depth, box.min.y, box.max.y)
            val j1 = cellOf(y + depth, box.min.y, box.max.y)
            for (i in i0..i1) {
                for (j in j0..j1) {
                    for (t in grid[i * cells + j]) if (within(t, x, y, z, depth)) return false
                }
            }
            return true
        }

        /** Whether triangle [t] comes within [depth] of the point at [x], [y], [z]. */
        private fun within(t: Int, x: Double, y: Double, z: Double, depth: Double): Boolean {
            for (axis in 0 until AXES) {
                val v = if (axis == 0) {
                    x
                } else if (axis == 1) {
                    y
                } else {
                    z
                }
                if (v < lowest(t, axis) - depth || v > highest(t, axis) + depth) return false
            }
            val base = t * CORNERS * AXES
            return squaredDistance(corners, base, x, y, z) <= depth * depth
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

    /**
     * The squared distance from the point at [px], [py], [pz] to the triangle whose corners are the nine numbers of
     * [c] from [base]: to its nearest point, inside it or on its sides (Ericson, Real-Time Collision Detection, 5.1.5).
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod", "ReturnCount")
    private fun squaredDistance(c: DoubleArray, base: Int, px: Double, py: Double, pz: Double): Double {
        val ax = c[base]
        val ay = c[base + 1]
        val az = c[base + 2]
        val abx = c[base + 3] - ax
        val aby = c[base + 4] - ay
        val abz = c[base + 5] - az
        val acx = c[base + 6] - ax
        val acy = c[base + 7] - ay
        val acz = c[base + 8] - az
        val apx = px - ax
        val apy = py - ay
        val apz = pz - az
        val d1 = abx * apx + aby * apy + abz * apz
        val d2 = acx * apx + acy * apy + acz * apz
        if (d1 <= 0.0 && d2 <= 0.0) return squared(apx, apy, apz)
        val bpx = px - c[base + 3]
        val bpy = py - c[base + 4]
        val bpz = pz - c[base + 5]
        val d3 = abx * bpx + aby * bpy + abz * bpz
        val d4 = acx * bpx + acy * bpy + acz * bpz
        if (d3 >= 0.0 && d4 <= d3) return squared(bpx, bpy, bpz)
        val vc = d1 * d4 - d3 * d2
        if (vc <= 0.0 && d1 >= 0.0 && d3 <= 0.0) {
            val v = d1 / (d1 - d3)
            return squared(apx - v * abx, apy - v * aby, apz - v * abz)
        }
        val cpx = px - c[base + 6]
        val cpy = py - c[base + 7]
        val cpz = pz - c[base + 8]
        val d5 = abx * cpx + aby * cpy + abz * cpz
        val d6 = acx * cpx + acy * cpy + acz * cpz
        if (d6 >= 0.0 && d5 <= d6) return squared(cpx, cpy, cpz)
        val vb = d5 * d2 - d1 * d6
        if (vb <= 0.0 && d2 >= 0.0 && d6 <= 0.0) {
            val w = d2 / (d2 - d6)
            return squared(apx - w * acx, apy - w * acy, apz - w * acz)
        }
        val va = d3 * d6 - d5 * d4
        if (va <= 0.0 && d4 - d3 >= 0.0 && d5 - d6 >= 0.0) {
            val w = (d4 - d3) / (d4 - d3 + (d5 - d6))
            val bcx = c[base + 6] - c[base + 3]
            val bcy = c[base + 7] - c[base + 4]
            val bcz = c[base + 8] - c[base + 5]
            return squared(bpx - w * bcx, bpy - w * bcy, bpz - w * bcz)
        }
        val denominator = 1.0 / (va + vb + vc)
        val v = vb * denominator
        val w = vc * denominator
        return squared(apx - abx * v - acx * w, apy - aby * v - acy * w, apz - abz * v - acz * w)
    }

    private fun squared(x: Double, y: Double, z: Double): Double = x * x + y * y + z * z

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
