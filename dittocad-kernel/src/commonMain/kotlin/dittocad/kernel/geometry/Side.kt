package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sign

/*
 * A B-spline surface carried along one side of its parameters, the rest of it left as it lies: the face beside a face
 * moved, which met it smoothly, made to meet it smoothly where it now lies. Moving the first two rows of control points
 * alike keeps the slope across the side, so the side's normal stays as it was to first order; the rows past them go
 * less and less across a strip, and past it not at all, so the surface bends no more sharply than the strip is wide.
 */

/** One side of a B-spline surface's parameters. */
internal enum class Side {
    START_U,
    END_U,
    START_V,
    END_V,
}

/** The fewest rows of control points within a carried side's strip past the two that go whole: the bend fades over them. */
private const val FADING_ROWS = 4

/** The most knots put across a carried side's strip to give it rows enough to fade over. */
private const val MOST_KNOTS = 16

/** The least degree across a carried side, one piece across: its bend fades with a slope and a curvature that run on. */
private const val LEAST_DEGREE = 3

/**
 * This surface laid so that [side] is the side at the start of u, and a way back: each lay swaps or runs back u and v,
 * and the way back undoes them in turn, the surface then facing as it did.
 */
private fun BSplineSurface.laidAt(side: Side): Pair<BSplineSurface, (BSplineSurface) -> BSplineSurface> = when (side) {
    Side.START_U -> this to { it }
    Side.END_U -> reversedU() to { it.reversedU() }
    Side.START_V -> transposed() to { it.transposed() }
    Side.END_V -> transposed().reversedU() to { it.reversedU().transposed() }
}

/** The side of this surface's parameters that every one of [params] lies near, within [within] of its span; null where none. */
internal fun BSplineSurface.sideOf(params: List<Vec2>, within: Double): Side? = Side.entries.firstOrNull { side ->
    val span = if (side == Side.START_U || side == Side.END_U) spanU else spanV
    params.all { kotlin.math.abs(side.across(it) - onSide(side, it).let(side::across)) <= within * (span.endInclusive - span.start) }
}

/**
 * This surface cut where every one of [params] lies at one u or one v, within [within] of its span, to the part on the
 * side of that line where most of [inside] lie, the line through [through] where they lie along it too, the line then a side of its parameters, with that side: what of a wall
 * run on past a face's edge lies beyond it is cut away. Points of [inside] on the line itself, as the middles of other
 * edges along it, say nothing of the side. Null where the params lie along no such line, or no point of [inside] lies
 * off it.
 */
internal fun BSplineSurface.cutAt(
    params: List<Vec2>,
    inside: List<Vec2>,
    within: Double,
    through: List<Vec2> = emptyList(),
): Pair<BSplineSurface, Side>? {
    // A line at a knot, within a rounding of it, is cut at the knot itself: cut a rounding off it, the part would end in
    // a piece too short to bend. A line further off a knot or an end, as a file's patch run on a little past its face's
    // edge, is cut where it lies: cut at the knot or carried at the end, the side would bend the face along a line beside
    // its edge, and the edge's corners would not go as the faces round them do.
    val along = { at: (Vec2) -> Double, span: ClosedFloatingPointRange<Double>, knots: List<Double> ->
        val width = within * (span.endInclusive - span.start)
        val rounding = (span.endInclusive - span.start) * AT_KNOT_OR_END
        lineThrough(params.map(at), through.map(at), width)
            ?.let { line -> knots.firstOrNull { kotlin.math.abs(it - line) <= rounding } ?: line }
            ?.takeIf { it > span.start + rounding && it < span.endInclusive - rounding }
            ?.let { line -> line to inside.map { line - at(it) }.filter { kotlin.math.abs(it) > width }.sumOf { sign(it) } }
            ?.takeIf { (_, before) -> before != 0.0 }
    }
    val alongV = { (v, before): Pair<Double, Double> ->
        val (first, second) = partedAlongV(v)
        if (before > 0.0) first to Side.END_V else second to Side.START_V
    }
    val alongU = { (u, before): Pair<Double, Double> ->
        val (first, second) = transposed().partedAlongV(u).let { (a, b) -> a.transposed() to b.transposed() }
        if (before > 0.0) first to Side.END_U else second to Side.START_U
    }
    return along({ it.y }, spanV, knotsV)?.let(alongV)
        ?: along({ it.x }, spanU, knotsU)?.let(alongU)
        ?: sideOf(params, within)?.let { this to it }
}

/**
 * The line [values] of one parameter lie along, within [width] of each other: through [ends], where they lie along it
 * too, else through the middle of [values]. Null where they lie further apart.
 */
private fun lineThrough(values: List<Double>, ends: List<Double>, width: Double): Double? =
    (ends.takeIf { it.isNotEmpty() && (values + it).let { all -> all.max() - all.min() <= width } }?.average() ?: values.average())
        .takeIf { values.max() - values.min() <= width }

/** How near a knot or an end of a surface's parameters, as a share of their span, a line lies at it. */
private const val AT_KNOT_OR_END = 1e-9

/** Whether every one of [params] lies at one u or one v of this surface, within [within] of its span that way. */
internal fun BSplineSurface.oneLine(params: List<Vec2>, within: Double): Boolean {
    if (params.isEmpty()) return false
    var minX = params[0].x
    var maxX = minX
    var minY = params[0].y
    var maxY = minY
    for (i in 1 until params.size) {
        val uv = params[i]
        if (uv.x < minX) minX = uv.x
        if (uv.x > maxX) maxX = uv.x
        if (uv.y < minY) minY = uv.y
        if (uv.y > maxY) maxY = uv.y
    }
    return maxX - minX <= within * (spanU.endInclusive - spanU.start) || maxY - minY <= within * (spanV.endInclusive - spanV.start)
}

/**
 * [params], points along an edge, with each taken to one end of the parameters where the surface closes on itself and
 * the edge runs along its seam, within [within] of its span: the end nearer the points of [inside], the side of the seam
 * the face lies on. A point on the seam is found at either end, and an edge read on it may lie half at each.
 */
internal fun BSplineSurface.seamed(params: List<Vec2>, inside: List<Vec2>, within: Double): List<Vec2> {
    val onSeam = { at: (Vec2) -> Double, span: ClosedFloatingPointRange<Double> ->
        val width = within * (span.endInclusive - span.start)
        val ends = listOf(span.start, span.endInclusive)
        ends.takeIf { params.all { uv -> ends.any { kotlin.math.abs(at(uv) - it) <= width } } }
            ?.minByOrNull { end -> inside.sumOf { kotlin.math.abs(at(it) - end) } }
    }
    val u = periodU?.let { onSeam({ it.x }, spanU) }
    val v = periodV?.let { onSeam({ it.y }, spanV) }
    return params.map { Vec2(u ?: it.x, v ?: it.y) }
}

/** Where along [this] side [uv] lies: v along a side at an end of u, u along one at an end of v. */
internal fun Side.along(uv: Vec2): Double = if (this == Side.START_U || this == Side.END_U) uv.y else uv.x

/** Where across [this] side [uv] lies. */
internal fun Side.across(uv: Vec2): Double = if (this == Side.START_U || this == Side.END_U) uv.x else uv.y

/** [uv] taken across onto [side] of this surface's parameters. */
internal fun BSplineSurface.onSide(side: Side, uv: Vec2): Vec2 = when (side) {
    Side.START_U -> Vec2(spanU.start, uv.y)
    Side.END_U -> Vec2(spanU.endInclusive, uv.y)
    Side.START_V -> Vec2(uv.x, spanV.start)
    Side.END_V -> Vec2(uv.x, spanV.endInclusive)
}

/**
 * This surface with its [side] carried ([CarriedSide.carried]), the side and the strip it fades over made ready anew.
 */
internal fun BSplineSurface.carriedAt(
    side: Side,
    moves: List<Pair<Double, Vec3>>,
    strip: Double,
    finer: Int = 0,
    knots: List<Double> = emptyList(),
): BSplineSurface? = CarriedSide(this, side, strip).carried(moves, finer, knots)

/**
 * [surface] made ready to be carried along [side], over [strip], a width of its parameters across: laid with the side
 * at the start of u, raised in degree where it is one piece across or of a low degree along, and the strip made finer
 * until it holds rows enough to fade over. None of it depends on the move, and a face carried at each step of a walk or
 * a drag is made ready once.
 */
internal class CarriedSide(surface: BSplineSurface, side: Side, private val strip: Double) {
    private val laying = surface.laidAt(side)

    /** The surface laid and raised, made finer across until the strip holds rows enough, and each row's share of the move. */
    private val ready: Pair<BSplineSurface, List<Double>>? by lazy {
        val raised = generateSequence(laying.first) { s ->
            s.takeIf { it.degreeU < LEAST_DEGREE && it.clampedU }?.raisedAcross()
        }.last().let { across ->
            // A side one piece of a low degree along, as a ruled face's straight line, cannot bend as a moved face's edge
            // does: raised along it first, its pieces made finer then follow the edge as near as they need.
            generateSequence(across) { s ->
                s.transposed().takeIf { it.degreeU < LEAST_DEGREE && it.clampedU }?.raisedAcross()?.transposed()
            }.last()
        }
        val ends = minOf(raised.spanU.start + strip, raised.spanU.endInclusive)
        generateSequence(raised) { s -> s.refined(listOf(s.widestPieceU(ends)), emptyList()) }.take(MOST_KNOTS + 1)
            .map { it to it.fading(ends) }
            .firstOrNull { (_, shares) -> shares.count { share -> share > 0.0 && share < 1.0 } >= FADING_ROWS }
    }

    /**
     * The surface with its side carried: each point of it at the parameters along the side given in [moves] taken as
     * near as the net allows by the move given with it, the rest of the side as the nearest of them; the first two rows
     * of control points across the side moved alike, the rows past them by less and less across the strip, and past it
     * not at all. [finer] knots more along the side, at the middle of each piece, and [knots] more where they are
     * given, let the side follow a move that bends more along it. Null where the strip cannot be given rows enough.
     */
    fun carried(
        moves: List<Pair<Double, Vec3>>,
        finer: Int = 0,
        knots: List<Double> = emptyList(),
        kinks: List<Double> = emptyList(),
    ): BSplineSurface? {
        val (rows, shares) = ready ?: return null
        // Knots along the side leave the rows across, and so each row's share, as they were. A kink is a knot written
        // as often as the degree, where the side's pieces meet only at a point and may turn.
        val fine = finerAlong(rows, finer, kinks.flatMap { t -> List(rows.degreeV) { t } } + knots)
        val along = BSplineCurve(fine.degreeV, fine.knotsV, fine.net.first(), fine.weights?.first())
        // A side that closes on itself keeps its ends together: a move asked at one end is asked at the other.
        val closes = along.points.first().distanceTo(along.points.last()) <= Tolerance.DEFAULT.linear
        val sideEnds = listOf(along.from to along.to, along.to to along.from)
        val wrapped = if (closes) {
            moves.flatMap { (t, by) -> sideEnds.filter { (end, _) -> t == end }.map { (_, other) -> other to by } }
        } else {
            emptyList()
        }
        // Where no move is asked, as along a wall run on past the face, the side goes as the nearest point asked does.
        val asked = (moves + wrapped).map { (t, by) -> along.point(t) to by }
        val moved = along.displaced(moves + wrapped, keepJoins = true, kinks) { p -> asked.minBy { it.first.distanceTo(p) }.second }
        val alongShifts = along.points.indices.map { moved.points[it] - along.points[it] }
        val kept = if (closes) {
            ((alongShifts.first() + alongShifts.last()) * HALF).let {
                listOf(it) + alongShifts.drop(1).dropLast(1) + it
            }
        } else {
            alongShifts
        }
        val shifts = shares.map { share -> kept.map { it * share } }
        val net = fine.net.zip(inLineAcross(shifts, fine.degreeU, fine.knotsU, fine.net)) { row, by -> row.zip(by) { p, s -> p + s } }
        return laying.second(BSplineSurface(fine.degreeU, fine.degreeV, fine.knotsU, fine.knotsV, net, fine.weights))
    }

    /** The nets made finer along the side lately, each with how many middles and which knots it was made finer by. */
    @kotlin.concurrent.Volatile
    private var finest: List<Pair<Pair<Int, List<Double>>, BSplineSurface>> = emptyList()

    /**
     * [rows] made finer [finer] times at the middles of its pieces along the side, then by [knots] in turn: from the net kept that was
     * made finer by the most of their first knots, as a side made finer where it misses is asked again with knots more,
     * and each knot is put in once. Knots put in in the same order give the same net, whatever net they were put in from.
     */
    private fun finerAlong(rows: BSplineSurface, finer: Int, knots: List<Double>): BSplineSurface {
        val from = finest.filter { (made, _) -> made.first == finer && knots.take(made.second.size) == made.second }
            .maxByOrNull { it.first.second.size }
        val start = from?.second ?: (0 until finer).fold(rows) { s, _ -> s.refined(emptyList(), s.middlesV()) }
        val fine = start.refined(emptyList(), knots.drop(from?.first?.second?.size ?: 0))
        finest = (listOf((finer to knots) to fine) + finest.filter { it.first != finer to knots }).take(KEPT_FINER)
        return fine
    }
}

/** How many nets made finer along a carried side are kept: the steps of one move's search, and the next move's first. */
private const val KEPT_FINER = 4

/**
 * [shifts] of the rows of [net], read down each column, kept in line where a row stands at a join of pieces across
 * ([keptInLine]); the first two rows go alike and stay so.
 */
private fun inLineAcross(shifts: List<List<Vec3>>, degree: Int, knots: List<Double>, net: List<List<Vec3>>): List<List<Vec3>> {
    val columns = shifts.first().indices.map { j -> shifts.map { it[j] }.keptInLine(degree, knots, net.map { it[j] }, from = 2) }
    return shifts.indices.map { i -> columns.map { it[i] } }
}

/**
 * These shifts of a row of control points [points], of [degree] over [knots], each point at a join of pieces given
 * the shift between its neighbours' as far along as it lies ([joinsOf]): no crease is made there. A point at an index
 * before [from] keeps its shift.
 */
private fun List<Vec3>.keptInLine(degree: Int, knots: List<Double>, points: List<Vec3>, from: Int): List<Vec3> {
    val joins = joinsOf(degree, knots, points)
    var out: MutableList<Vec3>? = null
    for ((j, along) in joins) {
        if (j < from) continue
        val list = out ?: toMutableList().also { out = it }
        list[j] = list[j - 1] * (1 - along) + list[j + 1] * along
    }
    return out ?: this
}

/**
 * How much of a carried side's move each row of control points across takes: the first two all of it, those past
 * them less as their place across (their knots' average) nears the last place of a row that bears on nothing past
 * [ends], easing in and out so the bend has no crease, and none from there on: the surface past [ends] stays as it was.
 */
private fun BSplineSurface.fading(ends: Double): List<Double> {
    val places = net.indices.map { i -> (i + 1..i + degreeU).sumOf { knotsU[it] } / degreeU }
    val from = places[1]
    val last = places.filterIndexed { i, _ -> knotsU[i + degreeU + 1] <= ends }.maxOrNull() ?: from
    return places.mapIndexed { i, at ->
        val t = ((at - from) / (last - from)).coerceIn(0.0, 1.0)
        when {
            i < 2 -> 1.0
            t.isNaN() -> 0.0
            else -> 1.0 - t * t * t * (t * (t * EASE_A - EASE_B) + EASE_C)
        }
    }
}

/** The weights of the easing 6t⁵ - 15t⁴ + 10t³, which leaves and comes to rest with no slope and no curvature. */
private const val EASE_A = 6.0
private const val EASE_B = 15.0
private const val EASE_C = 10.0

private const val HALF = 0.5

/** The middle of the widest piece along u, of what of it lies before [ends]. */
private fun BSplineSurface.widestPieceU(ends: Double): Double {
    var bestWidth = -1.0
    var bestMid = 0.0
    var prev = knotsU[0]
    for (i in 1 until knotsU.size) {
        val k = knotsU[i]
        if (k > prev) {
            val end = minOf(k, ends)
            val width = end - prev
            if (width > 0.0 && width > bestWidth) {
                bestWidth = width
                bestMid = (prev + end) * HALF
            }
            prev = k
        }
    }
    return bestMid
}

/** The middle of each piece along v. */
private fun BSplineSurface.middlesV(): List<Double> {
    val mids = mutableListOf<Double>()
    var prev = knotsV[0]
    for (i in 1 until knotsV.size) {
        val k = knotsV[i]
        if (k > prev) {
            mids.add((prev + k) * HALF)
            prev = k
        }
    }
    return mids
}

/** Whether this surface's knots along u are each end's written once more than the degree, as it ends on its net. */
private val BSplineSurface.clampedU: Boolean
    get() = knotsU.size > degreeU && knotsU[0] == knotsU[degreeU] && knotsU[knotsU.size - degreeU - 1] == knotsU.last()

/** This surface one degree higher along u, each column of its net raised as a curve is ([BSplineCurve.raised]). */
private fun BSplineSurface.raisedAcross(): BSplineSurface {
    val columns = net.first().indices.map { j ->
        BSplineCurve(degreeU, knotsU, net.map { it[j] }, weights?.map { it[j] }).raised()
    }
    val first = columns.first()
    return BSplineSurface(
        first.degree,
        degreeV,
        first.knots,
        knotsV,
        first.points.indices.map { i -> columns.map { it.points[i] } },
        weights?.let { first.points.indices.map { i -> columns.map { checkNotNull(it.weights)[i] } } },
    )
}
