package dittocad.drawing

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt

/** How a line of a view is drawn: an edge or outline seen, an edge between faces that meet smoothly, or one hidden. */
enum class LineKind { VISIBLE, SMOOTH, HIDDEN }

/**
 * A round edge seen square, so drawn as the arc it is: about [centre] of [radius], counterclockwise in the view from
 * angle [from] to [to] in radians.
 */
data class SeenArc(val centre: Vec2, val radius: Double, val from: Double, val to: Double)

/**
 * A line of a view through [points], in millimetres of the part across and up from the view's middle, of [kind]; where
 * it is a round edge seen square, [arc] is the arc it is.
 */
data class ViewLine(val points: List<Vec2>, val kind: LineKind, val arc: SeenArc? = null)

/**
 * What a view of some bodies shows: its [lines], the [cuts], regions of the faces a section leaves, each its loops, and
 * what a dimension can be put on, [picks].
 */
class Projected(val lines: List<ViewLine>, val cuts: List<List<List<Vec2>>>, val picks: ViewPicks = ViewPicks.NONE)

/**
 * The lines of [meshes] seen in [frame] about [middle]: each edge, and where a curved face turns away from the reader its
 * outline, each split where faces in front of it start and stop hiding it. Where it is hidden is found on the meshes,
 * within [chord], the farthest their triangles stray from the faces, and to [step] millimetres along each line, then
 * narrowed down to [step] / 2^[NARROWING]. Faces of [cutFaces] are the cut a section leaves, outlined and given as regions.
 */
internal class Projection(
    private val meshes: List<BodyMesh>,
    private val frame: ViewFrame,
    private val middle: Vec3,
    private val chord: Double,
    private val step: Double,
    private val hidden: Boolean,
    private val cutFaces: Set<Face> = emptySet(),
) {
    private val occluders = Occluders(meshes, frame, middle)

    /** How many triangles were asked whether they hide a point: the work a view costs. */
    val tests: Long get() = occluders.tests

    fun project(): Projected {
        val lines = meshes.flatMap { mesh ->
            val facesOf = mesh.faces.flatMap { face -> face.face.edges.map { it to face.face } }.groupBy({ it.first }, { it.second })
            val edges = mesh.edges.flatMap { line -> edgeLines(line.edge, line.points, facesOf[line.edge].orEmpty()) }
            edges + mesh.faces.filter { it.face.surface !is Plane }.flatMap { outline(it.positions, it.triangles) }
        }
        val cuts = meshes.flatMap { mesh ->
            val lines = mesh.edges.associate { it.edge to it.points }
            mesh.faces.map { it.face }.filter { it in cutFaces }.map { face ->
                face.loops.map { loop ->
                    loop.coedges.flatMap { coedge ->
                        val points = lines.getValue(coedge.edge)
                        (if (coedge.forward) points else points.asReversed()).dropLast(1)
                    }.map { frame.seen(it, middle) }
                }
            }
        }
        return Projected(lines, cuts)
    }

    /**
     * The lines [edge] makes through [points], between [faces]: none for a seam, where a closed face meets itself; drawn
     * thin where two faces meet smoothly and never hidden then; as its arc where it is a circle seen square.
     */
    private fun edgeLines(edge: Edge, points: List<Vec3>, faces: List<Face>): List<ViewLine> {
        if (faces.size < 2 && faces.none { it in cutFaces }) return emptyList()
        val smooth = faces.size == 2 && faces.none { it in cutFaces } && smoothBetween(edge, faces[0], faces[1])
        val circle = (edge.curve as? Circle)?.takeIf { abs(abs(it.frame.z dot frame.toward) - 1.0) <= SQUARE }
        return runs(points).filter { !(smooth && it.second == LineKind.HIDDEN) }.map { (run, kind) ->
            val seen = run.map { frame.seen(it, middle) }
            val shown = if (smooth && kind == LineKind.VISIBLE) LineKind.SMOOTH else kind
            ViewLine(seen, shown, circle?.let { arcOf(it, seen, edge.isClosed && run.size == points.size) })
        }
    }

    /** The arc [circle] makes through [seen], its points in the view, counterclockwise in the view. */
    private fun arcOf(circle: Circle, seen: List<Vec2>, whole: Boolean): SeenArc {
        val centre = frame.seen(circle.frame.origin, middle)
        fun angle(at: Vec2) = (at - centre).let { atan2(it.y, it.x) }
        val start = angle(seen.first())
        val turned = seen.zipWithNext { a, b -> wrappedTurn(angle(b) - angle(a)) }.sum()
        val sweep = if (whole) TURN * sign(turned) else turned
        return if (sweep >=
            0
        ) {
            SeenArc(centre, circle.radius, start, start + sweep)
        } else {
            SeenArc(centre, circle.radius, start + sweep, start)
        }
    }

    private fun smoothBetween(edge: Edge, a: Face, b: Face): Boolean {
        val at = edge.midpoint
        return (a.normalAt(at) dot b.normalAt(at)) >= 1.0 - SMOOTH
    }

    /** The outline of a curved face's mesh: the sides between two of its triangles of which one faces the reader and one does not. */
    private fun outline(positions: List<Vec3>, triangles: IntArray): List<ViewLine> {
        val facing = BooleanArray(triangles.size / CORNERS) { triangle ->
            val (a, b, c) = (0 until CORNERS).map { positions[triangles[triangle * CORNERS + it]] }
            (((b - a) cross (c - a)) dot frame.toward) > 0.0
        }
        val sides = HashMap<Long, Int>()
        val turning = ArrayList<Pair<Int, Int>>()
        for (triangle in 0 until triangles.size / CORNERS) {
            for (corner in 0 until CORNERS) {
                val from = triangles[triangle * CORNERS + corner]
                val to = triangles[triangle * CORNERS + (corner + 1) % CORNERS]
                val key = min(from, to).toLong() shl INDEX_BITS or max(from, to).toLong()
                val other = sides.remove(key)
                if (other == null) {
                    sides[key] = triangle
                } else if (facing[other] != facing[triangle]) {
                    turning += from to to
                }
            }
        }
        return chained(turning).flatMap { chain -> runs(chain.map(positions::get)) }
            .filter { it.second == LineKind.VISIBLE || hidden }
            .map { (run, kind) -> ViewLine(run.map { frame.seen(it, middle) }, kind) }
    }

    /** [sides] joined end to end into as few lines as they make. */
    private fun chained(sides: List<Pair<Int, Int>>): List<List<Int>> {
        val at = HashMap<Int, MutableList<Int>>()
        sides.forEachIndexed { index, (a, b) ->
            at.getOrPut(a) { ArrayList() } += index
            at.getOrPut(b) { ArrayList() } += index
        }
        val used = BooleanArray(sides.size)
        fun extend(chain: MutableList<Int>) {
            while (true) {
                val end = chain.last()
                val next = at[end].orEmpty().firstOrNull { !used[it] } ?: return
                used[next] = true
                chain += sides[next].let { if (it.first == end) it.second else it.first }
            }
        }
        return sides.indices.mapNotNull { start ->
            if (used[start]) return@mapNotNull null
            used[start] = true
            val (a, b) = sides[start]
            val forward = mutableListOf(a, b).also(::extend)
            val backward = mutableListOf(b, a).also(::extend)
            backward.asReversed() + forward.drop(2)
        }
    }

    /** [points] split into runs that are seen and runs that are hidden, each with its kind; hidden ones dropped where not drawn. */
    private fun runs(points: List<Vec3>): List<Pair<List<Vec3>, LineKind>> {
        val pieces = ArrayList<Pair<MutableList<Vec3>, Boolean>>()
        fun add(point: Vec3, seen: Boolean) {
            val last = pieces.lastOrNull()
            when {
                last == null -> pieces += mutableListOf(point) to seen
                last.second == seen -> last.first += point
                else -> {
                    if (last.first.last() != point) last.first += point
                    pieces += mutableListOf(point) to seen
                }
            }
        }
        points.zipWithNext().forEach { (a, b) ->
            val length = frame.seen(a, middle).distanceTo(frame.seen(b, middle))
            val count = max(1, ceil(length / step).toInt())
            var before = point(a, b, HALF / count).let(::isSeen)
            if (pieces.lastOrNull()?.second != before) add(a, before)
            for (piece in 1 until count) {
                val now = isSeen(point(a, b, (piece + HALF) / count))
                if (now != before) add(point(a, b, narrowed((piece - HALF) / count, (piece + HALF) / count, a, b, before)), now)
                before = now
            }
            add(b, before)
        }
        return pieces.filter { it.first.size >= 2 }.filter { it.second || hidden }
            .map { (run, seen) -> run.toList() to if (seen) LineKind.VISIBLE else LineKind.HIDDEN }
    }

    /** Where between fractions [from] and [to] of the way from [a] to [b] being seen stops being [seen], halving [NARROWING] times. */
    private fun narrowed(from: Double, to: Double, a: Vec3, b: Vec3, seen: Boolean): Double {
        var (low, high) = from to to
        repeat(NARROWING) {
            val middle = (low + high) * HALF
            if (isSeen(point(a, b, middle)) == seen) low = middle else high = middle
        }
        return (low + high) * HALF
    }

    private fun point(a: Vec3, b: Vec3, fraction: Double): Vec3 = a + (b - a) * fraction

    private fun isSeen(point: Vec3): Boolean = !occluders.hides(frame.seen(point, middle), frame.depth(point), chord * DEPTH_MARGIN)

    private companion object {
        const val CORNERS = 3
        const val HALF = 0.5
        const val INDEX_BITS = 32
        const val NARROWING = 12
        const val DEPTH_MARGIN = 4.0
        const val TURN = 2 * PI

        /** How near a circle's axis is to the line of sight, as 1 - |cos|, for it to be drawn as its arc. */
        const val SQUARE = 1e-9

        /** How near two faces' normals are, as 1 - cos, for the edge between them to be smooth. */
        const val SMOOTH = 1e-6

        fun wrappedTurn(angle: Double): Double = angle - TURN * floor((angle + TURN / 2) / TURN)
    }
}

/**
 * The triangles of [meshes] as the view sees them, in a grid of cells over the view, so a point asks only those over
 * it whether they hide it.
 */
private class Occluders(meshes: List<BodyMesh>, frame: ViewFrame, middle: Vec3) {
    private val corners: DoubleArray
    private val count: Int
    private val minX: Double
    private val minY: Double
    private val cell: Double
    private val columns: Int
    private val rows: Int
    private val cells: Array<IntArray>

    var tests = 0L
        private set

    init {
        val flat = ArrayList<Double>()
        meshes.forEach { mesh ->
            mesh.faces.forEach { face ->
                val seen = face.positions.map { frame.seen(it, middle) to frame.depth(it) }
                for (index in face.triangles.indices) {
                    val (at, depth) = seen[face.triangles[index]]
                    flat += at.x
                    flat += at.y
                    flat += depth
                }
            }
        }
        corners = flat.toDoubleArray()
        count = corners.size / TRIANGLE
        val xs = (0 until count * CORNERS).map { corners[it * AXES] }
        val ys = (0 until count * CORNERS).map { corners[it * AXES + 1] }
        minX = xs.minOrNull() ?: 0.0
        minY = ys.minOrNull() ?: 0.0
        val width = (xs.maxOrNull() ?: 0.0) - minX
        val height = (ys.maxOrNull() ?: 0.0) - minY
        val side = max(1, sqrt(count.toDouble()).toInt())
        cell = max(max(width, height) / side, MIN_CELL)
        columns = floor(width / cell).toInt() + 1
        rows = floor(height / cell).toInt() + 1
        val lists = Array(columns * rows) { ArrayList<Int>() }
        for (triangle in 0 until count) {
            val (x0, x1) = span(triangle, 0)
            val (y0, y1) = span(triangle, 1)
            for (column in columnOf(x0)..columnOf(x1)) for (row in rowOf(y0)..rowOf(y1)) lists[row * columns + column] += triangle
        }
        cells = Array(lists.size) { lists[it].toIntArray() }
    }

    private fun span(triangle: Int, axis: Int): Pair<Double, Double> {
        val values = (0 until CORNERS).map { corners[triangle * TRIANGLE + it * AXES + axis] }
        return values.min() to values.max()
    }

    private fun columnOf(x: Double) = floor((x - minX) / cell).toInt().coerceIn(0, columns - 1)

    private fun rowOf(y: Double) = floor((y - minY) / cell).toInt().coerceIn(0, rows - 1)

    /** Whether a triangle covers [at] more than [margin] nearer the reader than [depth]. */
    fun hides(at: Vec2, depth: Double, margin: Double): Boolean {
        if (count == 0) return false
        val list = cells[rowOf(at.y) * columns + columnOf(at.x)]
        return list.any { triangle ->
            tests++
            val base = triangle * TRIANGLE
            val (ax, ay, ad) = Triple(corners[base], corners[base + 1], corners[base + 2])
            val (bx, by, bd) = Triple(corners[base + AXES], corners[base + AXES + 1], corners[base + AXES + 2])
            val (cx, cy, cd) = Triple(corners[base + 2 * AXES], corners[base + 2 * AXES + 1], corners[base + 2 * AXES + 2])
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (abs(area) <= EDGE_ON) return@any false
            val u = ((bx - at.x) * (cy - at.y) - (cx - at.x) * (by - at.y)) / area
            val v = ((cx - at.x) * (ay - at.y) - (ax - at.x) * (cy - at.y)) / area
            val w = 1.0 - u - v
            u > INSIDE && v > INSIDE && w > INSIDE && u * ad + v * bd + w * cd > depth + margin
        }
    }

    private companion object {
        const val AXES = 3
        const val CORNERS = 3
        const val TRIANGLE = AXES * CORNERS
        const val MIN_CELL = 1e-6

        /** A triangle whose area in the view is this many square millimetres or less is seen edge on and hides nothing. */
        const val EDGE_ON = 1e-12

        /** How far inside a triangle a point must be, as a share of each corner's weight, for the triangle to cover it. */
        const val INSIDE = 1e-9
    }
}
