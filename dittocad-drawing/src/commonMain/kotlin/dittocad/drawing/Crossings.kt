package dittocad.drawing

import dittocad.kernel.math.Vec2
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The lines of a view as it sees them, each a polyline, in cells about as wide as their typical piece is long, so where
 * a line crosses the others is found by asking only the pieces near it, however the lines crowd. Where one line crosses
 * another is the only place along it where a face can start or stop hiding it: a face's edge in the view is always one
 * of the lines.
 */
internal class Crossings(private val lines: List<List<Vec2>>) {
    private val pieces: List<Piece> = lines.flatMapIndexed { line, points ->
        straight(points)?.let { (a, b) -> listOf(Piece(line, WHOLE, a, b)) }
            ?: points.zipWithNext().mapIndexed { index, (a, b) -> Piece(line, index, a, b) }
    }
    private val wholes: Map<Int, Piece> = pieces.filter { it.index == WHOLE }.associateBy { it.line }
    private val cell = pieces.map { it.a.distanceTo(it.b) }.sorted().let { if (it.isEmpty()) MIN_CELL else max(it[it.size / 2], MIN_CELL) }
    private val cells: Map<Long, IntArray> = LinkedHashMap<Long, MutableList<Int>>().apply {
        pieces.forEachIndexed { index, piece -> cellsOf(piece).forEach { getOrPut(it) { ArrayList() } += index } }
    }.mapValues { it.value.toIntArray() }

    /** How many pairs of pieces were asked whether they cross: the work finding where lines cross costs. */
    var asked = 0L
        private set

    /**
     * Where line [line] crosses the others, and itself, as positions along it: a whole number at each of its points, from
     * 0 at its first, and a fraction between; its ends always among them, in order, each once.
     */
    fun along(line: Int): List<Double> {
        val points = lines[line]
        val found = wholes[line]?.let { whole ->
            // Each crossing of the straight piece the line lies on is met wherever along the line it folds back over it.
            val met = crossed(whole)
            val way = whole.b - whole.a
            val at = points.map { ((it - whole.a) dot way) / (way dot way) }
            at.zipWithNext().flatMapIndexed { index, (from, to) ->
                if (from == to) emptyList() else met.filter { it in min(from, to)..max(from, to) }.map { index + (it - from) / (to - from) }
            }
        } ?: points.zipWithNext().flatMapIndexed { index, (a, b) ->
            crossed(Piece(line, index, a, b), points.getOrNull(index - 1), points.getOrNull(index + 2)).map { index + it }
        }
        val ends = listOf(0.0, points.lastIndex.toDouble())
        val sorted = (ends + found).sorted()
        val kept = sorted.filterIndexed { at, position -> at == 0 || position - sorted[at - 1] > SAME }
        return if (kept.last() != ends.last()) kept.dropLast(1) + ends.last() else kept
    }

    /**
     * How far along [piece] the pieces of other lines, and of its own line beyond its neighbours, cross it, as fractions.
     * A piece that meets it at an end only to run on along the line, to [before] its start or to [after] its end, runs
     * along it rather than across, and is not a crossing.
     */
    private fun crossed(piece: Piece, before: Vec2? = null, after: Vec2? = null): List<Double> =
        cellsOf(piece).flatMap { (cells[it] ?: NONE).asIterable() }.distinct().mapNotNull { other ->
            val them = pieces[other]
            if (piece.besides(them)) return@mapNotNull null
            asked++
            crossing(piece.a, piece.b, them.a, them.b)?.takeUnless { at ->
                val runsOnBefore = before != null && at * piece.length <= FLAT && them.lies(before, piece.a)
                val runsOnAfter = after != null && (1 - at) * piece.length <= FLAT && them.lies(piece.b, after)
                runsOnBefore || runsOnAfter
            }
        }

    /** The cells [piece] passes through: those of the boxes about its stretches, each no longer than a cell. */
    private fun cellsOf(piece: Piece): List<Long> {
        val stretches = ceil(piece.a.distanceTo(piece.b) / cell).toInt().coerceAtLeast(1)
        val at = { k: Int -> piece.a + (piece.b - piece.a) * (k.toDouble() / stretches) }
        return (0 until stretches).flatMap { k ->
            val (a, b) = at(k) to at(k + 1)
            (index(min(a.y, b.y))..index(max(a.y, b.y))).flatMap { row ->
                (index(min(a.x, b.x))..index(max(a.x, b.x))).map { column -> key(row, column) }
            }
        }.distinct()
    }

    private fun index(at: Double) = floor(at / cell).toInt()

    private fun key(row: Int, column: Int): Long = (row.toLong() shl INDEX_BITS) or (column.toLong() and LOW_BITS)

    /**
     * The ends of the one straight piece [points] lie on, where they all do, as a round edge seen edge-on does, folding
     * back on itself: crossing it is crossing that piece. Null where they do not.
     */
    private fun straight(points: List<Vec2>): Pair<Vec2, Vec2>? {
        val far = points.maxBy { it.distanceTo(points.first()) }
        val way = far - points.first()
        val length = way.length
        if (length == 0.0 || points.any { abs((it - points.first()) cross way) / length > FLAT }) return null
        val along = points.map { (it - points.first()) dot way }
        return points[along.indices.minBy { along[it] }] to points[along.indices.maxBy { along[it] }]
    }

    /** One straight piece of a line, from its point [index] to the next. */
    private class Piece(val line: Int, val index: Int, val a: Vec2, val b: Vec2) {
        val length: Double get() = a.distanceTo(b)

        /** Whether this piece lies along the straight line through [from] and [to]. */
        fun lies(from: Vec2, to: Vec2): Boolean {
            val way = to - from
            val reach = way.length
            return reach > 0.0 && listOf(a, b).all { abs((it - from) cross way) / reach <= FLAT }
        }

        /** Whether [other] is this piece's own line where it cannot cross this piece: beside it, or folded over it. */
        fun besides(other: Piece): Boolean =
            other.line == line && (index == WHOLE || other.index == WHOLE || other.index in index - 1..index + 1)
    }

    private companion object {
        const val MIN_CELL = 1e-6

        /** The piece standing for a whole line that lies on one straight piece. */
        const val WHOLE = -1

        /** How far, in millimetres, a line's points may lie from one straight piece for it to be that piece. */
        const val FLAT = 1e-12
        const val INDEX_BITS = 32
        const val LOW_BITS = 0xFFFFFFFFL
        val NONE = IntArray(0)

        /** Positions along a line nearer than this are one crossing. */
        const val SAME = 1e-9

        /** How far along the piece from [a] to [b] it crosses the piece from [c] to [d], as a fraction; null where it does not. */
        fun crossing(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Double? {
            val (r, s) = (b - a) to (d - c)
            val across = r cross s
            if (across == 0.0) return null
            val t = ((c - a) cross s) / across
            val u = ((c - a) cross r) / across
            return t.takeIf { it in 0.0..1.0 && u in 0.0..1.0 }
        }
    }
}
