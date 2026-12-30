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
 * along the segment, and the triangles round them flipped back to Delaunay (Lawson); further points inserted without
 * crossing constraints.
 *
 * Points on a common circle are told apart as if each were lifted off the circle by its own vanishing amount, the more
 * the earlier it comes by x and then by y ([inCircle]). The in-circle test then never ties, and the triangulation is
 * the constrained Delaunay one of its points and constraints: one and the same whatever order they came in, so a region
 * triangulated again within the same constraints is triangulated as the whole was.
 *
 * Triangles are held in arrays, three slots each: a triangle's corners counterclockwise, the triangle across the edge
 * from each corner to the next, and whether that edge is a constraint. A triangle that an insertion or a flip replaces
 * keeps its index and is marked gone, so an index names one triangle for good.
 */
internal class Triangulation(initial: List<Vec2>) {
    // Room from the start for the points given and for the triangles they make, fewer than twice as many as the points
    // (Euler), with room grown by doubling for those gone in between: grown from nothing, every face's arrays
    // were copied over and over as its points went in.
    private val slots = maxOf(INITIAL_SLOTS, (initial.size + SUPER_POINTS) * 2 * VERTICES)
    private val pointSlots = maxOf(INITIAL_SLOTS / VERTICES, initial.size + SUPER_POINTS)
    val points = ArrayList<Vec2>(initial.size + SUPER_POINTS)
    private val indexOf = LinkedHashMap<Vec2, Int>(initial.size + initial.size / 2 + SUPER_POINTS)
    private var corners = IntArray(slots)
    private var beyond = IntArray(slots)
    private var held = BooleanArray(slots)
    private var count = 0

    /** A live triangle at each point, while the triangulation covers the whole super-triangle. */
    private var at = IntArray(pointSlots)

    /** The round a triangle was last put in a cavity in, so a cavity is told apart without a set. */
    private var marked = IntArray(slots)
    private var round = 0

    /** For each point on a cavity's rim, the new triangle whose rim edge starts there, and the one whose rim edge ends there. */
    private var starting = IntArray(pointSlots)
    private var ending = IntArray(pointSlots)

    /** The triangles of the cavity being filled and the fields of its rim's edges, kept from one insertion to the next. */
    private var cavity = IntArray(INITIAL_SLOTS)
    private var rim = IntArray(INITIAL_SLOTS)
    private var filled = IntArray(INITIAL_SLOTS)
    private val edgeStack = LongStack(VERTICES * RIM_FIELDS)
    private val crossedStack = LongStack(VERTICES * RIM_FIELDS)
    private val recoverQueue = LongQueue(VERTICES * RIM_FIELDS)

    /** The triangles waiting to be tested for a point a walk did not come to ([searchedFrom]). */
    private val waiting = WaitingHeap(VERTICES * RIM_FIELDS)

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
        forEachInInsertionOrder(initial.distinct(), minX, minY, maxOf(maxX - minX, maxY - minY)) { insert(it) }
    }

    private fun alive(t: Int): Boolean = t in 0 until count && corners[t * VERTICES] >= 0

    /** Indices of the live triangles, those with a super-triangle corner excluded. */
    val live: IntArray get() = liveFrom(0)

    /** How many triangles have ever been made: a triangle keeps its index, and a new one takes the next. */
    val made: Int get() = count

    /** The live triangles among those made since there were [start]. */
    fun liveFrom(start: Int): IntArray {
        val found = IntArray(maxOf(count - start, 0))
        var size = 0
        for (t in start until count) {
            val base = t * VERTICES
            val inside = corners[base] >= SUPER_POINTS && corners[base + 1] >= SUPER_POINTS && corners[base + 2] >= SUPER_POINTS
            if (alive(t) && inside) found[size++] = t
        }
        return found.copyOf(size)
    }

    /** The points of each live triangle, counterclockwise. */
    val faces: List<IntArray> get() = live.map { triangle(it)!! }

    /**
     * The points of the live triangles, three to each in the order of their indices: counterclockwise, or with [turned]
     * the other way round.
     */
    fun liveCorners(turned: Boolean = false): IntArray {
        var liveCount = 0
        for (t in 0 until count) {
            val base = t * VERTICES
            if (corners[base] >= SUPER_POINTS && corners[base + 1] >= SUPER_POINTS && corners[base + 2] >= SUPER_POINTS) {
                liveCount++
            }
        }
        val all = IntArray(liveCount * VERTICES)
        var filled = 0
        for (t in 0 until count) {
            val base = t * VERTICES
            val a = corners[base]
            val b = corners[base + 1]
            val c = corners[base + 2]
            // A triangle that is gone has no first corner, which is told as a super-triangle's corner is.
            if (a < SUPER_POINTS || b < SUPER_POINTS || c < SUPER_POINTS) continue
            all[filled++] = a
            all[filled++] = if (turned) c else b
            all[filled++] = if (turned) b else c
        }
        return all
    }

    /** The points of triangle [index], counterclockwise, or null once an insertion has replaced it. */
    fun triangle(index: Int): IntArray? = if (alive(index)) corners.copyOfRange(index * VERTICES, index * VERTICES + VERTICES) else null

    /** The live triangle holding [p], sought by a walk from triangle [near], or -1 where none holds it. */
    fun holding(p: Vec2, near: Int = count - 1): Int = locate(p, near)

    /** The index of each point put in. */
    val indices: Map<Vec2, Int> get() = indexOf

    /**
     * The index of the point, or -1 where no triangle holds it; points are inserted once. The search for the triangle
     * holding [p] walks from triangle [near], so a triangle at or beside [p] makes it immediate.
     */
    fun insert(p: Vec2, near: Int = count - 1): Int {
        indexOf[p]?.let { return it }
        val container = locate(p, near)
        if (container < 0) return -1
        val index = points.size
        points += p
        indexOf[p] = index
        val hollowed = starred(cavity(container, p), p)
        // The cavity's rim: each edge of its triangles that no other of them shares, with what lies across it.
        if (rim.size < hollowed * VERTICES * RIM_FIELDS) rim = IntArray(hollowed * VERTICES * RIM_FIELDS * 2)
        var rimmed = 0
        for (at in 0 until hollowed) {
            val t = cavity[at]
            for (side in 0 until VERTICES) {
                val slot = t * VERTICES + side
                val across = beyond[slot]
                if (across >= 0 && marked[across] == round) continue
                rim[rimmed++] = corners[slot]
                rim[rimmed++] = corners[t * VERTICES + (side + 1) % VERTICES]
                rim[rimmed++] = across
                rim[rimmed++] = if (held[slot]) 1 else 0
            }
        }
        for (at in 0 until hollowed) corners[cavity[at] * VERTICES] = GONE
        fill(rim, rimmed, index)
        return index
    }

    /** A triangle from each of the [rimmed] fields of [rim]'s edges to point [index], joined to what lay across and to each other. */
    private fun fill(rim: IntArray, rimmed: Int, index: Int) {
        val first = count
        for (edge in 0 until rimmed step RIM_FIELDS) {
            val a = rim[edge]
            val b = rim[edge + 1]
            val fresh = addTriangle(a, b, index)
            join(fresh, a, b, rim[edge + 2])
            if (rim[edge + RIM_FIELDS - 1] == 1) hold(fresh, a, b)
            starting[a] = fresh
            ending[b] = fresh
        }
        for (fresh in first until count) {
            val a = rim[(fresh - first) * RIM_FIELDS]
            val b = rim[(fresh - first) * RIM_FIELDS + 1]
            beyond[fresh * VERTICES + sideOf(fresh, b, index)] = starting[b]
            beyond[fresh * VERTICES + sideOf(fresh, index, a)] = ending[a]
        }
    }

    /**
     * Whether the side of triangle [index] from its corner [side] to the next is one the triangulation was made to keep:
     * a piece of the boundary.
     */
    fun isConstrained(index: Int, side: Int): Boolean = held[index * VERTICES + side]

    /** The point at corner [corner] of triangle [index]. */
    fun corner(index: Int, corner: Int): Int = corners[index * VERTICES + corner]

    /** The triangle across the side of triangle [index] from its corner [side] to the next, or a negative number where none is. */
    fun across(index: Int, side: Int): Int = beyond[index * VERTICES + side]

    /** Makes the segment between points [a] and [b] an edge of the triangulation that later insertions keep. */
    fun constrain(a: Int, b: Int) {
        if (a == b) return
        val needsRestore = if (triangleOn(a, b) < 0) {
            when (val course = course(a, b)) {
                is Course.Through -> {
                    constrain(a, course.point)
                    constrain(course.point, b)
                    return
                }
                is Course.Crossing -> recover(a, b, course.edges, course.size)
            }
        } else {
            false
        }
        val t = triangleOn(a, b)
        if (t >= 0) hold(t, a, b)
        if (needsRestore) restore()
    }

    /**
     * Flips each edge in [edgeStack], and each edge those flips leave beside a new triangle, that is not Delaunay and
     * not a constraint, until none is: Lawson's flips, which end at the constrained Delaunay triangulation.
     */
    private fun restore() {
        // Each flip lifts the triangulation on the paraboloid, so no edge is flipped twice: the flips end within one per pair of points.
        val limit = edgeStack.size.toLong() * edgeStack.size + points.size.toLong() * points.size
        var steps = 0L
        while (edgeStack.size > 0) {
            val edge = edgeStack.pop()
            val candidate = unDelaunay(edge)
            if (candidate < 0L) continue
            val flipped = flipIfConvex(candidate)
            if (flipped < 0L) continue
            queueQuad(edge, flipped)
            if (++steps > limit) {
                fail(FailureKind.LIMIT_EXCEEDED, "a mesh's triangles did not come back to Delaunay within $limit edge flips")
            }
        }
    }

    private fun queueQuad(edge: Long, flipped: Long) {
        val u = lower(edge)
        val v = upper(edge)
        val w1 = lower(flipped)
        val w2 = upper(flipped)
        edgeStack.push(key(w1, u))
        edgeStack.push(key(w1, v))
        edgeStack.push(key(w2, u))
        edgeStack.push(key(w2, v))
    }

    /**
     * Removes the triangles outside the constraints, which must close into loops: a triangle is inside when an odd number
     * of constraints part it from the super-triangle, as the even-odd rule has it. The count spreads from the outside
     * across shared edges, one more past each constraint.
     */
    fun removeOutside() {
        val depth = IntArray(count) { UNKNOWN }
        // Each triangle waits once to be spread from, in the order it was reached.
        val pending = IntArray(count)
        var reached = 0
        for (t in 0 until count) {
            if (alive(t) && (0 until VERTICES).any { corners[t * VERTICES + it] < SUPER_POINTS }) {
                depth[t] = 0
                pending[reached++] = t
            }
        }
        var spread = 0
        while (spread < reached) {
            val from = pending[spread++]
            for (side in 0 until VERTICES) {
                val next = beyond[from * VERTICES + side]
                if (next < 0 || depth[next] != UNKNOWN) continue
                depth[next] = depth[from] + if (held[from * VERTICES + side]) 1 else 0
                pending[reached++] = next
            }
        }
        for (t in 0 until count) if (alive(t) && (depth[t] == UNKNOWN || depth[t] % 2 != 1)) remove(t)
    }

    /** Takes triangle [t] away, the triangles round it left with nothing across the edges they shared with it. */
    private fun remove(t: Int) {
        for (side in 0 until VERTICES) {
            val across = beyond[t * VERTICES + side]
            if (across < 0 || !alive(across)) continue
            for (other in 0 until VERTICES) if (beyond[across * VERTICES + other] == t) beyond[across * VERTICES + other] = NONE
        }
        corners[t * VERTICES] = GONE
    }

    /** The edges segment [a]–[b] crosses, or the first point on it, found by walking from [a] through the triangles it crosses. */
    private fun course(a: Int, b: Int): Course {
        val start = at[a]
        courseAt(a, b, start)?.let { return it }
        // Across the edge leaving the point, then across the edge arriving at it, until the turn closes or runs out.
        for (pass in 0..1) {
            val found = coursePass(a, b, start, leaving = pass == 0)
            if (found === CLOSED_COURSE) break
            if (found != null) return found
        }
        walkFailed()
    }

    private fun coursePass(a: Int, b: Int, start: Int, leaving: Boolean): Course? {
        var t = start
        var steps = 0
        var found: Course? = null
        while (found == null && steps++ < count) {
            val corner = cornerOf(t, a)
            t = beyond[t * VERTICES + if (leaving) corner else (corner + 2) % VERTICES]
            found = when {
                t == start -> CLOSED_COURSE
                t < 0 -> break
                else -> courseAt(a, b, t)
            }
        }
        return found
    }

    private fun courseAt(a: Int, b: Int, t: Int): Course? {
        val from = points[a]
        val to = points[b]
        val corner = cornerOf(t, a)
        val u = corners[t * VERTICES + (corner + 1) % VERTICES]
        val v = corners[t * VERTICES + (corner + 2) % VERTICES]
        val su = Predicates.orient2d(from, to, points[u])
        val sv = Predicates.orient2d(from, to, points[v])
        return when {
            su == 0 && (points[u] - from) dot (to - from) > 0.0 -> Course.Through(u)
            sv == 0 && (points[v] - from) dot (to - from) > 0.0 -> Course.Through(v)
            su < 0 && sv > 0 -> walk(b, t, u, v) { Predicates.orient2d(from, to, points[it]) }
            else -> null
        }
    }

    /** Walks on from triangle [index] across its edge from [right] to [left], which the segment to [b] crosses. */
    private fun walk(b: Int, index: Int, right: Int, left: Int, side: (Int) -> Int): Course {
        crossedStack.clear()
        crossedStack.push(key(right, left))
        var current = index
        var u = right
        var v = left
        repeat(count) {
            val next = beyond[current * VERTICES + sideOf(current, u, v)].takeIf { it >= 0 } ?: walkFailed()
            val far = third(next, u, v)
            val s = side(far)
            when {
                far == b -> return Course.Crossing(crossedStack.items, crossedStack.size)
                s == 0 -> return Course.Through(far)
                s < 0 -> u = far
                else -> v = far
            }
            crossedStack.push(key(u, v))
            current = next
        }
        walkFailed()
    }

    private fun walkFailed(): Nothing =
        fail(FailureKind.LIMIT_EXCEEDED, "a boundary segment of a mesh could not be followed through its triangles")

    /** [edge], where it is an edge, no constraint, and the point across it lies in the circle of a triangle on it; -1 otherwise. */
    private fun unDelaunay(edge: Long): Long {
        val u = lower(edge)
        val v = upper(edge)
        val one = triangleOn(u, v)
        val side = if (one < 0) NONE else sideOf(one, u, v)
        val other = if (side < 0 || held[one * VERTICES + side]) NONE else beyond[one * VERTICES + side]
        return if (other >= 0 && inCircumcircle(one, points[third(other, u, v)])) edge else NONE.toLong()
    }

    /** Flips the [crossing] edges out of the way of segment [a]–[b] until it is an edge; returns whether any edges need restoring. */
    private fun recover(a: Int, b: Int, crossing: LongArray, crossingSize: Int): Boolean {
        recoverQueue.reset(crossing, crossingSize)
        edgeStack.clear()
        // Each pass over the edges crossing the segment flips at least one of them out of its way (Sloan 1993).
        val limit = (crossingSize + 1) * (crossingSize + 1)
        var steps = 0
        while (recoverQueue.size > 0) {
            val edge = recoverQueue.removeFirst()
            if (triangleOn(lower(edge), upper(edge)) < 0) continue
            val flipped = flipIfConvex(edge)
            if (flipped >= 0L) {
                edgeStack.push(flipped)
                queueQuad(edge, flipped)
            }
            if (flipped < 0L || crosses(flipped, a, b)) recoverQueue.addLast(if (flipped < 0L) edge else flipped)
            if (++steps > limit) {
                fail(FailureKind.LIMIT_EXCEEDED, "a boundary segment of a mesh was not recovered within $limit edge flips")
            }
        }
        return edgeStack.size > 0
    }

    /**
     * The live triangle holding [p]: walked to from [start], crossing each time the first edge with [p] beyond it, or
     * where the walk leaves the triangulation or circles, as it can in one with holes taken out, found among the
     * triangles about the last it stood in, the nearest first ([searchedFrom]). -1 for none.
     */
    private fun locate(p: Vec2, start: Int): Int {
        var t = start
        var last = NONE
        var steps = 0
        while (alive(t) && steps++ < count) {
            val exit = exitOf(t, p)
            if (exit < 0) return t
            last = t
            t = beyond[t * VERTICES + exit]
        }
        return searchedFrom(last, p)
    }

    /** How many triangles have been tested for a point a walk did not come to: work, counted and never timed. */
    internal var searched = 0L
        private set

    /**
     * The live triangle holding [p], tested for among the triangles reached from [from] across their sides, the one with
     * a corner nearest [p] first, then among any the triangulation holds apart from it: a walk that leaves a face's mesh at a hole or a bay of its
     * outline stops beside the triangle it went for, and every triangle was tested, from the first, for each such point
     * (5.6 million triangles a mesh of MiniSB's solids, 2026-11-20). -1 for none.
     */
    private fun searchedFrom(from: Int, p: Vec2): Int {
        round++
        waiting.clear()
        if (alive(from)) {
            waiting.add(from, gapTo(from, p))
            marked[from] = round
        }
        while (waiting.size > 0) {
            val t = waiting.poll()
            searched++
            if (exitOf(t, p) < 0) return t
            for (side in 0 until VERTICES) {
                val across = beyond[t * VERTICES + side]
                if (alive(across) && marked[across] != round) {
                    marked[across] = round
                    waiting.add(across, gapTo(across, p))
                }
            }
        }
        for (t in 0 until count) {
            if (!alive(t) || marked[t] == round) continue
            searched++
            if (exitOf(t, p) < 0) return t
        }
        return NONE
    }

    /** How far, squared, [p] lies from the nearest corner of triangle [t]: the nearer, the sooner it is tested. */
    private fun gapTo(t: Int, p: Vec2): Double {
        var least = Double.POSITIVE_INFINITY
        for (side in 0 until VERTICES) {
            val corner = points[corners[t * VERTICES + side]]
            val dx = corner.x - p.x
            val dy = corner.y - p.y
            least = minOf(least, dx * dx + dy * dy)
        }
        return least
    }

    /** The first side of triangle [t] with [p] beyond it, or -1 where [p] lies in the triangle. */
    private fun exitOf(t: Int, p: Vec2): Int {
        for (side in 0 until VERTICES) {
            val from = points[corners[t * VERTICES + side]]
            val to = points[corners[t * VERTICES + (side + 1) % VERTICES]]
            if (Predicates.orient2d(from, to, p) < 0) return side
        }
        return NONE
    }

    /**
     * Puts in [cavity] the triangles whose circumcircles hold [p], reached from [start] without crossing a constraint,
     * [start] first, and gives how many they are.
     */
    private fun cavity(start: Int, p: Vec2): Int {
        round++
        cavity[0] = start
        var found = 1
        marked[start] = round
        var next = 0
        while (next < found) {
            val t = cavity[next++]
            for (side in 0 until VERTICES) {
                val across = beyond[t * VERTICES + side]
                val open = across >= 0 && !held[t * VERTICES + side] && marked[across] != round
                if (open && inCircumcircle(across, p)) {
                    marked[across] = round
                    found = hollowed(across, found)
                }
            }
        }
        return found
    }

    /**
     * The first [found] triangles of [cavity] cut back until [p] sees every edge of its rim from inside, and how many
     * are left: the triangle holding [p] always stays. Behind a constraint the triangulation is not Delaunay, so a
     * triangle whose circumcircle holds [p] can lie where [p] would join a rim edge from its far side; filled so, the
     * new triangles would turn over and be joined across to triangles already gone.
     */
    private fun starred(found: Int, p: Vec2): Int {
        var left = found
        var at = 1
        while (at < left) {
            val t = cavity[at]
            if (seesRim(t, p)) {
                at++
            } else {
                marked[t] = round - 1
                cavity[at] = cavity[--left]
                // Its neighbours in the cavity now have a rim edge where it was: look at them all again.
                at = 1
            }
        }
        return left
    }

    /** Whether [p] lies strictly inside every edge of triangle [t] that faces out of the cavity. */
    private fun seesRim(t: Int, p: Vec2): Boolean {
        val base = t * VERTICES
        for (side in 0 until VERTICES) {
            val across = beyond[base + side]
            val inside = (across >= 0 && marked[across] == round) ||
                Predicates.orient2d(points[corners[base + side]], points[corners[base + (side + 1) % VERTICES]], p) > 0
            if (!inside) return false
        }
        return true
    }

    /** Triangle [t] put in [cavity] after the [found] already there; how many it then holds. */
    private fun hollowed(t: Int, found: Int): Int {
        if (found == cavity.size) cavity = cavity.copyOf(found * 2)
        cavity[found] = t
        return found + 1
    }

    private fun inCircumcircle(t: Int, p: Vec2) =
        inCircle(points[corners[t * VERTICES]], points[corners[t * VERTICES + 1]], points[corners[t * VERTICES + 2]], p) > 0

    /**
     * A live triangle with an edge between points [a] and [b], or -1: sought by turning about [a],
     * one way then the other, with no list made of the triangles passed.
     */
    private fun triangleOn(a: Int, b: Int): Int {
        val start = at[a]
        if (has(start, b)) return start
        val found = turned(a, b, start, leaving = true)
        return when {
            found >= 0 -> found
            // Round to where it began with [b] nowhere: the other way round finds no more.
            found == CLOSED -> NONE
            else -> maxOf(turned(a, b, start, leaving = false), NONE)
        }
    }

    /**
     * The first triangle with point [b] met turning about [a] from triangle [start], across the edges that leave [a] or
     * those that arrive: -1 where the triangles run out first, [CLOSED] where the turn comes round to [start].
     */
    private fun turned(a: Int, b: Int, start: Int, leaving: Boolean): Int {
        var t = start
        var turns = 0
        do {
            val corner = cornerOf(t, a)
            t = beyond[t * VERTICES + if (leaving) corner else (corner + 2) % VERTICES]
        } while (seeking(t, start, b) && turns++ < count)
        return when {
            t < 0 -> NONE
            t == start -> CLOSED
            has(t, b) -> t
            else -> NONE
        }
    }

    /** Whether a turn from triangle [start] that has come to [t] goes on: there is a triangle there, not the first, without point [b]. */
    private fun seeking(t: Int, start: Int, b: Int): Boolean = t >= 0 && t != start && !has(t, b)

    private fun has(t: Int, point: Int): Boolean =
        corners[t * VERTICES] == point || corners[t * VERTICES + 1] == point || corners[t * VERTICES + 2] == point

    /** Which corner of triangle [t] point [a] is. */
    private fun cornerOf(t: Int, a: Int): Int = when (a) {
        corners[t * VERTICES] -> 0
        corners[t * VERTICES + 1] -> 1
        else -> 2
    }

    /** The side of triangle [t] that runs between points [a] and [b], either way. */
    private fun sideOf(t: Int, a: Int, b: Int): Int {
        val first = corners[t * VERTICES]
        val second = corners[t * VERTICES + 1]
        val third = corners[t * VERTICES + 2]
        return when {
            joins(first, second, a, b) -> 0
            joins(second, third, a, b) -> 1
            joins(third, first, a, b) -> 2
            else -> throw NoSuchElementException("triangle $t has no side between points $a and $b")
        }
    }

    /** The corner of triangle [t] that is neither [u] nor [v]. */
    private fun third(t: Int, u: Int, v: Int): Int {
        val first = corners[t * VERTICES]
        val second = corners[t * VERTICES + 1]
        return when {
            first != u && first != v -> first
            second != u && second != v -> second
            else -> corners[t * VERTICES + 2]
        }
    }

    /** Triangle [t] and triangle [across], where there is one, each made the other's neighbour across the edge between [a] and [b]. */
    private fun join(t: Int, a: Int, b: Int, across: Int) {
        beyond[t * VERTICES + sideOf(t, a, b)] = across
        if (across >= 0) beyond[across * VERTICES + sideOf(across, a, b)] = t
    }

    /** The edge between [a] and [b] of triangle [t] made a constraint, from both sides. */
    private fun hold(t: Int, a: Int, b: Int) {
        val side = sideOf(t, a, b)
        held[t * VERTICES + side] = true
        val across = beyond[t * VERTICES + side]
        if (across >= 0) held[across * VERTICES + sideOf(across, a, b)] = true
    }

    private fun crosses(edge: Long, a: Int, b: Int): Boolean {
        val u = lower(edge)
        val v = upper(edge)
        val shares = u == a || u == b || v == a
        if (shares || v == b) return false
        val pa = points[a]
        val pb = points[b]
        val pu = points[u]
        val pv = points[v]
        return Predicates.orient2d(pa, pb, pu) * Predicates.orient2d(pa, pb, pv) < 0 &&
            Predicates.orient2d(pu, pv, pa) * Predicates.orient2d(pu, pv, pb) < 0
    }

    /** Flips an unconstrained edge across the quadrilateral of its two triangles when that is convex, returning the new edge or -1. */
    private fun flipIfConvex(edge: Long): Long {
        val u = lower(edge)
        val v = upper(edge)
        val one = triangleOn(u, v)
        val other = if (one < 0) NONE else beyond[one * VERTICES + sideOf(one, u, v)]
        if (other < 0 || held[one * VERTICES + sideOf(one, u, v)]) return NONE.toLong()
        // The older of the two first, as they were made.
        val first = minOf(one, other)
        val second = maxOf(one, other)
        val w1 = third(first, u, v)
        val w2 = third(second, u, v)
        val convex =
            Predicates.orient2d(points[w1], points[w2], points[u]) *
                Predicates.orient2d(points[w1], points[w2], points[v]) <
                0
        if (!convex) return NONE.toLong()
        val s1u = first * VERTICES + sideOf(first, w1, u)
        val s1v = first * VERTICES + sideOf(first, w1, v)
        val s2u = second * VERTICES + sideOf(second, w2, u)
        val s2v = second * VERTICES + sideOf(second, w2, v)
        val b1u = beyond[s1u]
        val b1v = beyond[s1v]
        val b2u = beyond[s2u]
        val b2v = beyond[s2v]
        val h1u = held[s1u]
        val h1v = held[s1v]
        val h2u = held[s2u]
        val h2v = held[s2v]
        corners[second * VERTICES] = GONE
        corners[first * VERTICES] = GONE
        val withU = addTriangle(w1, w2, u)
        val withV = addTriangle(w2, w1, v)
        join(withU, w1, w2, withV)
        rejoin(withU, w1, u, b1u, h1u)
        rejoin(withV, w1, v, b1v, h1v)
        rejoin(withU, w2, u, b2u, h2u)
        rejoin(withV, w2, v, b2v, h2v)
        return key(w1, w2)
    }

    private fun rejoin(triangle: Int, from: Int, to: Int, across: Int, isHeld: Boolean) {
        join(triangle, from, to, across)
        if (isHeld) hold(triangle, from, to)
    }

    /** A new triangle of points [a], [b] and [c], turned counterclockwise, with nothing yet across its edges; its index. */
    private fun addTriangle(a: Int, b: Int, c: Int): Int {
        val t = count++
        if (count * VERTICES > corners.size) grow()
        val swap = Predicates.orient2d(points[a], points[b], points[c]) < 0
        corners[t * VERTICES] = a
        corners[t * VERTICES + 1] = if (swap) c else b
        corners[t * VERTICES + 2] = if (swap) b else c
        for (side in 0 until VERTICES) {
            beyond[t * VERTICES + side] = NONE
            held[t * VERTICES + side] = false
        }
        if (points.size > at.size) {
            at = at.copyOf(points.size * 2)
            starting = starting.copyOf(points.size * 2)
            ending = ending.copyOf(points.size * 2)
        }
        at[a] = t
        at[b] = t
        at[c] = t
        return t
    }

    private fun grow() {
        corners = corners.copyOf(corners.size * 2)
        beyond = beyond.copyOf(beyond.size * 2)
        held = held.copyOf(held.size * 2)
        marked = marked.copyOf(marked.size * 2)
    }

    private companion object {
        const val SUPER_POINTS = 3
        const val SUPER_SCALE = 64.0
        const val VERTICES = 3

        /** A rim edge's fields: its two points, the triangle across it, and whether it is a constraint. */
        const val RIM_FIELDS = 4

        /** In a triangle's first corner: the triangle has been replaced. In a neighbour: there is none. */
        const val GONE = -1
        const val NONE = -1

        /** In place of a triangle sought by turning about a point: the turn came round to where it began. */
        const val CLOSED = -2
        const val UNKNOWN = -1
    }
}

private const val EDGE_SHIFT = 32
private const val EDGE_MASK = 0xFFFFFFFFL
private val CLOSED_COURSE = Course.Through(-2)

/** What lies along a segment from one point to another: the edges it crosses, in order, or a point it passes through. */
private sealed interface Course {
    class Crossing(val edges: LongArray, val size: Int) : Course

    class Through(val point: Int) : Course
}

/** The edge between points [a] and [b] as one number: the lower index above, the higher below. */
private fun key(a: Int, b: Int): Long = (minOf(a, b).toLong() shl EDGE_SHIFT) or maxOf(a, b).toLong()

private fun lower(edge: Long): Int = (edge shr EDGE_SHIFT).toInt()

private fun upper(edge: Long): Int = (edge and EDGE_MASK).toInt()

private fun joins(from: Int, to: Int, a: Int, b: Int): Boolean = (from == a && to == b) || (from == b && to == a)

private const val SEED = 0x5EED
private const val INITIAL_SLOTS = 192

// Morton codes interleave this many bits of each coordinate.
private const val MORTON_BITS = 16

// Below a point's Morton code in the number it is sorted by: its place in its round, which holds fewer than this many.
private const val PLACE_BITS = 31
private const val PLACE_MASK = (1L shl PLACE_BITS) - 1

/**
 * [points] in rounds of doubling size, drawn at random with a fixed seed so a mesh is the same on every run and
 * platform, each round sorted along a Morton curve over the square from ([originX], [originY]) of side [side].
 */
private inline fun forEachInInsertionOrder(points: List<Vec2>, originX: Double, originY: Double, side: Double, action: (Vec2) -> Unit) {
    val shuffled = points.shuffled(Random(SEED))
    val total = shuffled.size
    val scale = ((1 shl MORTON_BITS) - 1) / maxOf(side, Double.MIN_VALUE)
    var placed = LongArray(minOf(total, INITIAL_SLOTS))
    var start = 0
    var end = 1
    while (start < total) {
        val count = minOf(end, total) - start
        if (placed.size < count) placed = LongArray(count)
        for (i in 0 until count) {
            val p = shuffled[start + i]
            val code = morton((p.x - originX) * scale, (p.y - originY) * scale)
            placed[i] = (code shl PLACE_BITS) or i.toLong()
        }
        placed.sort(0, count)
        for (i in 0 until count) action(shuffled[start + (placed[i] and PLACE_MASK).toInt()])
        start = end
        end *= 2
    }
}

private fun morton(x: Double, y: Double): Long = spread(x.toInt()) or (spread(y.toInt()) shl 1)

/** The low bits of [value] moved apart, one empty bit between each. */
private fun spread(value: Int): Long {
    var code = 0L
    for (bit in 0 until MORTON_BITS) {
        code = code or ((value.toLong() shr bit and 1L) shl (2 * bit))
    }
    return code
}

/**
 * Positive when [d] lies inside the circle through counterclockwise [a], [b], [c], negative outside, and never nothing for
 * four points not all on a line: four on one circle are told apart as if each were lifted off the paraboloid the test is
 * taken on by its own vanishing amount, the more the earlier it comes by x and then by y (Edelsbrunner and Mücke's
 * simulation of simplicity). Of those the other three of which do not lie on a line, the one lifted most decides:
 * lifting a point takes it out of the circle of the others in turn, as the determinant's cofactors alternate.
 */
internal fun inCircle(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Int {
    val exact = Predicates.inCircle(a, b, c, d)
    if (exact != 0) return exact
    var taken = 0
    repeat(TESTED) {
        var k = -1
        for (i in 0 until TESTED) {
            if (taken and (1 shl i) == 0 &&
                (k < 0 || placeOrder(tested(i, a, b, c, d), tested(k, a, b, c, d)) < 0)
            ) {
                k = i
            }
        }
        taken = taken or (1 shl k)
        val turn = when (k) {
            0 -> Predicates.orient2d(b, c, d)
            1 -> Predicates.orient2d(a, c, d)
            2 -> Predicates.orient2d(a, b, d)
            else -> Predicates.orient2d(a, b, c)
        }
        if (turn != 0) return if (k % 2 == 0) turn else -turn
    }
    return 0
}

private fun tested(k: Int, a: Vec2, b: Vec2, c: Vec2, d: Vec2): Vec2 = when (k) {
    0 -> a
    1 -> b
    2 -> c
    else -> d
}

/** Points by x, then by y: the order that breaks ties, the same for a point wherever it is triangulated. */
internal fun placeOrder(p: Vec2, q: Vec2): Int = if (p.x != q.x) p.x.compareTo(q.x) else p.y.compareTo(q.y)

/** The points an in-circle test weighs. */
private const val TESTED = 4

private class WaitingHeap(private val minCapacity: Int) {
    private var queue = IntArray(0)
    private var gaps = DoubleArray(0)
    var size = 0
        private set

    fun clear() {
        size = 0
    }

    fun add(t: Int, gap: Double) {
        if (queue.size <= size) {
            val grown = maxOf(minCapacity, queue.size * 2)
            queue = queue.copyOf(grown)
            gaps = gaps.copyOf(grown)
        }
        var at = size++
        while (at > 0) {
            val parent = (at - 1) / 2
            if (gaps[parent] <= gap) break
            queue[at] = queue[parent]
            gaps[at] = gaps[parent]
            at = parent
        }
        queue[at] = t
        gaps[at] = gap
    }

    fun poll(): Int {
        val first = queue[0]
        val t = queue[--size]
        val gap = gaps[size]
        var at = 0
        while (true) {
            var child = at * 2 + 1
            if (child >= size) break
            if (child + 1 < size && gaps[child + 1] < gaps[child]) child++
            if (gaps[child] >= gap) break
            queue[at] = queue[child]
            gaps[at] = gaps[child]
            at = child
        }
        if (size > 0) {
            queue[at] = t
            gaps[at] = gap
        }
        return first
    }
}

private class LongStack(private val minCapacity: Int) {
    var items = LongArray(0)
        private set
    var size = 0
        private set

    fun clear() {
        size = 0
    }

    fun push(value: Long) {
        if (size == items.size) items = items.copyOf(maxOf(minCapacity, size * 2))
        items[size++] = value
    }

    fun pop(): Long = items[--size]
}

private class LongQueue(private val minCapacity: Int) {
    private var ring = LongArray(0)
    private var head = 0
    var size = 0
        private set

    fun reset(initial: LongArray, initialSize: Int) {
        if (ring.size < initialSize) ring = LongArray(maxOf(initialSize, ring.size * 2))
        initial.copyInto(ring, 0, 0, initialSize)
        head = 0
        size = initialSize
    }

    fun removeFirst(): Long {
        val value = ring[head]
        head = (head + 1) % ring.size
        size--
        return value
    }

    fun addLast(value: Long) {
        if (size == ring.size) {
            val grown = LongArray(maxOf(minCapacity, ring.size * 2))
            val firstPart = ring.size - head
            ring.copyInto(grown, 0, head, ring.size)
            ring.copyInto(grown, firstPart, 0, head)
            ring = grown
            head = 0
        }
        ring[(head + size) % ring.size] = value
        size++
    }
}
