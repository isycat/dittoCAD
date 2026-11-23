package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** A point of a surface's spread, the [i]-th along u and the [j]-th along v: asked with no number boxed. */
internal fun interface SpreadPoint {
    fun at(i: Int, j: Int): Vec3
}

/** How much nearer than the [i]-th point along u and the [j]-th along v of a spread a point of the surface beside it may come: asked with no number boxed. */
internal fun interface SpreadReach {
    fun at(i: Int, j: Int): Double
}

/** How many points of spreads the searches for a nearest have read since the kernel was loaded: what a test counts that work by. */
internal object SpreadWork {
    var read: Long = 0L
}

/** The places in [Basis.samples] from one end of [piece] to the other, both counted. */
internal fun Basis.endsAsRange(piece: Int): IntRange = endsOf(piece).let { (low, high) -> low..high }

// Each neighbour's place in turn round a point of the spread.
internal const val ON_ALONG_U = 0
internal const val ON_ALONG_V = 1
internal const val BACK_ALONG_U = 2
internal const val BACK_ALONG_V = 3

/** How many neighbours a point of the spread has round it, at most. */
private const val AROUND = 4

/**
 * The parts of a surface beside each of its spread of points, in each of its pieces along [basisU] and [basisV], each
 * laid out once in numbers ([layFan]) and asked after by points in turn ([PieceFans.least]): the triangles from the
 * point of the spread to each two of its neighbours that follow each other round it (on along u, on along v, back along
 * u, back along v), laid in its tangent plane, each side of which the surface lies off it by at most the most any
 * neighbour does. A cell of the spread is two such triangles, one beside each of two of its opposite corners, so every
 * point of the surface lies beside one of its points. Where the point has no normal, a point's distance less its
 * furthest neighbour's.
 *
 * Each triangle lies within the circle through the furthest neighbour, which is what was weighed before: on a thread's
 * flank the spread steps a little across it and far along it, and every point of the spread within one long step of
 * a point beside the flank was a search to start, modelled and passed over, about sixteen to each point asked. Read
 * again from the neighbours for each point asked, the triangles were then the most of the search.
 */
internal class SpreadFans(private val basisU: Basis, private val basisV: Basis) {
    // Laid out by whichever thread asks first: two that ask at once lay out the same numbers.
    private val known = arrayOfNulls<PieceFans>(basisU.pieces.size * basisV.pieces.size)

    /** The parts beside the points of piece [at], `[a * pieces along v + b]`, each laid out by [lay] when first asked. */
    fun of(at: Int, lay: (Int, Int) -> DoubleArray): PieceFans = known[at] ?: run {
        val (rows, columns) = basisU.endsAsRange(at / basisV.pieces.size) to basisV.endsAsRange(at % basisV.pieces.size)
        val wide = columns.last - columns.first + 1
        val numbers = DoubleArray((rows.last - rows.first + 1) * wide * FAN_STRIDE)
        for (i in rows) for (j in columns) lay(i, j).copyInto(numbers, ((i - rows.first) * wide + j - columns.first) * FAN_STRIDE)
        PieceFans(numbers, rows.first, columns.first, wide).also { known[at] = it }
    }
}

/** The parts beside the points of a piece of a surface's spread, laid out in [numbers] row by row from [firstRow] and [firstColumn], [wide] to a row. */
internal class PieceFans(private val numbers: DoubleArray, private val firstRow: Int, private val firstColumn: Int, private val wide: Int) {
    /**
     * The least distance from [p] of a point of the surface beside the [i]-th point along u and the [j]-th along v, [at],
     * or a distance no greater than that and no less than [enough]: where [p] lies so far off the tangent plane, or so
     * far along it, that no triangle can come that near, they are not each asked.
     */
    fun least(i: Int, j: Int, at: Vec3, p: Vec3, enough: Double): Double {
        val k = ((i - firstRow) * wide + j - firstColumn) * FAN_STRIDE
        if (numbers[k + HAD] == 0.0) throw NoSuchElementException("no point of the spread beside")
        val nx = numbers[k + NORMAL]
        // Every triangle, thickened, lies within its reach of the point of the spread: one far point is told by that alone.
        val far = at.distanceTo(p) - numbers[k + REACH_AT]
        if (nx.isNaN() || far >= enough) return far
        // Asked of tens of millions of points by a clash search: worked out in numbers alone.
        val ny = numbers[k + NORMAL + 1]
        val nz = numbers[k + NORMAL + 2]
        val x = p.x - at.x
        val y = p.y - at.y
        val z = p.z - at.z
        val off = maxOf(abs(x * nx + y * ny + z * nz) - numbers[k + SAG], 0.0)
        val fx = numbers[k + FIRST]
        val fy = numbers[k + FIRST + 1]
        val fz = numbers[k + FIRST + 2]
        // In the plane: along the first way, and along the second, the normal across the first.
        val px = x * fx + y * fy + z * fz
        val py = x * (ny * fz - nz * fy) + y * (nz * fx - nx * fz) + z * (nx * fy - ny * fx)
        // Every triangle lies within the furthest neighbour's distance of the point of the spread, in the plane.
        val circle = length(maxOf(sqrt(px * px + py * py) - numbers[k + FURTHEST], 0.0), off)
        return if (off >= enough || circle >= enough) circle else sqrt(squareInFan(k, px, py) + off * off)
    }

    /**
     * The square of how far (px, py) lies from the triangles of the neighbours of the point whose numbers start at [k], and from the
     * line to each neighbour that has no triangle: nothing within one, else from the nearest of their sides, the lines
     * out to the neighbours and those between.
     */
    private fun squareInFan(k: Int, px: Double, py: Double): Double {
        val had = numbers[k + HAD].toInt()
        var least = Double.POSITIVE_INFINITY
        for (turn in 0 until AROUND) {
            if (had and (1 shl turn) == 0) continue
            val (from, next) = (k + ORIGIN) to (k + AROUND_AT + turn * 2)
            least = minOf(least, squareFromSegment(numbers, from, next, px, py))
            val after = (turn + 1) % AROUND
            if (had and (1 shl after) != 0) {
                val last = k + AROUND_AT + after * 2
                if (within(numbers, next, last, px, py)) return 0.0
                least = minOf(least, squareFromSegment(numbers, next, last, px, py))
            }
        }
        return least
    }
}

/** How many numbers a point of the spread's triangles takes ([SpreadFans]). */
private const val FAN_STRIDE = 20

// Where each of a point's numbers stands among its own: its unit normal, the first unit way in its tangent plane (the
// second is the normal across the first), the point itself laid in that plane (nothing, nothing), its neighbours laid
// in it in turn round it, the most a neighbour lies off the plane, the furthest a neighbour lies along it, and which
// neighbours it has, a bit each; and how far from the point any of it lies.
private const val NORMAL = 0
private const val FIRST = 3
private const val ORIGIN = 6
private const val AROUND_AT = 8
private const val SAG = 16
private const val FURTHEST = 17
private const val HAD = 18
private const val REACH_AT = 19

/**
 * The numbers of the part of a surface beside the point of its spread [at], with the derivatives [du] and [dv] there,
 * its neighbours given to [around]'s taker each with its place in turn ([SpreadFans]).
 */
internal inline fun layFan(at: Vec3, du: Vec3, dv: Vec3, around: ((Int, Vec3) -> Unit) -> Unit): DoubleArray {
    val into = DoubleArray(FAN_STRIDE)
    val normal = (du cross dv).takeIf { it.length > 0.0 }?.normalized()
    val first = normal?.let { inPlaneWay(it, du) }
    var (sag, furthest, had) = Triple(0.0, 0.0, 0)
    around { turn, n ->
        if (normal == null || first == null) {
            furthest = maxOf(furthest, n.distanceTo(at))
        } else {
            val offset = n - at
            val (inX, inY) = (offset dot first) to (offset dot (normal cross first))
            into[AROUND_AT + turn * 2] = inX
            into[AROUND_AT + turn * 2 + 1] = inY
            sag = maxOf(sag, abs(offset dot normal))
            furthest = maxOf(furthest, sqrt(inX * inX + inY * inY))
        }
        had = had or (1 shl turn)
    }
    (normal ?: Vec3(Double.NaN, Double.NaN, Double.NaN)).let {
        into[NORMAL] = it.x
        into[NORMAL + 1] = it.y
        into[NORMAL + 2] = it.z
    }
    first?.let {
        into[FIRST] = it.x
        into[FIRST + 1] = it.y
        into[FIRST + 2] = it.z
    }
    into[SAG] = sag
    into[FURTHEST] = furthest
    into[HAD] = had.toDouble()
    into[REACH_AT] = if (normal == null) furthest else length(furthest, sag)
    return into
}

/** The unit way along [way] as far as it lies in the plane square to the unit [normal]; any in it where none does. */
internal fun inPlaneWay(normal: Vec3, way: Vec3): Vec3 {
    val along = way - normal * (way dot normal)
    val size = along.length
    return if (size > 0.0) along / size else anySquare(normal)
}

/** A unit way square to the unit [axis]. */
private fun anySquare(axis: Vec3): Vec3 {
    val other = if (abs(axis.x) < SQUARE_PICK) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
    return (axis cross other).normalized()
}

private const val SQUARE_PICK = 0.9

/** Whether (px, py) lies within the triangle of the origin and the points at [a] and [b] in [plane]: never within one of no area. */
private fun within(plane: DoubleArray, a: Int, b: Int, px: Double, py: Double): Boolean {
    val (ax, ay, bx) = Triple(plane[a], plane[a + 1], plane[b])
    val by = plane[b + 1]
    val area = ax * by - ay * bx
    // Which side of each edge, the origin to a, a to b and b to the origin, the point lies on, as the triangle turns.
    val sideA = (ax * py - ay * px) * area
    val sideAb = ((bx - ax) * (py - ay) - (by - ay) * (px - ax)) * area
    val sideB = (by * (px - bx) - bx * (py - by)) * area
    return area != 0.0 && sideA >= 0.0 && sideAb >= 0.0 && sideB >= 0.0
}

/** The square of how far (px, py) lies from the segment between the points at [a] and [b] in [plane]. */
private fun squareFromSegment(plane: DoubleArray, a: Int, b: Int, px: Double, py: Double): Double {
    val (ax, ay) = plane[a] to plane[a + 1]
    val (wx, wy) = (plane[b] - ax) to (plane[b + 1] - ay)
    val length = wx * wx + wy * wy
    val share = if (length > 0.0) (((px - ax) * wx + (py - ay) * wy) / length).coerceIn(0.0, 1.0) else 0.0
    val dx = px - (ax + wx * share)
    val dy = py - (ay + wy * share)
    return dx * dx + dy * dy
}

/** The length of the vector (a, b), neither of them far from a millimetre's scale: no overflow for hypot to guard against. */
internal fun length(a: Double, b: Double): Double = sqrt(a * a + b * b)

/**
 * Each row of a surface's spread of points within each of its pieces along [basisU] and [basisV] in a box, with the
 * most any of its points may be neared by a point of the surface beside it ([reachAt]), and the points themselves
 * ([pointAt]): a whole row that lies too far off a point is passed over with one box asked, not each of its points. A
 * thread's piece is a long strip, and a point beside one turn of it lies within the strip's box, so each of its rows
 * was read point by point, three hundred points to each point asked. A piece's boxes are made when it is first asked
 * about.
 */
internal class SpreadRows(
    private val basisU: Basis,
    private val basisV: Basis,
    private val pointAt: SpreadPoint,
    private val reachAt: SpreadReach,
) {
    // Worked out by whichever thread asks first: two that ask at once work out the same numbers.
    private val known = arrayOfNulls<DoubleArray>(basisU.pieces.size * basisV.pieces.size)

    /** How far off [p] a point of the surface beside a point of the [i]-th row of piece [at] may come, at the least: the row's box's gap less the most it may be neared by. */
    fun besideGap(at: Int, i: Int, p: Vec3): Double = boxesOf(at).let { boxes ->
        rowAt(boxes, i).let {
            gapOf(boxes, it, p) -
                boxes[it + REACH]
        }
    }

    /**
     * The first of the spread's points over [alongU] and [alongV] in piece [at] that none is nearer [p] than, with how far
     * it is; where every one lies further than [ceiling], one no nearer than that. Rows whose box lies further than the
     * nearest yet, or than the ceiling, are passed over whole, and each point is read from the piece's own numbers:
     * asked of most pieces near a point, over and over, it was most of a search.
     */
    fun nearest(at: Int, alongU: IntRange, alongV: IntRange, p: Vec3, ceiling: Double): Pair<Vec2, Double> {
        val boxes = boxesOf(at)
        var (nearestU, nearestV) = alongU.first to alongV.first
        var least = Double.POSITIVE_INFINITY
        var leastSquare = Double.POSITIVE_INFINITY
        for (i in alongU) {
            if (gapOf(boxes, rowAt(boxes, i), p) > minOf(least, ceiling)) continue
            SpreadWork.read += alongV.last - alongV.first + 1
            for (j in alongV) {
                // A point whose square distance is more than the nearest's is no nearer: its root is not taken.
                val square = squareDistanceOf(boxes, i, j, p)
                if (square > leastSquare) continue
                val distance = sqrt(square)
                if (distance < least) {
                    least = distance
                    leastSquare = square
                    nearestU = i
                    nearestV = j
                }
            }
        }
        return Vec2(basisU.samples[nearestU], basisV.samples[nearestV]) to least
    }

    // The square of how far [p] lies from the [i]-th point along u and the [j]-th along v: its root is the point's distanceTo, number for number.
    private fun squareDistanceOf(boxes: DoubleArray, i: Int, j: Int, p: Vec3): Double {
        val k = pointsAt(boxes) + ((i - boxes[FIRST_ROW].toInt()) * boxes[WIDE_AT].toInt() + j - boxes[FIRST_COLUMN].toInt()) * AXES
        val dx = boxes[k] - p.x
        val dy = boxes[k + 1] - p.y
        val dz = boxes[k + 2] - p.z
        return dx * dx + dy * dy + dz * dz
    }

    // Where the [i]-th row's numbers start among a piece's, after its header.
    private fun rowAt(boxes: DoubleArray, i: Int): Int = (i - boxes[FIRST_ROW].toInt()) * ROW + HEADER

    // Where a piece's points start among its numbers, after its rows.
    private fun pointsAt(boxes: DoubleArray): Int = HEADER + boxes[ROWS].toInt() * ROW

    private fun boxesOf(at: Int): DoubleArray = known[at] ?: run {
        val (along, across) = basisU.endsAsRange(at / basisV.pieces.size) to basisV.endsAsRange(at % basisV.pieces.size)
        val (count, wide) = (along.last - along.first + 1) to (across.last - across.first + 1)
        DoubleArray(HEADER + count * ROW + count * wide * AXES).also { boxes ->
            boxes[FIRST_ROW] = along.first.toDouble()
            boxes[FIRST_COLUMN] = across.first.toDouble()
            boxes[WIDE_AT] = wide.toDouble()
            boxes[ROWS] = count.toDouble()
            for (i in along) {
                val k = rowAt(boxes, i)
                for (axis in 0 until AXES) {
                    boxes[k + axis] = Double.POSITIVE_INFINITY
                    boxes[k + AXES + axis] = Double.NEGATIVE_INFINITY
                }
                for (j in across) {
                    val point = pointAt.at(i, j)
                    val m = pointsAt(boxes) + ((i - along.first) * wide + j - across.first) * AXES
                    for ((axis, value) in listOf(point.x, point.y, point.z).withIndex()) {
                        boxes[m + axis] = value
                        boxes[k + axis] = minOf(boxes[k + axis], value)
                        boxes[k + AXES + axis] = maxOf(boxes[k + AXES + axis], value)
                    }
                    boxes[k + REACH] = maxOf(boxes[k + REACH], reachAt.at(i, j))
                }
            }
        }.also { known[at] = it }
    }

    private companion object {
        // A piece's header: its first row and column, how many columns and how many rows it has.
        const val FIRST_ROW = 0
        const val FIRST_COLUMN = 1
        const val WIDE_AT = 2
        const val ROWS = 3
        const val HEADER = 4

        /** Where in a row's numbers the most its points may be neared by stands: after its least and most corners. */
        const val REACH = AXES * 2

        /** How many numbers a row has. */
        const val ROW = REACH + 1
    }
}

/** How far [p] lies outside the box whose least corner starts at [k] in [boxes], its most corner after. */
private fun gapOf(boxes: DoubleArray, k: Int, p: Vec3): Double {
    val x = maxOf(boxes[k] - p.x, 0.0, p.x - boxes[k + AXES])
    val y = maxOf(boxes[k + 1] - p.y, 0.0, p.y - boxes[k + AXES + 1])
    val z = maxOf(boxes[k + 2] - p.z, 0.0, p.z - boxes[k + AXES + 2])
    return sqrt(x * x + y * y + z * z)
}

/** How many numbers a point or a corner has. */
private const val AXES = 3

/**
 * How far a point of the piece over [rows] and [columns] of a spread of points, at [pointAt], may lie from the nearest
 * of them, or of the lines, its search starts from: a gap of that spread along u and one along v, where half of each
 * would reach the nearest; along a way the piece is straight ([straightU], [straightV]) only the gap between its lines.
 */
internal fun pieceCover(rows: IntRange, columns: IntRange, straightU: Boolean, straightV: Boolean, pointAt: SpreadPoint): Double {
    val gap = { i: Int, j: Int, nextI: Int, nextJ: Int -> pointAt.at(i, j).distanceTo(pointAt.at(nextI, nextJ)) }
    val alongU = { across: Iterable<Int> -> rows.zipWithNext().maxOf { (i, next) -> across.maxOf { j -> gap(i, j, next, j) } } }
    val alongV = { across: Iterable<Int> -> columns.zipWithNext().maxOf { (j, next) -> across.maxOf { i -> gap(i, j, i, next) } } }
    return when {
        straightV -> alongU(listOf(columns.first, columns.last))
        straightU -> alongV(listOf(rows.first, rows.last))
        else -> alongU(columns) + alongV(rows)
    }
}
