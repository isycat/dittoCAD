package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** A point of a surface's spread, the [i]-th along u and the [j]-th along v: asked with no number boxed. */
internal fun interface SpreadPoint {
    fun at(i: Int, j: Int): Vec3
}

internal fun interface SeedPoint {
    fun at(i: Int, j: Int, offset: Double): Vec3
}

/** How much nearer than the [i]-th point along u and the [j]-th along v of a spread a point of the surface beside it may come: asked with no number boxed. */
internal fun interface SpreadReach {
    fun at(i: Int, j: Int): Double
}

/**
 * How many points of spreads the searches for a nearest have read since the kernel was loaded ([read]), how many points'
 * parts beside them they have weighed ([weighed]) and of those how many they measured triangle by triangle
 * ([measured]): what a test counts that work by.
 */
internal object SpreadWork {
    var read: Long = 0L
    var weighed: Long = 0L
    var measured: Long = 0L
}

/** The places in [Basis.samples] from one end of [piece] to the other, both counted. */
internal fun Basis.endsAsRange(piece: Int): IntRange = lowEnd(piece)..highEnd(piece)

/** The place in [Basis.samples] of the end of [piece] at its low parameter. */
internal fun Basis.lowEnd(piece: Int): Int = piece * perPiece

/** The place in [Basis.samples] of the end of [piece] at its high parameter. */
internal fun Basis.highEnd(piece: Int): Int = (piece + 1) * perPiece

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
internal class SpreadFans(
    private val basisU: Basis,
    private val basisV: Basis,
    private val lay: (i: Int, j: Int, rows: IntRange, columns: IntRange) -> DoubleArray,
) {
    // Laid out by whichever thread asks first: two that ask at once lay out the same numbers.
    private val known = arrayOfNulls<PieceFans>(basisU.pieces.size * basisV.pieces.size)

    /**
     * The parts beside the points of piece [at], `[a * pieces along v + b]`, each laid out by [lay] when first asked,
     * given the rows and the columns of the piece.
     */
    fun of(at: Int): PieceFans = known[at] ?: run {
        val (rows, columns) = basisU.endsAsRange(at / basisV.pieces.size) to basisV.endsAsRange(at % basisV.pieces.size)
        val wide = columns.last - columns.first + 1
        val numbers = DoubleArray((rows.last - rows.first + 1) * wide * FAN_STRIDE)
        for (i in rows) {
            for (j in columns) {
                lay(i, j, rows, columns).copyInto(
                    numbers,
                    ((i - rows.first) * wide + j - columns.first) * FAN_STRIDE,
                )
            }
        }
        val count = rows.last - rows.first + 1
        val reaches = DoubleArray(count) { row -> (0 until wide).maxOf { numbers[(row * wide + it) * FAN_STRIDE + REACH_AT] } }
        PieceFans(numbers, rows.first, columns.first, wide, reaches, columnBoxes(numbers, count, wide)).also { known[at] = it }
    }
}

/**
 * The box of the points of each of the [wide] columns of a piece's fans laid out in [numbers], [count] rows of them, with
 * the most any part beside a point of it reaches from that point: least corner, most corner and reach, column by column.
 */
private fun columnBoxes(numbers: DoubleArray, count: Int, wide: Int): DoubleArray = DoubleArray(wide * COLUMN).also { boxes ->
    for (column in 0 until wide) {
        val c = column * COLUMN
        for (axis in 0 until AXES) {
            boxes[c + axis] = Double.POSITIVE_INFINITY
            boxes[c + AXES + axis] = Double.NEGATIVE_INFINITY
        }
        for (row in 0 until count) {
            val k = (row * wide + column) * FAN_STRIDE
            for (axis in 0 until AXES) {
                boxes[c + axis] = minOf(boxes[c + axis], numbers[k + AT + axis])
                boxes[c + AXES + axis] = maxOf(boxes[c + AXES + axis], numbers[k + AT + axis])
            }
            boxes[c + COLUMN_REACH] = maxOf(boxes[c + COLUMN_REACH], numbers[k + REACH_AT])
        }
    }
}

/** The most columns of a piece whose nearness one number holds a bit each of. */
private const val MASKED = Long.SIZE_BITS - 1

/**
 * The parts beside the points of a piece of a surface's spread, laid out in [numbers] row by row from [firstRow] and
 * [firstColumn], [wide] to a row, with the most any part of each row reaches from its point ([reaches]) and each
 * column's box and reach ([columns]).
 */
internal class PieceFans(
    private val numbers: DoubleArray,
    private val firstRow: Int,
    private val firstColumn: Int,
    private val wide: Int,
    private val reaches: DoubleArray,
    private val columns: DoubleArray,
) {
    /** How far from its point of the spread any part beside a point of the [i]-th row reaches, at the most: no further than [Beside] allows. */
    fun reachOfRow(i: Int): Double = reaches[i - firstRow]

    /**
     * The columns of the piece a part beside one of whose points may come nearer [p] than [enough], a bit each from the
     * first: each other column's box lies further off than that and the most its parts reach. A thread's piece is a
     * strip long along its turns, whose rows' boxes are as long, while each column's is short.
     */
    fun columnsNear(p: Vec3, enough: Double): Long {
        if (wide > MASKED) return -1L
        var near = 0L
        for (column in 0 until wide) {
            val c = column * COLUMN
            val x = maxOf(columns[c] - p.x, 0.0, p.x - columns[c + AXES])
            val y = maxOf(columns[c + 1] - p.y, 0.0, p.y - columns[c + AXES + 1])
            val z = maxOf(columns[c + 2] - p.z, 0.0, p.z - columns[c + AXES + 2])
            val reach = enough + columns[c + COLUMN_REACH]
            if (reach > 0.0 && x * x + y * y + z * z < reach * reach) near = near or (1L shl column)
        }
        return near
    }

    /** Whether the [j]-th column along v is among those [near] holds ([columnsNear]). */
    fun holds(near: Long, j: Int): Boolean = near and (1L shl (j - firstColumn)) != 0L

    /**
     * The least distance from [p] of a point of the surface beside the [i]-th point along u and the [j]-th along v,
     * or a distance no greater than that and no less than [enough]: where [p] lies so far off the tangent plane, or so
     * far along it, that no triangle can come that near, they are not each asked. The point of the spread is read from
     * the fan's own numbers: most points asked lie that far, and are not read from the spread.
     */
    fun least(i: Int, j: Int, p: Vec3, enough: Double): Double {
        val k = ((i - firstRow) * wide + j - firstColumn) * FAN_STRIDE
        SpreadWork.weighed++
        if (numbers[k + HAD] == 0.0) throw NoSuchElementException("no point of the spread beside")
        val nx = numbers[k + NORMAL]
        // Every triangle, thickened, lies within its reach of the point of the spread: one far point is told by that alone.
        val dx = numbers[k + AT] - p.x
        val dy = numbers[k + AT + 1] - p.y
        val dz = numbers[k + AT + 2] - p.z
        val d2 = dx * dx + dy * dy + dz * dz
        val reach = numbers[k + REACH_AT]
        val bound = enough + reach
        val far = if (!nx.isNaN() && bound >= 0.0 && d2 >= bound * bound) enough else sqrt(d2) - reach
        if (nx.isNaN() || far >= enough) return far
        // Asked of tens of millions of points by a collision search: worked out in numbers alone.
        val ny = numbers[k + NORMAL + 1]
        val nz = numbers[k + NORMAL + 2]
        val x = p.x - numbers[k + AT]
        val y = p.y - numbers[k + AT + 1]
        val z = p.z - numbers[k + AT + 2]
        val off = maxOf(abs(x * nx + y * ny + z * nz) - numbers[k + SAG], 0.0)
        return if (off >= enough) off else leastInPlane(k, p, off, enough)
    }

    private fun leastInPlane(k: Int, p: Vec3, off: Double, enough: Double): Double {
        val nx = numbers[k + NORMAL]
        val ny = numbers[k + NORMAL + 1]
        val nz = numbers[k + NORMAL + 2]
        val x = p.x - numbers[k + AT]
        val y = p.y - numbers[k + AT + 1]
        val z = p.z - numbers[k + AT + 2]
        val fx = numbers[k + FIRST]
        val fy = numbers[k + FIRST + 1]
        val fz = numbers[k + FIRST + 2]
        // In the plane: along the first way, and along the second, the normal across the first.
        val px = x * fx + y * fy + z * fz
        val py = x * (ny * fz - nz * fy) + y * (nz * fx - nx * fz) + z * (nx * fy - ny * fx)
        // Every triangle lies within the furthest neighbour's distance of the point of the spread, in the plane.
        val circle = length(maxOf(sqrt(px * px + py * py) - numbers[k + FURTHEST], 0.0), off)
        if (circle >= enough) return circle
        // Every triangle lies within the box of the point and its neighbours, in the plane: past it by more than the
        // rounding of the triangles' own distances, none comes as near as enough, and they are not each asked.
        val outX = maxOf(numbers[k + LEAST_X] - px, 0.0, px - numbers[k + MOST_X])
        val outY = maxOf(numbers[k + LEAST_Y] - py, 0.0, py - numbers[k + MOST_Y])
        val boxed = sqrt(outX * outX + outY * outY + off * off)
        return if (boxed > enough + (enough + abs(px) + abs(py) + numbers[k + FURTHEST]) * ROUNDED) boxed else measured(k, px, py, off)
    }

    /** How far (px, py), [off] the plane, lies from the triangles of the point whose numbers start at [k], measured triangle by triangle. */
    private fun measured(k: Int, px: Double, py: Double, off: Double): Double {
        SpreadWork.measured++
        return sqrt(squareInFan(k, px, py) + off * off)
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
private const val FAN_STRIDE = 27

// Where each of a point's numbers stands among its own: its unit normal, the first unit way in its tangent plane (the
// second is the normal across the first), the point itself laid in that plane (nothing, nothing), its neighbours laid
// in it in turn round it, the most a neighbour lies off the plane, the furthest a neighbour lies along it, and which
// neighbours it has, a bit each; how far from the point any of it lies; the point itself; and the least and most of
// the point and its neighbours along the first way in the plane, then along the second.
private const val NORMAL = 0
private const val FIRST = 3
private const val ORIGIN = 6
private const val AROUND_AT = 8
private const val SAG = 16
private const val FURTHEST = 17
private const val HAD = 18
private const val REACH_AT = 19
private const val AT = 20
private const val LEAST_X = 23
private const val MOST_X = 24
private const val LEAST_Y = 25
private const val MOST_Y = 26

/** How far, as a share of the sizes worked with, the distance from a fan's triangles may be rounded: far more than it is. */
private const val ROUNDED = 1e-12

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
            into[LEAST_X] = minOf(into[LEAST_X], inX)
            into[MOST_X] = maxOf(into[MOST_X], inX)
            into[LEAST_Y] = minOf(into[LEAST_Y], inY)
            into[MOST_Y] = maxOf(into[MOST_Y], inY)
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
    into[AT] = at.x
    into[AT + 1] = at.y
    into[AT + 2] = at.z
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
    val ax = plane[a]
    val ay = plane[a + 1]
    val bx = plane[b]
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
    val ax = plane[a]
    val ay = plane[a + 1]
    val wx = plane[b] - ax
    val wy = plane[b + 1] - ay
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
    private val pointAt: SeedPoint,
    private val reachAt: SpreadReach,
) {
    // Each piece holds only its last offset, published together with the boxes it gives.
    private val known = arrayOfNulls<Laid>(basisU.pieces.size * basisV.pieces.size)

    /** A piece's boxes, once laid out, held where every thread that finds them sees them whole. */
    private class Laid(val offset: Double, val boxes: DoubleArray)

    /**
     * How far off [p] a point of the surface beside a point of piece [at] may come, at the least: the box of all its
     * rows' gap less the most any of them may be neared by, no more than [besideGap] gives any of its rows.
     */
    fun besidePieceGap(at: Int, p: Vec3): Double = boxesOf(at).let { gapOf(it, PIECE, p) - it[PIECE + REACH] }

    /**
     * How far off [p] a point of the surface beside a point of the [i]-th row of piece [at] may come, at the least: the
     * row's box's gap less the most it may be neared by, or less [reach] where that is less.
     */
    fun besideGap(at: Int, i: Int, p: Vec3, reach: Double): Double = boxesOf(at).let { boxes ->
        rowAt(boxes, i).let { gapOf(boxes, it, p) - minOf(boxes[it + REACH], reach) }
    }

    /**
     * The first of the points of piece [at] a search starts from ([Basis.samplesOf] each way) that none is nearer [p]
     * than, with how far it is; where every one lies further than [ceiling], one no nearer than that ([scan]).
     */
    fun nearest(at: Int, p: Vec3, ceiling: Double, offset: Double = 0.0): Pair<Vec2, Double> {
        val found = spreadSeedScratch.get()
        val least = scan(boxesOf(at, offset), p, ceiling, found)
        return Vec2(basisU.samples[found[0]], basisV.samples[found[1]]) to least
    }

    /** How far [nearest] finds the nearest lies, with no pair or point made: asked of every piece a search weighs, most of which lie further than the ceiling. */
    fun least(at: Int, p: Vec3, ceiling: Double, offset: Double = 0.0): Double = scan(boxesOf(at, offset), p, ceiling, null)

    /**
     * How far the first of the points a search starts from of a piece's [boxes] that none is nearer [p] than lies, its
     * places put [into] the two given; where every one lies further than [ceiling], a distance no nearer than that. A
     * piece whose box lies further than the ceiling is passed over whole, and so is each row or column whose box lies
     * further than the nearest yet or than the ceiling, and each point is read from the piece's own numbers: asked of
     * most pieces near a point, over and over, it was most of a search.
     */
    private fun scan(boxes: DoubleArray, p: Vec3, ceiling: Double, into: IntArray?): Double {
        val fromU = boxes[FIRST_ROW].toInt()
        val fromV = boxes[FIRST_COLUMN].toInt()
        val toU = fromU + boxes[SEED_ROWS].toInt() - 1
        val toV = fromV + boxes[SEED_COLUMNS].toInt() - 1
        val ceilingSq = ceilingSquare(ceiling)
        val near = if (gapSqOf(boxes, PIECE, p) > ceilingSq) 0L else columnsWithin(boxes, fromV, toV, p, ceiling)
        if (near == 0L) {
            storeSeed(into, fromU, fromV)
            return Double.POSITIVE_INFINITY
        }
        var nearestU = fromU
        var nearestV = fromV
        var least = Double.POSITIVE_INFINITY
        var leastSquare = Double.POSITIVE_INFINITY
        val pointsStart = pointsAt(boxes)
        val wideStride = boxes[WIDE_AT].toInt() * AXES
        val readPerRow = if (near == -1L) toV - fromV + 1 else near.countOneBits()
        for (i in fromU..toU) {
            if (gapSqOf(boxes, HEADER + (i - fromU) * ROW, p) > minOf(leastSquare, ceilingSq)) continue
            SpreadWork.read += readPerRow
            var k = pointsStart + (i - fromU) * wideStride
            for (j in fromV..toV) {
                val square = if (near and (1L shl (j - fromV)) == 0L) Double.POSITIVE_INFINITY else pointSquare(boxes, k, p)
                k += AXES
                if (square >= leastSquare) continue
                val distance = sqrt(square)
                if (distance < least) {
                    least = distance
                    leastSquare = square
                    nearestU = i
                    nearestV = j
                }
            }
        }
        storeSeed(into, nearestU, nearestV)
        return least
    }

    private fun storeSeed(into: IntArray?, u: Int, v: Int) {
        if (into != null) {
            into[0] = u
            into[1] = v
        }
    }

    private fun ceilingSquare(ceiling: Double): Double = if (ceiling < 0.0) -1.0 else ceiling * ceiling

    private fun pointSquare(boxes: DoubleArray, k: Int, p: Vec3): Double {
        val dx = boxes[k] - p.x
        val dy = boxes[k + 1] - p.y
        val dz = boxes[k + 2] - p.z
        return dx * dx + dy * dy + dz * dz
    }

    /**
     * The columns from [fromV] to [toV] of a piece's [boxes] whose box lies within [ceiling] of [p], a bit each from the
     * first; every one where there are more than a number holds bits for. A thread's piece is long along its turns, so
     * its rows' boxes are as long, and each column's is short.
     */
    private fun columnsWithin(boxes: DoubleArray, fromV: Int, toV: Int, p: Vec3, ceiling: Double): Long {
        if (toV - fromV >= MASKED || ceiling == Double.POSITIVE_INFINITY) return -1L
        val ceilingSq = if (ceiling < 0.0) -1.0 else ceiling * ceiling
        var near = 0L
        val colBase = HEADER + boxes[ROWS].toInt() * ROW
        for (j in fromV..toV) {
            if (gapSqOf(boxes, colBase + (j - fromV) * ROW, p) <= ceilingSq) near = near or (1L shl (j - fromV))
        }
        return near
    }

    // Where the [i]-th row's numbers start among a piece's, after its header.
    private fun rowAt(boxes: DoubleArray, i: Int): Int = (i - boxes[FIRST_ROW].toInt()) * ROW + HEADER

    // Where the [j]-th column's numbers start among a piece's, after its rows': laid out as a row's are.
    private fun columnAt(boxes: DoubleArray, j: Int): Int = HEADER + (boxes[ROWS].toInt() + j - boxes[FIRST_COLUMN].toInt()) * ROW

    // Where a piece's points start among its numbers, after its rows and columns.
    private fun pointsAt(boxes: DoubleArray): Int = HEADER + (boxes[ROWS].toInt() + boxes[WIDE_AT].toInt()) * ROW

    private fun boxesOf(at: Int, offset: Double = 0.0): DoubleArray = known[at]?.takeIf { it.offset == offset }?.boxes ?: run {
        val (along, across) = basisU.endsAsRange(at / basisV.pieces.size) to basisV.endsAsRange(at % basisV.pieces.size)
        val (count, wide) = (along.last - along.first + 1) to (across.last - across.first + 1)
        DoubleArray(HEADER + (count + wide) * ROW + count * wide * AXES).also { boxes ->
            boxes[FIRST_ROW] = along.first.toDouble()
            boxes[FIRST_COLUMN] = across.first.toDouble()
            boxes[WIDE_AT] = wide.toDouble()
            boxes[ROWS] = count.toDouble()
            boxes[SEED_ROWS] = basisU.samplesOf(at / basisV.pieces.size).let { it.last - it.first + 1 }.toDouble()
            boxes[SEED_COLUMNS] = basisV.samplesOf(at % basisV.pieces.size).let { it.last - it.first + 1 }.toDouble()
            for (axis in 0 until AXES) {
                boxes[PIECE + axis] = Double.POSITIVE_INFINITY
                boxes[PIECE + AXES + axis] = Double.NEGATIVE_INFINITY
            }
            for (i in along) initBox(boxes, rowAt(boxes, i))
            for (j in across) initBox(boxes, columnAt(boxes, j))
            val pointsBase = pointsAt(boxes)
            for (i in along) {
                val k = rowAt(boxes, i)
                val rowOffset = pointsBase + (i - along.first) * wide * AXES
                for (j in across) {
                    val point = pointAt.at(i, j, offset)
                    val m = rowOffset + (j - across.first) * AXES
                    val c = columnAt(boxes, j)
                    storePoint(boxes, m, k, c, point)
                    boxes[k + REACH] = maxOf(boxes[k + REACH], reachAt.at(i, j))
                }
                for (axis in 0 until AXES) {
                    boxes[PIECE + axis] = minOf(boxes[PIECE + axis], boxes[k + axis])
                    boxes[PIECE + AXES + axis] = maxOf(boxes[PIECE + AXES + axis], boxes[k + AXES + axis])
                }
                boxes[PIECE + REACH] = maxOf(boxes[PIECE + REACH], boxes[k + REACH])
            }
        }.also { known[at] = Laid(offset, it) }
    }

    private fun initBox(boxes: DoubleArray, k: Int) {
        boxes[k] = Double.POSITIVE_INFINITY
        boxes[k + 1] = Double.POSITIVE_INFINITY
        boxes[k + 2] = Double.POSITIVE_INFINITY
        boxes[k + AXES] = Double.NEGATIVE_INFINITY
        boxes[k + AXES + 1] = Double.NEGATIVE_INFINITY
        boxes[k + AXES + 2] = Double.NEGATIVE_INFINITY
    }

    private fun storePoint(boxes: DoubleArray, m: Int, k: Int, c: Int, point: Vec3) {
        val x = point.x
        val y = point.y
        val z = point.z
        boxes[m] = x
        boxes[m + 1] = y
        boxes[m + 2] = z
        boxes[k] = minOf(boxes[k], x)
        boxes[k + 1] = minOf(boxes[k + 1], y)
        boxes[k + 2] = minOf(boxes[k + 2], z)
        boxes[k + AXES] = maxOf(boxes[k + AXES], x)
        boxes[k + AXES + 1] = maxOf(boxes[k + AXES + 1], y)
        boxes[k + AXES + 2] = maxOf(boxes[k + AXES + 2], z)
        boxes[c] = minOf(boxes[c], x)
        boxes[c + 1] = minOf(boxes[c + 1], y)
        boxes[c + 2] = minOf(boxes[c + 2], z)
        boxes[c + AXES] = maxOf(boxes[c + AXES], x)
        boxes[c + AXES + 1] = maxOf(boxes[c + AXES + 1], y)
        boxes[c + AXES + 2] = maxOf(boxes[c + AXES + 2], z)
    }

    private companion object {
        // A piece's header: its first row and column, how many columns and how many rows it has, how many of each a search starts from, its box.
        const val FIRST_ROW = 0
        const val FIRST_COLUMN = 1
        const val WIDE_AT = 2
        const val ROWS = 3

        /** Where in a row's numbers the most its points may be neared by stands: after its least and most corners. */
        const val REACH = AXES * 2

        /** How many numbers a row has. */
        const val ROW = REACH + 1

        /** How many of a piece's rows, and of each row's points, a search starts from ([Basis.samplesOf]): the last piece's all. */
        const val SEED_ROWS = 4
        const val SEED_COLUMNS = 5

        /** Where the box of all a piece's rows stands in its header, laid out as a row's numbers are. */
        const val PIECE = 6
        const val HEADER = PIECE + ROW
    }
}

/** Squared distance [p] lies outside the box whose least corner starts at [k] in [boxes], its most corner after. */
private fun gapSqOf(boxes: DoubleArray, k: Int, p: Vec3): Double {
    val x = maxOf(boxes[k] - p.x, 0.0, p.x - boxes[k + AXES])
    val y = maxOf(boxes[k + 1] - p.y, 0.0, p.y - boxes[k + AXES + 1])
    val z = maxOf(boxes[k + 2] - p.z, 0.0, p.z - boxes[k + AXES + 2])
    return x * x + y * y + z * z
}

/** How far [p] lies outside the box whose least corner starts at [k] in [boxes], its most corner after. */
private fun gapOf(boxes: DoubleArray, k: Int, p: Vec3): Double = sqrt(gapSqOf(boxes, k, p))

/** How many numbers a point or a corner has. */
private const val AXES = 3

/** Where a column's reach stands among its numbers, after its least and most corners, and how many numbers it has. */
private const val COLUMN_REACH = AXES * 2
private const val COLUMN = COLUMN_REACH + 1

/**
 * How far a point of each piece of a surface along [basisU] and [basisV] may lie from the nearest of the spread of
 * points, or of the lines, its search starts from ([pieceCover]), each worked out from the spread's points ([pointAt])
 * when first asked and kept: asked of every piece a search for a nearest weighs.
 */
internal class PieceCovers(private val basisU: Basis, private val basisV: Basis, private val pointAt: SpreadPoint) {
    // Worked out by whichever thread asks first: two that ask at once work out the same number.
    private val known = DoubleArray(basisU.pieces.size * basisV.pieces.size) { Double.NaN }

    /** The cover of the [a]-th piece along u and the [b]-th along v. */
    fun of(a: Int, b: Int): Double {
        val at = a * basisV.pieces.size + b
        val kept = known[at]
        if (!kept.isNaN()) return kept
        return pieceCover(basisU.endsAsRange(a), basisV.endsAsRange(b), basisU.degree == 1, basisV.degree == 1, pointAt).also {
            known[at] =
                it
        }
    }
}

/**
 * How far a point of the piece over [rows] and [columns] of a spread of points, at [pointAt], may lie from the nearest
 * of them, or of the lines, its search starts from: a gap of that spread along u and one along v, where half of each
 * would reach the nearest; along a way the piece is straight ([straightU], [straightV]) only the gap between its lines.
 */
internal fun pieceCover(rows: IntRange, columns: IntRange, straightU: Boolean, straightV: Boolean, pointAt: SpreadPoint): Double = when {
    straightV -> maxOf(maxStepU(rows, columns.first, pointAt), maxStepU(rows, columns.last, pointAt))
    straightU -> maxOf(maxStepV(rows.first, columns, pointAt), maxStepV(rows.last, columns, pointAt))
    else -> maxGridCover(rows, columns, pointAt)
}

private fun maxStepU(rows: IntRange, column: Int, pointAt: SpreadPoint): Double {
    var most = 0.0
    var prev = pointAt.at(rows.first, column)
    for (i in rows.first + 1..rows.last) {
        val next = pointAt.at(i, column)
        val gap = prev.distanceTo(next)
        if (gap > most) most = gap
        prev = next
    }
    return most
}

private fun maxStepV(row: Int, columns: IntRange, pointAt: SpreadPoint): Double {
    var most = 0.0
    var prev = pointAt.at(row, columns.first)
    for (j in columns.first + 1..columns.last) {
        val next = pointAt.at(row, j)
        val gap = prev.distanceTo(next)
        if (gap > most) most = gap
        prev = next
    }
    return most
}

private fun maxGridCover(rows: IntRange, columns: IntRange, pointAt: SpreadPoint): Double {
    var mostU = 0.0
    var mostV = 0.0
    val width = columns.last - columns.first + 1
    var prevRow = Array(width) { offset -> pointAt.at(rows.first, columns.first + offset) }
    for (offset in 1 until width) {
        val gap = prevRow[offset - 1].distanceTo(prevRow[offset])
        if (gap > mostV) mostV = gap
    }
    var curRow = Array(width) { prevRow[it] }
    for (i in rows.first + 1..rows.last) {
        var prev = pointAt.at(i, columns.first)
        curRow[0] = prev
        val u0 = prevRow[0].distanceTo(prev)
        if (u0 > mostU) mostU = u0
        for (offset in 1 until width) {
            val next = pointAt.at(i, columns.first + offset)
            curRow[offset] = next
            val uGap = prevRow[offset].distanceTo(next)
            if (uGap > mostU) mostU = uGap
            val vGap = prev.distanceTo(next)
            if (vGap > mostV) mostV = vGap
            prev = next
        }
        val swap = prevRow
        prevRow = curRow
        curRow = swap
    }
    return mostU + mostV
}

private val spreadSeedScratch = perThread { IntArray(2) }
