package dittocad.exchange.step

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * A cubic B-spline surface over the unit square: its control [net], s by t, on the full clamped knot vectors [sKnots] and
 * [tKnots]; [closed] where its s = 0 and s = 1 edges meet, as a band round a period does.
 */
internal class SplineSurface(val net: List<List<Vec3>>, val sKnots: DoubleArray, val tKnots: DoubleArray, val closed: Boolean) {
    fun point(s: Double, t: Double): Vec3 {
        val (i, bs) = basis(sKnots, net.size, s)
        val (j, bt) = basis(tKnots, net.first().size, t)
        var sum = Vec3.ZERO
        for (a in 0..DEGREE) for (b in 0..DEGREE) sum += net[i - DEGREE + a][j - DEGREE + b] * (bs[a] * bt[b])
        return sum
    }
}

/**
 * A face's surface as a B-spline, and whether its natural normal runs against the surface's own; and each edge that comes
 * [toPoints] the surface closes to, as its way over the unit square.
 */
internal class FaceFit(val surface: SplineSurface, val turned: Boolean, val toPoints: Map<Edge, List<OnSquare>>)

/** Where an edge at its own parameter [at] lies on the unit square, straight on to the next. */
internal class OnSquare(val at: Double, val place: Vec2)

/**
 * [face]'s surface as a cubic B-spline within [tolerance] of it over the whole face. The unit square is mapped onto the
 * face in its surface's parameters: by a Coons map onto its outline, each side of the square along a run of the outline's
 * edges; or, for a band whose two loops each run once round the surface's period, across the band between them. So the
 * B-spline covers the face and little more. The surface over that map is interpolated at the knots of a cubic, and each
 * span whose middle strays further than [tolerance] is halved, until none does: knots gather where the surface is least
 * smooth, as at a corner patch's corners, and stay sparse elsewhere. Any surface with parameters fits this way, whatever
 * defines it. [what] names the face in a failure.
 */
internal fun fitFace(face: Face, tolerance: Double, what: String): FaceFit {
    val domain = domainOf(face, what)
    var knots = Knots.even(START_SPANS) to Knots.even(START_SPANS)
    while (true) {
        val (s, t) = knots
        val fit = Interpolation(domain, s, t)
        val (alongS, alongT) = fit.strays()
        val (splitS, splitT) = s.spans.filter { alongS[it] > tolerance }.toSet() to t.spans.filter { alongT[it] > tolerance }.toSet()
        if (splitS.isEmpty() && splitT.isEmpty()) return FaceFit(fit.surface, domain.turned(fit.surface), domain.toPoints())
        knots = s.split(splitS, what) to t.split(splitT, what)
        if (knots.first.count.toLong() * knots.second.count > MAX_POINTS) {
            throw StepException(
                Message.of("$what could not be written as a B-spline within ") + Message.say("{}", Message.Size.Length(tolerance * 2)) +
                    " by $MAX_POINTS control points",
            )
        }
    }
}

/** The work of writing faces as B-splines, counted the same on every machine. */
internal object SurfaceFitWork {
    /** How many points of surfaces were worked out to fit them. */
    var points: Long = 0L
}

internal class FittedSections(val knots: List<Double>, val net: List<List<Vec3>>) {
    val degree = DEGREE
}

// The same cubic along each column, checked at the path's joins too, where its parametrisation changes.
internal fun fitSections(tolerance: Double, joins: List<Double>, section: (Double) -> List<Vec3>): FittedSections? {
    val cache = mutableMapOf<Double, List<Vec3>>()
    fun at(x: Double) = cache.getOrPut(x) { section(x).also { SurfaceFitWork.points += it.size } }
    var knots = Knots.even(START_SPANS)
    while (true) {
        val sites = knots.sites
        val full = knots.full
        val solve = Collocation(full, sites)
        val rows = sites.map(::at)
        val columns = rows.first().indices.map { j -> solve.solve(rows.map { it[j] }) }
        val split = (knots.checks + joins).mapNotNullTo(mutableSetOf()) { x ->
            val (i, weights) = basis(full, sites.size, x)
            val actual = at(x)
            val off = columns.indices.any { j ->
                val fitted = weights.indices.fold(Vec3.ZERO) { point, k -> point + columns[j][i - DEGREE + k] * weights[k] }
                fitted.distanceTo(actual[j]) > tolerance
            }
            if (off) knots.spanOf(x) else null
        }
        if (split.isEmpty()) return FittedSections(full.toList(), sites.indices.map { i -> columns.map { it[i] } })
        knots = knots.halved(split) ?: return null
    }
}

/** How the unit square maps onto a face in its surface's parameters, and the surface over it. */
private abstract class Domain(val surface: Surface) {
    /** Whether the square's s = 0 and s = 1 edges map to the same place. */
    abstract val closed: Boolean

    /** Where in the surface's parameters the square's ([s], [t]) maps to. */
    abstract fun uv(s: Double, t: Double): Vec2

    /** Each edge that comes to a point the surface closes to, as its way over the square: there its end's place cannot be read back from the point. */
    open fun toPoints(): Map<Edge, List<OnSquare>> = emptyMap()

    private val points = LinkedHashMap<Pair<Double, Double>, Vec3>()

    /** The surface at every pair of [ss] and [ts], s by t: each point found once, however many rounds of knots ask for it. */
    fun grid(ss: List<Double>, ts: List<Double>): List<List<Vec3>> =
        ss.map { s -> ts.map { t -> points.getOrPut(s to t) { surface.point(uv(s, t)).also { SurfaceFitWork.points += 1 } } } }

    /** Whether the B-spline's natural normal, s then t, runs against the surface's own, read at the square's middle. */
    fun turned(fit: SplineSurface): Boolean {
        val along = fit.point(MIDDLE + NUDGE, MIDDLE) - fit.point(MIDDLE - NUDGE, MIDDLE)
        val across = fit.point(MIDDLE, MIDDLE + NUDGE) - fit.point(MIDDLE, MIDDLE - NUDGE)
        return ((along cross across) dot surface.normal(uv(MIDDLE, MIDDLE))) < 0.0
    }
}

private fun domainOf(face: Face, what: String): Domain {
    val period = face.surface.periodU
    val loops = face.loops.map { pieces(it, face.surface, period) }
    val turn = { loop: List<Piece> -> loop.last().samples.last().x - loop.first().samples.first().x }
    val round = loops.map { loop -> period != null && abs(abs(turn(loop)) - period) <= CLOSING * period }
    return when {
        round.all { !it } -> Outline(face.surface, loops.maxBy { loop -> abs(area(loop.flatMap { it.samples })) })
        loops.size == 2 && round.all { it } -> Band(face.surface, checkNotNull(period), loops[0], loops[1])
        else -> throw StepException("$what runs round its surface in a way that is not written as a B-spline yet")
    }
}

/**
 * [loop]'s edges in turn. Where two of them meet at a point the [surface] closes to, as where a fillet runs out to
 * nothing, each comes to it at its own place across the surface: the point is a side of the face there, between the two.
 */
private fun pieces(loop: Loop, surface: Surface, period: Double?): List<Piece> {
    var previous: Vec2? = null
    val edges = loop.coedges.map { coedge -> EdgePiece(coedge, surface, period, previous).also { previous = it.samples.last() } }
    return edges.flatMapIndexed { k, piece ->
        val next = edges[(k + 1) % edges.size]
        if (piece.closes(1.0) && next.closes(0.0)) listOf(piece, PointPiece(piece.samples.last(), next.samples.first())) else listOf(piece)
    }.let(::cornered)
}

/**
 * [run] with a side of no length put in at its sharpest corners until it has the square's four, where it has two or three
 * edges: a corner of the square laid in the middle of an edge instead would pinch the B-spline there, both ways across it
 * running along the edge.
 */
private fun cornered(run: List<Piece>): List<Piece> {
    val edges = run.filterIsInstance<EdgePiece>()
    if (edges.size < 2 || run.size != edges.size || run.size >= SIDES) return run
    val bend = { k: Int -> edges[k].leaving(1.0).distanceTo(edges[(k + 1) % edges.size].leaving(0.0)) }
    val sharpest = edges.indices.sortedBy(bend).take(SIDES - edges.size)
    return edges.flatMapIndexed { k, piece ->
        val end = piece.samples.last()
        if (k in sharpest) listOf(piece, PointPiece(end, end)) else listOf(piece)
    }
}

/**
 * [outline] in runs of edges that run straight on into each other, from a corner on: a file parts a fillet's rail where the
 * faces beside it change, and a corner of the square laid at such a place, or a real corner laid within a side, would
 * pinch the B-spline there. It turns a corner where it turns nearer to square than to straight on.
 */
private fun straightRuns(outline: List<Piece>): List<List<Piece>> {
    val turns = { k: Int ->
        val (one, next) = outline[k] to outline[(k + 1) % outline.size]
        if (one is EdgePiece && next is EdgePiece) {
            val (back, on) = one.leaving(1.0) to next.leaving(0.0)
            -(back dot on) <= (back cross on).length
        } else {
            true
        }
    }
    val corner = outline.indices.firstOrNull(turns) ?: return listOf(outline)
    val from = outline.indices.map { (corner + 1 + it) % outline.size }
    return from.fold(listOf(emptyList<Piece>())) { runs, k ->
        val grown = runs.dropLast(1) + listOf(runs.last() + outline[k])
        if (turns(k)) grown + listOf(emptyList()) else grown
    }.filter { it.isNotEmpty() }
}

/** The square mapped onto a face's [outline], its outer loop, as four sides by a Coons map. */
private class Outline(surface: Surface, private val outline: List<Piece>) : Domain(surface) {
    override val closed = false

    private val sides: List<Side> = run {
        // Edges running straight on into each other are one run, parted only where there are not four runs without.
        val straight = straightRuns(outline).takeIf { it.size >= SIDES }
        var runs = (straight ?: outline.map(::listOf)).map { run -> run.map { Segment(it, 0.0, 1.0) } }
        // Fewer than four edges: the longest halved until there are four runs.
        while (runs.size < SIDES) {
            val longest = runs.indices.maxBy { runs[it].single().length }
            runs = runs.flatMapIndexed { index, run -> if (index == longest) run.single().halves().map(::listOf) else listOf(run) }
        }
        val total = runs.sumOf { run -> run.sumOf { it.length } }
        val cumulative = runs.runningFold(0.0) { sum, run -> sum + run.sumOf { it.length } }
        val cuts = (1 until SIDES).fold(listOf(0)) { chosen, quarter ->
            val from = chosen.last() + 1
            val until = runs.size - (SIDES - quarter) + 1
            chosen + (from until until).minBy { abs(cumulative[it] - total * quarter / SIDES) }
        } + runs.size
        cuts.zipWithNext { a, b -> Side(runs.subList(a, b).flatten(), straight = b == a + 1) }
    }

    // Each side is read once per place along it, not once per point of the grid.
    private val read = List(SIDES) { LinkedHashMap<Double, Vec2>() }

    private fun side(k: Int, x: Double): Vec2 = read[k].getOrPut(x) { sides[k].at(x) }

    private fun bottom(s: Double) = side(BOTTOM, s)

    private fun right(t: Double) = side(RIGHT, t)

    private fun top(s: Double) = side(TOP, 1.0 - s)

    private fun left(t: Double) = side(LEFT, 1.0 - t)

    private val corners = listOf(bottom(0.0), bottom(1.0), top(0.0), top(1.0))

    /** An edge alone on its sides runs along them evenly. One sharing a side is eased into it, so no straight way follows it. */
    override fun toPoints(): Map<Edge, List<OnSquare>> = if (outline.none { it is PointPiece }) {
        emptyMap()
    } else {
        val besidePoint = { k: Int ->
            outline[(k + 1) % outline.size] is PointPiece ||
                outline[(k + outline.lastIndex) % outline.size] is PointPiece
        }
        outline.filterIndexed { k, _ -> besidePoint(k) }.filterIsInstance<EdgePiece>()
            .associate { piece -> piece.edge to way(piece) }.filterValues { it.isNotEmpty() }
    }

    private fun way(piece: EdgePiece): List<OnSquare> {
        val on = sides.withIndex().filter { (_, side) -> side.segments.any { it.piece === piece } }
        if (on.any { (_, side) -> side.segments.size > 1 }) return emptyList()
        return on.flatMap { (k, side) ->
            val segment = side.segments.single()
            listOf(OnSquare(piece.parameter(segment.from), square(k, 0.0)), OnSquare(piece.parameter(segment.to), square(k, 1.0)))
        }.distinctBy { it.at }.sortedBy { it.at }
    }

    /** The place on the square [x] along its side [k], going round it. */
    private fun square(k: Int, x: Double): Vec2 = when (k) {
        BOTTOM -> Vec2(x, 0.0)
        RIGHT -> Vec2(1.0, x)
        TOP -> Vec2(1.0 - x, 1.0)
        else -> Vec2(0.0, 1.0 - x)
    }

    /** The Coons map at ([s], [t]): the boundary ruled across both ways, less the corners' bilinear blend. */
    override fun uv(s: Double, t: Double): Vec2 {
        val (p00, p10, p01, p11) = corners
        val ruled = bottom(s) * (1 - t) + top(s) * t + left(t) * (1 - s) + right(t) * s
        return ruled - (p00 * ((1 - s) * (1 - t)) + p10 * (s * (1 - t)) + p01 * ((1 - s) * t) + p11 * (s * t))
    }
}

/**
 * The square mapped across a band between loops [first] and [second], each running once round the surface's [period]:
 * s goes round with the angle, and t across from the one loop to the other at the same angle.
 */
private class Band(surface: Surface, private val period: Double, first: List<Piece>, second: List<Piece>) : Domain(surface) {
    override val closed = true

    private val start = first.first().samples.first().x
    private val runs = listOf(Run(first), Run(second))

    // Each loop is found once per angle, not once per point of the grid.
    private val across = LinkedHashMap<Double, Pair<Vec2, Vec2>>()

    override fun uv(s: Double, t: Double): Vec2 {
        val u = start + period * s
        val (a, b) = across.getOrPut(s) { runs[0].at(u) to runs[1].at(u) }
        return Vec2(u, a.y * (1 - t) + b.y * t)
    }

    /** A loop round the period, found at any angle by halving along it: its angle runs one way all round. */
    private inner class Run(private val pieces: List<Piece>) {
        private val begin = pieces.first().samples.first().x
        private val turn = pieces.last().samples.last().x - begin

        private fun angle(x: Double): Vec2 {
            val k = x.toInt().coerceIn(0, pieces.size - 1)
            return pieces[k].at(x - k)
        }

        fun at(u: Double): Vec2 {
            val share = ((u - begin) / turn).let { it - kotlin.math.floor(it) }
            val target = begin + turn * share
            var (low, high) = 0.0 to pieces.size.toDouble()
            repeat(HALVINGS) {
                val middle = (low + high) / 2
                if ((angle(middle).x - target) * turn < 0.0) low = middle else high = middle
            }
            return angle((low + high) / 2)
        }
    }
}

/** One run of a face's outline in its surface's parameters, from 0 to 1 along it. */
private sealed interface Piece {
    val samples: List<Vec2>
    val length: Double

    fun at(x: Double): Vec2
}

/** A point its surface closes to, all of it from [from] to [to] across the surface, or a corner, the two alike: a side of the face with no length in space. */
private class PointPiece(private val from: Vec2, private val to: Vec2) : Piece {
    override val samples = listOf(from, to)
    override val length = from.distanceTo(to)

    override fun at(x: Double): Vec2 = from + (to - from) * x
}

/** A coedge in its surface's parameters, sampled, the angles round and across a periodic surface carried on from [after]. */
private class EdgePiece(val coedge: Coedge, val surface: Surface, val period: Double?, after: Vec2?) : Piece {
    val edge = coedge.edge

    /** The edge's own parameter [x] along this piece. */
    fun parameter(x: Double): Double = edge.start + (edge.end - edge.start) * (if (coedge.forward) x else 1.0 - x)

    private fun read(x: Double): Vec2 = polished(surface, edge.curve.point(parameter(x)))

    /** The way this piece sets out from its end [x], 0 or 1, into the piece. */
    fun leaving(x: Double): Vec3 = edge.curve.derivative(parameter(x)).normalized().let { if (coedge.forward == (x < 1.0)) it else -it }

    private val closing = listOf(0.0, 1.0).filter { surface.derivatives(read(it)).second.length <= Tolerance.DEFAULT.linear }

    /** Whether the surface closes to a point at this end, [x] 0 or 1: every place across it is that point. */
    fun closes(x: Double): Boolean = x in closing

    private val ends = closing.associateWith { x -> Vec2(read(x).x, approached(x)) }

    private fun raw(x: Double): Vec2 = ends[x] ?: read(x)

    /** Where across the surface this edge comes to its end [x], which the end's own point does not tell: closed in on by halves until they settle. */
    private fun approached(x: Double): Double = generateSequence(1.0 / PIECE_SAMPLES) { it / 2 }.map { read(abs(x - it)).y }
        .zipWithNext().zipWithNext().first { (before, after) -> abs(after.second - after.first) >= abs(before.second - before.first) }
        .first.second

    /** [uv] on the turn of the surface, round it and across it, that lies nearest [guess]. */
    private fun near(uv: Vec2, guess: Vec2): Vec2 = Vec2(turned(uv.x, guess.x, period), turned(uv.y, guess.y, surface.periodV))

    private fun turned(at: Double, guess: Double, period: Double?): Double =
        if (period == null) at else at + ((guess - at) / period).roundToLong() * period

    override val samples: List<Vec2> = (0..PIECE_SAMPLES).fold(emptyList()) { taken, k ->
        val uv = raw(k.toDouble() / PIECE_SAMPLES)
        taken + near(uv, taken.lastOrNull() ?: after ?: uv)
    }

    override val length: Double = samples.zipWithNext { a, b -> a.distanceTo(b) }.sum()

    override fun at(x: Double): Vec2 {
        val place = x.coerceIn(0.0, 1.0) * PIECE_SAMPLES
        val k = place.toInt().coerceIn(0, PIECE_SAMPLES - 1)
        val guess = samples[k] + (samples[k + 1] - samples[k]) * (place - k)
        return near(raw(x.coerceIn(0.0, 1.0)), guess)
    }
}

/** Part of a piece, from [from] to [to] along it. */
private class Segment(val piece: Piece, val from: Double, val to: Double) {
    val length: Double get() = piece.length * (to - from)

    fun halves() = listOf(Segment(piece, from, (from + to) / 2), Segment(piece, (from + to) / 2, to))

    fun at(x: Double): Vec2 = piece.at(from + (to - from) * x)
}

/**
 * A side of the square: a run of segments, each taking a share of it by its length. Where a run bends from one edge to
 * the next, each edge is entered and left at no speed, so the map stays smooth across the square; a [straight] run is
 * followed evenly.
 */
private class Side(val segments: List<Segment>, private val straight: Boolean) {
    private val total = segments.sumOf { it.length }
    private val ends = segments.runningFold(0.0) { sum, segment -> sum + segment.length / total }

    fun at(x: Double): Vec2 {
        if (segments.size == 1) return segments.single().at(x)
        val k = (1 until ends.size).firstOrNull { x <= ends[it] }?.minus(1) ?: (segments.size - 1)
        val local = ((x - ends[k]) / (ends[k + 1] - ends[k])).coerceIn(0.0, 1.0)
        return segments[k].at(if (straight) local else smoother(local))
    }
}

/** A clamped cubic's distinct knots, from 0 to 1: its spans, the sites it is interpolated at, and the checks between them. */
private class Knots(val values: List<Double>) {
    val spans: IntRange get() = 0 until values.size - 1

    /** Its control points: one more than its spans, and two for the cubic's ends. */
    val count: Int get() = values.size - 1 + DEGREE

    val full: DoubleArray get() = (List(DEGREE) { values.first() } + values + List(DEGREE) { values.last() }).toDoubleArray()

    /** Each knot, and the middles of the end spans: as many sites as control points, so interpolation is square. */
    val sites: List<Double> get() =
        listOf(values[0], (values[0] + values[1]) / 2) + values.subList(1, values.size - 1) +
            listOf((values[values.size - 2] + values.last()) / 2, values.last())

    /** Halfway between each two sites: where an interpolating cubic strays furthest, the end spans' quarters among them. */
    val checks: List<Double> get() = sites.zipWithNext { a, b -> (a + b) / 2 }

    /** The span [x] lies in. */
    fun spanOf(x: Double): Int = values.binarySearch(x).let { (if (it < 0) -it - 1 else it).coerceAtLeast(1) - 1 }

    /** These knots with each span in [marked] halved; [what] names the face if a span would become too small to halve. */
    fun split(marked: Set<Int>, what: String): Knots = halved(marked, SMALLEST_SPAN)
        ?: throw StepException("$what does not settle to a B-spline: its surface is too rough there")

    fun halved(spans: Set<Int>, minimum: Double = 0.0): Knots? = Knots(
        values.flatMapIndexed { k, value ->
            if (k in spans) {
                val next = values[k + 1]
                val width = next - value
                val middle = value + width / 2
                if (width < minimum || middle == value || middle == next) return null
                listOf(value, middle)
            } else {
                listOf(value)
            }
        },
    )

    companion object {
        fun even(spans: Int) = Knots(List(spans + 1) { it.toDouble() / spans })
    }
}

/** A cubic B-spline through the surface over [domain] at the sites of knots [s] and [t]. */
private class Interpolation(private val domain: Domain, private val s: Knots, private val t: Knots) {
    private val sAll = (s.sites + s.checks).sorted()
    private val tAll = (t.sites + t.checks).sorted()

    /** The surface at every site and every middle, both ways: what is interpolated, and what the result is held to. */
    private val exact: List<List<Vec3>> = domain.grid(sAll, tAll)
    private val sIndex = sAll.withIndex().associate { it.value to it.index }
    private val tIndex = tAll.withIndex().associate { it.value to it.index }

    val surface: SplineSurface = run {
        val sSolve = Collocation(s.full, s.sites)
        val tSolve = Collocation(t.full, t.sites)
        val alongS = t.sites.map { tj -> sSolve.solve(s.sites.map { si -> exact[sIndex.getValue(si)][tIndex.getValue(tj)] }) }
        SplineSurface(s.sites.indices.map { i -> tSolve.solve(alongS.map { it[i] }) }, s.full, t.full, domain.closed)
    }

    /** The farthest the B-spline strays in each span along s, at its checks over every t, and in each along t, over every s. */
    fun strays(): Pair<List<Double>, List<Double>> {
        val off = { si: Double, tj: Double -> surface.point(si, tj).distanceTo(exact[sIndex.getValue(si)][tIndex.getValue(tj)]) }
        val alongS = DoubleArray(s.spans.last + 1)
        val alongT = DoubleArray(t.spans.last + 1)
        // Off a site in one direction only, the stray is that direction's; off both, it is the direction straying more there.
        s.checks.forEach { si -> s.spanOf(si).let { k -> alongS[k] = maxOf(alongS[k], t.sites.maxOf { off(si, it) }) } }
        t.checks.forEach { tj -> t.spanOf(tj).let { k -> alongT[k] = maxOf(alongT[k], s.sites.maxOf { off(it, tj) }) } }
        val (lineS, lineT) = alongS.copyOf() to alongT.copyOf()
        for (si in s.checks) {
            for (tj in t.checks) {
                val (ks, kt) = s.spanOf(si) to t.spanOf(tj)
                val stray = off(si, tj)
                if (lineS[ks] >= lineT[kt]) alongS[ks] = maxOf(alongS[ks], stray) else alongT[kt] = maxOf(alongT[kt], stray)
            }
        }
        return alongS.toList() to alongT.toList()
    }
}

/** The span [t] lies in among a clamped cubic's [count] control points, and the four basis functions there. */
internal fun basis(knots: DoubleArray, count: Int, t: Double): Pair<Int, DoubleArray> {
    val span = if (t >= knots[count]) {
        count - 1
    } else {
        var (low, high) = DEGREE to count
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (knots[middle] <= t) low = middle else high = middle
        }
        low
    }
    val values = DoubleArray(DEGREE + 1)
    val left = DoubleArray(DEGREE + 1)
    val right = DoubleArray(DEGREE + 1)
    values[0] = 1.0
    for (j in 1..DEGREE) {
        left[j] = t - knots[span + 1 - j]
        right[j] = knots[span + j] - t
        var saved = 0.0
        for (r in 0 until j) {
            val term = values[r] / (right[r + 1] + left[j - r])
            values[r] = saved + right[r + 1] * term
            saved = left[j - r] * term
        }
        values[j] = saved
    }
    return span to values
}

/**
 * Interpolation by a clamped cubic on [knots] at [sites], one site per control point: its matrix factored once. Each site
 * touches four control points beside it, so only the band about the diagonal is held, and the work grows with the
 * sites, not with their square or cube. Such a matrix is totally positive: it factors stably with no rows swapped.
 */
private class Collocation(knots: DoubleArray, sites: List<Double>) {
    private val n = sites.size

    /** Row by row, the entries from [DEGREE] before the diagonal to [DEGREE] past it. */
    private val band = Array(n) { DoubleArray(2 * DEGREE + 1) }

    private fun after(c: Int): IntRange = c + 1..minOf(c + DEGREE, n - 1)

    init {
        sites.forEachIndexed { row, site ->
            val (span, values) = basis(knots, n, site)
            for (k in 0..DEGREE) band[row][span + k - row] = values[k]
        }
        for (c in 0 until n) {
            for (r in after(c)) {
                val factor = band[r][c - r + DEGREE] / band[c][DEGREE]
                band[r][c - r + DEGREE] = factor
                for (k in after(c)) band[r][k - r + DEGREE] -= factor * band[c][k - c + DEGREE]
            }
        }
    }

    /** The control points whose cubic passes through [values] at the sites. */
    fun solve(values: List<Vec3>): List<Vec3> {
        val x = values.toMutableList()
        for (c in 0 until n) for (r in after(c)) x[r] = x[r] - x[c] * band[r][c - r + DEGREE]
        for (c in n - 1 downTo 0) {
            x[c] = after(c).fold(x[c]) { sum, k -> sum - x[k] * band[c][k - c + DEGREE] } / band[c][DEGREE]
        }
        return x
    }
}

/**
 * The parameters of [p] on [surface], the surface's own answer taken on by Gauss–Newton steps on its exact derivatives
 * until the point they give is [p] to the last bits: a surface's inversion may be close rather than exact, and the map
 * built on these must be as smooth as the edges are.
 */
private fun polished(surface: Surface, p: Vec3): Vec2 = (0 until POLISH).fold(surface.parameters(p)) { uv, _ ->
    val (du, dv) = surface.derivatives(uv)
    val miss = p - surface.point(uv)
    val (a, b, c) = Triple(du dot du, du dot dv, dv dot dv)
    val (r, s) = (miss dot du) to (miss dot dv)
    val determinant = a * c - b * b
    val step = if (determinant <= 0.0) uv else Vec2(uv.x + (c * r - b * s) / determinant, uv.y + (a * s - b * r) / determinant)
    // A step is taken only where it comes nearer: from a poor start Gauss–Newton can leap away.
    if (surface.point(step).distanceTo(p) < miss.length) step else uv
}

/** Twice the signed area of the polygon through [points]. */
private fun area(points: List<Vec2>): Double = points.indices.sumOf { k ->
    val (a, b) = points[k] to points[(k + 1) % points.size]
    a.x * b.y - b.x * a.y
}

/** A ramp from 0 to 1 whose first and second derivatives vanish at both ends. */
private fun smoother(x: Double): Double = x * x * x * (x * (x * SMOOTH_A - SMOOTH_B) + SMOOTH_C)

private const val SMOOTH_A = 6.0
private const val SMOOTH_B = 15.0
private const val SMOOTH_C = 10.0
private const val DEGREE = 3
private const val SIDES = 4

/** The square's sides, in turn round it. */
private const val BOTTOM = 0
private const val RIGHT = 1
private const val TOP = 2
private const val LEFT = 3
private const val START_SPANS = 4
private const val PIECE_SAMPLES = 32

private const val MIDDLE = 0.5
private const val NUDGE = 1e-4

/** Halvings to find a point of a loop at an angle: down to the last bits of a double. */
private const val HALVINGS = 60

/** Gauss–Newton steps taken on a surface's own inversion. */
private const val POLISH = 4

/** How near a whole period a loop's turn must come to run round it, relative to the period. */
private const val CLOSING = 1e-6

/** The narrowest span halved: past it, the surface is too rough to settle, not short of knots. */
private const val SMALLEST_SPAN = 1e-9

/** The most control points a face's B-spline may have. */
private const val MAX_POINTS = 1L shl 18
