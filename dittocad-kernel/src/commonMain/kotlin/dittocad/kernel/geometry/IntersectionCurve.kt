package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One branch of the curve where [first] and [second] meet. The two surfaces define it exactly; [trace] says which branch
 * it is and caches its shape. Every point is the curve's own, found by projection onto both surfaces, and the trace's
 * polyline keeps within [errorBound] millimetres of the curve, a bound proven from the surfaces' curvatures and the
 * angle at which they cross.
 */
class IntersectionCurve internal constructor(val first: Surface, val second: Surface, internal val trace: Trace) : Curve {
    private val meeting = Meeting(first, second)

    override val period: Double? get() = trace.period

    /** The largest distance of the cached polyline from the curve. */
    val errorBound: Double get() = trace.errorBound

    /** A radius no larger than the curve's least radius of curvature, for dividing it into chords. */
    val leastRadius: Double get() = trace.leastRadius

    /** Where the parametrisation's pieces join: the trace's knots, whose parameters are the chord lengths up to them. */
    val knots: List<Double> by lazy { trace.lengths.dropLast(if (trace.closed) 1 else 0) }

    /**
     * A box the curve keeps within from [from] to [to]: the box of the knots of the pieces holding that span, grown by
     * [errorBound], as far as the curve may lie off their chords. Its points are none of them found, where its own
     * extremes are each a search along it. On a closed trace, or a span reaching past an open one's ends, where the
     * curve runs on past its knots, null.
     */
    internal fun enclosure(from: Double, to: Double): Aabb? {
        val lengths = trace.lengths
        val within = from >= 0.0 && to <= lengths.last()
        if (trace.closed || from > to || !within) return null
        val first = lengths.indexOfLast { it <= from }
        val last = lengths.indexOfFirst { it >= to }
        return Aabb.of(trace.points.subList(first, last + 1)).grown(errorBound)
    }

    /**
     * The curve's pieces from [from] to [to], each clipped to the span, with a box it keeps within: its chord's, grown by
     * [errorBound]. On a closed trace, or a span reaching past an open one's ends, null.
     */
    internal fun pieceBoxes(from: Double, to: Double): List<Pair<ClosedFloatingPointRange<Double>, Aabb>>? {
        val lengths = trace.lengths
        val within = from >= 0.0 && to <= lengths.last()
        if (trace.closed || from > to || !within) return null
        return (0 until lengths.size - 1).filter { lengths[it + 1] >= from && lengths[it] <= to }.map { index ->
            maxOf(lengths[index], from)..minOf(lengths[index + 1], to) to
                Aabb.of(listOf(trace.points[index], trace.points[index + 1])).grown(errorBound)
        }
    }

    /**
     * Points found, each in a slot by its parameter: a point and its tangent are most often asked together, and the
     * faces an edit leaves alone are measured and checked again at the same parameters along the same curves.
     */
    private val found = arrayOfNulls<Pair<Double, Vec3>>(1 shl FOUND_SLOT_BITS)

    /** The curve's point in the plane through the guide's point at [at], square to the guide there. */
    private fun onCurve(t: Double, at: Double, piece: TracePiece): Vec3 {
        val slot = slotFor(t.hashCode(), FOUND_SLOT_BITS)
        found[slot]?.takeIf { it.first == t }?.let { return it.second }
        val knot = knots.binarySearch(t).takeIf { it >= 0 }
        knot?.let { atKnots[it] }?.let { return it }
        TracingWork.curvePoints += 1
        return meeting.projectOnto(piece.position(at), piece.velocity(at), piece.start.point, starts.getValue(piece).value)
            .also { point ->
                found[slot] = t to point
                knot?.let { atKnots[it] = point }
            }
    }

    /**
     * The curve's point at each of its [knots], once found: a search for where it meets a surface starts from its knots
     * every time it is asked, as each trial of a move asks again of an edge it leaves where it was. Two threads may
     * both find one; either is the same.
     */
    private val atKnots: Array<Vec3?> by lazy { arrayOfNulls(knots.size) }

    /** Each piece's start in the parameters of a surface drawn over them, found once: the piece's points are stepped to from there. */
    private val starts: Map<TracePiece, Lazy<Vec2?>> by lazy {
        trace.pieces.withIndex().associate { (index, piece) ->
            val drawn = meeting.drawn?.second
            piece to lazy { trace.drawn?.takeIf { trace.drawnOn === drawn }?.get(index) ?: drawn?.parameters(piece.start.point) }
        }
    }

    override fun point(t: Double): Vec3 {
        val at = trace.within(t)
        val piece = trace.pieceAt(at)
        return onCurve(t, at, piece)
    }

    /** The tangent's direction is the surfaces' normals crossed; its length follows from keeping in the guide's plane. */
    override fun derivative(t: Double): Vec3 {
        val at = trace.within(t)
        val piece = trace.pieceAt(at)
        val guide = piece.velocity(at)
        val p = onCurve(t, at, piece)
        val tangent = meeting.tangentAt(p, guide)
        return tangent * (((guide dot guide) - ((p - piece.position(at)) dot piece.acceleration(at))) / (tangent dot guide))
    }

    /**
     * Newton steps from the nearest chord, each no longer than the piece it starts on, and kept on an open trace. A
     * step counts how the curve bends towards [p] or away: without that a point as far off as the curve's own radius of
     * bending, as a ball's contact is from its centre's path, is closed in on by a fixed share a step and never reached.
     */
    override fun parameter(p: Vec3): Double = feet.firstOrNull { it.first == p }?.second
        ?: nearestTo(p).also { feet = (listOf(p to it) + feet).take(FEET) }

    /**
     * The last [FEET] points whose parameters were asked for, with them. A surface round the curve, as a ball rolled
     * along it sweeps, is asked its distance to a point and its normal there in turn, and each asks the point's place
     * on the curve: found once, with all its steps, it is not stepped to again.
     */
    private var feet: List<Pair<Vec3, Double>> = emptyList()

    private fun nearestTo(p: Vec3): Double {
        val span = trace.lengths.last()
        // Once a step moves the point less than [SETTLED], the rest would move it less still and are not taken.
        val refined = (0 until NEAREST_STEPS).fold(trace.nearest(p) to false) { (t, settled), _ ->
            if (settled) return@fold t to true
            val velocity = derivative(t)
            // Where the surfaces touch, as at a canal's crease, the curve has no way to go and no step leads anywhere.
            if (!velocity.isFinite || velocity.length <= SETTLED) return@fold t to true
            val off = point(t) - p
            val bent = 1.0 + (off dot bendingBetween(first, second, point(t), velocity.normalized()))
            val reach = trace.locate(t).second.length
            // Where the surfaces touch the bending is not told, and past the curve's own centre of bending it leads away.
            val rate = (velocity dot velocity) * (bent.takeIf { it.isFinite() && it >= LEAST_BENT } ?: 1.0)
            val step = ((off dot velocity) / rate).coerceIn(-reach, reach)
            val next = (t - step).let { if (trace.closed) it else it.coerceIn(0.0, span) }
            next to (abs(next - t) * velocity.length <= SETTLED)
        }.first
        return trace.period?.let { wrapped(refined, 0.0, it) } ?: refined
    }

    /** The same curve run the other way, the surfaces it lies on taken in the other order, so that its tangent turns with it. */
    internal fun reversed(): IntersectionCurve = IntersectionCurve(second, first, trace.reversed())

    override fun transformed(transform: Transform) =
        IntersectionCurve(first.transformed(transform), second.transformed(transform), trace.transformed(transform))

    /**
     * The stretches the curve is summed along from [from] to [to], in the order they are met. Each runs on while the
     * tangent at the trace's knots keeps within [RUN_TURN] of the way it sets out; between two knots it turns by no more
     * than [PIECE_BEND] besides, so it never turns square to that way.
     */
    internal fun runs(from: Double, to: Double): List<Run> {
        if (from == to) return emptyList()
        val sense = if (from <= to) 1.0 else -1.0
        val turns = period?.let { listOf(-it, 0.0, it) } ?: listOf(0.0)
        val inner = knots.indices.flatMap { index ->
            turns.map { Passing(knots[index] + it, trace.points[index], trace.tangents[index] * sense) }
        }.filter { (it.t - from) * (it.t - to) < 0.0 }.sortedBy { it.t * sense }
        val met = listOf(passing(from, sense)) + inner + passing(to, sense)
        val starts = generateSequence(0) { start ->
            (start + 1 until met.lastIndex).firstOrNull { (met[it].rate dot met[start].rate) < RUN_COSINE }
        }.toList()
        return (starts + met.lastIndex).zipWithNext { start, end -> Run(meeting, met.subList(start, end + 1)) }
    }

    private fun passing(t: Double, sense: Double): Passing = derivative(t).let { Passing(t, point(t), it.normalized() * sense) }

    /**
     * Where the tangent's share along [axis] changes sign. On a plane the tangent turns within it, so the share moves by
     * at most the bend times the axis's part along the plane: none at all when the plane is square to the axis, where the
     * coordinate is the same all along.
     */
    override fun extremes(axis: Vec3): List<Double> = extremesWithin(axis, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)

    /**
     * Only the stretch of the trace between [from] and [to] is asked. A curve runs on past its surface's border, where
     * no edge follows it and its tangent's share along an axis may be next to nothing all along: no bend proves such a
     * stretch free of extremes until it is halved a thousand times.
     */
    override fun extremes(axis: Vec3, from: Double, to: Double): List<Double> =
        if (trace.closed) super.extremes(axis, from, to) else extremesWithin(axis, from, to).filter { it > from && it < to }

    /** The extremes along each axis over each stretch asked for yet: an edge on the curve asks along the same few axes, over its own span. */
    private var extremesKnown: Map<Triple<Vec3, Double, Double>, List<Double>> = emptyMap()

    private fun extremesWithin(axis: Vec3, from: Double, to: Double): List<Double> = Triple(axis, from, to).let { asked ->
        extremesKnown[asked] ?: extremesAlong(axis, from, to).also { extremesKnown += asked to it }
    }

    private fun extremesAlong(axis: Vec3, from: Double, to: Double): List<Double> {
        val along = listOf(first, second).filterIsInstance<Plane>().minOfOrNull { (it.frame.z cross axis).length / axis.length } ?: 1.0
        if (along == 0.0) return emptyList()
        val rate = { t: Double -> derivative(t).normalized() dot axis }
        return trace.pieces.filter { it.to > from && it.from < to }.flatMap { piece ->
            val low = if (from > piece.from) from to rate(from) else piece.from to (piece.start.tangent dot axis)
            val high = if (to < piece.to) to to rate(to) else piece.to to (piece.end.tangent dot axis)
            val share = (high.first - low.first) / piece.length
            rootsOfRate(low, high, piece.bend * along * share, piece.length * share * ARC_PER_CHORD, rate)
        }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is IntersectionCurve &&
                trace.points.all { other.distanceTo(it) <= tolerance.linear } &&
                other.trace.points.all { distanceTo(it) <= tolerance.linear }
            )

    private fun distanceTo(p: Vec3): Double = point(parameter(p)).distanceTo(p)

    override fun toString(): String =
        "IntersectionCurve(${first::class.simpleName}, ${second::class.simpleName}, ${trace.points.size} knots)"

    private companion object {
        const val NEAREST_STEPS = 8
        const val LEAST_BENT = 0.125

        /** A step along the curve that moves its point less than this, in millimetres, a thousandth of a nanometre, settles it. */
        const val SETTLED = 1e-12

        /** How many points' parameters are kept: a point's distance and normal, and the point stepped to after it. */
        const val FEET = 2
        const val FOUND_SLOT_BITS = 6

        /** The cosine of [RUN_TURN]. */
        val RUN_COSINE = cos(RUN_TURN)
    }
}

/** As far as a run's tangent may turn at a knot from the way the run sets out: half a radian, well short of square to it. */
private const val RUN_TURN = 0.5

/** A point a curve passes at its parameter [t], and its [rate]: how fast it moves there in the measure it is summed along. */
internal class Passing(val t: Double, val point: Vec3, val rate: Vec3)

/**
 * A stretch of a curve where two surfaces meet whose tangent keeps near the way it sets out, through the [knots] it
 * passes. A point of it is told by its mark, how far along that way it lies from the first: the curve is as smooth in
 * that measure as its surfaces are, where its own parameter has a joint at each knot of its trace.
 */
internal class Run(private val meeting: Meeting, val knots: List<Passing>) {
    private val direction = knots.first().rate

    /** The mark of each knot. */
    val marks: List<Double> = knots.map { (it.point - knots.first().point) dot direction }

    /** The run's point at [mark], found from the chord between the knots either side of it, with its rate along the marks. */
    fun at(mark: Double): Passing {
        val index = marks.binarySearch(mark).let { if (it >= 0) it else -it - 2 }.coerceIn(0, marks.size - 2)
        val (from, to) = knots[index] to knots[index + 1]
        val share = (marks[index + 1] - marks[index]).let { if (it == 0.0) 0.0 else (mark - marks[index]) / it }
        val p = meeting.projectOnto(from.point + (to.point - from.point) * share, direction, from.point)
        val tangent = meeting.tangentAt(p, direction)
        return Passing(from.t + (to.t - from.t) * share, p, tangent / (tangent dot direction))
    }
}

/**
 * Parameters between the ends [from] and [to], each a parameter with the rate there, at which [rate], a direction's
 * share of a unit tangent, is zero. The tangent turns by at most [bend] radians over the span, so a zero inside needs
 * the turns from each end to it to cover the ends' distances from zero: a span whose ends' distances add up to more
 * than the bend holds no root, and the rest are halved until a sign change isolates one. A span turning less than
 * [ROOT_BEND] is taken to change sign at most once: within it the coordinate strays from monotone by at most the turn
 * times the span, the turn squared over the curvature. A span whose rate is nothing at both ends and the middle, within
 * [FLAT_RATE], runs square to the direction all along, as a straight ruling does across its surface's turn: no pruning
 * ends its halving, which would only follow the tangents' rounding, and its middle stands for it. That is taken from
 * the three rates, not proven from the bend. Where the span is known to be [arc] long at most, a span along which the coordinate
 * cannot stray by more than [FLAT_LENGTH], its rate's least end and the bend over all its length, is as flat: its ends
 * stand for any extreme in it, and its middle for one where its rate changes sign, as a long run-on line of a trace, traced in steps of microns, all but square to the
 * direction asks; halved to [ROOT_BEND] each of its pieces cost sixteen thousand points of the curve.
 */
internal fun rootsOfRate(
    from: Pair<Double, Double>,
    to: Pair<Double, Double>,
    bend: Double,
    arc: Double = Double.POSITIVE_INFINITY,
    rate: (Double) -> Double,
): List<Double> {
    // A turn with no bound prunes no span and ends no halving: the search would not end.
    if (!bend.isFinite()) {
        fail(FailureKind.LIMIT_EXCEEDED, "where a curve turns back along a direction is not found where its turning has no bound")
    }
    val changes = (from.second <= 0.0) != (to.second <= 0.0)
    return when {
        !changes && abs(from.second) + abs(to.second) > bend -> emptyList()
        // By the rates the change was read from: read again, a rate of next to nothing may fall the other side of it.
        bend <= ROOT_BEND -> if (changes) listOf(monotoneRoot(rate, from.first, to.first, from.second, to.second)) else emptyList()
        // Flat: its ends stand for its extremes, its middle for one where the rate changes sign.
        (min(abs(from.second), abs(to.second)) + bend) * arc <= FLAT_LENGTH ->
            if (changes) listOf((from.first + to.first) / 2) else emptyList()
        else -> {
            stillWanted()
            val middle = (from.first + to.first) / 2
            val atMiddle = middle to rate(middle)
            if (listOf(from, atMiddle, to).all { abs(it.second) <= FLAT_RATE }) {
                listOf(middle)
            } else {
                rootsOfRate(from, atMiddle, bend / 2, arc / 2, rate) + rootsOfRate(atMiddle, to, bend / 2, arc / 2, rate)
            }
        }
    }
}

/** A turn small enough that the rate of a tangent along a span changes sign at most once. */
private const val ROOT_BEND = 1e-6

/** A share of a unit tangent along a direction this small is nothing: a traced tangent is known no closer. */
private const val FLAT_RATE = 1e-9

/** How far along a direction a span may stray and be flat along it: a hundredth of the model's resolution. */
private const val FLAT_LENGTH = 1e-9

/** A point of a traced curve with its unit tangent. */
internal class Knot(val point: Vec3, val tangent: Vec3)

/**
 * A traced branch: [points] on both surfaces in order along it, their unit [tangents], and for each piece between two
 * knots a proven bound on the curve's curvature. A closed trace runs from its last knot back to its first.
 */
internal class Trace(
    val points: List<Vec3>,
    val tangents: List<Vec3>,
    val closed: Boolean,
    private val curvatures: List<Double>,
    /**
     * The parameters of each knot on the surface drawn over them its curve meets ([Meeting.drawn]), as the walk that
     * traced it followed that surface's sheet, where known: a surface that lies on itself along a line, as a coil whose
     * turns touch, has two sheets there, and the nearest point to a knot beside that line is on either.
     */
    val drawn: List<Vec2?>? = null,
    /** The surface [drawn] gives the parameters on: they hold for a curve on that surface only. */
    val drawnOn: Surface? = null,
) {
    init {
        require(points.size >= 2 && tangents.size == points.size) { "a trace needs two knots with tangents" }
        require(drawn == null || drawn.size == points.size) { "a trace's knots' parameters are one a knot" }
        require(curvatures.size == pieceCount) { "a trace needs a curvature bound per piece" }
    }

    private val pieceCount: Int get() = if (closed) points.size else points.size - 1

    private fun next(index: Int) = (index + 1) % points.size

    /** Chord lengths from the first knot to each knot, and to the first again on a closed trace. */
    val lengths: List<Double> = (0 until pieceCount).runningFold(0.0) { sum, index -> sum + points[index].distanceTo(points[next(index)]) }

    val period: Double? = lengths.last().takeIf { closed }

    // Each knot made once, shared by the pieces either side of it.
    val pieces: List<TracePiece> = points.indices.map { Knot(points[it], tangents[it]) }.let { knots ->
        (0 until pieceCount).map { index ->
            TracePiece(lengths[index]..lengths[index + 1], knots[index], knots[next(index)], curvatures[index])
        }
    }

    /** The largest distance from a chord to its arc: the sagitta of a circle of the bounding curvature over the chord. */
    val errorBound: Double = pieces.maxOf { sagitta(it.curvature, it.length) }

    val leastRadius: Double = 1.0 / max(curvatures.max(), Double.MIN_VALUE)

    /** The most the pieces bend whose chords pass within [within] of [p] and as far again as the curve keeps to them: nothing where none. */
    fun curvatureNear(p: Vec3, within: Double): Double = chords.holding(p, within + errorBound).maxOfOrNull { pieces[it].curvature } ?: 0.0

    /** The most the pieces bend that the parameters from [from] to [to] run over, wrapped on a closed trace; all of it where that wraps round. */
    fun curvatureOver(from: Double, to: Double): Double {
        val (low, high) = within(minOf(from, to)) to within(maxOf(from, to))
        val wraps = period != null && (high < low || maxOf(from, to) - minOf(from, to) >= checkNotNull(period))
        return if (wraps) {
            curvatures.max()
        } else {
            pieces.filter { it.to >= low && it.from <= high }.maxOfOrNull { it.curvature } ?: pieceAt(low).curvature
        }
    }

    /** The piece holding parameter [t], wrapped on a closed trace, with [t] itself; outside an open trace, its end piece. */
    fun locate(t: Double): Pair<Double, TracePiece> = within(t).let { it to pieceAt(it) }

    /** [t] itself, wrapped on a closed trace. */
    fun within(t: Double): Double = period?.let { wrapped(t, 0.0, it) } ?: t

    /** The piece holding [at], a parameter [within] the trace; outside an open trace, its end piece. */
    fun pieceAt(at: Double): TracePiece =
        pieces[lengths.binarySearch(at).let { if (it >= 0) it else -it - 2 }.coerceIn(0, pieces.lastIndex)]

    /** The chords' boxes, so the pieces near a point are found without reading every one. */
    private val chords: BoxTree by lazy { BoxTree(pieces.map { Aabb.of(listOf(it.start.point, it.end.point)) }) }

    /** The parameter of the point on the polyline nearest [p]. */
    fun nearest(p: Vec3): Double = pieces[chords.nearest(p) { pieces[it].chordDistance(p) } ?: 0].chordParameter(p)

    /** Whether a chord passes within [within] of [p]. */
    fun passes(p: Vec3, within: Double): Boolean = chords.holding(p, within).any { pieces[it].chordDistance(p) <= within }

    fun transformed(transform: Transform) = Trace(points.map(transform::point), tangents.map(transform::direction), closed, curvatures)

    /** Grown by [by]: its knots moved, its tangents as they were, its bends the less as it is the larger. */
    fun grown(by: Similarity) = Trace(points.map(by::point), tangents, closed, curvatures.map { it / by.factor })

    /** The same branch run the other way: on a closed trace the piece back from the first knot to the last stays last. */
    fun reversed(): Trace = Trace(
        points.reversed(),
        tangents.reversed().map { it * -1.0 },
        closed,
        if (closed) curvatures.dropLast(1).reversed() + curvatures.last() else curvatures.reversed(),
        drawn?.reversed(),
        drawnOn,
    )
}

/** The work traces are asked for, counted the same on every machine. */
internal object TraceWork {
    /** How many times a point has been measured against a chord. */
    var chordsRead: Long = 0L
}

/** The sagitta of an arc of [curvature] over a chord of [length]. */
internal fun sagitta(curvature: Double, length: Double): Double {
    val radius = 1.0 / curvature
    val half = length / 2
    return if (curvature <= 0.0) 0.0 else radius - sqrt(max(0.0, radius * radius - half * half))
}

/**
 * The piece of a trace between knots [start] and [end] over parameters [span], with a proven bound on the curve's
 * [curvature] along it. Its cubic, in Bézier form with control points a third of the chord along each knot's tangent,
 * only guides projection onto the curve.
 */
internal class TracePiece(span: ClosedFloatingPointRange<Double>, val start: Knot, val end: Knot, val curvature: Double) {
    val from: Double = span.start
    val to: Double = span.endInclusive
    val length: Double = to - from

    /** How far the tangent turns over the piece, at most. */
    val bend: Double = curvature * length * ARC_PER_CHORD

    // Its cubic's control points [index], a coordinate at a time, and their differences, worked out as they are read and
    // never kept: a branch where threads touch has millions of pieces, and the points and differences each kept, nine
    // vectors in three lists, held more than half of the RC buggy's 6.9 GB heap (2026-11-19). The same sums as were kept.
    private inline fun control(index: Int, of: (Vec3) -> Double): Double = when (index) {
        0 -> of(start.point)
        1 -> of(start.point) + of(start.tangent) * (length / CUBIC)
        2 -> of(end.point) - of(end.tangent) * (length / CUBIC)
        else -> of(end.point)
    }

    private inline fun firstDifference(index: Int, of: (Vec3) -> Double): Double = control(index + 1, of) - control(index, of)

    private inline fun secondDifference(index: Int, of: (Vec3) -> Double): Double =
        firstDifference(index + 1, of) - firstDifference(index, of)

    private fun fraction(t: Double) = (t - from) / length

    fun position(t: Double): Vec3 = fraction(t).let { s ->
        Vec3(
            casteljau(CONTROLS, s) { control(it, Vec3::x) },
            casteljau(CONTROLS, s) { control(it, Vec3::y) },
            casteljau(CONTROLS, s) { control(it, Vec3::z) },
        )
    }

    fun velocity(t: Double): Vec3 = fraction(t).let { s ->
        Vec3(
            casteljau(CONTROLS - 1, s) { firstDifference(it, Vec3::x) },
            casteljau(CONTROLS - 1, s) { firstDifference(it, Vec3::y) },
            casteljau(CONTROLS - 1, s) { firstDifference(it, Vec3::z) },
        ) * (CUBIC / length)
    }

    fun acceleration(t: Double): Vec3 = fraction(t).let { s ->
        Vec3(
            casteljau(CONTROLS - 2, s) { secondDifference(it, Vec3::x) },
            casteljau(CONTROLS - 2, s) { secondDifference(it, Vec3::y) },
            casteljau(CONTROLS - 2, s) { secondDifference(it, Vec3::z) },
        ) * (CUBIC * (CUBIC - 1) / (length * length))
    }

    fun chordParameter(p: Vec3): Double = from + (((p - start.point) dot chord) / (length * length)).coerceIn(0.0, 1.0) * length

    fun chordDistance(p: Vec3): Double {
        TraceWork.chordsRead++
        return (start.point + chord * ((chordParameter(p) - from) / length)).distanceTo(p)
    }

    private val chord: Vec3 get() = end.point - start.point

    private companion object {
        const val CUBIC = 3.0
    }
}

/**
 * The point at [s] of the Bézier curve of [size] control points, four at most, a coordinate of each given by [of] from
 * its index: each coordinate worked alone, as a curve where surfaces meet is asked its guide's point and rates for every
 * point of it, and an array of vectors for each was most of what finding an edge's box left behind.
 */
private inline fun casteljau(size: Int, s: Double, of: (Int) -> Double): Double {
    var a = of(0)
    var b = if (size > 1) of(1) else a
    var c = if (size > 2) of(2) else b
    val d = if (size > BEZIER_CUBIC) of(BEZIER_CUBIC) else c
    for (count in size - 1 downTo 1) {
        a += (b - a) * s
        if (count > 1) b += (c - b) * s
        if (count > 2) c += (d - c) * s
    }
    return a
}

/** The last of a cubic's four control points. */
private const val BEZIER_CUBIC = 3

/** A cubic's control points. */
private const val CONTROLS = 4

/**
 * How many chords divide the curve from [from] to [to], each piece of its trace taking what [perPiece] gives for its
 * length and its own curvature bound, in proportion to how much of the piece the span covers: a piece that bends
 * sharply elsewhere on the branch costs the span nothing.
 */
internal fun IntersectionCurve.chords(from: Double, to: Double, perPiece: (Double, Double) -> Double): Double {
    val (low, high) = minOf(from, to) to maxOf(from, to)
    val period = trace.period
    val shifts = if (period ==
        null
    ) {
        listOf(0.0)
    } else {
        ((floor(low / period).toInt() - 1)..(ceil(high / period).toInt() + 1)).map { it * period }
    }
    return trace.pieces.sumOf { piece ->
        shifts.sumOf { shift ->
            val overlap = minOf(high, piece.to + shift) - maxOf(low, piece.from + shift)
            if (overlap <= 0.0 || piece.length <= 0.0) 0.0 else perPiece(piece.length, piece.curvature) * overlap / piece.length
        }
    }
}

/**
 * This curve, traced on a smooth piece of a B-spline, and [other], traced on the piece beside it, made one curve on
 * [whole] across [at], a point of the crease between the pieces where both pass and run the same way: each kept on its
 * own piece, where it lies within the border, and the two met at [at]. A file's circle written as a rational quadratic
 * meets itself so at each quarter. None where the two turn a corner at [at], or do not each end there on their own piece.
 */
internal fun IntersectionCurve.joinedAcross(
    other: IntersectionCurve,
    at: Vec3,
    whole: Pair<Surface, Surface>,
    angular: Double,
): IntersectionCurve? {
    if (period != null || other.period != null) return null
    val (t, s) = parameter(at) to other.parameter(at)
    val (mine, theirs) = derivative(t).normalized() to other.derivative(s).normalized()
    val (ownMine, ownTheirs) = ownSide(t) to other.ownSide(s)
    if ((mine cross theirs).length > angular || ownMine == 0 || ownTheirs == 0) return null
    // The two kept stretches lie either side of the crease.
    if (((mine * ownMine.toDouble()) dot (theirs * ownTheirs.toDouble())) >= 0.0) return null
    val (into, onward) = stretchTo(t, ownMine) to other.stretchTo(s, ownTheirs).asReversed()
    // On the two pieces made one, where they are B-spline pieces side by side, else on the whole surfaces.
    val on = { mine: Surface, theirs: Surface, all: Surface ->
        when {
            mine === theirs -> mine
            mine is BSplineSurface && theirs is BSplineSurface -> joinedPieces(mine, theirs) ?: all
            else -> all
        }
    }
    return IntersectionCurve(
        on(first, other.first, whole.first),
        on(second, other.second, whole.second),
        Trace(
            into.map { it.first.point } + at + onward.map { it.first.point },
            into.map { it.first.tangent } + mine * -ownMine.toDouble() + onward.map { -it.first.tangent },
            false,
            into.map { it.second } + onward.map { it.second },
        ),
    )
}

/**
 * Which side of [t] the curve lies on its own surfaces, -1 before and 1 after, where the other side runs past a border;
 * 0 where both sides lie within, or neither.
 */
private fun IntersectionCurve.ownSide(t: Double): Int {
    val meeting = Meeting(first, second)
    val step = trace.locate(t).second.length / 2
    val (before, after) = meeting.beyond(point(t - step)) to meeting.beyond(point(t + step))
    return when {
        before == 0.0 && after > 0.0 -> -1
        after == 0.0 && before > 0.0 -> 1
        else -> 0
    }
}

/**
 * The trace's knots on the [own] side of [t], ordered towards it, each tangent turned to run towards it, with the
 * curvature bound of the chord from each to the next, the last to [t] itself.
 */
private fun IntersectionCurve.stretchTo(t: Double, own: Int): List<Pair<Knot, Double>> {
    val (lengths, pieces) = trace.lengths to trace.pieces
    return if (own < 0) {
        trace.points.indices.filter { lengths[it] < t }.map { Knot(trace.points[it], trace.tangents[it]) to pieces[it].curvature }
    } else {
        trace.points.indices.filter { lengths[it] > t }.asReversed().map {
            Knot(trace.points[it], -trace.tangents[it]) to
                pieces[it - 1].curvature
        }
    }
}

/** Two smooth pieces side by side as one, whichever comes first. */
private fun joinedPieces(one: BSplineSurface, other: BSplineSurface): BSplineSurface? = one.joinedWith(other) ?: other.joinedWith(one)

/**
 * This smooth piece of a B-spline and [other], the next along u or along v, as one surface over the same points: the row or column
 * they share written once, its knot as often as the degree. None where [other] does not start where this ends.
 */
private fun BSplineSurface.joinedWith(other: BSplineSurface): BSplineSurface? = when {
    degreeU != other.degreeU || degreeV != other.degreeV || (weights == null) != (other.weights == null) -> null
    knotsV == other.knotsV && knotsU.last() == other.knotsU.first() && net.last() == other.net.first() -> BSplineSurface(
        degreeU,
        degreeV,
        knotsU.dropLast(1) + other.knotsU.drop(degreeU + 1),
        knotsV,
        net + other.net.drop(1),
        weights?.let { it + checkNotNull(other.weights).drop(1) },
    )
    knotsU == other.knotsU && knotsV.last() == other.knotsV.first() && net.map { it.last() } == other.net.map { it.first() } ->
        BSplineSurface(
            degreeU,
            degreeV,
            knotsU,
            knotsV.dropLast(1) + other.knotsV.drop(degreeV + 1),
            net.zip(other.net) { mine, theirs -> mine + theirs.drop(1) },
            weights?.zip(checkNotNull(other.weights)) { mine, theirs -> mine + theirs.drop(1) },
        )
    else -> null
}
