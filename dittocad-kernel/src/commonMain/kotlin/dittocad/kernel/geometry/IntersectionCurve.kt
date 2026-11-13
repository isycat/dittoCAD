package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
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
    val knots: List<Double> get() = trace.lengths.dropLast(if (trace.closed) 1 else 0)

    /** The last parameter asked for and the curve's point there: a point and its tangent are most often asked together. */
    private var last: Pair<Double, Vec3>? = null

    /** The curve's point in the plane through the guide's point at [at], square to the guide there. */
    private fun onCurve(t: Double, at: Double, piece: TracePiece): Vec3 = last?.takeIf { it.first == t }?.second
        ?: meeting.projectOnto(piece.position(at), piece.velocity(at)).also { last = t to it }

    override fun point(t: Double): Vec3 {
        val (at, piece) = trace.locate(t)
        return onCurve(t, at, piece)
    }

    /** The tangent's direction is the surfaces' normals crossed; its length follows from keeping in the guide's plane. */
    override fun derivative(t: Double): Vec3 {
        val (at, piece) = trace.locate(t)
        val guide = piece.velocity(at)
        val p = onCurve(t, at, piece)
        val tangent = meeting.tangentAt(p, guide)
        return tangent * (((guide dot guide) - ((p - piece.position(at)) dot piece.acceleration(at))) / (tangent dot guide))
    }

    /** Gauss–Newton steps from the nearest chord, each no longer than the piece it starts on, and kept on an open trace. */
    override fun parameter(p: Vec3): Double {
        val span = trace.lengths.last()
        val refined = (0 until NEAREST_STEPS).fold(trace.nearest(p)) { t, _ ->
            val velocity = derivative(t)
            val reach = trace.locate(t).second.length
            val next = t - (((point(t) - p) dot velocity) / (velocity dot velocity)).coerceIn(-reach, reach)
            if (trace.closed) next else next.coerceIn(0.0, span)
        }
        return trace.period?.let { wrapped(refined, 0.0, it) } ?: refined
    }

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
            rootsOfRate(low, high, piece.bend * along * (high.first - low.first) / piece.length, rate)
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
        val p = meeting.projectOnto(from.point + (to.point - from.point) * share, direction)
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
 * the three rates, not proven from the bend.
 */
internal fun rootsOfRate(from: Pair<Double, Double>, to: Pair<Double, Double>, bend: Double, rate: (Double) -> Double): List<Double> {
    // A turn with no bound prunes no span and ends no halving: the search would not end.
    if (!bend.isFinite()) {
        fail(FailureKind.LIMIT_EXCEEDED, "where a curve turns back along a direction is not found where its turning has no bound")
    }
    val changes = (from.second <= 0.0) != (to.second <= 0.0)
    return when {
        !changes && abs(from.second) + abs(to.second) > bend -> emptyList()
        // By the rates the change was read from: read again, a rate of next to nothing may fall the other side of it.
        bend <= ROOT_BEND -> if (changes) listOf(monotoneRoot(rate, from.first, to.first, from.second, to.second)) else emptyList()
        else -> {
            val middle = (from.first + to.first) / 2
            val atMiddle = middle to rate(middle)
            if (listOf(from, atMiddle, to).all { abs(it.second) <= FLAT_RATE }) {
                listOf(middle)
            } else {
                rootsOfRate(from, atMiddle, bend / 2, rate) + rootsOfRate(atMiddle, to, bend / 2, rate)
            }
        }
    }
}

/** A turn small enough that the rate of a tangent along a span changes sign at most once. */
private const val ROOT_BEND = 1e-6

/** A share of a unit tangent along a direction this small is nothing: a traced tangent is known no closer. */
private const val FLAT_RATE = 1e-9

/** A point of a traced curve with its unit tangent. */
internal class Knot(val point: Vec3, val tangent: Vec3)

/**
 * A traced branch: [points] on both surfaces in order along it, their unit [tangents], and for each piece between two
 * knots a proven bound on the curve's curvature. A closed trace runs from its last knot back to its first.
 */
internal class Trace(val points: List<Vec3>, val tangents: List<Vec3>, val closed: Boolean, private val curvatures: List<Double>) {
    init {
        require(points.size >= 2 && tangents.size == points.size) { "a trace needs two knots with tangents" }
        require(curvatures.size == pieceCount) { "a trace needs a curvature bound per piece" }
    }

    private val pieceCount: Int get() = if (closed) points.size else points.size - 1

    private fun next(index: Int) = (index + 1) % points.size

    /** Chord lengths from the first knot to each knot, and to the first again on a closed trace. */
    val lengths: List<Double> = (0 until pieceCount).runningFold(0.0) { sum, index -> sum + points[index].distanceTo(points[next(index)]) }

    val period: Double? = lengths.last().takeIf { closed }

    val pieces: List<TracePiece> = (0 until pieceCount).map { index ->
        TracePiece(
            lengths[index]..lengths[index + 1],
            Knot(points[index], tangents[index]),
            Knot(points[next(index)], tangents[next(index)]),
            curvatures[index],
        )
    }

    /** The largest distance from a chord to its arc: the sagitta of a circle of the bounding curvature over the chord. */
    val errorBound: Double = pieces.maxOf { sagitta(it.curvature, it.length) }

    val leastRadius: Double = 1.0 / max(curvatures.max(), Double.MIN_VALUE)

    /** The piece holding parameter [t], wrapped on a closed trace, with [t] itself; outside an open trace, its end piece. */
    fun locate(t: Double): Pair<Double, TracePiece> {
        val at = period?.let { wrapped(t, 0.0, it) } ?: t
        val index = lengths.binarySearch(at).let { if (it >= 0) it else -it - 2 }.coerceIn(0, pieces.lastIndex)
        return at to pieces[index]
    }

    /** The chords' boxes, so the pieces near a point are found without reading every one. */
    private val chords: BoxTree by lazy { BoxTree(pieces.map { Aabb.of(listOf(it.start.point, it.end.point)) }) }

    /** The parameter of the point on the polyline nearest [p]. */
    fun nearest(p: Vec3): Double = pieces[chords.nearest(p) { pieces[it].chordDistance(p) } ?: 0].chordParameter(p)

    /** Whether a chord passes within [within] of [p]. */
    fun passes(p: Vec3, within: Double): Boolean = chords.holding(p, within).any { pieces[it].chordDistance(p) <= within }

    fun transformed(transform: Transform) = Trace(points.map(transform::point), tangents.map(transform::direction), closed, curvatures)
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

    private val controls =
        listOf(start.point, start.point + start.tangent * (length / CUBIC), end.point - end.tangent * (length / CUBIC), end.point)

    private val firstDifferences = differences(controls)
    private val secondDifferences = differences(firstDifferences)

    private fun fraction(t: Double) = (t - from) / length

    fun position(t: Double): Vec3 = casteljau(controls, fraction(t))

    fun velocity(t: Double): Vec3 = casteljau(firstDifferences, fraction(t)) * (CUBIC / length)

    fun acceleration(t: Double): Vec3 = casteljau(secondDifferences, fraction(t)) * (CUBIC * (CUBIC - 1) / (length * length))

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

/** The point at [s] of the Bézier curve with these control points. */
private fun casteljau(controls: List<Vec3>, s: Double): Vec3 {
    val level = controls.toTypedArray()
    for (count in level.lastIndex downTo 1) {
        for (i in 0 until count) level[i] = level[i] + (level[i + 1] - level[i]) * s
    }
    return level[0]
}

private fun differences(controls: List<Vec3>): List<Vec3> = controls.zipWithNext { a, b -> b - a }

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
