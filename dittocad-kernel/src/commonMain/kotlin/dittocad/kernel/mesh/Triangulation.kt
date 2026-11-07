package dittocad.kernel.mesh

import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Vec2

/**
 * A constrained triangulation of points in a plane: Bowyer–Watson insertion with exact orientation and in-circle tests,
 * constraint segments recovered by edge flips (Sloan 1993), and further points inserted without crossing constraints.
 */
internal class Triangulation(initial: List<Vec2>) {
    val points = ArrayList<Vec2>()
    private val triangles = ArrayList<IntArray?>()
    private val byEdge = HashMap<Long, MutableList<Int>>()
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
        initial.forEach { insert(it) }
    }

    /** Indices of the points in each live triangle, counterclockwise, the three super-triangle corners excluded. */
    val faces: List<IntArray>
        get() = triangles.filterNotNull().filter { it.all { index -> index >= SUPER_POINTS } }

    /** The index of the point; points are inserted once. */
    fun insert(p: Vec2): Int {
        val existing = points.indexOfFirst { it == p }
        if (existing >= 0) return existing
        val container = triangles.indices.firstOrNull { index ->
            triangles[index]?.let { contains(it, p) } == true
        } ?: return -1
        val index = points.size
        points += p
        val cavity = cavity(container, p)
        val boundary = cavity.flatMap { t -> edgesOf(triangles[t]!!) }
            .groupBy { key(it.first, it.second) }
            .filterValues { it.size == 1 }
            .values.map { it.single() }
        cavity.forEach(::removeTriangle)
        for ((a, b) in boundary) addTriangle(a, b, index)
        return index
    }

    /** Makes the segment between points [a] and [b] an edge of the triangulation that later insertions keep. */
    fun constrain(a: Int, b: Int) {
        val between = points.indices.firstOrNull {
            it != a &&
                it != b &&
                it >= SUPER_POINTS &&
                liesWithin(points[it], a, b)
        }
        if (between != null) {
            constrain(a, between)
            constrain(between, b)
            return
        }
        val queue = ArrayDeque(byEdge.filter { (edge, owners) -> owners.isNotEmpty() && crosses(edge, a, b) }.keys)
        var guard = 0
        while (queue.isNotEmpty()) {
            val edge = queue.removeFirst()
            if (byEdge[edge].isNullOrEmpty()) continue
            val flipped = flipIfConvex(edge)
            if (flipped == null || crosses(flipped, a, b)) queue.addLast(flipped ?: edge)
            check(++guard < MAX_FLIPS) { "constraint recovery did not converge" }
        }
        constrained += key(a, b)
    }

    /** Removes every triangle for which [outside] holds of its centroid. */
    fun removeWhere(outside: (Vec2) -> Boolean) {
        for (index in triangles.indices) {
            val triangle = triangles[index] ?: continue
            if (triangle.any { it < SUPER_POINTS } || outside(centroid(triangle))) removeTriangle(index)
        }
    }

    private fun centroid(t: IntArray) = Vec2(
        (points[t[0]].x + points[t[1]].x + points[t[2]].x) / VERTICES,
        (points[t[0]].y + points[t[1]].y + points[t[2]].y) / VERTICES,
    )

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

    /** Live triangles sharing an unconstrained edge with triangle [index]. */
    private fun neighbours(index: Int): List<Int> = edgesOf(triangles[index]!!)
        .map { (a, b) -> key(a, b) }
        .filter { it !in constrained }
        .flatMap { byEdge[it].orEmpty() }
        .filter { it != index && triangles[it] != null }

    private fun inCircumcircle(t: IntArray, p: Vec2) =
        Predicates.inCircle(points[t[0]], points[t[1]], points[t[2]], p) > 0

    private fun liesWithin(p: Vec2, a: Int, b: Int): Boolean {
        val pa = points[a]
        val pb = points[b]
        if (Predicates.orient2d(pa, pb, p) != 0) return false
        return (p - pa) dot (pb - pa) > 0.0 && (p - pb) dot (pa - pb) > 0.0
    }

    private fun crosses(edge: Long, a: Int, b: Int): Boolean {
        val u = (edge shr EDGE_SHIFT).toInt()
        val v = (edge and EDGE_MASK).toInt()
        if (a in intArrayOf(u, v) || b in intArrayOf(u, v)) return false
        val pa = points[a]
        val pb = points[b]
        val pu = points[u]
        val pv = points[v]
        return Predicates.orient2d(pa, pb, pu) * Predicates.orient2d(pa, pb, pv) < 0 &&
            Predicates.orient2d(pu, pv, pa) * Predicates.orient2d(pu, pv, pb) < 0
    }

    /** Flips the edge across the quadrilateral of its two triangles when that is convex, and returns the new edge. */
    private fun flipIfConvex(edge: Long): Long? {
        val pair = byEdge[edge].orEmpty()
        if (pair.size != 2) return null
        val u = (edge shr EDGE_SHIFT).toInt()
        val v = (edge and EDGE_MASK).toInt()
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
        val triangle = if (Predicates.orient2d(points[a], points[b], points[c]) >=
            0
        ) {
            intArrayOf(a, b, c)
        } else {
            intArrayOf(a, c, b)
        }
        val index = triangles.size
        triangles += triangle
        for ((u, v) in edgesOf(triangle)) byEdge.getOrPut(key(u, v)) { ArrayList(2) } += index
    }

    private fun removeTriangle(index: Int) {
        val triangle = triangles[index] ?: return
        for ((u, v) in edgesOf(triangle)) byEdge[key(u, v)]?.remove(index)
        triangles[index] = null
    }

    private fun edgesOf(t: IntArray) = listOf(t[0] to t[1], t[1] to t[2], t[2] to t[0])

    private fun key(a: Int, b: Int): Long = (minOf(a, b).toLong() shl EDGE_SHIFT) or maxOf(a, b).toLong()

    private companion object {
        const val SUPER_POINTS = 3
        const val SUPER_SCALE = 64.0
        const val VERTICES = 3
        const val EDGE_SHIFT = 32
        const val EDGE_MASK = 0xFFFFFFFFL
        const val MAX_FLIPS = 1_000_000
    }
}
