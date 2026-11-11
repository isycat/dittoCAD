package dittocad.kernel.mesh

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Vec2
import kotlin.random.Random

/**
 * A constrained triangulation of points in a plane: Bowyer–Watson insertion with exact orientation and in-circle tests,
 * the first points in a biased randomised order (Amenta, Choi and Rote 2003) so cavities stay small and each point is
 * found by a short walk; constraint segments recovered by flipping the edges they cross (Sloan 1993), found by walking
 * along the segment; further points inserted without crossing constraints.
 */
internal class Triangulation(initial: List<Vec2>) {
    val points = ArrayList<Vec2>()
    private val indexOf = HashMap<Vec2, Int>()
    private val triangles = ArrayList<IntArray?>()
    private val byEdge = HashMap<Long, MutableList<Int>>()
    private val around = HashMap<Int, MutableSet<Int>>()
    private val constrained = HashSet<Long>()

    init {
        val minX = initial.minOf { it.x }
        val maxX = initial.maxOf { it.x }
        val minY = initial.minOf { it.y }
        val maxY = initial.maxOf { it.y }
        val span = maxOf(maxX - minX, maxY - minY, 1.0) * SUPER_SCALE
        val middle = Vec2((minX + maxX) / 2, (minY + maxY) / 2)
        points += middle + Vec2(-span, -span)
        points += middle + Vec2(span, -span)
        points += middle + Vec2(0.0, span)
        addTriangle(0, 1, 2)
        insertionOrder(initial.distinct(), Vec2(minX, minY), maxOf(maxX - minX, maxY - minY)).forEach { insert(it) }
    }

    /** Indices of the live triangles, those with a super-triangle corner excluded. */
    val live: List<Int> get() = liveFrom(0)

    /** How many triangles have ever been made: a triangle keeps its index, and a new one takes the next. */
    val made: Int get() = triangles.size

    /** The live triangles among those made since there were [start]. */
    fun liveFrom(start: Int): List<Int> =
        (start until triangles.size).filter { index -> triangles[index]?.all { it >= SUPER_POINTS } == true }

    /** The points of each live triangle, counterclockwise. */
    val faces: List<IntArray> get() = live.map { triangles[it]!! }

    /** The points of triangle [index], counterclockwise, or null once an insertion has replaced it. */
    fun triangle(index: Int): IntArray? = triangles[index]

    /**
     * The index of the point, or -1 where no triangle holds it; points are inserted once. The search for the triangle
     * holding [p] walks from triangle [near], so a triangle at or beside [p] makes it immediate.
     */
    fun insert(p: Vec2, near: Int = triangles.lastIndex): Int {
        indexOf[p]?.let { return it }
        val container = locate(p, near) ?: return -1
        val index = points.size
        points += p
        indexOf[p] = index
        val cavity = cavity(container, p)
        // The cavity's rim: each edge of its triangles that no other of them shares.
        val rim = IntArray(cavity.size * VERTICES * 2)
        var rimmed = 0
        for (t in cavity) {
            val triangle = triangles[t]!!
            for (side in 0 until VERTICES) {
                val (a, b) = triangle[side] to triangle[(side + 1) % VERTICES]
                if (byEdge[key(a, b)]!!.none { it != t && it in cavity }) {
                    rim[rimmed++] = a
                    rim[rimmed++] = b
                }
            }
        }
        cavity.forEach(::removeTriangle)
        for (edge in 0 until rimmed step 2) addTriangle(rim[edge], rim[edge + 1], index)
        return index
    }

    /** Whether the side between points [a] and [b] is one the triangulation was made to keep: a piece of the boundary. */
    fun isConstrained(a: Int, b: Int): Boolean = key(a, b) in constrained

    /** Makes the segment between points [a] and [b] an edge of the triangulation that later insertions keep. */
    fun constrain(a: Int, b: Int) {
        if (a == b) return
        if (byEdge[key(a, b)].isNullOrEmpty()) {
            when (val course = course(a, b)) {
                is Course.Through -> {
                    constrain(a, course.point)
                    constrain(course.point, b)
                    return
                }
                is Course.Crossing -> recover(a, b, course.edges)
            }
        }
        constrained += key(a, b)
    }

    /**
     * Removes the triangles outside the constraints, which must close into loops: a triangle is inside when an odd number
     * of constraints part it from the super-triangle, as the even-odd rule has it. The count spreads from the outside
     * across shared edges, one more past each constraint.
     */
    fun removeOutside() {
        val depth = HashMap<Int, Int>()
        val pending = ArrayDeque<Int>()
        triangles.indices.filter { index -> triangles[index]?.any { it < SUPER_POINTS } == true }.forEach {
            depth[it] = 0
            pending += it
        }
        while (pending.isNotEmpty()) {
            val from = pending.removeFirst()
            adjacent(from).filter { (next, _) -> next !in depth }.forEach { (next, edge) ->
                depth[next] = depth.getValue(from) + if (edge in constrained) 1 else 0
                pending += next
            }
        }
        triangles.indices.filter { triangles[it] != null && depth[it]?.rem(2) != 1 }.forEach(::removeTriangle)
    }

    /** What lies along a segment from one point to another: the edges it crosses, in order, or a point it passes through. */
    private sealed interface Course {
        class Crossing(val edges: List<Long>) : Course

        class Through(val point: Int) : Course
    }

    /** The edges segment [a]–[b] crosses, or the first point on it, found by walking from [a] through the triangles it crosses. */
    private fun course(a: Int, b: Int): Course {
        val from = points[a]
        val to = points[b]
        fun side(point: Int) = Predicates.orient2d(from, to, points[point])
        fun ahead(point: Int) = (points[point] - from) dot (to - from) > 0.0
        val (first, right, left) = around[a].orEmpty().firstNotNullOfOrNull { index ->
            val triangle = triangles[index]!!
            val at = triangle.indexOf(a)
            Triple(index, triangle[(at + 1) % VERTICES], triangle[(at + 2) % VERTICES]).takeIf { (_, u, v) ->
                (side(u) < 0 && side(v) > 0) || (side(u) == 0 && ahead(u)) || (side(v) == 0 && ahead(v))
            }
        } ?: walkFailed()
        val on = listOf(right, left).firstOrNull { side(it) == 0 && ahead(it) }
        return if (on != null) Course.Through(on) else walk(b, first, right, left, ::side)
    }

    /** Walks on from triangle [index] across its edge from [right] to [left], which the segment to [b] crosses. */
    private fun walk(b: Int, index: Int, right: Int, left: Int, side: (Int) -> Int): Course {
        val crossed = mutableListOf(key(right, left))
        var (current, u, v) = Triple(index, right, left)
        repeat(triangles.size) {
            val next = byEdge[key(u, v)].orEmpty().firstOrNull { it != current } ?: walkFailed()
            val beyond = triangles[next]!!.first { it != u && it != v }
            when {
                beyond == b -> return Course.Crossing(crossed)
                side(beyond) == 0 -> return Course.Through(beyond)
                side(beyond) < 0 -> u = beyond
                else -> v = beyond
            }
            crossed += key(u, v)
            current = next
        }
        walkFailed()
    }

    private fun walkFailed(): Nothing =
        fail(FailureKind.LIMIT_EXCEEDED, "a boundary segment of a mesh could not be followed through its triangles")

    /** Flips the [crossing] edges out of the way of segment [a]–[b] until it is an edge. */
    private fun recover(a: Int, b: Int, crossing: List<Long>) {
        val queue = ArrayDeque(crossing)
        // Each pass over the edges crossing the segment flips at least one of them out of its way (Sloan 1993).
        val limit = (crossing.size + 1) * (crossing.size + 1)
        var steps = 0
        while (queue.isNotEmpty()) {
            val edge = queue.removeFirst()
            if (byEdge[edge].isNullOrEmpty()) continue
            val flipped = flipIfConvex(edge)
            if (flipped == null || crosses(flipped, a, b)) queue.addLast(flipped ?: edge)
            if (++steps > limit) {
                fail(FailureKind.LIMIT_EXCEEDED, "a boundary segment of a mesh was not recovered within $limit edge flips")
            }
        }
    }

    /**
     * The live triangle holding [p]: walked to from [start], crossing each time the first edge with [p] beyond it, or
     * found by a scan where the walk leaves the triangulation or circles, as it can in a constrained one.
     */
    private fun locate(p: Vec2, start: Int): Int? = generateSequence(start) { across(it, p) }
        .take(triangles.size)
        .last()
        .takeIf { reached -> triangles.getOrNull(reached)?.let { contains(it, p) } == true }
        ?: triangles.indices.firstOrNull { index -> triangles[index]?.let { contains(it, p) } == true }

    /** The triangle across the first edge of triangle [index] with [p] beyond it, or null if there is no such edge or triangle. */
    private fun across(index: Int, p: Vec2): Int? {
        val triangle = triangles.getOrNull(index) ?: return null
        val exit = (0 until VERTICES).firstOrNull { side ->
            Predicates.orient2d(points[triangle[side]], points[triangle[(side + 1) % VERTICES]], p) < 0
        } ?: return null
        return byEdge[key(triangle[exit], triangle[(exit + 1) % VERTICES])].orEmpty().firstOrNull { it != index }
    }

    private fun contains(t: IntArray, p: Vec2): Boolean = (0 until VERTICES).all { side ->
        Predicates.orient2d(points[t[side]], points[t[(side + 1) % VERTICES]], p) >= 0
    }

    /** The triangles whose circumcircles hold [p], reached from [start] without crossing a constraint. */
    private fun cavity(start: Int, p: Vec2): Set<Int> {
        val found = linkedSetOf(start)
        val pending = ArrayDeque(listOf(start))
        while (pending.isNotEmpty()) {
            val next = neighbours(pending.removeFirst()).filter { it !in found && inCircumcircle(triangles[it]!!, p) }
            found += next
            pending += next
        }
        return found
    }

    /** Each live triangle sharing an edge with triangle [index], with that edge. */
    private fun adjacent(index: Int): List<Pair<Int, Long>> = edgesOf(triangles[index]!!)
        .map { (a, b) -> key(a, b) }
        .flatMap { edge -> byEdge[edge].orEmpty().filter { it != index }.map { it to edge } }

    /** Live triangles sharing an unconstrained edge with triangle [index]. */
    private fun neighbours(index: Int): List<Int> {
        val triangle = triangles[index]!!
        val found = ArrayList<Int>(VERTICES)
        for (side in 0 until VERTICES) {
            val edge = key(triangle[side], triangle[(side + 1) % VERTICES])
            val across = if (edge in constrained) null else byEdge[edge]
            across?.filterTo(found) { it != index }
        }
        return found
    }

    private fun inCircumcircle(t: IntArray, p: Vec2) = Predicates.inCircle(points[t[0]], points[t[1]], points[t[2]], p) > 0

    private fun crosses(edge: Long, a: Int, b: Int): Boolean {
        val u = lower(edge)
        val v = upper(edge)
        if (intArrayOf(u, v).any { it == a || it == b }) return false
        val pa = points[a]
        val pb = points[b]
        val pu = points[u]
        val pv = points[v]
        return Predicates.orient2d(pa, pb, pu) * Predicates.orient2d(pa, pb, pv) < 0 &&
            Predicates.orient2d(pu, pv, pa) * Predicates.orient2d(pu, pv, pb) < 0
    }

    /** Flips an unconstrained edge across the quadrilateral of its two triangles when that is convex, and returns the new edge. */
    private fun flipIfConvex(edge: Long): Long? {
        val pair = byEdge[edge].orEmpty()
        if (pair.size != 2 || edge in constrained) return null
        val u = lower(edge)
        val v = upper(edge)
        val first = triangles[pair[0]]!!
        val second = triangles[pair[1]]!!
        val w1 = first.first { it != u && it != v }
        val w2 = second.first { it != u && it != v }
        val convex =
            Predicates.orient2d(points[w1], points[w2], points[u]) *
                Predicates.orient2d(points[w1], points[w2], points[v]) <
                0
        if (!convex) return null
        removeTriangle(pair[1])
        removeTriangle(pair[0])
        addTriangle(w1, w2, u)
        addTriangle(w2, w1, v)
        return key(w1, w2)
    }

    private fun addTriangle(a: Int, b: Int, c: Int) {
        val triangle = if (Predicates.orient2d(points[a], points[b], points[c]) >= 0) {
            intArrayOf(a, b, c)
        } else {
            intArrayOf(a, c, b)
        }
        val index = triangles.size
        triangles += triangle
        for (side in 0 until VERTICES) byEdge.getOrPut(key(triangle[side], triangle[(side + 1) % VERTICES])) { ArrayList(2) } += index
        for (corner in triangle) around.getOrPut(corner) { HashSet() } += index
    }

    private fun removeTriangle(index: Int) {
        val triangle = triangles[index] ?: return
        for (side in 0 until VERTICES) byEdge[key(triangle[side], triangle[(side + 1) % VERTICES])]?.remove(index)
        for (corner in triangle) around[corner]?.remove(index)
        triangles[index] = null
    }

    private fun edgesOf(t: IntArray) = listOf(t[0] to t[1], t[1] to t[2], t[2] to t[0])

    /**
     * The edge between points [a] and [b] as one number: the lower index above, the higher below, stirred with the lower
     * so that the number's hash, its two halves together, does not fall alike for the many pairs that differ alike.
     */
    private fun key(a: Int, b: Int): Long {
        val low = minOf(a, b)
        return (low.toLong() shl EDGE_SHIFT) or ((maxOf(a, b) xor (low * STIR)).toLong() and EDGE_MASK)
    }

    private fun lower(edge: Long): Int = (edge shr EDGE_SHIFT).toInt()

    private fun upper(edge: Long): Int = (edge and EDGE_MASK).toInt() xor (lower(edge) * STIR)

    private companion object {
        const val SUPER_POINTS = 3
        const val SUPER_SCALE = 64.0
        const val VERTICES = 3
        const val EDGE_SHIFT = 32
        const val EDGE_MASK = 0xFFFFFFFFL
        const val SEED = 0x5EED

        /** An odd number near 2³² over the golden ratio, whose multiples spread evenly. */
        const val STIR = -0x61C88647

        // Morton codes interleave this many bits of each coordinate.
        const val MORTON_BITS = 16

        /**
         * [points] in rounds of doubling size, drawn at random with a fixed seed so a mesh is the same on every run and
         * platform, each round sorted along a Morton curve over the square from [origin] of side [side].
         */
        fun insertionOrder(points: List<Vec2>, origin: Vec2, side: Double): List<Vec2> {
            val shuffled = points.shuffled(Random(SEED))
            val scale = ((1 shl MORTON_BITS) - 1) / maxOf(side, Double.MIN_VALUE)
            val rounds = generateSequence(0 to 1) { (_, end) -> end to end * 2 }.takeWhile { it.first < shuffled.size }
            return rounds.flatMap { (start, end) ->
                shuffled.subList(start, minOf(end, shuffled.size)).sortedBy { morton((it - origin) * scale) }
            }.toList()
        }

        private fun morton(p: Vec2): Long = spread(p.x.toInt()) or (spread(p.y.toInt()) shl 1)

        /** The low bits of [value] moved apart, one empty bit between each. */
        private fun spread(value: Int): Long = (0 until MORTON_BITS).fold(0L) { code, bit ->
            code or ((value.toLong() shr bit and 1L) shl (2 * bit))
        }
    }
}
