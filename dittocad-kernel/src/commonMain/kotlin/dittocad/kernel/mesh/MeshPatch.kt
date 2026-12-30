package dittocad.kernel.mesh

import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.concurrent.Volatile

/** The points put into triangulations to mesh faces, counted and never timed. */
internal object MeshWork {
    @Volatile
    var points = 0L
        private set

    fun put(count: Int) {
        points += count
    }

    /** How many times a mesh's straying from its surface was measured: counted, never timed. */
    @Volatile
    var strays = 0L
        private set

    fun measured() {
        strays++
    }

    /** How many points of an edge were measured against another loop's edge for the gap between them: counted, never timed. */
    @Volatile
    var gaps = 0L
        private set

    fun gapMeasured() {
        gaps++
    }

    /** How many edges were divided for a mesh, not taken from the mesh before it: counted, never timed. */
    @Volatile
    var divided = 0L
        private set

    fun dividedOne() {
        divided++
    }

    /** How many pieces of a face's boundary were weighed against a row of the pattern it is seeded in: counted, never timed. */
    @Volatile
    var weighed = 0L
        private set

    fun weighedOne() {
        weighed++
    }

    /** How many segments [RestPatch] inspected inside its box window: counted, never timed. */
    @Volatile
    var restSegmentChecks = 0L
        private set

    fun restSegmentChecked() {
        restSegmentChecks++
    }

    /** How many source elements [movedTo] or [onto] scanned when indexing out-of-order faces or edges: counted, never timed. */
    @Volatile
    var movedIndexScans = 0L
        private set

    fun movedIndexScanned() {
        movedIndexScans++
    }
}

/**
 * A face's mesh made from the mesh of the face it was before a few of its loops changed: the triangles at the loops
 * that went and under those that came are taken out, and what they covered is triangulated again in the chart the mesh
 * was made in, within the edges those triangles leave standing and round the loops that came, and on a face that bends
 * held to the surface as a whole mesh is. The rest of the face keeps its triangles: a hole dragged across a plate of
 * holes costs the triangles round it, not the plate's.
 *
 * Which of the mesh's points a loop ran through is kept with the mesh ([Laid]), never looked for by where they are: a
 * mesh's points are the surface's for the edges', not the edges' own to the last bit.
 *
 * Such a mesh covers the face as one made from nothing does, through the same points of its boundary, in other
 * triangles. It says so ([FaceMesh.passing]): it is shown while a drag goes on, and no mesh at rest is made from it.
 */
internal object MeshPatch {
    private const val CORNERS = 3
    private const val HIGH = 32

    /** The most of a mesh's triangles a patch takes out: past that the face is meshed whole. */
    private const val MOST_TAKEN = 0.5

    /**
     * [face]'s mesh from [old], that of a face on the same surface whose loops ran through [oldRims] where [face]'s run
     * through [rims]; null where [old] does not keep how it lies in its chart, where a loop that changed goes round the
     * surface, where more than [MOST_TAKEN] of the triangles would be made again, and wherever what is made again
     * does not close on what is left, for the face to be meshed whole. [fill] holds what is triangulated again to the
     * surface ([Fill]).
     */
    fun of(face: Face, rims: List<List<Vec3>>, old: FaceMesh, oldRims: List<List<Vec3>>, fill: Fill): FaceMesh? {
        val laid = old.laid?.on(face) ?: return null
        val stood = oldRims.indices.associateBy { oldRims[it] }
        val now = rims.toCollection(LinkedHashSet())
        val gone = oldRims.indices.filterNot { oldRims[it] in now }.map { laid.loops[it] }
        val come = rims.filterNot { it in stood }.map { rim -> laid.chart.laidNear(rim, laid.middle)?.let { Come(rim, it) } }
        if (null in gone || null in come) return null
        val left = BooleanArray(old.positions.size).also { left ->
            gone.filterNotNull().forEach { loop -> loop.forEach { left[it] = true } }
        }
        return Patch(face, old, laid, left, come.filterNotNull(), fill).mesh(rims.map { stood[it] })
    }

    /**
     * Holds a patch's triangulation to the surface: given the triangulation, the chart it is drawn in, the surface's
     * points at its points and the pieces that bound it, it puts in what points the surface's bend asks for and gives
     * the surface's point at each, or null where it cannot.
     */
    fun interface Fill {
        fun placed(triangulation: Triangulation, chart: Chart, given: Map<Vec2, Vec3>, pieces: List<Pair<Vec2, Vec2>>): Placed?
    }

    /** A loop that came: the points its edges are divided at, [rim], as they are [laid] in the chart. */
    private class Come(val rim: List<Vec3>, val laid: Unwrapped) {
        /** The mesh's point for each of the loop's. */
        val positions: List<Vec3> get() = rim.indices.map { welded(rim[it], laid.points.getValue(laid.loop[it])) }
    }

    /** The box round the points of the loops that came, as the chart lays them. */
    private class Span(points: List<Vec2>) {
        private val left = points.minOf { it.x }
        private val right = points.maxOf { it.x }
        private val low = points.minOf { it.y }
        private val high = points.maxOf { it.y }

        fun meets(a: Int, b: Int, c: Int, flat: List<Vec2>): Boolean {
            val ax = flat.uAt(a)
            val bx = flat.uAt(b)
            val cx = flat.uAt(c)
            if (maxOf(ax, bx, cx) < left || minOf(ax, bx, cx) > right) return false
            val ay = flat.vAt(a)
            val by = flat.vAt(b)
            val cy = flat.vAt(c)
            return maxOf(ay, by, cy) >= low && minOf(ay, by, cy) <= high
        }
    }

    /**
     * What was triangulated again: its [corners], three a triangle, numbered among the old mesh's points and after them
     * the points that are new, those of the loops that came and then those put in to hold it to the surface, with the
     * mesh's [positions] and [normals] and the chart's [places] for the new ones.
     */
    private class Made(val corners: IntArray, val positions: List<Vec3>, val normals: List<Vec3>, val places: List<Vec2>)

    /** [old], which lies in its chart as [laid] has it, patched for [face], where the loops [come] came and those of the points [left] went. */
    private class Patch(
        private val face: Face,
        private val old: FaceMesh,
        private val laid: Laid,
        private val left: BooleanArray,
        private val come: List<Come>,
        private val fill: Fill,
    ) {
        private val flat = laid.places
        private val under = come.map { it.laid.loop }
        private val span = under.flatten().takeIf { it.isNotEmpty() }?.let(::Span)

        /** Which old triangles are taken out: each with a corner a loop that went left, and each whose box meets the loops that came. */
        private val out = BooleanArray(old.triangles.size / CORNERS) { t ->
            val base = t * CORNERS
            val a = old.triangles[base]
            val b = old.triangles[base + 1]
            val c = old.triangles[base + 2]
            val goneCorner = left[a] || left[b] || left[c]
            goneCorner || span?.meets(a, b, c, flat) == true
        }

        /** The patched mesh, [stood] saying for each of the face's loops which of the old face's it is, null for one that came. */
        fun mesh(stood: List<Int?>): FaceMesh? =
            standing()?.let { standing -> places(standing)?.let { made(standing, it) } }?.let { assembled(it, stood) }

        /**
         * The sides the triangles taken out leave standing, which bound what is made again with the loops that came:
         * those one of them alone has, but the sides of the loops that went. Null where too much is taken, or nothing.
         */
        private fun standing(): List<Pair<Int, Int>>? {
            val taken = out.indices.filter { out[it] }
            if (taken.isEmpty() || taken.size > out.size * MOST_TAKEN) return null
            val takenCorners = IntArray(taken.size * CORNERS)
            var write = 0
            for (t in taken) {
                val base = t * CORNERS
                takenCorners[write++] = old.triangles[base]
                takenCorners[write++] = old.triangles[base + 1]
                takenCorners[write++] = old.triangles[base + 2]
            }
            return onceUsed(takenCorners)
                .filterNot { (a, b) -> left[a] && left[b] }
                .takeIf { sides -> sides.none { (a, b) -> left[a] || left[b] } }
        }

        /**
         * Where each point to triangulate comes from: the old mesh's points by their numbers, those of the loops that
         * came after them. Null where a loop that came passes through a point left [standing].
         */
        private fun places(standing: List<Pair<Int, Int>>): Map<Vec2, Int>? {
            val places = LinkedHashMap<Vec2, Int>()
            standing.forEach { (a, b) -> listOf(a, b).forEach { places[flat[it]] = it } }
            val apart = under.flatten().withIndex().all { (k, p) -> places.put(p, old.positions.size + k) == null }
            return places.takeIf { apart }
        }

        /**
         * The triangles made again within [standing] and round the loops that came: null where they do not close on
         * just those sides, each once.
         */
        private fun made(standing: List<Pair<Int, Int>>, places: Map<Vec2, Int>): Made? {
            val outlines = under + standing.map { (a, b) -> listOf(flat[a], flat[b]) }
            if (firstCrossing(outlines) != null) return null
            // The triangles made wind in the chart as the old mesh's do.
            val turned = area(flat, old.triangles, out.indexOf(true)) < 0
            val rimmed = (standing + ringed(come.map { it.rim.size }, old.positions.size)).mapTo(LinkedHashSet(), ::key)
            val closes = { made: Made -> onceUsed(made.corners).mapTo(LinkedHashSet(), ::key) == rimmed }
            return triangulated(places, outlines, standing, turned)?.takeIf(closes)
        }

        /** The mesh's point at each of [places]: the old mesh's own, and those of the loops that came. */
        private fun known(places: Map<Vec2, Int>, fresh: List<Vec3>): Map<Vec2, Vec3> = places.mapValues { (_, number) ->
            if (number < old.positions.size) old.positions[number] else fresh[number - old.positions.size]
        }

        /** The pieces that bound what is made again: the loops that came, and the sides left [standing], each once. */
        private fun pieces(standing: List<Pair<Int, Int>>): List<Pair<Vec2, Vec2>> =
            under.flatMap { loop -> loop.indices.map { loop[it] to loop[(it + 1) % loop.size] } } +
                standing.map { (a, b) -> flat[a] to flat[b] }

        /**
         * The triangles within [outlines], closed runs of points that bound a region by the even-odd rule, held to the
         * surface: null where a point of theirs could not be put in, or the surface could not be kept to.
         */
        private fun triangulated(
            places: Map<Vec2, Int>,
            outlines: List<List<Vec2>>,
            standing: List<Pair<Int, Int>>,
            turned: Boolean,
        ): Made? {
            val triangulation = Triangulation(places.keys.toList())
            val runs = outlines.map { it.map(triangulation::insert) }
            if (runs.any { run -> run.any { it < 0 } }) return null
            runs.forEach { run -> run.indices.forEach { triangulation.constrain(run[it], run[(it + 1) % run.size]) } }
            triangulation.removeOutside()
            val given = triangulation.points.size
            val fresh = come.flatMap { it.positions }
            val placed = fill.placed(triangulation, laid.chart, known(places, fresh), pieces(standing)) ?: return null
            MeshWork.put(triangulation.points.size)
            val added = (given until triangulation.points.size).toList()
            val corners = triangulation.liveCorners(turned)
            val first = old.positions.size + fresh.size
            val number = { point: Int -> if (point < given) places.getValue(triangulation.points[point]) else first + point - given }
            val positions = fresh + added.map { placed[it] }
            return Made(
                IntArray(corners.size) { number(corners[it]) },
                positions,
                fresh.map(face::normalAt) + added.map { outward(placed, it) },
                under.flatten() + added.map(triangulation.points::get),
            )
        }

        /** The face's outward normal at the point [index] of what was [placed]: the chart's where the surface's own is a search. */
        private fun outward(placed: Placed, index: Int): Vec3 =
            if (face.surface.isSearched) placed.normal(index).let { if (face.forward) it else -it } else face.normalAt(placed[index])

        /**
         * Which of the mesh's points each of the face's loops runs through, [numbers] giving each point its place in
         * the mesh and [known] counting the old mesh's: a loop that [stood] takes the old mesh's, one that came its own.
         */
        private fun loops(stood: List<Int?>, numbers: IntArray, known: Int): List<IntArray?> {
            val starts = come.runningFold(known) { start, loop -> start + loop.rim.size }
            var cameIndex = 0
            return stood.indices.map { loop ->
                val own = { k: Int -> IntArray(come[k].rim.size) { starts[k] + it } }
                val points = stood[loop].let { before -> if (before != null) laid.loops[before] else own(cameIndex++) }
                points?.let { IntArray(it.size) { at -> numbers[it[at]] } }?.takeIf { run -> run.none { it < 0 } }
            }
        }

        /** The old triangles not taken out and those [made] in their place, as the face's mesh. */
        private fun assembled(made: Made, stood: List<Int?>): FaceMesh {
            val known = old.positions.size
            val held = out.count { !it } * CORNERS
            val corners = IntArray(held + made.corners.size)
            var write = 0
            for (t in out.indices) {
                if (!out[t]) {
                    val base = t * CORNERS
                    corners[write++] = old.triangles[base]
                    corners[write++] = old.triangles[base + 1]
                    corners[write++] = old.triangles[base + 2]
                }
            }
            made.corners.copyInto(corners, held)
            val (indices, used) = numbered(corners, known + made.positions.size)
            val numbers = renumbered(used, known + made.positions.size)
            return FaceMesh(
                face,
                used.map { if (it < known) old.positions[it] else made.positions[it - known] },
                used.map { if (it < known) old.normals[it] else made.normals[it - known] },
                indices,
                passing = true,
                Laid(laid.chart, used.map { if (it < known) flat[it] else made.places[it - known] }, loops(stood, numbers, known)),
            )
        }
    }

    /** Twice the area triangle [t] of [triangles] bounds among [flat], positive where it winds counterclockwise. */
    private fun area(flat: List<Vec2>, triangles: MeshCorners, t: Int): Double {
        val a = flat[triangles[t * CORNERS]]
        return (flat[triangles[t * CORNERS + 1]] - a) cross (flat[triangles[t * CORNERS + 2]] - a)
    }

    private fun key(ends: Pair<Int, Int>): Long =
        (minOf(ends.first, ends.second).toLong() shl HIGH) or maxOf(ends.first, ends.second).toLong()

    private fun sideKey(a: Int, b: Int): Long = (minOf(a, b).toLong() shl HIGH) or maxOf(a, b).toLong()

    /** The sides of the triangles of [corners], three a triangle, that one triangle alone has: what they bound together. */
    private fun onceUsed(corners: IntArray): List<Pair<Int, Int>> {
        val sides = ArrayList<Pair<Int, Int>>(corners.size)
        val uses = LinkedHashMap<Long, Int>(corners.size)
        var t = 0
        while (t < corners.size) {
            val a = corners[t]
            val b = corners[t + 1]
            val c = corners[t + 2]
            recordSide(a, b, sides, uses)
            recordSide(b, c, sides, uses)
            recordSide(c, a, sides, uses)
            t += CORNERS
        }
        return sides.filter { uses[key(it)] == 1 }
    }

    private fun recordSide(a: Int, b: Int, sides: MutableList<Pair<Int, Int>>, uses: MutableMap<Long, Int>) {
        sides.add(a to b)
        val k = sideKey(a, b)
        uses[k] = (uses[k] ?: 0) + 1
    }

    /** The sides of loops of [sizes] points each, numbered one loop after another from [start]. */
    private fun ringed(sizes: List<Int>, start: Int): List<Pair<Int, Int>> =
        sizes.runningFold(start, Int::plus).zip(sizes).flatMap { (from, size) -> List(size) { from + it to from + (it + 1) % size } }
}

/**
 * [corners], three a triangle among [points] points, with each point the triangles use numbered as they first come to
 * it, and the points used in that order.
 */
internal fun numbered(corners: IntArray, points: Int): Pair<IntArray, IntArray> {
    val numbers = IntArray(points) { UNUSED }
    // As numbers, not a list of them: a list boxed every point of every mesh made.
    val used = IntArray(points)
    var count = 0
    val indices = IntArray(corners.size) { at ->
        val point = corners[at]
        if (numbers[point] == UNUSED) {
            numbers[point] = count
            used[count++] = point
        }
        numbers[point]
    }
    return indices to used.copyOf(count)
}

/** Where each of [points] points is among those [used], in their order; a point not among them has no place. */
internal fun renumbered(used: IntArray, points: Int): IntArray {
    val numbers = IntArray(points) { UNUSED }
    used.forEachIndexed { number, point -> numbers[point] = number }
    return numbers
}

/** In a point's place among those a mesh uses: no triangle has come to it yet. */
private const val UNUSED = -1

/** How many times a mesh's straying from its surface was measured, over the process's life. */
fun meshStrays(): Long = MeshWork.strays

/**
 * [corners], three a triangle, each triangle started at its corner first by [placeOrder] of their [place]s, and the
 * triangles in the order of those first corners and then their second: an order that turns on the triangles alone,
 * never on how they were made. Two triangles that wind the same way and share their first two corners in turn are one.
 */
internal fun placesOrdered(corners: IntArray, place: (Int) -> Vec2): IntArray {
    val started = startedFirst(corners, place)
    val order = (0 until corners.size / TRIANGLE).sortedWith { a, b -> placesCompared(started, a, started, b, place) }
    return IntArray(corners.size) { started[order[it / TRIANGLE] * TRIANGLE + it % TRIANGLE] }
}

/** [corners], three a triangle, each triangle started at its corner first by [placeOrder] of their [place]s. */
internal fun startedFirst(corners: IntArray, place: (Int) -> Vec2): IntArray {
    val started = IntArray(corners.size)
    var base = 0
    while (base < corners.size) {
        val c0 = corners[base]
        val c1 = corners[base + 1]
        val c2 = corners[base + 2]
        val p0 = place(c0)
        val p1 = place(c1)
        val p2 = place(c2)
        val best = if (placeOrder(p1, p0) < 0) 1 else 0
        val bestPlace = if (best == 1) p1 else p0
        val first = if (placeOrder(p2, bestPlace) < 0) 2 else best
        when (first) {
            0 -> {
                started[base] = c0
                started[base + 1] = c1
                started[base + 2] = c2
            }
            1 -> {
                started[base] = c1
                started[base + 1] = c2
                started[base + 2] = c0
            }
            else -> {
                started[base] = c2
                started[base + 1] = c0
                started[base + 2] = c1
            }
        }
        base += TRIANGLE
    }
    return started
}

/** How triangle [a] of [one] stands in [placesOrdered]'s order to triangle [b] of [other], their points placed by [place]. */
internal fun placesCompared(one: IntArray, a: Int, other: IntArray, b: Int, place: (Int) -> Vec2): Int =
    placeOrder(place(one[a * TRIANGLE]), place(other[b * TRIANGLE])).takeIf { it != 0 }
        ?: placeOrder(place(one[a * TRIANGLE + 1]), place(other[b * TRIANGLE + 1]))

private const val TRIANGLE = 3

/** How many points were put into triangulations to mesh faces, over the process's life: counted, never timed. */
fun meshPointsPut(): Long = MeshWork.points
