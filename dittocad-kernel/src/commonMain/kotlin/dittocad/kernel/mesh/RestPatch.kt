package dittocad.kernel.mesh

import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

/**
 * A flat face's mesh made from the mesh of the face it was before some of its loops changed, triangle for triangle the
 * mesh made from nothing. Such a mesh is the constrained Delaunay triangulation of its boundary's points, one and the
 * same however it is made ([Triangulation]), and each of its triangles is one because no point it can see lies in its
 * circle. An old triangle stays that where no point that came lies in its circle, no loop that came meets it, and no
 * loop that went, which may have hidden points from it, crosses its circle; the rest, with the triangles at the loops
 * that went, are triangulated again within the sides they leave standing and round the loops that came, and the
 * triangles made there are the whole mesh's by the same rule. A plate's rim moved meshes again the triangles along the
 * rim, not those round every hole.
 *
 * Both meshes list their triangles in the order of their places ([placesOrdered]), so their points and triangles are
 * the same lists. Null where the old mesh is not such a mesh, where a loop that came crosses another or itself, or where
 * more than [MOST_TAKEN] of the triangles would be made again, for the face to be meshed whole.
 */
internal object RestPatch {
    private const val CORNERS = 3

    /** The most of a mesh's triangles a patch takes out: past that the face is meshed whole. */
    private const val MOST_TAKEN = 0.5

    /** The share of its size a circle measured in doubles is widened by, so one that may meet a segment is taken to. */
    private const val SLACK = 1e-6

    /**
     * [face]'s mesh from [old], that of a face on the same surface whose loops ran through [oldRims] where [face]'s run
     * through [rims]. On a surface that bends, what is made again must keep to it with no point put in, as a mesh made
     * from nothing of the boundary alone does: [settled] says so of what was placed.
     */
    fun of(face: Face, rims: List<List<Vec3>>, old: FaceMesh, oldRims: List<List<Vec3>>, settled: (Placed) -> Boolean): FaceMesh? {
        val laid = old.laid?.takeIf { it.canonical && it.loops.size == oldRims.size && (!it.chart.curved || it.feet != null) }
            ?.takeUnless { face.surface.isSearched }?.on(face) ?: return null
        val loops = laid.loops.map { it ?: return null }
        val stood = LinkedHashMap<List<Vec3>, Int>().also { stood -> oldRims.forEachIndexed { k, rim -> stood[rim] = k } }
        val now = rims.toCollection(LinkedHashSet())
        val gone = oldRims.indices.filterNot { oldRims[it] in now }.map { loops[it] }
        val come = rims.filterNot { it in stood }.map(laid.chart::unwrap)
        if ((gone.isEmpty() && come.isEmpty()) || come.any { it.loop.size != it.points.size }) return null
        val stands = rims.map { stood[it] }
        if (!unshifted(laid, stands.map { at -> at?.let { loops[it].map(laid.places::get) } }, come)) return null
        return Patch(face, old, laid, gone, come, settled).mesh(stands, loops)
    }

    /**
     * Whether a mesh made from nothing would lay every loop where it lies here: on a surface that goes round, each loop
     * within half a turn of the outer loop's middle, the one that encloses most ([Chart.polygons]), as [standing], the
     * places of each loop that stood or null for one that came, and [come] lay them.
     */
    private fun unshifted(laid: Laid, standing: List<List<Vec2>?>, come: List<Unwrapped>): Boolean {
        val period = laid.chart.period ?: return true
        val came = come.iterator()
        val loops = standing.map { it ?: came.next().loop }
        val outer = loops.maxBy { loop -> abs(loop.indices.sumOf { loop[it] cross loop[(it + 1) % loop.size] }) }
        val middle = { loop: List<Vec2> -> (loop.minOf { it.x } + loop.maxOf { it.x }) / 2 }
        return loops.all { loop -> round((middle(loop) - middle(outer)) / period) == 0.0 }
    }

    /** Segments in a chart, sorted by their left ends, so those within a box are found without looking at the rest. */
    private class Segments(segments: List<Pair<Vec2, Vec2>>) {
        private val sorted = segments.sortedBy { minOf(it.first.x, it.second.x) }
        private val lefts = DoubleArray(sorted.size) { minOf(sorted[it].first.x, sorted[it].second.x) }
        private val widest = sorted.maxOfOrNull { abs(it.first.x - it.second.x) } ?: 0.0

        /** Whether [test] holds for a segment whose box meets the box from [low] to [high]. */
        fun any(low: Vec2, high: Vec2, test: (Vec2, Vec2) -> Boolean): Boolean {
            var at = firstFrom(low.x - widest)
            while (at < sorted.size && lefts[at] <= high.x) {
                val (p, q) = sorted[at++]
                if (meets(p, q, low, high) && test(p, q)) return true
            }
            return false
        }

        /** Whether the box round [p] and [q], whose left end lies left of [high], meets the box from [low] to [high]. */
        private fun meets(p: Vec2, q: Vec2, low: Vec2, high: Vec2): Boolean =
            maxOf(p.x, q.x) >= low.x && maxOf(p.y, q.y) >= low.y && minOf(p.y, q.y) <= high.y

        private fun firstFrom(x: Double): Int {
            var (low, high) = 0 to sorted.size
            while (low < high) {
                val middle = (low + high) / 2
                if (lefts[middle] < x) low = middle + 1 else high = middle
            }
            return low
        }
    }

    private class Patch(
        private val face: Face,
        private val old: FaceMesh,
        private val laid: Laid,
        gone: List<IntArray>,
        private val come: List<Unwrapped>,
        private val settled: (Placed) -> Boolean,
    ) {
        private val flat = laid.places
        private val known = old.positions.size
        private val left = BooleanArray(known).also { left -> gone.forEach { loop -> loop.forEach { left[it] = true } } }
        private val comePlaces = come.flatMap { it.loop }
        private val came = Segments(come.flatMap { rings(it.loop) })
        private val went = Segments(gone.flatMap { loop -> rings(loop.map(flat::get)) })

        /** The chart's point at a point of the patched mesh: the old mesh's points first, then those of the loops that came. */
        private val place = { point: Int -> if (point < known) flat[point] else comePlaces[point - known] }

        /** The surface's point at a point of the patched mesh, where it bends: what its straying is measured from. */
        private val foot = laid.feet?.let { feet ->
            val came = come.flatMap { loop -> loop.loop.map(loop.points::getValue) }
            ({ point: Int -> if (point < known) feet[point] else came[point - known] })
        }

        /** Which old triangles are taken out: those at a loop that went, and those that may no longer be the mesh's. */
        private val out = BooleanArray(old.triangles.size / CORNERS) { t ->
            val (a, b, c) = (0 until CORNERS).map { old.triangles[t * CORNERS + it] }
            left[a] || left[b] || left[c] || unsettled(flat[a], flat[b], flat[c])
        }

        /**
         * Whether the old triangle through [a], [b] and [c] may not be one of the patched mesh's: a point that came lies
         * in or on its circle, a loop that came meets it, or a loop that went comes within its circle. Its circle is
         * measured in doubles and widened, the tests on points exact.
         */
        private fun unsettled(a: Vec2, b: Vec2, c: Vec2): Boolean {
            val ab = b - a
            val ac = c - a
            val twice = 2 * (ab cross ac)
            val (abLength, acLength) = (ab dot ab) to (ac dot ac)
            val centre = a + Vec2(ac.y * abLength - ab.y * acLength, ab.x * acLength - ac.x * abLength) * (1 / twice)
            val radius = centre.distanceTo(a) * (1 + SLACK) + SLACK * (sqrt(abLength) + sqrt(acLength))
            val low = centre - Vec2(radius, radius)
            val high = centre + Vec2(radius, radius)
            val turn = Predicates.orient2d(a, b, c)
            val within = { p: Vec2 -> Predicates.inCircle(a, b, c, p) * turn >= 0 }
            return came.any(low, high) { p, q -> within(p) || within(q) || meets(p, q, a, b, c) } ||
                went.any(low, high) { p, q -> distance(centre, p, q) <= radius }
        }

        /** The patched mesh, [stood] saying for each of the face's loops which of the old face's it is, null for one that came. */
        fun mesh(stood: List<Int?>, loops: List<IntArray>): FaceMesh? {
            val taken = out.indices.filter { out[it] }.takeIf { it.isNotEmpty() && it.size <= out.size * MOST_TAKEN }
            return taken?.let(::standing)?.let(::made)?.let { assembled(it, stood, loops) }
        }

        /**
         * The sides the triangles taken out leave standing, which bound what is made again with the loops that came:
         * those one of them alone has, but the sides of the loops that went. Null where one of them meets a loop that went.
         */
        private fun standing(taken: List<Int>): List<Pair<Int, Int>>? =
            onceUsed(taken.flatMap { t -> List(CORNERS) { old.triangles[t * CORNERS + it] } })
                .filterNot { (a, b) -> left[a] && left[b] }
                .takeIf { sides -> sides.none { (a, b) -> left[a] || left[b] } }

        /**
         * The triangles made within [standing] and round the loops that came, three corners a triangle numbered as
         * [place] has them: null where a loop that came passes through a point left standing, crosses a side, or where
         * what is made does not close on just those sides, each once.
         */
        private fun made(standing: List<Pair<Int, Int>>): IntArray? {
            val numbers = LinkedHashMap<Vec2, Int>()
            standing.forEach { (a, b) -> listOf(a, b).forEach { numbers[flat[it]] = it } }
            val apart = comePlaces.withIndex().all { (k, p) -> numbers.put(p, known + k) == null }
            val outlines = come.map { it.loop } + standing.map { (a, b) -> listOf(flat[a], flat[b]) }
            return if (apart && firstCrossing(outlines) == null) triangulated(numbers, outlines, standing) else null
        }

        /** What [made] triangulates within [outlines], the points numbered as [numbers] has them: null where it does not close on them. */
        private fun triangulated(numbers: Map<Vec2, Int>, outlines: List<List<Vec2>>, standing: List<Pair<Int, Int>>): IntArray? {
            val triangulation = Triangulation(numbers.keys.toList())
            val runs = outlines.map { it.map(triangulation::insert) }
            if (runs.any { run -> run.any { it < 0 } }) return null
            runs.forEach { run -> run.indices.forEach { triangulation.constrain(run[it], run[(it + 1) % run.size]) } }
            triangulation.removeOutside()
            MeshWork.put(triangulation.points.size)
            val kept = foot?.let { at ->
                settled(Placed(triangulation, laid.chart, numbers.entries.associate { (p, number) -> p to at(number) }))
            } ?: true
            if (!kept) return null
            val live = triangulation.liveCorners(turned = face.forward == laid.chart.swapped)
            val corners = IntArray(live.size) { numbers.getValue(triangulation.points[live[it]]) }
            val rimmed = (standing + ringed(come.map { it.loop.size }, known)).mapTo(LinkedHashSet(), ::key)
            return corners.takeIf { onceUsed(it.asList()).mapTo(LinkedHashSet(), ::key) == rimmed }
        }

        /** The old triangles not taken out and those [made] in their place, in their places' order, as the face's mesh. */
        private fun assembled(made: IntArray, stood: List<Int?>, loops: List<IntArray>): FaceMesh {
            val kept = old.triangles.indices.filter { !out[it / CORNERS] }.map { old.triangles[it] }.toIntArray()
            val fresh = placesOrdered(made, place)
            val corners = merged(kept, fresh)
            val points = known + comePlaces.size
            val (indices, used) = numbered(corners, points)
            val numbers = renumbered(used, points)
            val positions = come.flatMap { loop -> loop.loop.map { checkNotNull(loop.position(it)) } }
            val starts = come.runningFold(known) { start, loop -> start + loop.loop.size }
            val cameAt = stood.indices.filter { stood[it] == null }
            val runs = stood.indices.map { loop ->
                val run = stood[loop]?.let(loops::get) ?: cameAt.indexOf(loop).let { k -> IntArray(come[k].loop.size) { starts[k] + it } }
                IntArray(run.size) { numbers[run[it]] }.takeIf { numbered -> numbered.none { it < 0 } }
            }
            return FaceMesh(
                face,
                used.map { if (it < known) old.positions[it] else positions[it - known] },
                used.map { if (it < known) old.normals[it] else face.normalAt(positions[it - known]) },
                indices,
                passing = false,
                Laid(laid.chart, used.map(place), runs, canonical = runs.none { it == null }, foot?.let { used.map(it) }),
            )
        }

        /** The triangles of [kept] and [fresh], each list in [placesOrdered]'s order, as one list in that order. */
        private fun merged(kept: IntArray, fresh: IntArray): IntArray {
            val corners = IntArray(kept.size + fresh.size)
            var (k, f) = 0 to 0
            while (k + f < corners.size / CORNERS) {
                val fromKept = f * CORNERS == fresh.size ||
                    (k * CORNERS < kept.size && placesCompared(kept, k, fresh, f, place) < 0)
                val (from, at) = if (fromKept) kept to k++ else fresh to f++
                from.copyInto(corners, (k + f - 1) * CORNERS, at * CORNERS, at * CORNERS + CORNERS)
            }
            return corners
        }
    }

    /** The closed run of [loop]'s pieces. */
    private fun rings(loop: List<Vec2>): List<Pair<Vec2, Vec2>> = loop.indices.map { loop[it] to loop[(it + 1) % loop.size] }

    /** Whether segment [p]–[q] meets the triangle through [a], [b] and [c], its sides or inside: exactly. */
    private fun meets(p: Vec2, q: Vec2, a: Vec2, b: Vec2, c: Vec2): Boolean {
        val turn = Predicates.orient2d(a, b, c)
        val inside = { x: Vec2 ->
            Predicates.orient2d(a, b, x) * turn >= 0 && Predicates.orient2d(b, c, x) * turn >= 0 && Predicates.orient2d(c, a, x) * turn >= 0
        }
        return inside(p) || inside(q) || crosses(p, q, a, b) || crosses(p, q, b, c) || crosses(p, q, c, a)
    }

    /** Whether the closed segments [p]–[q] and [a]–[b] meet, or lie on one line with boxes that meet. */
    private fun crosses(p: Vec2, q: Vec2, a: Vec2, b: Vec2): Boolean {
        val (pa, pb) = Predicates.orient2d(p, q, a) to Predicates.orient2d(p, q, b)
        val (ap, aq) = Predicates.orient2d(a, b, p) to Predicates.orient2d(a, b, q)
        if (pa == 0 && pb == 0) {
            return maxOf(p.x, q.x) >= minOf(a.x, b.x) && maxOf(a.x, b.x) >= minOf(p.x, q.x) &&
                maxOf(p.y, q.y) >= minOf(a.y, b.y) && maxOf(a.y, b.y) >= minOf(p.y, q.y)
        }
        return pa * pb <= 0 && ap * aq <= 0
    }

    /** How far [x] lies from segment [p]–[q]. */
    private fun distance(x: Vec2, p: Vec2, q: Vec2): Double {
        val along = q - p
        val length = along dot along
        val share = if (length > 0.0) (((x - p) dot along) / length).coerceIn(0.0, 1.0) else 0.0
        return x.distanceTo(p + along * share)
    }

    private fun key(ends: Pair<Int, Int>): Long =
        (minOf(ends.first, ends.second).toLong() shl HIGH) or maxOf(ends.first, ends.second).toLong()

    private const val HIGH = 32

    /** The sides of the triangles of [corners], three a triangle, that one triangle alone has: what they bound together. */
    private fun onceUsed(corners: List<Int>): List<Pair<Int, Int>> {
        val sides = corners.indices.map { corners[it] to corners[it - it % CORNERS + (it + 1) % CORNERS] }
        val uses = sides.groupingBy(::key).eachCount()
        return sides.filter { uses[key(it)] == 1 }
    }

    /** The sides of loops of [sizes] points each, numbered one loop after another from [start]. */
    private fun ringed(sizes: List<Int>, start: Int): List<Pair<Int, Int>> =
        sizes.runningFold(start, Int::plus).zip(sizes).flatMap { (from, size) -> List(size) { from + it to from + (it + 1) % size } }
}
