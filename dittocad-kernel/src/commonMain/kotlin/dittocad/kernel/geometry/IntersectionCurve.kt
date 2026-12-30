package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.nearest
import dittocad.kernel.math.whereProjected
import kotlin.concurrent.Volatile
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
class IntersectionCurve internal constructor(
    val first: Surface,
    val second: Surface,
    internal val trace: Trace,
    /**
     * Which of its two surfaces the trace's knots' parameters hold on ([Trace.drawn]), where they do: the one the walk
     * that traced it followed, or, for a curve traced on copies of the two and put back on them ([onto]), the one that
     * stands in its place here. The trace names no surface of its own, so a curve put back holds no copy.
     */
    private val drawnOn: Surface? = null,
    /** Which surface the trace's other knots' parameters hold on ([Trace.twin]), where it keeps them: the one not [drawnOn]. */
    private val twinOn: Surface? = null,
) : Curve {
    private val meeting = Meeting(first, second)

    /** What a pipe about this curve reads of each piece to bound its bend ([ringBound]), read as asked. */
    internal val ringReads: RingReads by lazy { RingReads(this) }

    override val period: Double? get() = trace.period

    /** The largest distance of the cached polyline from the curve. */
    val errorBound: Double get() = trace.errorBound

    /** A radius no larger than the curve's least radius of curvature, for dividing it into chords. */
    val leastRadius: Double get() = trace.leastRadius

    /** Where the parametrisation's pieces join: the trace's knots, whose parameters are the chord lengths up to them. */
    val knots: List<Double> get() = trace.knots

    /**
     * A box the curve keeps within from [from] to [to]: the box of the knots of the pieces holding that span, grown by
     * [errorBound], as far as the curve may lie off their chords. Its points are none of them found, where its own
     * extremes are each a search along it. On a closed trace, or a span reaching past an open one's ends, where the
     * curve runs on past its knots, null.
     */
    internal fun enclosure(from: Double, to: Double): Aabb? {
        val within = from >= 0.0 && to <= trace.lengths.last()
        if (trace.closed || from > to || !within) return null
        return knotsBox(from, to)
    }

    /**
     * A box the curve keeps within over [range], as [enclosure] gives, and on a closed trace too: the span brought round
     * into one turn, and where it runs on past the turn's end, the box of each part. Null where an open trace's span
     * reaches past its ends.
     */
    internal fun boxOver(range: ClosedFloatingPointRange<Double>): Aabb? {
        val period = trace.period ?: return enclosure(range.start, range.endInclusive)
        val length = range.endInclusive - range.start
        if (length >= period) return Aabb.of(trace.points).grown(errorBound)
        val from = wrapped(range.start, 0.0, period)
        return if (from + length <= period) {
            knotsBox(from, from + length)
        } else {
            knotsBox(from, period).union(knotsBox(0.0, from + length - period))
        }
    }

    private fun knotsBox(from: Double, to: Double): Aabb {
        val lengths = trace.lengths
        val first = (trace.numbers.firstKnot { it > from } - 1).coerceAtLeast(0)
        val last = trace.numbers.firstKnot { it >= to }.coerceAtMost(lengths.lastIndex)
        // A closed trace's last length is the turn's, back at its first knot.
        val points = (first..last).map {
            TraceWork.boxReads++
            trace.points[it % trace.points.size]
        }
        return Aabb.of(points).grown(errorBound)
    }

    /**
     * The curve's pieces from [from] to [to], each clipped to the span, with a box it keeps within: its chord's, grown by
     * [errorBound]. On a closed trace, or a span reaching past an open one's ends, null.
     */
    internal fun pieceBoxes(from: Double, to: Double): List<Pair<ClosedFloatingPointRange<Double>, Aabb>>? {
        val lengths = trace.lengths
        val within = from >= 0.0 && to <= lengths.last()
        if (trace.closed || from > to || !within) return null
        // A point at a knot touches both pieces.
        val first = (trace.numbers.firstKnot { it >= from } - 1).coerceAtLeast(0)
        val end = trace.numbers.firstKnot { it > to }.coerceAtMost(trace.numbers.pieceCount)
        return (first until end).map { index ->
            TraceWork.boxReads++
            maxOf(lengths[index], from)..minOf(lengths[index + 1], to) to
                Aabb.of(listOf(trace.points[index], trace.points[index + 1])).grown(errorBound)
        }
    }

    /**
     * Points found, each in a slot by its parameter: a point and its tangent are most often asked together, and the
     * faces an edit leaves alone are measured and checked again at the same parameters along the same curves.
     */
    private val found = arrayOfNulls<Found>(1 shl FOUND_SLOT_BITS)

    /** A point found at [t] with any surface parameters settled there: one object in a fixed-size slot table. */
    private class Found(val t: Double, val point: Vec3, val firstUv: Vec2? = null, val secondUv: Vec2? = null)

    /** The curve's point in the plane through the guide's point at [at], square to the guide there. */
    private fun onCurve(t: Double, at: Double, piece: TracePiece): Vec3 = onCurveSheets(t, at, piece).point

    private fun knotIndex(t: Double, piece: TracePiece): Int? = when {
        t == piece.from && piece.index < trace.numbers.count -> piece.index
        t == piece.to && piece.index + 1 < trace.numbers.count -> piece.index + 1
        else -> null
    }

    private fun onCurveSheets(t: Double, at: Double, piece: TracePiece): Found {
        val slot = slotFor(t.hashCode(), FOUND_SLOT_BITS)
        found[slot]?.takeIf { it.t == t }?.let { return it }
        val knot = knotIndex(t, piece)
        knot?.let { atKnots[it] ?: touchingEnd(it) }?.let { point ->
            return Found(t, point, knotUv(first, knot, point), knotUv(second, knot, point)).also { found[slot] = it }
        }
        TracingWork.curvePoints += 1
        val near = piece.position(at)
        val sheets = if (intoTouchingEnd(piece, near)) {
            OnSheets(nearTouching(near, piece.velocity(at)))
        } else {
            overBothFrom(near, at, piece)
                ?: foundSheetsAt(piece.index)?.let { sheet ->
                    meeting.projectionOnSheets(
                        near,
                        piece.velocity(at),
                        OnSheets(trace.points[piece.index], sheet.first, sheet.second),
                    )
                }
                ?: projectFromStart(near, at, piece)
        }
        return Found(t, sheets.point, sheets.first, sheets.second).also { entry ->
            found[slot] = entry
            knot?.let { atKnots[it] = entry.point }
        }
    }

    private fun projectFromStart(near: Vec3, at: Double, piece: TracePiece): OnSheets {
        val start = startOf(piece.index)
        val drawn = meeting.drawn?.second
        return meeting.projectionOnSheets(
            near,
            piece.velocity(at),
            OnSheets(trace.points[piece.index], start.takeIf { drawn === first }, start.takeIf { drawn === second }),
        ) ?: OnSheets(meeting.projectOnto(near, piece.velocity(at), trace.points[piece.index], start))
    }

    private fun knotUv(surface: Surface, knot: Int, point: Vec3): Vec2? {
        if (point != trace.points[knot]) return null
        return keptOn(surface)?.invoke(knot)
    }

    /**
     * Whether [near], on [piece], lies on a piece running into an end where the surfaces touch, where they still all but
     * touch: a projection onto both can slide along them there ([nearTouching]).
     */
    private fun intoTouchingEnd(piece: TracePiece, near: Vec3): Boolean {
        val end = when (piece.index) {
            0 -> 0
            trace.pieces.size - 1 -> trace.points.size - 1
            else -> return false
        }
        return touchingEnd(end) != null && meeting.crossingSine(near) < CROSSING
    }

    /**
     * The curve's point by the trace's point [near], in the plane square to [direction], where the surfaces all but touch
     * ([intoTouchingEnd]). A projection onto both is taken only within the trace's [errorBound]; past that it has slid, and
     * the trace, stepped as finely as the angle they cross at allows, is the curve, as its end knot is ([touchingEnd]). So
     * it is where [near] lies on both already, as at the end itself: no step from there finds the curve any better.
     */
    private fun nearTouching(near: Vec3, direction: Vec3): Vec3 {
        val settled = listOf(first, second).all { abs(it.signedDistance(near)) <= SETTLED * (1.0 + near.largestComponent) }
        if (settled) return near
        return meeting.projection(near, direction)?.takeIf { it.distanceTo(near) <= errorBound } ?: near
    }

    /**
     * The trace's point at knot [index] where it is an end of it at which the two surfaces all but touch, as at a corner
     * where two rounds both run out tangent to one face: square to the curve the two lie level with each other there,
     * and a projection onto both slides along them, a step over the square of the angle they cross at. The end the trace
     * came to, which it settled on or a corner it was sent to end at, is the curve's point; null where it is not such an end.
     */
    private fun touchingEnd(index: Int): Vec3? = trace.points[index].takeIf { end ->
        !trace.closed && (index == 0 || index == trace.points.size - 1) && meeting.crossingSine(end) < CROSSING
    }?.also { atKnots[index] = it }

    /**
     * The curve's point at each of its [knots], once found: a search for where it meets a surface starts from its knots
     * every time it is asked, as each trial of a move asks again of an edge it leaves where it was. Two threads may
     * both find one; either is the same.
     */
    private val atKnots: Array<Vec3?> by lazy { arrayOfNulls(trace.points.size) }

    /**
     * Each piece's start in the parameters of a surface drawn over them, found once, [NO_START] where there is none: the
     * piece's points are stepped to from there. A slot an index, and no map or lazy for each of a trace's millions of
     * pieces; two threads may both find one, the same.
     */
    private val starts: Array<Any?> by lazy { arrayOfNulls(trace.pieces.size) }

    /**
     * Where no surface is drawn over the other's parameters and either is searched over its spread, as a B-spline or its
     * offset is: each piece's start's parameters on each such surface, found once, so the piece's points are stepped to
     * along each surface's sheet from there and its start is not searched for again at every point asked (a fillet's
     * centre path, where two offset walls meet, asked for every cell that looked for where the fillet meets a face).
     * Null where the meeting has no such surfaces, or one is drawn over the other. The trace's own kept pairs
     * ([overBothFrom]) are tried first; these are for traces that kept none.
     */
    private fun foundSheetsAt(index: Int): FoundSheets? {
        if (meeting.drawn != null || !(first.followedOver || second.followedOver)) return null
        return sheetStarts[index]
            ?: trace.points[index].let { p -> FoundSheets(first.followedAt(p), second.followedAt(p)) }
                .also { sheetStarts[index] = it }
    }

    private fun Surface.followedAt(p: Vec3): Vec2? = takeIf { it.followedOver }?.parameters(p)

    /** A knot's parameters on the first surface and on the second, null on one not searched over its spread. */
    private class FoundSheets(val first: Vec2?, val second: Vec2?)

    /** [foundSheetsAt] kept for each piece; two threads may both find one, the same. */
    private val sheetStarts: Array<FoundSheets?> by lazy { arrayOfNulls(trace.pieces.size) }

    private fun startOf(index: Int): Vec2? {
        starts[index]?.let { return it as? Vec2 }
        val drawn = meeting.drawn?.second
        val found = trace.numbers.drawnAt(index).takeIf { drawnOn === drawn } ?: drawn?.parameters(trace.points[index])
        starts[index] = found ?: NO_START
        return found
    }

    /**
     * The knots strictly between [from] and [to], in order from [from], each with its parameter and its parameters on
     * [surface], where the walk that traced it followed [surface]'s sheet and kept them ([Trace.drawn]): what it found as
     * it went, nothing searched for again. A closed trace's knots are given at every turn the span runs over. Null where
     * [surface] is not the one the knots' parameters hold on, any knot in the span lacks them, or the span holds more than
     * [most]: then it is drawn as any curve is.
     */
    internal fun drawnKnots(surface: Surface, from: Double, to: Double, most: Int): List<Pair<Double, Vec2>>? {
        val kept = keptOn(surface) ?: return null
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val along = trace.numbers.along
        val turn = trace.period
        val turns = if (turn == null) 0..0 else floor(low / turn).toInt()..floor(high / turn).toInt()
        val within = turns.asSequence().flatMap { round ->
            val shift = round * (turn ?: 0.0)
            trace.numbers.innerKnots(low, high, shift).asSequence().map { index ->
                TraceWork.drawnReads++
                kept(index)?.let { along[index] + shift to it }
            }
        }.take(most + 1).toList()
        return within.takeIf { it.size <= most && null !in it }?.filterNotNull()?.let { if (from <= to) it else it.asReversed() }
    }

    /**
     * The curve's point in the plane through [near] square to the guide at [at], stepped to over both its splines'
     * parameters from those the trace kept at the knot [piece] begins at ([sheetsAt]), with neither spline searched for
     * its nearest point. Null where the trace keeps no such pair, or the steps settle on none.
     */
    private fun overBothFrom(near: Vec3, at: Double, piece: TracePiece): OnSheets? {
        // From the knot it ends at where the one it begins at has none kept, as the seed a walk set out from has not.
        val from = listOf(piece.index, trace.numbers.next(piece.index)).firstOrNull { sheetsAt(it) != null } ?: return null
        val (onFirst, onSecond) = sheetsAt(from) ?: return null
        return meeting.projectionOnSheets(near, piece.velocity(at), OnSheets(trace.points[from], onFirst, onSecond))
    }

    /** Knot [index]'s parameters on [first] and on [second], where the trace keeps both ([Trace.twin]). */
    private fun sheetsAt(index: Int): Pair<Vec2, Vec2>? {
        val drawn = trace.numbers.drawnAt(index)
        val twin = trace.numbers.twinAt(index)
        return when {
            drawn == null || twin == null -> null
            drawnOn === first && twinOn === second -> drawn to twin
            drawnOn === second && twinOn === first -> twin to drawn
            else -> null
        }
    }

    /** Knot [index]'s parameters on [surface], one of the curve's own two, where the trace keeps them there. */
    private fun keptOn(surface: Surface): ((Int) -> Vec2?)? {
        val numbers = trace.numbers
        return when {
            !numbers.drawn -> null
            (surface === drawnOn || surface == drawnOn) && (drawnOn === meeting.drawn?.second || twinOn != null) -> numbers::drawnAt
            (surface === twinOn || surface == twinOn) && numbers.twinned -> numbers::twinAt
            else -> null
        }
    }

    override fun point(t: Double): Vec3 {
        val slot = slotFor(t.hashCode(), FOUND_SLOT_BITS)
        found[slot]?.takeIf { it.t == t }?.let { return it.point }
        val at = trace.within(t)
        val piece = trace.pieceAt(at)
        return onCurve(t, at, piece)
    }

    /** The tangent's direction is the surfaces' normals crossed; its length follows from keeping in the guide's plane. */
    override fun derivative(t: Double): Vec3 {
        val at = trace.within(t)
        return derivativeOn(t, at, trace.pieceAt(at))
    }

    /**
     * The curvature vector at [t] ([curvature]): from the surfaces' bends along the tangent, or where the two all but
     * touch, as at a fillet's end where it narrows to nothing, the trace's own, its normals crossed being no way at all.
     */
    fun curvatureAt(t: Double): Vec3 {
        val at = trace.within(t)
        val piece = trace.pieceAt(at)
        val found = onCurveSheets(t, at, piece)
        val p = found.point
        val (na, nb) = first.gradientAt(p, found.firstUv) to second.gradientAt(p, found.secondUv)
        return if ((na cross nb).length <= TOUCHING_SINE * na.length * nb.length) {
            bending(piece.velocity(at), piece.acceleration(at))
        } else {
            bendingBetween(first, second, p, velocityOn(at, piece, p, na, nb).normalized())
        }
    }

    /** [derivative] at [t], [at] within the trace on its [piece]. */
    private fun derivativeOn(t: Double, at: Double, piece: TracePiece): Vec3 {
        val found = onCurveSheets(t, at, piece)
        val p = found.point
        return velocityOn(at, piece, p, first.gradientAt(p, found.firstUv), second.gradientAt(p, found.secondUv))
    }

    /** [derivative] at the curve's point [p], [at] within the trace on its [piece], where the surfaces' gradients are [na] and [nb]. */
    private fun velocityOn(at: Double, piece: TracePiece, p: Vec3, na: Vec3, nb: Vec3): Vec3 {
        val guide = piece.velocity(at)
        // Where the two all but touch, their normals crossed are rounding and no way at all: the trace's own way, which
        // it came to the point along, is the curve's there.
        if ((na cross nb).length <= TOUCHING_SINE * na.length * nb.length) return guide
        val tangent = meeting.tangentAt(p, guide, na, nb)
        return tangent * (((guide dot guide) - piece.offAlongAcceleration(at, p)) / (tangent dot guide))
    }

    /**
     * How the curve bends towards [off] at its point [p], where it runs along [velocity] and the surfaces' gradients
     * are [na] and [nb]: `off · bendingBetween(...)`, worked as numbers from each surface's bend along the velocity over
     * its length squared, with no vector made.
     */
    private fun bentToward(p: Vec3, na: Vec3, nb: Vec3, velocity: Vec3, off: Vec3): Double {
        val speed = velocity dot velocity
        val ka = first.bendAlong(p, velocity) / speed
        val kb = second.bendAlong(p, velocity) / speed
        val c = na dot nb
        val squeeze = 1.0 - c * c
        return (off dot na) * ((-ka + c * kb) / squeeze) + (off dot nb) * ((-kb + c * ka) / squeeze)
    }

    /**
     * Newton steps from the nearest chord, each no longer than the piece it starts on, and kept on an open trace. A
     * step counts how the curve bends towards [p] or away: without that a point as far off as the curve's own radius of
     * bending, as a ball's contact is from its centre's path, is closed in on by a fixed share a step and never reached.
     */
    override fun parameter(p: Vec3): Double {
        val kept = feet
        if (kept != null && kept.recent.of == p) return kept.recent.at
        if (kept?.earlier?.of == p) return kept.earlier.at
        val seed = cubicFoot(p, trace.nearest(p))
        val found = kept?.beside(p)?.takeIf { pieceOf(it) == pieceOf(seed) }?.let { closedInFrom(it, p) } ?: nearestFrom(seed, p)
        val at = trace.period?.let { wrapped(found.at, 0.0, it) } ?: found.at
        feet = Feet(Kept(p, at, found.from, apart(seed, at)), kept?.recent)
        return at
    }

    private fun pieceOf(t: Double): Int = trace.numbers.pieceIndexAt(trace.within(t))

    /** How far apart two parameters lie along the curve, the short way round a closed one. */
    private fun apart(a: Double, b: Double): Double =
        abs(trace.within(a) - trace.within(b)).let { gap -> trace.period?.let { min(gap, it - gap) } ?: gap }

    /**
     * The last two points whose parameters were asked for, with them. A surface round the curve, as a ball rolled along
     * it sweeps, is asked its distance to a point and its normal there in turn, and each asks the point's place on the
     * curve: found once, with all its steps, it is not stepped to again. One object, not a list of pairs: each point a
     * trace stepped to made a list, two pairs and a boxed number. Replaced whole, so another thread reads one or the other.
     */
    private var feet: Feet? = null

    /** The foot [at] found of the point [of], the last parameter stepped [from] to find it, and how far [off] it the cubics' foot lay. */
    private class Kept(val of: Vec3, val at: Double, val from: Double, val off: Double)

    private class Feet(val recent: Kept, val earlier: Kept?) {
        /**
         * Where the foot of the nearer of the two points to [p] was last stepped from, where [p] lies nearer that point
         * than the cubics' foot lay from its foot: steps from there start nearer [p]'s foot than the cubics' foot of
         * [p] is likely to lie, at a point of the curve already found. Null otherwise.
         */
        fun beside(p: Vec3): Double? {
            val fromRecent = recent.of.distanceTo(p)
            val fromEarlier = earlier?.of?.distanceTo(p) ?: Double.POSITIVE_INFINITY
            val nearer = if (earlier == null || fromRecent <= fromEarlier) recent else earlier
            return nearer.from.takeIf { minOf(fromRecent, fromEarlier) < nearer.off }
        }
    }

    /** A foot found [at], and the last parameter the steps to it were taken [from], where the curve's point is kept. */
    private class Foot(val at: Double, val from: Double)

    /**
     * The foot of [p] by Newton's steps from [start], where the foot of a point beside [p] was stepped from, on the piece
     * the cubics' foot of [p] lies on: the steps [nearestFrom] takes, begun nearer. Null where a step is not Newton's or
     * closes no more than the one before: the steps are then taken from the cubics' foot, as for any point. A solve
     * that closes in on a point of a pipe asks the foot of each of its last steps on the pipe's spine, a billionth of a
     * millimetre from the one before, and each took its two projections onto the spine's surfaces anew.
     */
    private fun closedInFrom(start: Double, p: Vec3): Foot? {
        var t = start
        var along = Double.POSITIVE_INFINITY
        while (true) {
            val step = stepFrom(t, p)?.takeIf { it.newton && it.along < along } ?: return null
            TraceWork.footSteps++
            if (abs(step.next - t) * step.speed <= SETTLED || step.next == t) return Foot(step.next, t)
            along = step.along
            t = step.next
        }
    }

    /**
     * A step [nearestFrom] takes from [t] to [next], the curve's point running at [speed] there, where the point's offset
     * along the curve is [along] and its distance [distance]: by Newton's method on the offset if [newton], else down the
     * distance. Where it leads is kept if the step there closes what this one was taken to close.
     */
    private class Step(val t: Double, val next: Double, val speed: Double, val newton: Boolean, val along: Double, val distance: Double) {
        /**
         * Whether [after] closes what this step was taken to close, below the least it has come to at any point kept
         * yet ([least]): not only below this step's. Steps of the two kinds take turns where the curve's speed and bend
         * change faster than a step can tell, and a step judged against the one before alone may be kept for shrinking
         * the offset along the curve while the distance grows, and the next for shrinking the distance while the offset
         * grows, round the same few points for ever. Against the least of each, a point kept once is never kept again.
         */
        fun closedBy(after: Step, least: Least): Boolean = if (newton) after.along < least.along else after.distance < least.distance
    }

    /** The least offset along the curve and the least distance of the points [nearestFrom] has kept, each of any step's. */
    private class Least(val along: Double = Double.POSITIVE_INFINITY, val distance: Double = Double.POSITIVE_INFINITY) {
        fun with(step: Step) = Least(min(along, step.along), min(distance, step.distance))
    }

    private fun nearestFrom(seed: Double, p: Vec3): Foot {
        var t = seed
        // Newton's steps on the distance, each judged by what it closes: where the curve bends away from the point, a
        // step towards the root of the offset along the curve, taken if that offset shrinks; elsewhere, past the curve's
        // own centre of bending or where the surfaces touch and the bending is not told, a step down the distance, taken
        // if the distance shrinks: each below the least of any point kept yet ([Step.closedBy]). Near the centre of
        // bending the distance barely changes along the curve, too little to tell one step from the next, while the
        // offset along it still falls to its rounding. A step that closes nothing is halved, and once a step moves the
        // point less than [SETTLED] the rest would move it less still and are not taken. Nor is one that cannot move the parameter at all: far along a long curve, as one a kilometre out, the
        // parameter's own rounding moves the point more than [SETTLED], and a step halved to under it lands back on one
        // of its ends, where it was taken from again without end (a face moved a kilometre in V8).
        var before: Step? = null
        var least = Least()
        var done = false
        while (!done) {
            val step = stepFrom(t, p)
            TraceWork.footSteps++
            val last = before
            when {
                // Where the surfaces touch, as at a canal's crease, the curve has no way to go and no step leads anywhere.
                step == null -> done = true
                last != null && !last.closedBy(step, least) -> {
                    val back = (t - last.t) / 2
                    val between = last.t + back
                    done = abs(back) * step.speed <= SETTLED || between == last.t || between == t
                    t = if (done) last.t else between
                }
                else -> {
                    before = step
                    least = least.with(step)
                    val moved = abs(step.next - t) * step.speed
                    done = moved <= SETTLED || step.next == t
                    t = step.next
                }
            }
        }
        return Foot(t, before?.t ?: t)
    }

    /**
     * Where [p]'s foot lies on the trace's own cubics, from [t]: Newton's steps on them find no point on the surfaces,
     * and leave the steps on the curve itself as near its foot as the cubics lie to the curve. Each step is kept only
     * while it is shorter than the one before, so the steps end, where they settle or stop closing in.
     */
    private fun cubicFoot(p: Vec3, t: Double): Double = generateSequence(cubicStep(p, t, Double.POSITIVE_INFINITY)) { (at, moved) ->
        cubicStep(p, at, moved).takeIf { moved > SETTLED }
    }.last().first.takeIf { onCubics(it).distanceTo(p) <= onCubics(t).distanceTo(p) } ?: t

    private fun onCubics(t: Double): Vec3 = trace.within(t).let { trace.pieceAt(it).position(it) }

    /** The Newton step on the cubics from [at], as where it leads and how far, or [at] kept where it would not be shorter than [before]. */
    private fun cubicStep(p: Vec3, at: Double, before: Double): Pair<Double, Double> {
        val within = trace.within(at)
        val piece = trace.pieceAt(within)
        val velocity = piece.velocity(within)
        val speed = velocity dot velocity
        val slope = speed - piece.offAlongAcceleration(within, p)
        val change = ((piece.position(within) - p) dot velocity) / (if (slope > 0.0) slope else speed)
        val stepped = at - change.coerceIn(-piece.length, piece.length)
        val next = if (trace.closed) stepped else stepped.coerceIn(0.0, trace.lengths.last())
        val moved = abs(next - at) * sqrt(speed)
        return if (speed > SETTLED && moved < before && moved.isFinite()) next to moved else at to 0.0
    }

    /** The step [nearestFrom] takes from [t] towards the foot of [p]; null where the curve has no way to go. */
    private fun stepFrom(t: Double, p: Vec3): Step? {
        // The piece found once a step, for the curve's point, its tangent and how far a step may go.
        val within = trace.within(t)
        val piece = trace.pieceAt(within)
        // The surfaces' gradients found once a step, for the tangent and for how the curve bends.
        val found = onCurveSheets(t, within, piece)
        val at = found.point
        val off = at - p
        val na = first.gradientAt(at, found.firstUv)
        val nb = second.gradientAt(at, found.secondUv)
        val velocity = velocityOn(within, piece, at, na, nb)
        if (!velocity.isFinite || velocity.length <= SETTLED) return null
        val bent = 1.0 + bentToward(at, na, nb, velocity, off)
        val newton = bent.isFinite() && bent > 0.0
        val rate = (velocity dot velocity) * (if (newton) bent else 1.0)
        val moved = ((off dot velocity) / rate).coerceIn(-piece.length, piece.length)
        val next = (t - moved).let { if (trace.closed) it else it.coerceIn(0.0, trace.lengths.last()) }
        return Step(t, next, velocity.length, newton, abs(off dot velocity) / velocity.length, off.length)
    }

    /**
     * The piece of this curve from [from] to [to], round a closed one as far as it runs, as a curve of its own: its knots
     * those of this curve between them, with a knot at each end, and each piece as bent as the piece of this curve it
     * lies on. A point beside the piece finds its nearest point on the piece alone, as a ball's rolled along part of a
     * path that closes round a rim, where a ball on the far side would pass through the same point of the rim. A knot no
     * further from an end than a point settles is that end: a piece of no length has no way to run.
     */
    internal fun between(from: Double, to: Double): IntersectionCurve {
        val turns =
            trace.period?.let { period -> (floor(from / period).toInt()..floor(to / period).toInt()).map { it * period } } ?: listOf(0.0)
        val ends = listOf(point(from), point(to))
        val inner = turns.flatMap { turn ->
            val start = trace.numbers.firstKnot { it + turn > from }
            val end = trace.numbers.firstKnot { it + turn >= to }
            (start until minOf(end, trace.points.size)).map { it to trace.knots[it] + turn }
        }.filter { (index, _) ->
            val knot = trace.points[index]
            ends.all { it.distanceTo(knot) > SETTLED * (1.0 + knot.largestComponent) }
        }
        val ats = listOf(from) + inner.map { it.second } + to
        val bends = ats.zipWithNext { a, b -> trace.numbers.curvatureOf(trace.numbers.pieceIndexAt(trace.within((a + b) / 2))) }
        val piece = Trace(
            listOf(ends.first()) + inner.map { trace.points[it.first] } + ends.last(),
            listOf(derivative(from).normalized()) + inner.map { trace.tangents[it.first] } + derivative(to).normalized(),
            false,
            bends,
        )
        return IntersectionCurve(first, second, piece)
    }

    /** The same curve run the other way, the surfaces it lies on taken in the other order, so that its tangent turns with it. */
    internal fun reversed(): IntersectionCurve = IntersectionCurve(second, first, trace.reversed(), drawnOn, twinOn)

    /**
     * The same curve on [first] and [second] in place of its own two surfaces, the same surfaces as values, as copies of
     * them are: its trace's knots' parameters hold on the one that stands in for the surface they held on, so the curve
     * finds every point as it did, to the last bit, whichever of the copies traced it.
     */
    internal fun onto(first: Surface, second: Surface): IntersectionCurve = IntersectionCurve(
        first,
        second,
        trace,
        standing(drawnOn, first, second),
        standing(twinOn, first, second),
    )

    /** The one of [first] and [second] that stands where [surface] stood among this curve's own two. */
    private fun standing(surface: Surface?, first: Surface, second: Surface): Surface? = when {
        surface == null -> null
        surface === this.first -> first
        surface === this.second -> second
        else -> null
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
        val inner = turns.flatMap { shift ->
            trace.numbers.innerKnots(minOf(from, to), maxOf(from, to), shift).map { index ->
                TraceWork.runReads++
                Passing(knots[index] + shift, trace.points[index], trace.tangents[index] * sense)
            }
        }.filter { (it.t - from) * (it.t - to) < 0.0 }.sortedBy { it.t * sense }
        val met = listOf(passing(from, sense)) + inner + passing(to, sense)
        val starts = generateSequence(0) { start ->
            (start + 1 until met.lastIndex).firstOrNull { (met[it].rate dot met[start].rate) < RUN_COSINE }
        }.toList()
        return (starts + met.lastIndex).zipWithNext { start, end -> Run(this, meeting, met.subList(start, end + 1)) }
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
    override fun extremes(axis: Vec3, from: Double, to: Double): List<Double> = when {
        from >= to -> emptyList()
        !from.isFinite() || !to.isFinite() ->
            if (trace.closed) super.extremes(axis, from, to) else extremesWithin(axis, from, to).filter { it > from && it < to }
        else -> extremesWithin(axis, from, to).filter { it > from && it < to }
    }

    /**
     * The extremes along an axis over a stretch, each in a slot by both: an edge on the curve asks along the same few axes,
     * over its own span, again and again; a face's scans ask along an axis of their own each, once, and push out none of
     * those for good.
     */
    private val extremesKnown = arrayOfNulls<Pair<Triple<Vec3, Double, Double>, List<Double>>>(1 shl EXTREMES_SLOT_BITS)

    private val outermostKnown = arrayOfNulls<Pair<Triple<Vec3, Double, Double>, List<Double>>>(1 shl EXTREMES_SLOT_BITS)

    private fun extremesWithin(axis: Vec3, from: Double, to: Double): List<Double> = Triple(axis, from, to).let { asked ->
        val slot = slotFor(asked.hashCode(), EXTREMES_SLOT_BITS)
        extremesKnown[slot]?.takeIf { it.first == asked }?.second
            ?: extremesAlong(axis, from, to).also { extremesKnown[slot] = asked to it }
    }

    private fun extremesAlong(axis: Vec3, from: Double, to: Double): List<Double> {
        TracingWork.extremeSearches++
        val along = shareInPlane(axis)
        if (along == 0.0) return emptyList()
        val rate = OfNumber { t -> derivative(t).normalized() dot axis }
        val whole = wholePieces(axis)
        val stretches = if (trace.closed && from.isFinite() && to.isFinite()) {
            stretchesOf(from, to)
        } else {
            stretchesInTurn(from, to, 0.0)
        }
        return stretches.flatMap { extremesOnStretch(it, axis, along, rate, whole) }
    }

    private fun extremesOnStretch(
        stretch: Triple<TracePiece, Double, Pair<Double, Double>>,
        axis: Vec3,
        along: Double,
        rate: OfNumber,
        whole: Array<List<Double>?>?,
    ): List<Double> {
        val (piece, shift, ends) = stretch
        val (start, end) = ends
        val isWhole = start == piece.from + shift && end == piece.to + shift
        val cached = if (whole != null && isWhole) whole[piece.index] else null
        if (cached != null) return cached.map { it + shift }
        val low = if (start > piece.from + shift) start to rate(start) else start to (piece.start.tangent dot axis)
        val high = if (end < piece.to + shift) end to rate(end) else end to (piece.end.tangent dot axis)
        val share = (end - start) / piece.length
        return rootsOfRate(low, high, piece.bend * along * share, piece.length * share * ARC_PER_CHORD, rate = rate).also { roots ->
            if (whole != null && isWhole) whole[piece.index] = roots.map { it - shift }
        }
    }

    /**
     * Of the extremes from [from] to [to] along each axis, at least those that reach further than any other point of the
     * stretch, either way. Each stretch of a piece is searched only while its points may reach past the furthest point
     * found yet: they keep within its ends' levels and as far again as it may bulge from its chord, a quarter of its arc
     * times its turn, and no further than its arc's half, nor than its arc times its least end's rate and its turn.
     * Every knot in the stretch is a point found from the start. A closed level curve, all but square to an axis, whose
     * tangent turns along the axis by a millionth of what its bend allows, had each of its pieces halved to the
     * nanometre to find where it turns, though none reached past the rest: one face moved on a beer bottle asked 4.5
     * million tangents of a circle 14 mm across.
     */
    override fun outermost(axes: List<Vec3>, from: Double, to: Double): List<Double> = if (from.isFinite() && to.isFinite() && from < to) {
        axes.flatMap { outermostAlong(it, from, to) }
    } else {
        super.outermost(axes, from, to)
    }

    private fun outermostAlong(axis: Vec3, from: Double, to: Double): List<Double> {
        val asked = Triple(axis, from, to)
        val slot = slotFor(asked.hashCode(), EXTREMES_SLOT_BITS)
        val cached = extremesKnown[slot]?.takeIf { it.first == asked }?.second?.filter { it > from && it < to }
            ?: outermostKnown[slot]?.takeIf { it.first == asked }?.second
        if (cached != null) return cached
        val along = shareInPlane(axis)
        if (along == 0.0) return emptyList()
        val search = Outermost(axis)
        val known = wholePieces(axis)
        val stretches = stretchesOf(from, to).onEach { search.read(it.third) }
        val found = stretches.flatMap { (piece, shift, ends) ->
            val isWhole = ends.first == piece.from + shift && ends.second == piece.to + shift
            known?.get(piece.index)?.takeIf { isWhole }?.map { it + shift } ?: search.within(piece, shift, ends, along).also { roots ->
                if (search.pieceWhole && isWhole && known != null) known[piece.index] = roots.map { it - shift }
            }
        }
        val reached = if (search.whole) found else found + search.reached().filter { it !in found }
        val inside = reached.filter { it > from && it < to }
        // Where no stretch was left unsearched, these are all the extremes there, as [extremes] would find them.
        if (search.whole) extremesKnown[slot] = asked to found else outermostKnown[slot] = asked to inside
        return inside
    }

    /**
     * How much of [axis] lies along a plane the curve lies in, where one of its surfaces is one, as the most its tangent's
     * share along the axis turns for each radian it bends; all of it where neither is a plane.
     */
    private fun shareInPlane(axis: Vec3): Double =
        listOf(first, second).filterIsInstance<Plane>().minOfOrNull { (it.frame.z cross axis).length / axis.length } ?: 1.0

    /**
     * The trace's pieces over [from] to [to], each with the whole turns it is moved on by, on a closed trace, and the
     * stretch of it within the span; every end's level along the axis is read before any piece is searched.
     */
    private fun stretchesOf(from: Double, to: Double): List<Triple<TracePiece, Double, Pair<Double, Double>>> {
        val period = trace.period
        val shifts = if (period == null) listOf(0.0) else (floor(from / period).toInt()..floor(to / period).toInt()).map { it * period }
        return shifts.flatMap { shift -> stretchesInTurn(from, to, shift) }
    }

    private fun stretchesInTurn(from: Double, to: Double, shift: Double): List<Triple<TracePiece, Double, Pair<Double, Double>>> {
        val first = (trace.numbers.firstKnot { it + shift > from } - 1).coerceAtLeast(0)
        val end = trace.numbers.firstKnot { it + shift >= to }.coerceAtMost(trace.numbers.pieceCount)
        return (first until end).map { index ->
            TraceWork.stretchReads++
            val piece = trace.pieces[index]
            Triple(piece, shift, maxOf(piece.from + shift, from) to minOf(piece.to + shift, to))
        }
    }

    /** A search along [axis] for the extremes that reach past the highest and lowest points found yet ([outermost]). */
    private inner class Outermost(private val axis: Vec3) {
        private val levels = LinkedHashMap<Double, Double>()
        private var most = Double.NEGATIVE_INFINITY
        private var least = Double.POSITIVE_INFINITY
        private var mostAt = Double.NaN
        private var leastAt = Double.NaN

        /** Whether no stretch searched yet was left as reaching no further, and whether none of the last piece was. */
        var whole = true
        var pieceWhole = true

        /** The parameters where the highest and lowest levels seen were read, so a pruned stretch never drops them. */
        fun reached(): List<Double> = listOf(mostAt, leastAt).filter { !it.isNaN() }.distinct()

        private fun level(t: Double): Double = levels.getOrPut(t) { point(t) dot axis }.also {
            if (it > most) {
                most = it
                mostAt = t
            }
            if (it < least) {
                least = it
                leastAt = t
            }
        }

        private val rate = OfNumber { t -> derivative(t).normalized().dot(axis).also { level(t) } }

        /** Whether a stretch from [low] to [high], turning by [bend] along the axis over its [arc], may reach past the points found. */
        private fun reaches(low: Double, high: Double, bend: Double, arc: Double, slope: Double): Boolean {
            val bulge = minOf(arc * bend / 4, arc / 2, arc * (slope + bend))
            val a = level(low)
            val b = level(high)
            val reaches = max(a, b) + bulge > most || min(a, b) - bulge < least
            if (!reaches) {
                whole = false
                pieceWhole = false
            }
            return reaches
        }

        /** The extremes of [piece], moved on by [shift], within [ends], that may reach past the points found. */
        fun within(piece: TracePiece, shift: Double, ends: Pair<Double, Double>, along: Double): List<Double> {
            val (low, high) = ends
            val lowRate = if (low > piece.from + shift) rate(low) else piece.start.tangent dot axis
            val highRate = if (high < piece.to + shift) rate(high) else piece.end.tangent dot axis
            val share = (high - low) / piece.length
            val arc = piece.length * share * ARC_PER_CHORD
            pieceWhole = true
            return rootsOfRate(low to lowRate, high to highRate, piece.bend * along * share, arc, matters = ::reaches, rate = rate)
        }

        /** Reads the level at each of [ends] before any stretch is searched, so the first are judged by them all. */
        fun read(ends: Pair<Double, Double>) {
            level(ends.first)
            level(ends.second)
        }
    }

    /**
     * The extremes of each whole piece of the trace along a coordinate axis, as each is found: the edges a cut splits
     * the curve into each ask after their own span, and every piece they hold whole is the same piece as before. Null
     * for any other axis.
     */
    private fun wholePieces(axis: Vec3): Array<List<Double>?>? {
        val slot = when (axis) {
            Vec3.X -> 0
            Vec3.Y -> 1
            Vec3.Z -> 2
            else -> return null
        }
        return piecesKnown[slot] ?: arrayOfNulls<List<Double>>(trace.pieces.size).also { piecesKnown[slot] = it }
    }

    private val piecesKnown = arrayOfNulls<Array<List<Double>?>>(3)

    /**
     * The places strictly between [from] and [to] that split the curve into stretches each crossing a plane, of
     * [normal] and signed distance [offset], at most once: the extremes along [normal] of the pieces the plane may pass,
     * and those pieces' ends. A piece lies within [errorBound] of its chord, so one whose chord keeps further than that to
     * one side of the plane has no point on it, and no extreme of it matters: the stretch it lies in keeps to that side.
     */
    internal fun stopsAcross(normal: Vec3, offset: (Vec3) -> Double, from: Double, to: Double): List<Double> {
        if (from >= to) return emptyList()
        val reach = errorBound * (abs(normal.x) + abs(normal.y) + abs(normal.z))
        val along = listOf(first, second).filterIsInstance<Plane>().minOfOrNull { (it.frame.z cross normal).length / normal.length } ?: 1.0
        val rate = OfNumber { t -> derivative(t).normalized() dot normal }
        val shifts = trace.period?.let { period -> floor(from / period).let { turns -> listOf(turns * period, (turns + 1) * period) } }
            ?: listOf(0.0)
        // Only chords whose boxes reach near the plane are read: the rest keep to one side of it, as their ends do.
        val near = trace.chords.whereProjected(normal) { x, y, z, across ->
            abs(offset(Vec3(x, y, z))) <= across + reach + Tolerance.DEFAULT.linear
        }.map { trace.pieces[it] }
        val stops = shifts.flatMap { shift ->
            near.filter { it.to + shift > from && it.from + shift < to }.flatMap { piece ->
                TraceWork.piecesAcross++
                val (before, after) = offset(piece.start.point) to offset(piece.end.point)
                if (min(before, after) > reach || max(before, after) < -reach) return@flatMap emptyList()
                val low = maxOf(piece.from + shift, from)
                val high = minOf(piece.to + shift, to)
                val lowRate = if (low > piece.from + shift) rate(low) else piece.start.tangent dot normal
                val highRate = if (high < piece.to + shift) rate(high) else piece.end.tangent dot normal
                val share = (high - low) / piece.length
                val turns = if (along == 0.0) {
                    emptyList()
                } else {
                    val arc = piece.length * share * ARC_PER_CHORD
                    rootsOfRate(low to lowRate, high to highRate, piece.bend * along * share, arc, rate = rate)
                }
                listOf(low) + turns + high
            }
        }
        return stops.filter { it > from && it < to }.distinct().sorted()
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

        /** A step along the curve that moves its point less than this, in millimetres, a thousandth of a nanometre, settles it. */
        const val SETTLED = 1e-12

        const val FOUND_SLOT_BITS = 6
        const val EXTREMES_SLOT_BITS = 5

        /** What a piece's slot of [starts] holds where its start has no parameters. */
        val NO_START = Any()

        /** The cosine of [RUN_TURN]. */
        val RUN_COSINE = cos(RUN_TURN)
    }
}

/** [gradient] at [p], reading from [uv] where the point's parameters on a B-spline or its offset are known. */
private fun Surface.gradientAt(p: Vec3, uv: Vec2?): Vec3 = when {
    uv == null -> gradient(p)
    this is BSplineSurface -> {
        TracingWork.gradients++
        distanceGradient(p, uv = uv)
    }
    this is OffsetSurface -> {
        TracingWork.gradients++
        normal(uv)
    }
    else -> gradient(p)
}

/**
 * Whether [other] is this very curve, or one that runs through the same points at the same parameters: a copy moved as
 * this one was, as a moved body's pipe and the edge along it each move their own copy of one spine. Its knots and
 * tangents are the same to the last bit.
 */
internal fun IntersectionCurve.runsAs(other: Curve): Boolean = other === this ||
    (other is IntersectionCurve && trace.numbers.let { mine -> other.trace.numbers.sameKnotsAs(mine) })

private fun TraceNumbers.sameKnotsAs(other: TraceNumbers): Boolean = closed == other.closed && count == other.count &&
    (0 until count).all { index ->
        (0 until TraceNumbers.AXES).all {
            coordinate(index, it) == other.coordinate(index, it) &&
                headingOf(index, it) == other.headingOf(index, it)
        }
    }

/** As far as a run's tangent may turn at a knot from the way the run sets out: half a radian, well short of square to it. */
private const val RUN_TURN = 0.5

/**
 * A point a curve passes at its parameter [t], and its [rate]: how fast it moves there in the measure it is summed along.
 * [own] says the point is the curve's at [t]; a way across from a curve's end to its vertex is summed as at that end,
 * and its points are not.
 */
internal class Passing(val t: Double, val point: Vec3, val rate: Vec3, val own: Boolean = true)

/**
 * A stretch of a curve where two surfaces meet whose tangent keeps near the way it sets out, through the [knots] it
 * passes. A point of it is told by its mark, how far along that way it lies from the first: the curve is as smooth in
 * that measure as its surfaces are, where its own parameter has a joint at each knot of its trace.
 */
internal class Run(private val curve: IntersectionCurve, private val meeting: Meeting, val knots: List<Passing>) {
    private val direction = knots.first().rate

    /**
     * How far the curve may lie from a chord at one mark, square to [direction]: the trace's bound from the trace, and
     * again where a chord ends on the curve between two of its knots, both aslant by up to [RUN_TURN].
     */
    private val stray = 2.0 * curve.errorBound / cos(RUN_TURN)

    /** The mark of each knot. */
    val marks: List<Double> = knots.map { (it.point - knots.first().point) dot direction }

    /**
     * The run's point at [mark], found from the chord between the knots either side of it, with its rate along the marks.
     * Beside a point where the surfaces touch, a projection from the chord may come to another branch through it, past
     * the trace's [IntersectionCurve.errorBound], or to the touching point itself where the normals cross to nothing:
     * the point is then the curve's own.
     */
    fun at(mark: Double): Passing {
        val index = marks.binarySearch(mark).let { if (it >= 0) it else -it - 2 }.coerceIn(0, marks.size - 2)
        val (from, to) = knots[index] to knots[index + 1]
        val share = (marks[index + 1] - marks[index]).let { if (it == 0.0) 0.0 else (mark - marks[index]) / it }
        val near = from.point + (to.point - from.point) * share
        val p = meeting.projection(near, direction, from.point)?.takeIf { it.distanceTo(near) <= stray }
        val rate = p?.let(::rateAt) ?: return onCurve(index, mark)
        return Passing(from.t + (to.t - from.t) * share, p, rate)
    }

    private fun rateAt(p: Vec3): Vec3? {
        val na = meeting.first.gradient(p)
        val nb = meeting.second.gradient(p)
        if ((na cross nb).length <= TOUCHING_SINE * na.length * nb.length) return null
        val tangent = meeting.tangentAt(p, direction, na, nb)
        val along = tangent dot direction
        return if (along > 0.0) tangent / along else null
    }

    // The trace turns less than a right angle along a run, so its projected mark brackets exactly one parameter.
    private fun onCurve(index: Int, mark: Double): Passing {
        val a = knots[index].t
        val b = knots[index + 1].t
        val error = OfNumber { ((curve.point(it) - knots.first().point) dot direction) - mark }
        val t = monotoneRoot(error, a, b, marks[index] - mark, marks[index + 1] - mark)
        val rate = curve.derivative(t)
        return Passing(t, curve.point(t), rate / (rate dot direction))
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
 *
 * A half is given half the bend, or, where a caller can bound the turn over any stretch ([turn]) and the half may still
 * turn more than [REBOUND_TURN], what [turn] bounds over the half alone where that is less. A bend taken over a whole
 * piece holds every part of it to the piece's sharpest place; halved alike, a span turning a hundred thousand times less
 * than its bound keeps that many of its parts at every halving, as a fillet's corner whose centres pass the axis of the
 * round beside it did, and ran out of memory.
 */
internal fun rootsOfRate(
    from: Pair<Double, Double>,
    to: Pair<Double, Double>,
    bend: Double,
    arc: Double = Double.POSITIVE_INFINITY,
    turn: ((Double, Double) -> Double)? = null,
    matters: ((Double, Double, Double, Double, Double) -> Boolean)? = null,
    rate: OfNumber,
): List<Double> {
    // A turn with no bound prunes no span and ends no halving: the search would not end.
    if (!bend.isFinite()) {
        fail(FailureKind.LIMIT_EXCEEDED, "where a curve turns back along a direction is not found where its turning has no bound")
    }
    val changes = (from.second <= 0.0) != (to.second <= 0.0)
    return when {
        !changes && abs(from.second) + abs(to.second) > bend -> emptyList()
        // Where only extremes that may reach past the points found are wanted, a span whose points cannot holds none of them.
        matters?.invoke(from.first, to.first, bend, arc, min(abs(from.second), abs(to.second))) == false -> emptyList()
        // By the rates the change was read from: read again, a rate of next to nothing may fall the other side of it.
        bend <= ROOT_BEND -> if (changes) listOf(monotoneRoot(rate, from.first, to.first, from.second, to.second)) else emptyList()
        // Flat: its ends stand for its extremes, its middle for one where the rate changes sign.
        (min(abs(from.second), abs(to.second)) + bend) * arc <= FLAT_LENGTH ->
            if (changes) listOf((from.first + to.first) / 2) else emptyList()
        else -> {
            stillWanted()
            val middle = (from.first + to.first) / 2
            if (middle <= from.first || middle >= to.first) return if (changes) listOf(middle) else emptyList()
            val atMiddle = middle to rate(middle)
            if (abs(from.second) <= FLAT_RATE && abs(atMiddle.second) <= FLAT_RATE && abs(to.second) <= FLAT_RATE) {
                listOf(middle)
            } else {
                val half = { a: Double, b: Double ->
                    turn?.takeIf { bend / 2 > REBOUND_TURN }?.let { minOf(bend / 2, it(a, b)) } ?: (bend / 2)
                }
                rootsOfRate(from, atMiddle, half(from.first, middle), arc / 2, turn, matters, rate) +
                    rootsOfRate(atMiddle, to, half(middle, to.first), arc / 2, turn, matters, rate)
            }
        }
    }
}

/** A turn past which a halved span's bend is bounded again over the half alone, where its caller can: a radian. */
private const val REBOUND_TURN = 1.0

/** A turn small enough that the rate of a tangent along a span changes sign at most once. */
private const val ROOT_BEND = 1e-6

/** A share of a unit tangent along a direction this small is nothing: a traced tangent is known no closer. */
private const val FLAT_RATE = 1e-9

/** How far along a direction a span may stray and be flat along it: a hundredth of the model's resolution. */
private const val FLAT_LENGTH = 1e-9

/** A point of a traced curve with its unit tangent. */
internal class Knot(val point: Vec3, val tangent: Vec3)

// Shift the knot before comparing so repeated turns use the same rounding as their points.
private fun TraceNumbers.innerKnots(low: Double, high: Double, shift: Double): IntRange {
    val first = firstKnot { it + shift > low }
    val end = firstKnot { it + shift >= high }
    return first until minOf(count, end)
}

/**
 * A trace's knots, tangents, chord lengths, bends and parameters on a surface drawn over them, as plain numbers: a
 * knot's three coordinates and its tangent's side by side, and no object for a knot, a piece or a length. A branch
 * where threads touch has millions of pieces, and the RC buggy's traces, kept as vectors, knots, pieces and boxed
 * lengths, held 3.6 GB of its 4 GB live heap (2026-11-24).
 */
internal class TraceNumbers(
    private val at: DoubleArray,
    private val heading: DoubleArray,
    val closed: Boolean,
    private val bends: DoubleArray,
    private val sheet: DoubleArray?,
    private val twinSheet: DoubleArray? = null,
) {
    /** How many knots it has. */
    val count: Int = at.size / AXES

    val pieceCount: Int get() = if (closed) count else count - 1

    /** Whether its knots' parameters on a surface drawn over them are kept. */
    val drawn: Boolean get() = sheet != null

    fun next(index: Int) = (index + 1) % count

    /** Coordinate [axis] of knot [index]. */
    fun coordinate(index: Int, axis: Int): Double = at[index * AXES + axis]

    /** Coordinate [axis] of knot [index]'s tangent. */
    fun headingOf(index: Int, axis: Int): Double = heading[index * AXES + axis]

    fun point(index: Int) = Vec3(at[index * AXES], at[index * AXES + 1], at[index * AXES + 2])

    fun tangent(index: Int) = Vec3(heading[index * AXES], heading[index * AXES + 1], heading[index * AXES + 2])

    /** Knot [index]'s parameters on the surface drawn over them, where known. */
    fun drawnAt(index: Int): Vec2? = sheet?.let { uv -> uv[index * 2].takeIf { !it.isNaN() }?.let { Vec2(it, uv[index * 2 + 1]) } }

    /** Whether its knots' parameters on the other surface its curve meets are kept too ([twinAt]). */
    val twinned: Boolean get() = twinSheet != null

    /** Knot [index]'s parameters on the other surface, where a walk over both kept them ([Trace.twin]). */
    fun twinAt(index: Int): Vec2? = twinSheet?.let { uv -> uv[index * 2].takeIf { !it.isNaN() }?.let { Vec2(it, uv[index * 2 + 1]) } }

    /** Chord lengths from the first knot to each knot, and to the first again on a closed trace. */
    val along: DoubleArray = DoubleArray(pieceCount + 1).also { sums ->
        for (index in 0 until pieceCount) sums[index + 1] = sums[index] + point(index).distanceTo(point(next(index)))
    }

    /** The curvature bound of piece [index]. */
    fun curvatureOf(index: Int): Double = bends[index]

    fun chordTree() = BoxTree(List(pieceCount) { Aabb.of(listOf(point(it), point(next(it)))) }, bends)

    inline fun firstKnot(atOrAfter: (Double) -> Boolean): Int {
        var low = 0
        var high = along.size
        while (low < high) {
            val middle = (low + high).ushr(1)
            if (atOrAfter(along[middle])) high = middle else low = middle + 1
        }
        return low
    }

    /** The most any piece bends. */
    val mostBent: Double = bends.max()

    /** The bends, a list made as it is asked. */
    val curvatures: List<Double> get() = bends.toList()

    /** The piece last looked up, tried first with its neighbours so sequential reads skip binary search. */
    @Volatile
    internal var lastPiece: Int = 0

    companion object {
        const val AXES = 3
    }
}

/** Knot [index] with its tangent. */
private fun TraceNumbers.knot(index: Int): Knot = Knot(point(index), tangent(index))

private fun TraceNumbers.pieceHolds(index: Int, t: Double): Boolean {
    if (index !in 0 until pieceCount || t < along[index]) return false
    return t < along[index + 1] || (index == pieceCount - 1 && t == along[index + 1])
}

/** The piece holding [t], a parameter within the trace; outside an open trace, its end piece. */
private fun TraceNumbers.pieceIndexAt(t: Double): Int {
    val h = lastPiece
    return when {
        pieceHolds(h, t) -> h
        pieceHolds(h + 1, t) -> (h + 1).also { lastPiece = it }
        pieceHolds(h - 1, t) -> (h - 1).also { lastPiece = it }
        else -> {
            TraceWork.pieceSearches++
            searched(along, t, pieceCount + 1).let { if (it >= 0) it else -it - 2 }
                .coerceIn(0, pieceCount - 1).also { lastPiece = it }
        }
    }
}

/** As [List.binarySearch] over the first [size] of [sorted], in the same steps, reading numbers that are never boxed. */
internal fun searched(sorted: DoubleArray, t: Double, size: Int): Int {
    var low = 0
    var high = size - 1
    while (low <= high) {
        val middle = (low + high).ushr(1)
        val order = sorted[middle].compareTo(t)
        when {
            order < 0 -> low = middle + 1
            order > 0 -> high = middle - 1
            else -> return middle
        }
    }
    return -(low + 1)
}

/** [index] itself, where it is one of [size]. */
private fun checked(index: Int, size: Int): Int = index.also { if (it !in 0 until size) throw IndexOutOfBoundsException("$it of $size") }

/**
 * A traced branch: [points] on both surfaces in order along it, their unit [tangents], and for each piece between two
 * knots a proven bound on the curve's curvature. A closed trace runs from its last knot back to its first. Kept as
 * [numbers]; its points, tangents, lengths and pieces are read as lists, each made as it is read.
 */
internal class Trace private constructor(internal val numbers: TraceNumbers) {
    constructor(
        points: List<Vec3>,
        tangents: List<Vec3>,
        closed: Boolean,
        curvatures: List<Double>,
        /**
         * The parameters of each knot on the surface drawn over them its curve meets ([Meeting.drawn]), as the walk that
         * traced it followed that surface's sheet, where known; the curve names that surface. A surface that lies on itself
         * along a line, as a coil whose turns touch, has two sheets there, and the nearest point to a knot beside that line
         * is on either.
         */
        drawn: List<Vec2?>? = null,
        /**
         * The parameters of each knot on the other surface, where both are drawn over parameters and the walk followed
         * both sheets: the curve names that surface too ([IntersectionCurve]). Only with [drawn].
         */
        twin: List<Vec2?>? = null,
    ) : this(
        TraceNumbers(
            coordinates(points.also { require(it.size >= 2 && tangents.size == it.size) { "a trace needs two knots with tangents" } }),
            coordinates(tangents),
            closed,
            curvatures.toDoubleArray().also {
                require(it.size == if (closed) points.size else points.size - 1) { "a trace needs a curvature bound per piece" }
            },
            drawn?.let { sheetOf(it, points.size) },
            twin?.takeIf { drawn != null }?.let { sheetOf(it, points.size) },
        ),
    )

    val closed: Boolean get() = numbers.closed

    val points: List<Vec3> = object : AbstractList<Vec3>() {
        override val size: Int get() = numbers.count

        override fun get(index: Int): Vec3 = numbers.point(checked(index, numbers.count))
    }

    val tangents: List<Vec3> = object : AbstractList<Vec3>() {
        override val size: Int get() = numbers.count

        override fun get(index: Int): Vec3 = numbers.tangent(checked(index, numbers.count))
    }

    val drawn: List<Vec2?>? = if (!numbers.drawn) {
        null
    } else {
        object : AbstractList<Vec2?>() {
            override val size: Int get() = numbers.count

            override fun get(index: Int): Vec2? = numbers.drawnAt(checked(index, numbers.count))
        }
    }

    /** The knots' parameters on the other surface, where kept ([TraceNumbers.twinAt]). */
    val twin: List<Vec2?>? = if (!numbers.twinned) {
        null
    } else {
        object : AbstractList<Vec2?>() {
            override val size: Int get() = numbers.count

            override fun get(index: Int): Vec2? = numbers.twinAt(checked(index, numbers.count))
        }
    }

    /** Chord lengths from the first knot to each knot, and to the first again on a closed trace. */
    val lengths: List<Double> = object : AbstractList<Double>() {
        override val size: Int get() = numbers.pieceCount + 1

        override fun get(index: Int): Double = numbers.along[checked(index, numbers.pieceCount + 1)]
    }

    /** The parameters of the knots: on a closed trace the length back to the first is none. */
    val knots: List<Double> = object : AbstractList<Double>() {
        override val size: Int get() = numbers.count

        override fun get(index: Int): Double = numbers.along[checked(index, numbers.count)]
    }

    val period: Double? = numbers.along[numbers.pieceCount].takeIf { closed }

    val pieces: List<TracePiece> = object : AbstractList<TracePiece>() {
        override val size: Int get() = numbers.pieceCount

        override fun get(index: Int): TracePiece = TracePiece(numbers, checked(index, numbers.pieceCount), numbers.next(index))
    }

    /** The largest distance from a chord to its arc: the sagitta of a circle of the bounding curvature over the chord. */
    val errorBound: Double
    val regularChords: Boolean

    init {
        var most = Double.NEGATIVE_INFINITY
        var regular = true
        for (index in 0 until numbers.pieceCount) {
            val start = numbers.along[index]
            val length = numbers.along[index + 1] - start
            val curvature = numbers.curvatureOf(index)
            most = maxOf(most, sagitta(curvature, length))
            val squared = length * length
            // The largest parameter reconstructed by chordDistance must still give a share no greater than one.
            val bounded = squared > 0.0 && squared.isFinite() && start + length - start <= length
            regular = regular && bounded && curvature * length * ARC_PER_CHORD <= PIECE_BEND
        }
        errorBound = most
        regularChords = regular
    }

    val leastRadius: Double = 1.0 / max(numbers.mostBent, Double.MIN_VALUE)

    /** The most the pieces bend whose chords pass within [within] of [p] and as far again as the curve keeps to them: nothing where none. */
    fun curvatureNear(p: Vec3, within: Double): Double = chords.largest(p, within + errorBound) { curvatureRead(it) } ?: 0.0

    private fun curvatureRead(index: Int): Double {
        TraceWork.bendsRead++
        return numbers.curvatureOf(index)
    }

    /** The most the pieces bend that the parameters from [from] to [to] run over, wrapped on a closed trace; all of it where that wraps round. */
    fun curvatureOver(from: Double, to: Double): Double {
        val (low, high) = within(minOf(from, to)) to within(maxOf(from, to))
        val wraps = period != null && (high < low || maxOf(from, to) - minOf(from, to) >= checkNotNull(period))
        if (wraps) return numbers.mostBent
        val start = maxOf(0, numbers.firstKnot { it >= low } - 1)
        val end = minOf(numbers.pieceCount, numbers.firstKnot { it > high })
        return (start until end).maxOfOrNull(::curvatureRead) ?: curvatureRead(numbers.pieceIndexAt(low))
    }

    /** [t] itself, wrapped on a closed trace. */
    fun within(t: Double): Double = period?.let { wrapped(t, 0.0, it) } ?: t

    /** The piece holding [at], a parameter [within] the trace; outside an open trace, its end piece. */
    fun pieceAt(at: Double): TracePiece = numbers.pieceIndexAt(at).let { TracePiece(numbers, it, numbers.next(it)) }

    /** The chords' boxes, so the pieces near a point are found without reading every one. */
    internal val chords: BoxTree by lazy { numbers.chordTree() }

    // A surviving cell asks for its foot at the same point the clearance check measured.
    private class Chord(val point: Vec3, val index: Int)

    private var measured: Chord? = null

    internal fun closest(p: Vec3): Int {
        measured?.takeIf { it.point == p }?.let { return it.index }
        val index = chords.nearest(p) { pieces[it].chordDistance(p) } ?: 0
        measured = Chord(p, index)
        return index
    }

    fun nearest(p: Vec3): Double = pieces[closest(p)].chordParameter(p)

    /** Whether a chord passes within [within] of [p]. */
    fun passes(p: Vec3, within: Double): Boolean = chords.holding(p, within).any { pieces[it].chordDistance(p) <= within }

    fun transformed(transform: Transform) =
        Trace(points.map(transform::point), tangents.map(transform::direction), closed, numbers.curvatures)

    /** Grown by [by]: its knots moved, its tangents as they were, its bends the less as it is the larger. */
    fun grown(by: Similarity) = Trace(points.map(by::point), tangents, closed, numbers.curvatures.map { it / by.factor })

    /** The same branch run the other way: on a closed trace the piece back from the first knot to the last stays last. */
    fun reversed(): Trace {
        val curvatures = numbers.curvatures
        return Trace(
            points.reversed(),
            tangents.reversed().map { it * -1.0 },
            closed,
            if (closed) curvatures.dropLast(1).reversed() + curvatures.last() else curvatures.reversed(),
            drawn?.reversed(),
            twin?.reversed(),
        )
    }

    private companion object {
        /** Knots' parameters on a surface as numbers, two a knot, NaN where one is not known. */
        fun sheetOf(all: List<Vec2?>, count: Int): DoubleArray {
            require(all.size == count) { "a trace's knots' parameters are one a knot" }
            return DoubleArray(all.size * 2) { all[it / 2]?.let { uv -> if (it % 2 == 0) uv.x else uv.y } ?: Double.NaN }
        }

        fun coordinates(of: List<Vec3>): DoubleArray = DoubleArray(of.size * TraceNumbers.AXES).also { all ->
            of.forEachIndexed { index, p ->
                all[index * TraceNumbers.AXES] = p.x
                all[index * TraceNumbers.AXES + 1] = p.y
                all[index * TraceNumbers.AXES + 2] = p.z
            }
        }
    }
}

/** The work traces are asked for, counted the same on every machine. */
internal object TraceWork {
    /** How many knots or pieces of a trace were read to bound a stretch. */
    var boxReads = 0L

    /** How many knots were read for runs along a stretch. */
    var runReads = 0L

    /** How many pieces were read for extremes along a stretch. */
    var stretchReads = 0L

    /** How many knots were read to draw a stretch. */
    var drawnReads = 0L

    /** How many times a point has been measured against a chord. */
    var chordsRead: Long = 0L

    /** How many binary searches [TraceNumbers.pieceIndexAt] fell back to past its last-piece hint. */
    var pieceSearches: Long = 0L

    var bendsRead: Long = 0L

    /** How many steps were taken towards the feet of points on traced curves ([IntersectionCurve.parameter]). */
    var footSteps: Long = 0L

    /** How many pieces were read for where a plane may cross them ([IntersectionCurve.stopsAcross]). */
    var piecesAcross: Long = 0L

    /** How many pieces of a pipe's traced spine had their surfaces' bends read to bound the pipe's bend ([ringBound]). */
    var ringPieces: Long = 0L

    /** How many knots of a pipe's traced spine had their surfaces' normals read to bound the pipe's bend ([ringBound]). */
    var ringKnots: Long = 0L
}

/** The distance from [p] to the nearest chord: the trace's own points lie no further than its error bound off their chords. */
internal fun Trace.locate(t: Double): Pair<Double, TracePiece> = within(t).let { it to pieceAt(it) }

internal fun Trace.chordsDistance(p: Vec3): Double = pieces[closest(p)].chordDistance(p)

/** The sagitta of an arc of [curvature] over a chord of [length]. */
internal fun sagitta(curvature: Double, length: Double): Double {
    val radius = 1.0 / curvature
    val half = length / 2
    return if (curvature <= 0.0) 0.0 else radius - sqrt(max(0.0, radius * radius - half * half))
}

/**
 * Piece [index] of [trace], between its knot [index] and its knot [ends], over the parameters between their lengths,
 * with a proven bound on the curve's [curvature] along it. Its cubic, in Bézier form with control points a third of the
 * chord along each knot's tangent, only guides projection onto the curve. It reads its trace's numbers as it is asked
 * and keeps none of its own.
 */
internal class TracePiece(private val trace: TraceNumbers, val index: Int, private val ends: Int) {
    val from: Double get() = trace.along[index]
    val to: Double get() = trace.along[index + 1]
    val length: Double get() = to - from
    val curvature: Double get() = trace.curvatureOf(index)

    /** Its first knot, made as it is asked. */
    val start: Knot get() = trace.knot(index)

    /** Its last knot, made as it is asked. */
    val end: Knot get() = trace.knot(ends)

    /** How far the tangent turns over the piece, at most. */
    val bend: Double get() = curvature * length * ARC_PER_CHORD

    // Its cubic's control points [point], a coordinate at a time, and their differences, worked out as they are read and
    // never kept: a branch where threads touch has millions of pieces, and the points and differences each kept, nine
    // vectors in three lists, held more than half of the RC buggy's 6.9 GB heap (2026-11-19). The same sums as were kept.
    private fun control(point: Int, axis: Int): Double = when (point) {
        0 -> trace.coordinate(index, axis)
        1 -> trace.coordinate(index, axis) + trace.headingOf(index, axis) * (length / CUBIC)
        2 -> trace.coordinate(ends, axis) - trace.headingOf(ends, axis) * (length / CUBIC)
        else -> trace.coordinate(ends, axis)
    }

    // From the headings themselves, not as a difference of control points: on a piece shorter than its knots' coordinates
    // resolve, the first two points round to one, and the curve had no direction at its end where two surfaces touch.
    private fun firstDifference(point: Int, axis: Int): Double = when (point) {
        0 -> trace.headingOf(index, axis) * (length / CUBIC)
        1 -> chord(axis) - (trace.headingOf(index, axis) + trace.headingOf(ends, axis)) * (length / CUBIC)
        else -> trace.headingOf(ends, axis) * (length / CUBIC)
    }

    private fun secondDifference(point: Int, axis: Int): Double =
        (control(point + 2, axis) - control(point + 1, axis)) - (control(point + 1, axis) - control(point, axis))

    private fun fraction(t: Double) = (t - from) / length

    fun position(t: Double): Vec3 = fraction(t).let { s ->
        Vec3(
            casteljau(CONTROLS, s) { control(it, X) },
            casteljau(CONTROLS, s) { control(it, Y) },
            casteljau(CONTROLS, s) { control(it, Z) },
        )
    }

    fun velocity(t: Double): Vec3 = fraction(t).let { s ->
        Vec3(
            casteljau(CONTROLS - 1, s) { firstDifference(it, X) } * (CUBIC / length),
            casteljau(CONTROLS - 1, s) { firstDifference(it, Y) } * (CUBIC / length),
            casteljau(CONTROLS - 1, s) { firstDifference(it, Z) } * (CUBIC / length),
        )
    }

    fun acceleration(t: Double): Vec3 = fraction(t).let { s ->
        Vec3(
            casteljau(CONTROLS - 2, s) { secondDifference(it, X) } * (CUBIC * (CUBIC - 1) / (length * length)),
            casteljau(CONTROLS - 2, s) { secondDifference(it, Y) } * (CUBIC * (CUBIC - 1) / (length * length)),
            casteljau(CONTROLS - 2, s) { secondDifference(it, Z) } * (CUBIC * (CUBIC - 1) / (length * length)),
        )
    }

    /**
     * How far [p] stands from the point at [t], along the acceleration there: `(p − position(t)) · acceleration(t)`,
     * number by number as those vectors work it, with neither made. A curve's every tangent asks it.
     */
    fun offAlongAcceleration(t: Double, p: Vec3): Double {
        val s = fraction(t)
        val scale = CUBIC * (CUBIC - 1) / (length * length)
        val x = (p.x - casteljau(CONTROLS, s) { control(it, X) }) * (casteljau(CONTROLS - 2, s) { secondDifference(it, X) } * scale)
        val y = (p.y - casteljau(CONTROLS, s) { control(it, Y) }) * (casteljau(CONTROLS - 2, s) { secondDifference(it, Y) } * scale)
        val z = (p.z - casteljau(CONTROLS, s) { control(it, Z) }) * (casteljau(CONTROLS - 2, s) { secondDifference(it, Z) } * scale)
        return x + y + z
    }

    // The chord from the first knot to the last, a coordinate at a time.
    private fun chord(axis: Int): Double = trace.coordinate(ends, axis) - trace.coordinate(index, axis)

    /** The share of the chord to the foot of [p] on it, kept to the chord: the same sums as from its vectors. */
    private fun share(p: Vec3): Double {
        val along = (p.x - trace.coordinate(index, X)) * chord(X) + (p.y - trace.coordinate(index, Y)) * chord(Y) +
            (p.z - trace.coordinate(index, Z)) * chord(Z)
        return (along / (length * length)).coerceIn(0.0, 1.0)
    }

    fun chordParameter(p: Vec3): Double = from + share(p) * length

    fun chordDistance(p: Vec3): Double {
        TraceWork.chordsRead++
        val share = (chordParameter(p) - from) / length
        val dx = trace.coordinate(index, X) + chord(X) * share - p.x
        val dy = trace.coordinate(index, Y) + chord(Y) * share - p.y
        val dz = trace.coordinate(index, Z) + chord(Z) * share - p.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val CUBIC = 3.0
        const val X = 0
        const val Y = 1
        const val Z = 2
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
internal const val BEZIER_CUBIC = 3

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
    // Each piece read from the trace's numbers, as millions of a branch where threads touch are, and none made.
    var sum = 0.0
    for (index in trace.pieces.indices) {
        val (start, end) = trace.numbers.along[index] to trace.numbers.along[index + 1]
        val length = end - start
        var inPiece = 0.0
        for (shift in shifts) {
            val overlap = minOf(high, end + shift) - maxOf(low, start + shift)
            inPiece += if (overlap <= 0.0 || length <= 0.0) 0.0 else perPiece(length, trace.numbers.curvatureOf(index)) * overlap / length
        }
        sum += inPiece
    }
    return sum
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
    val lengths = trace.lengths
    return if (own < 0) {
        trace.points.indices.filter { lengths[it] < t }.map { Knot(trace.points[it], trace.tangents[it]) to trace.numbers.curvatureOf(it) }
    } else {
        trace.points.indices.filter { lengths[it] > t }.asReversed().map {
            Knot(trace.points[it], -trace.tangents[it]) to
                trace.numbers.curvatureOf(it - 1)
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
