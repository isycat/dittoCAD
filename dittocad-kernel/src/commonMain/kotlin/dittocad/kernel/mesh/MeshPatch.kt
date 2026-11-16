package dittocad.kernel.mesh

import dittocad.kernel.geometry.Plane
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
}

/**
 * A flat face's mesh made from the mesh of the face it was before a few of its loops changed: the triangles at the
 * loops that went and under those that came are taken out, and what they covered is triangulated again, within the
 * edges those triangles leave standing and round the loops that came. The rest of the face keeps its triangles: a hole
 * dragged across a plate of holes costs the triangles round it, not the plate's.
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
     * [face]'s mesh from [old], that of a face on the same plane whose loops ran through [oldRims] where [face]'s run
     * through [rims]; null where the face is not flat, where more than [MOST_TAKEN] of the triangles would be made
     * again, and wherever what is made again does not close on what is left, for the face to be meshed whole.
     */
    fun of(face: Face, rims: List<List<Vec3>>, old: FaceMesh, oldRims: List<List<Vec3>>): FaceMesh? {
        val plane = face.surface as? Plane ?: return null
        val stood = oldRims.toHashSet()
        val now = rims.toHashSet()
        val gone = oldRims.filterNot { it in now }.flatMapTo(HashSet()) { it }
        val left = BooleanArray(old.positions.size) { old.positions[it] in gone }
        // A loop that went with a point the mesh does not have, as a sliver's, was never among its triangles.
        if (left.count { it } != gone.size) return null
        return Patch(face, plane, old, left, rims.filterNot { it in stood }).mesh()
    }

    /** The box round the points of the loops that came, as the plane lays them. */
    private class Span(points: List<Vec2>) {
        private val left = points.minOf { it.x }
        private val right = points.maxOf { it.x }
        private val low = points.minOf { it.y }
        private val high = points.maxOf { it.y }

        fun meets(a: Vec2, b: Vec2, c: Vec2): Boolean = maxOf(a.x, b.x, c.x) >= left &&
            minOf(a.x, b.x, c.x) <= right &&
            maxOf(a.y, b.y, c.y) >= low &&
            minOf(a.y, b.y, c.y) <= high
    }

    /** [old] patched for [face], where the loops through [come] came and those of the points [left] went. */
    private class Patch(
        private val face: Face,
        plane: Plane,
        private val old: FaceMesh,
        private val left: BooleanArray,
        private val come: List<List<Vec3>>,
    ) {
        private val flat = old.positions.map(plane::parameters)
        private val under = come.map { loop -> loop.map(plane::parameters) }
        private val span = under.flatten().takeIf { it.isNotEmpty() }?.let(::Span)

        /** Which old triangles are taken out: each with a corner a loop that went left, and each whose box meets the loops that came. */
        private val out = BooleanArray(old.triangles.size / CORNERS) { t ->
            val a = old.triangles[t * CORNERS]
            val b = old.triangles[t * CORNERS + 1]
            val c = old.triangles[t * CORNERS + 2]
            left[a] || left[b] || left[c] || span?.meets(flat[a], flat[b], flat[c]) == true
        }

        fun mesh(): FaceMesh? = standing()?.let { standing -> places(standing)?.let { made(standing, it) } }?.let(::assembled)

        /**
         * The sides the triangles taken out leave standing, which bound what is made again with the loops that came:
         * those one of them alone has, but the sides of the loops that went. Null where too much is taken, or nothing.
         */
        private fun standing(): List<Pair<Int, Int>>? {
            val taken = out.indices.filter { out[it] }
            if (taken.isEmpty() || taken.size > out.size * MOST_TAKEN) return null
            return onceUsed(taken.flatMap { t -> List(CORNERS) { old.triangles[t * CORNERS + it] } })
                .filterNot { (a, b) -> left[a] && left[b] }
                .takeIf { sides -> sides.none { (a, b) -> left[a] || left[b] } }
        }

        /**
         * Where each point to triangulate comes from: the old mesh's points by their numbers, those of the loops that
         * came after them. Null where a loop that came passes through a point left [standing].
         */
        private fun places(standing: List<Pair<Int, Int>>): Map<Vec2, Int>? {
            val places = HashMap<Vec2, Int>()
            standing.forEach { (a, b) -> listOf(a, b).forEach { places[flat[it]] = it } }
            val apart = under.flatten().withIndex().all { (k, p) -> places.put(p, old.positions.size + k) == null }
            return places.takeIf { apart }
        }

        /**
         * The triangles made again within [standing] and round the loops that came, three numbers of [places] a
         * triangle: null where they do not close on just those sides, each once.
         */
        private fun made(standing: List<Pair<Int, Int>>, places: Map<Vec2, Int>): IntArray? {
            val outlines = under + standing.map { (a, b) -> listOf(flat[a], flat[b]) }
            if (firstCrossing(outlines) != null) return null
            // The triangles made wind in the plane as the old mesh's do.
            val turned = area(flat, old.triangles, out.indexOf(true)) < 0
            val rimmed = (standing + ringed(come.map { it.size }, old.positions.size)).mapTo(HashSet(), ::key)
            return triangulated(places, outlines, turned)?.takeIf { made -> onceUsed(made.asList()).mapTo(HashSet(), ::key) == rimmed }
        }

        /** The old triangles not taken out and those [made] in their place, as the face's mesh. */
        private fun assembled(made: IntArray): FaceMesh {
            val kept = out.indices.filterNot { out[it] }
            val corners = IntArray(kept.size * CORNERS + made.size) { at ->
                if (at < kept.size * CORNERS) old.triangles[kept[at / CORNERS] * CORNERS + at % CORNERS] else made[at - kept.size * CORNERS]
            }
            val fresh = come.flatten()
            val (indices, used) = numbered(corners, old.positions.size + fresh.size)
            val positions = used.map { if (it < old.positions.size) old.positions[it] else fresh[it - old.positions.size] }
            return FaceMesh(face, positions, positions.map(face::normalAt), indices, passing = true)
        }
    }

    /** Twice the area triangle [t] of [triangles] bounds among [flat], positive where it winds counterclockwise. */
    private fun area(flat: List<Vec2>, triangles: IntArray, t: Int): Double {
        val a = flat[triangles[t * CORNERS]]
        return (flat[triangles[t * CORNERS + 1]] - a) cross (flat[triangles[t * CORNERS + 2]] - a)
    }

    private fun key(ends: Pair<Int, Int>): Long =
        (minOf(ends.first, ends.second).toLong() shl HIGH) or maxOf(ends.first, ends.second).toLong()

    /** The sides of the triangles of [corners], three a triangle, that one triangle alone has: what they bound together. */
    private fun onceUsed(corners: List<Int>): List<Pair<Int, Int>> {
        val sides = corners.indices.map { corners[it] to corners[it - it % CORNERS + (it + 1) % CORNERS] }
        val uses = sides.groupingBy(::key).eachCount()
        return sides.filter { uses[key(it)] == 1 }
    }

    /** The sides of loops of [sizes] points each, numbered one loop after another from [start]. */
    private fun ringed(sizes: List<Int>, start: Int): List<Pair<Int, Int>> =
        sizes.runningFold(start, Int::plus).zip(sizes).flatMap { (from, size) -> List(size) { from + it to from + (it + 1) % size } }

    /**
     * The triangles within [outlines], closed runs of points that bound a region by the even-odd rule, three numbers of
     * [places] a triangle: null where a point of theirs could not be put in.
     */
    private fun triangulated(places: Map<Vec2, Int>, outlines: List<List<Vec2>>, turned: Boolean): IntArray? {
        val triangulation = Triangulation(places.keys.toList())
        MeshWork.put(places.size)
        outlines.forEach { outline ->
            val indices = outline.map(triangulation::insert)
            if (indices.any { it < 0 }) return null
            indices.indices.forEach { triangulation.constrain(indices[it], indices[(it + 1) % indices.size]) }
        }
        triangulation.removeOutside()
        val corners = triangulation.liveCorners(turned)
        return IntArray(corners.size) { places.getValue(triangulation.points[corners[it]]) }
    }
}

/**
 * [corners], three a triangle among [points] points, with each point the triangles use numbered as they first come to
 * it, and the points used in that order.
 */
internal fun numbered(corners: IntArray, points: Int): Pair<IntArray, List<Int>> {
    val numbers = IntArray(points) { UNUSED }
    val used = ArrayList<Int>()
    val indices = IntArray(corners.size) { at ->
        val point = corners[at]
        if (numbers[point] == UNUSED) {
            numbers[point] = used.size
            used += point
        }
        numbers[point]
    }
    return indices to used
}

/** In a point's place among those a mesh uses: no triangle has come to it yet. */
private const val UNUSED = -1
