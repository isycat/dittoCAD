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
 * side of that line where most of [inside] lie, the line then a side of its parameters, with that side: what of a wall
 * run on past a face's edge lies beyond it is cut away. Null where the params lie along no such line.
 */
internal fun BSplineSurface.cutAt(params: List<Vec2>, inside: List<Vec2>, within: Double): Pair<BSplineSurface, Side>? {
    // A line at a knot is cut at the knot itself: cut a rounding off it, the part would end in a piece too short to bend.
    val along = { at: (Vec2) -> Double, span: ClosedFloatingPointRange<Double>, knots: List<Double> ->
        val width = within * (span.endInclusive - span.start)
        params.map(at).let { values -> values.average().takeIf { values.max() - values.min() <= width } }
            ?.let { line -> knots.firstOrNull { kotlin.math.abs(it - line) <= width } ?: line }
            ?.takeIf { it > span.start && it < span.endInclusive }
    }
    val alongV = { v: Double ->
        val (before, after) = partedAlongV(v)
        if (inside.sumOf { sign(v - it.y) } > 0.0) before to Side.END_V else after to Side.START_V
    }
    val alongU = { u: Double ->
        val (before, after) = transposed().partedAlongV(u).let { (a, b) -> a.transposed() to b.transposed() }
        if (inside.sumOf { sign(u - it.x) } > 0.0) before to Side.END_U else after to Side.START_U
    }
    return sideOf(params, within)?.let { this to it }
        ?: along({ it.y }, spanV, knotsV)?.let(alongV)
        ?: along({ it.x }, spanU, knotsU)?.let(alongU)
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
 * This surface with its [side] carried: each point of it at the parameters along the side given in [moves] taken as
 * near as the net allows by the move given with it, the rest of the side as the nearest of them; the first two rows of
 * control points across the side moved alike, the rows past them by less and less across [strip], a width of the
 * parameters across, and past it not at all. A net one piece across is raised in degree first, and the strip is made
 * finer until it holds rows enough to fade over. [finer] knots more along the side, at the middle of each piece, let
 * the side follow a move that bends more along it. Null where the strip cannot be given rows enough.
 */
internal fun BSplineSurface.carriedAt(side: Side, moves: List<Pair<Double, Vec3>>, strip: Double, finer: Int = 0): BSplineSurface? {
    val (laid, back) = laidAt(side)
    val raised = generateSequence(laid) { s ->
        s.takeIf { it.knotsU.distinct().size == 2 && it.degreeU < LEAST_DEGREE }?.raisedAcross()
    }.last()
    val ends = minOf(raised.spanU.start + strip, raised.spanU.endInclusive)
    val rows = generateSequence(raised) { s -> s.refined(listOf(s.widestPieceU(ends)), emptyList()) }.take(MOST_KNOTS + 1)
        .firstOrNull { it.fading(ends).count { share -> share > 0.0 && share < 1.0 } >= FADING_ROWS } ?: return null
    val fine = (0 until finer).fold(rows) { s, _ -> s.refined(emptyList(), s.middlesV()) }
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
    val moved = along.displaced(moves + wrapped, keepJoins = true) { p -> asked.minBy { it.first.distanceTo(p) }.second }
    val alongShifts = along.points.indices.map { moved.points[it] - along.points[it] }
    val kept = if (closes) {
        ((alongShifts.first() + alongShifts.last()) * HALF).let {
            listOf(it) + alongShifts.drop(1).dropLast(1) + it
        }
    } else {
        alongShifts
    }
    val shifts = fine.fading(ends).map { share -> kept.map { it * share } }
    val net = fine.net.zip(inLineAcross(shifts, fine.degreeU, fine.knotsU, fine.net)) { row, by -> row.zip(by) { p, s -> p + s } }
    return back(BSplineSurface(fine.degreeU, fine.degreeV, fine.knotsU, fine.knotsV, net, fine.weights))
}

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
private fun List<Vec3>.keptInLine(degree: Int, knots: List<Double>, points: List<Vec3>, from: Int): List<Vec3> =
    joinsOf(degree, knots, points).filterKeys { it >= from }.entries.fold(this) { shifts, (j, along) ->
        shifts.mapIndexed { k, s -> if (k == j) shifts[j - 1] * (1 - along) + shifts[j + 1] * along else s }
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
private fun BSplineSurface.widestPieceU(ends: Double): Double = knotsU.distinct().zipWithNext()
    .map { (a, b) -> a to minOf(b, ends) }.filter { (a, b) -> b > a }
    .maxBy { (a, b) -> b - a }.let { (a, b) -> (a + b) * HALF }

/** The middle of each piece along v. */
private fun BSplineSurface.middlesV(): List<Double> = knotsV.distinct().zipWithNext().map { (a, b) -> (a + b) * HALF }

/**
 * This surface, one piece along u, one degree higher along u: the same points over the same parameters, a row more,
 * each row between two of the old in their weights' space (The NURBS Book, equation 5.36).
 */
private fun BSplineSurface.raisedAcross(): BSplineSurface {
    val p = degreeU
    val lifted = net.indices.map { i -> net[i].indices.map { j -> (weights?.get(i)?.get(j) ?: 1.0).let { w -> net[i][j] * w to w } } }
    val rows = (0..p + 1).map { i ->
        val share = i.toDouble() / (p + 1)
        lifted.first().indices.map { j ->
            val before = lifted.getOrNull(i - 1)?.get(j)
            val here = lifted.getOrNull(i)?.get(j)
            when {
                before == null -> checkNotNull(here)
                here == null -> before
                else -> before.first * share + here.first * (1 - share) to before.second * share + here.second * (1 - share)
            }
        }
    }
    val (from, to) = spanU.start to spanU.endInclusive
    return BSplineSurface(
        p + 1,
        degreeV,
        List(p + 2) { from } + List(p + 2) { to },
        knotsV,
        rows.map { row -> row.map { (q, w) -> q / w } },
        weights?.let { rows.map { row -> row.map { it.second } } },
    )
}
