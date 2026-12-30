package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.SplineCrossings
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.offsetInPlane
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.splineOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.round
import kotlin.math.sqrt

/**
 * [this] sketch with [curves] drawn again alongside, as [solved] has them, [at] from them or else a tenth of their size,
 * out from the outline they make or, [inward], in from it, each held that far off the curve it copies by one size
 * that stands for the whole chain: a line along its line, two lines that met at a corner meeting again where their
 * copies cross; a circle or an arc round the same centre, its radius that much more or less; a spline its shape that
 * far off it, joined to the next copy by an arc round the corner where they turn away from each other, cut where they
 * cross where they turn in. Null where inward leaves a circle or an arc no room, or a spline's copy and the next's
 * neither end together, turn away nor cross.
 */
fun SketchDefinition.offset(
    solved: SolvedSketch,
    curves: List<SketchCurve>,
    inward: Boolean = false,
    at: OffsetDistance? = null,
): SketchDefinition? {
    val points = solved.geometry.points
    val places = curves.flatMap(SketchCurve::points).mapNotNull(points::get)
    if (places.isEmpty()) return this
    val offsetting = Offsetting(solved, curves, places, if (inward) -1.0 else 1.0, at)
    val cornered = offsetting.corners(this)?.takeIf { curves.none { it is SketchCurve.Round && offsetting.radius(it) <= 0.0 } }
    return cornered?.let { offsetting.joints(curves.fold(it) { sketch, curve -> offsetting.copy(sketch, curve) }) }
}

/**
 * An offset of [curves], whose points stand at [places], as [solved] has them, out from the outline they make where
 * [side] is 1 and in from it where it is -1, [at] from them or else a tenth of their size.
 */
private class Offsetting(
    private val solved: SolvedSketch,
    private val curves: List<SketchCurve>,
    places: List<Vec2>,
    private val side: Double,
    at: OffsetDistance?,
) {
    private val points = solved.geometry.points
    private val lines = curves.filterIsInstance<SketchCurve.Line>()
    private val extent = maxOf(places.maxOf { it.x } - places.minOf { it.x }, places.maxOf { it.y } - places.minOf { it.y })
    val distance = at?.millimetres ?: maxOf(round(extent * SHARE * HUNDRED) / HUNDRED, 1 / HUNDRED)
    private val written = at?.written ?: startingSize(distance)

    // The side of each curve, by its own run from start to end, that its outward copy stands on: 1 its left, -1 its
    // right. Read from the chain or loop it is part of, so that every curve of one outline goes out the same way, round
    // its corners that turn in as round those that turn out.
    private val outSides = outSidesOf(curves, solved)

    // Each line's way out, or in where [side] is -1, a unit square to it.
    private val out = lines.associate { line ->
        val (a, b) = points.getValue(line.start) to points.getValue(line.end)
        val left = (b - a).let { Vec2(-it.y, it.x) * (1 / sqrt(it dot it)) }
        line.id to left * (outSides.getValue(line.id) * side)
    }

    /** Whether [copy], a point of the copy of line [line], lies out from the outline of the curves. */
    fun isOutward(line: SketchCurve.Line, copy: Vec2): Boolean =
        ((copy - points.getValue(line.start)) dot out.getValue(line.id)) * side >= 0.0

    // Each spline's side its offset is drawn to: 1 its left, -1 its right.
    private val splineSides = curves.filterIsInstance<SketchCurve.Spline>().associate { spline ->
        spline.id to outSides.getValue(spline.id) * side
    }

    /** [spline]'s copy, [distance] off it on its side. */
    private val splineCopies = curves.filterIsInstance<SketchCurve.Spline>().associate { spline ->
        spline.id to
            solved.geometry.splines.getValue(spline.id).offsetInPlane(distance * splineSides.getValue(spline.id), Vec3.Z, SPLINE_FIT)
    }

    /** Whether [copy], a point of the copy of [spline], lies out from the outline of the curves. */
    fun isOutward(spline: SketchCurve.Spline, copy: Vec2): Boolean {
        val shape = solved.geometry.splines.getValue(spline.id)
        val nearest = shape.parameter(Vec3(copy.x, copy.y, 0.0))
        val (at, runs) = shape.point(nearest) to shape.derivative(nearest)
        val left = (copy.x - at.x) * -runs.y + (copy.y - at.y) * runs.x >= 0.0
        return left == (splineSides.getValue(spline.id) * side > 0.0)
    }

    /** Where the copy of [spline] ends at its end [corner]. */
    private fun splineEnd(spline: SketchCurve.Spline, corner: SketchPointId): Vec2 = splineCopies.getValue(spline.id).let {
        it.point(if (corner == spline.start) it.from else it.to)
    }.let { Vec2(it.x, it.y) }

    // The corners where a spline's copy and another's end apart, by the corner, to be joined round it; and each copy's
    // end, by the curve copied and its end.
    private var joined = emptyMap<SketchPointId, Pair<SketchCurve, SketchCurve>>()
    private var copiedEnds = emptyMap<Pair<SketchCurveId, SketchPointId>, SketchPointId>()

    /**
     * Whether the copies of [spline] and [other] that end apart at [corner] turn away from each other there, to be
     * joined round its outside: an arc from one end to the other no nearer either curve than the copies are. Where they
     * turn in, they cross short of their ends, and an arc would loop back round.
     */
    private fun apartOutside(spline: SketchCurve.Spline, other: SketchCurve, corner: SketchPointId): Boolean {
        val (a, b) = splineEnd(spline, corner) to alone(other, corner)
        val centre = points.getValue(corner)
        val middle = ((a + b) * HALF - centre).let { centre + it * (distance / it.length) }
        return listOf(spline, other).all { gapTo(it, middle) >= distance * (1 - SAME_SHARE) }
    }

    /** Where the copies of [spline] and [other] cross nearest [corner], on the whole of each; null where they do not. */
    private fun copiesCross(spline: SketchCurve.Spline, other: SketchCurve, corner: SketchPointId): Vec2? {
        val copy = splineCopies.getValue(spline.id)
        val crossings = when (other) {
            is SketchCurve.Line -> SplineCrossings.withLine(copy, moved(other, other.start), moved(other, other.end))
            is SketchCurve.Spline -> SplineCrossings.of(copy, splineCopies.getValue(other.id))
            else -> other.centre?.let(points::get)?.let { SplineCrossings.withCircle(copy, it, radius(other)) }.orEmpty()
        }
        return crossings.minByOrNull { it.distanceTo(points.getValue(corner)) }
    }

    // Where each spline's copy starts and ends along its whole copy, where a corner cuts it short of its own ends.
    private var cutStarts = emptyMap<SketchCurveId, Double>()
    private var cutEnds = emptyMap<SketchCurveId, Double>()

    /** [spline]'s copy cut where its end [corner] meets the next copy, at [at]. */
    private fun cutAt(spline: SketchCurve.Spline, corner: SketchPointId, at: Vec2) {
        val t = splineCopies.getValue(spline.id).parameter(Vec3(at.x, at.y, 0.0))
        if (corner == spline.start) cutStarts = cutStarts + (spline.id to t) else cutEnds = cutEnds + (spline.id to t)
    }

    /** How far [at] is from [curve]: from a line's length, a spline, or a round's circle. */
    private fun gapTo(curve: SketchCurve, at: Vec2): Double = when (curve) {
        is SketchCurve.Line -> {
            val (a, b) = points.getValue(curve.start) to points.getValue(curve.end)
            val along = (((at - a) dot (b - a)) / ((b - a) dot (b - a))).coerceIn(0.0, 1.0)
            at.distanceTo(a + (b - a) * along)
        }
        is SketchCurve.Spline -> solved.geometry.splines.getValue(curve.id).let { it.point(it.parameter(Vec3(at.x, at.y, 0.0))) }
            .let { at.distanceTo(Vec2(it.x, it.y)) }
        else -> curve.centre?.let(points::get)?.let { abs(at.distanceTo(it) - (solved.geometry.radii[curve.id] ?: 0.0)) }
            ?: Double.MAX_VALUE
    }

    /**
     * [sketch] with the copies' ends that stand apart at a corner joined by an arc round the corner, as far from it as
     * the copies are from their curves: each copy's end stands square off its curve's end, so both lie on that circle.
     */
    fun joints(sketch: SketchDefinition): SketchDefinition = joined.entries.fold(sketch) { next, (corner, pair) ->
        val (a, b) = pair.toList().map { copiedEnds[it.id to corner] ?: return@fold next }
        val centre = points.getValue(corner)
        val turn = { p: SketchPointId -> next.pointsById.getValue(p).let { atan2(it.y - centre.y, it.x - centre.x) } }
        // The short way round, anticlockwise from one to the other.
        val (from, to) = if (((turn(b) - turn(a)) % (2 * PI) + 2 * PI) % (2 * PI) <= PI) a to b else b to a
        next.addingCurve { SketchCurve.Arc(it, corner, from, to, distance, construction = pair.first.construction) }.first
    }

    // The new points at the corners two of the curves share, by the corner, once [corners] has made them.
    private var cornerPoints = emptyMap<SketchPointId, SketchPointId>()

    private fun moved(line: SketchCurve.Line, end: SketchPointId) = points.getValue(end) + out.getValue(line.id) * distance

    /**
     * [sketch] with a new point at each corner two of the curves share, a line's or an arc's end: where their copies
     * meet, the meeting nearest where either copy's end would be on its own.
     */
    fun corners(sketch: SketchDefinition): SketchDefinition? {
        // Each curve counted once at a point: one whose two ends are the same point shares that corner with no other.
        val shared = curves.flatMap { it.ends.distinct() }.groupingBy { it }.eachCount().filterValues { it == 2 }.keys
        return shared.fold(sketch as SketchDefinition?) { next, corner ->
            next ?: return null
            val (first, second) = curves.filter { corner in it.ends }
            val alone = alone(first, corner)
            val spline = listOf(first, second).filterIsInstance<SketchCurve.Spline>().firstOrNull()
            val meeting = if (spline == null) {
                Meeting.At(meetings(first, second).minByOrNull { it.distanceTo(alone) } ?: alone)
            } else {
                splineCorner(spline, if (spline === first) second else first, corner)
            }
            when (meeting) {
                null -> null
                Meeting.Joined -> next
                is Meeting.At -> next.addingPoint(meeting.at.x, meeting.at.y).let { (made, id) ->
                    made.also { cornerPoints = cornerPoints + (corner to id) }
                }
            }
        }
    }

    /**
     * Where the copies of [spline] and [other] meet at [corner]: where they end together, as where the two run on
     * smoothly into each other; where they turn away from each other, nowhere, joined by an arc round it; where they
     * turn in, where they cross, each cut short there; null where they do not.
     */
    private fun splineCorner(spline: SketchCurve.Spline, other: SketchCurve, corner: SketchPointId): Meeting? {
        val end = splineEnd(spline, corner)
        return when {
            alone(other, corner).distanceTo(end) <= SAME_END -> Meeting.At(end)
            apartOutside(spline, other, corner) -> Meeting.Joined.also { joined = joined + (corner to (spline to other)) }
            else -> copiesCross(spline, other, corner)?.let { at ->
                cutAt(spline, corner, at)
                if (other is SketchCurve.Spline) cutAt(other, corner, at)
                Meeting.At(at)
            }
        }
    }

    /** Where the copy of [curve] would end at its end [corner], on its own. */
    private fun alone(curve: SketchCurve, corner: SketchPointId): Vec2 = when (curve) {
        is SketchCurve.Line -> moved(curve, corner)
        is SketchCurve.Spline -> splineEnd(curve, corner)
        else -> curve.centre?.let(points::get)?.let { centre ->
            (points.getValue(corner) - centre).let { centre + it * (radius(curve) / sqrt(it dot it)) }
        } ?: points.getValue(corner)
    }

    /** Where the copies of [a] and [b] meet: lines' crossing, a line's and a circle's, or two circles'. */
    private fun meetings(a: SketchCurve, b: SketchCurve): List<Vec2> = when {
        a is SketchCurve.Line && b is SketchCurve.Line ->
            listOfNotNull(crossing(moved(a, a.start), out.getValue(a.id), moved(b, b.start), out.getValue(b.id)))
        a is SketchCurve.Line -> lineAndCircle(a, b)
        b is SketchCurve.Line -> lineAndCircle(b, a)
        else -> circles(a, b)
    }

    /** Where the copy of [line] meets the circle of the copy of [round]. */
    private fun lineAndCircle(line: SketchCurve.Line, round: SketchCurve): List<Vec2> {
        val centre = round.centre?.let(points::get) ?: return emptyList()
        val from = moved(line, line.start)
        val way = moved(line, line.end) - from
        val towards = from - centre
        val (qa, qb, qc) = Triple(way dot way, 2 * (towards dot way), (towards dot towards) - radius(round) * radius(round))
        val discriminant = qb * qb - 4 * qa * qc
        if (qa == 0.0 || discriminant < 0) return emptyList()
        return listOf(-1.0, 1.0).map { from + way * ((-qb + it * sqrt(discriminant)) / (2 * qa)) }
    }

    /** Where the circles of the copies of [a] and [b] meet. */
    private fun circles(a: SketchCurve, b: SketchCurve): List<Vec2> {
        val (p, q) = (a.centre?.let(points::get) ?: return emptyList()) to (b.centre?.let(points::get) ?: return emptyList())
        val (r, s) = radius(a) to radius(b)
        val apart = sqrt((q - p) dot (q - p))
        if (apart == 0.0 || apart > r + s || apart < abs(r - s)) return emptyList()
        val along = (apart * apart + r * r - s * s) / (2 * apart)
        val unit = (q - p) * (1 / apart)
        val half = sqrt((r * r - along * along).coerceAtLeast(0.0))
        val chord = p + unit * along
        return listOf(chord + Vec2(-unit.y, unit.x) * half, chord - Vec2(-unit.y, unit.x) * half)
    }

    /** [sketch] with [curve]'s copy, held off it. */
    fun copy(sketch: SketchDefinition, curve: SketchCurve): SketchDefinition {
        val (withCopy, id) = when (curve) {
            is SketchCurve.Line -> {
                val (withStart, start) = end(sketch, curve, curve.start)
                val (withEnd, end) = end(withStart, curve, curve.end)
                withEnd.addingCurve { SketchCurve.Line(it, start, end) }
            }
            is SketchCurve.Circle -> sketch.addingCurve { SketchCurve.Circle(it, curve.centre, radius(curve)) }
            is SketchCurve.Arc -> {
                val (withStart, start) = rim(sketch, curve, curve.start)
                val (withEnd, end) = rim(withStart, curve, curve.end)
                withEnd.addingCurve { SketchCurve.Arc(it, curve.centre, start, end, radius(curve)) }
            }
            // Cut short where a corner cuts it, it runs along that piece of its whole copy.
            is SketchCurve.Spline -> {
                val whole = splineCopies.getValue(curve.id)
                val (from, to) = (cutStarts[curve.id] ?: whole.from) to (cutEnds[curve.id] ?: whole.to)
                val cut = curve.id in cutStarts || curve.id in cutEnds
                val (withStart, start) = splineEnd(sketch, curve, curve.start)
                val (withEnd, end) = splineEnd(withStart, curve, curve.end)
                withEnd.addingCurve { id ->
                    splineOf(id, start, end, whole.between(from, to), curve.construction).let {
                        if (cut) it.copy(piece = listOf(from, to)) else it
                    }
                }
            }
            // Offset takes lines, circles, arcs and splines only, as the command picks them.
            is EquationCurve -> return sketch
        }
        withCopy.curvesById[id]?.let { made ->
            copiedEnds = copiedEnds + curve.ends.zip(made.ends).associate { (end, copied) -> (curve.id to end) to copied }
        }
        return withCopy.constrained(SketchConstraint.Offset(id, curve.id, written))
    }

    /**
     * The radius of [curve]'s copy: a circle's grows going out; an arc's grows where going out leaves its centre, as at a
     * corner that turns out, and shrinks where it comes nearer it, as at a corner that turns in. An arc runs
     * anticlockwise, so its left is towards its centre.
     */
    fun radius(curve: SketchCurve): Double = (solved.geometry.radii[curve.id] ?: 0.0) + distance * side * growth(curve)

    /** Whether a copy of the circle or arc [round], [copied] in radius, lies out from the outline of the curves. */
    fun isOutward(round: SketchCurve, copied: Double): Boolean = (copied - (solved.geometry.radii[round.id] ?: 0.0)) * growth(round) >= 0.0

    // How a round's radius changes going out: 1 it grows, -1 it shrinks.
    private fun growth(curve: SketchCurve): Double = if (curve is SketchCurve.Arc) -outSides.getValue(curve.id) else 1.0

    /** The copy of [line]'s end [end]: the point at its corner, or a new one straight out from it. */
    private fun end(sketch: SketchDefinition, line: SketchCurve.Line, end: SketchPointId): Pair<SketchDefinition, SketchPointId> =
        cornerPoints[end]?.let { sketch to it } ?: moved(line, end).let { sketch.addingPoint(it.x, it.y) }

    /** The copy of [spline]'s end [end]: the point at its corner, or a new one where its copy ends. */
    private fun splineEnd(sketch: SketchDefinition, spline: SketchCurve.Spline, end: SketchPointId): Pair<SketchDefinition, SketchPointId> =
        cornerPoints[end]?.let { sketch to it } ?: splineEnd(spline, end).let { sketch.addingPoint(it.x, it.y) }

    /** The copy of [arc]'s end [end]: the point at its corner, or a new one straight out from it. */
    private fun rim(sketch: SketchDefinition, arc: SketchCurve.Arc, end: SketchPointId): Pair<SketchDefinition, SketchPointId> {
        cornerPoints[end]?.let { return sketch to it }
        val centre = points.getValue(arc.centre)
        val at = (points.getValue(end) - centre).let { centre + it * (radius(arc) / sqrt(it dot it)) }
        return sketch.addingPoint(at.x, at.y)
    }
}

/**
 * The side of each of [curves], by its own run from start to end, that is out from the outline it is part of: 1 its
 * left, -1 its right. Curves that share ends make one chain, or a loop; going along it, out is the right where it turns
 * anticlockwise as a whole and the left where it turns clockwise, an open chain counted as closed by the straight line
 * between its ends. A circle stands alone and grows going out.
 */
private fun outSidesOf(curves: List<SketchCurve>, solved: SolvedSketch): Map<SketchCurveId, Double> {
    val runs = curves.filter { it.ends.size == 2 }
    val byEnd = runs.flatMap { curve -> curve.ends.distinct().map { it to curve } }.groupBy({ it.first }, { it.second })
    val placed = mutableMapOf<SketchCurveId, Double>()
    runs.forEach { first ->
        if (first.id in placed) return@forEach
        val chain = chainOf(first, byEnd)
        val run = chain.flatMap { (curve, along) -> curvePoints(curve, solved).let { if (along) it else it.reversed() } }
        val turn = run.indices.sumOf { i -> run[i].let { a -> run[(i + 1) % run.size].let { b -> a.x * b.y - b.x * a.y } } }
        // Anticlockwise, out is the right of the chain's way; a straight chain goes out to the left.
        val outLeft = if (turn > 0.0) -1.0 else 1.0
        chain.forEach { (curve, along) -> placed[curve.id] = if (along) outLeft else -outLeft }
    }
    return placed
}

/** The chain of curves [first] is part of, joined end to end through [byEnd], in order, each with whether it runs the chain's way. */
private fun chainOf(first: SketchCurve, byEnd: Map<SketchPointId, List<SketchCurve>>): List<Pair<SketchCurve, Boolean>> {
    val chain = ArrayDeque(listOf(first to true))
    val taken = mutableSetOf(first.id)

    // From [from], on along the chain past its end where [atEnd], else back past its start.
    fun extend(from: SketchPointId, atEnd: Boolean) {
        var tip = from
        while (true) {
            val next = byEnd[tip].orEmpty().firstOrNull { it.id !in taken } ?: return
            taken += next.id
            val along = if (atEnd) next.ends.first() == tip else next.ends.last() == tip
            if (atEnd) chain.addLast(next to along) else chain.addFirst(next to along)
            tip = if (along == atEnd) next.ends.last() else next.ends.first()
        }
    }
    extend(first.ends.last(), atEnd = true)
    extend(first.ends.first(), atEnd = false)
    return chain
}

/** Why an offset was not made, and what to do instead: said by the curves it would copy, at [at]. */
fun offsetRefused(at: List<Vec3>) = Problem(
    Language.spoken.thatFarItLeavesACircle(OFFSET_REFUSED),
    at = at,
    remedy = Language.spoken.offsetToTheOtherSideOr(),
)

/** Where the line through [a] square to [outA] crosses the line through [b] square to [outB]; null where they are parallel. */
private fun crossing(a: Vec2, outA: Vec2, b: Vec2, outB: Vec2): Vec2? {
    val (alongA, alongB) = Vec2(-outA.y, outA.x) to Vec2(-outB.y, outB.x)
    val across = alongA.x * alongB.y - alongA.y * alongB.x
    if (abs(across) < PARALLEL) return null
    val from = b - a
    return a + alongA * ((from.x * alongB.y - from.y * alongB.x) / across)
}

// An offset starts a tenth of the size of what it copies out, to the hundredth of a millimetre, never less than that.
private const val SHARE = 0.1
private const val HUNDRED = 100.0
private const val HALF = 0.5

/** How two copies meet at the corner of the curves they copy: at a point of their own, or joined by an arc round it. */
private sealed interface Meeting {
    class At(val at: Vec2) : Meeting

    data object Joined : Meeting
}

// What an offset not made starts by saying.
internal val OFFSET_REFUSED: String get() = Language.spoken.thatOffsetWasNotMade()

// How near a spline's offset is fitted to the true offset, and how near two copies' ends must come to be one corner.
private const val SPLINE_FIT = 1e-6
private const val SAME_END = 1e-5

// A share of the distance an arc joining two copies may come nearer a curve than the copies are, for rounding.
private const val SAME_SHARE = 1e-6

// Lines whose directions' cross product is this small are taken as parallel.
private const val PARALLEL = 1e-12

/**
 * The offsets made together with the offset constraint at [index] of [sketch], by their indices, in order: those whose
 * copies share ends with its copy, on and on, as the copies of one chain or loop do; a circle's copy alone.
 */
fun offsetChain(sketch: SketchDefinition, index: Int): List<Int> {
    val held = sketch.constraints.withIndex().filter { it.value is SketchConstraint.Offset }
        .associate { (at, constraint) -> at to constraint as SketchConstraint.Offset }
    val offsets = held.mapValues { it.value.curve }
    if (index !in offsets) return listOf(index)
    val ends = sketch.curves.associate { it.id to it.ends.toSet() }
    val joints = jointsOf(sketch, held.values)
    val chain = generateSequence(setOf(index)) { reached ->
        val copiesEnds = reached.flatMap { ends[offsets.getValue(it)].orEmpty() }.toSet()
        // Joined round a corner, a copy's chain runs on through the arc that joins it to the next.
        val reachedEnds = copiesEnds + joints.filter { ends.getValue(it).any(copiesEnds::contains) }.flatMap(ends::getValue)
        val next = reached + offsets.filter { (_, curve) -> ends[curve].orEmpty().any { it in reachedEnds } }.keys
        next.takeIf { it.size > reached.size }
    }.last()
    return chain.sorted()
}

/**
 * The arcs of [sketch] that join the copies of [offsets] round a corner: an arc no offset made, from the end of one copy
 * to the end of another, round the corner of the curves they copy.
 */
private fun jointsOf(sketch: SketchDefinition, offsets: Collection<SketchConstraint.Offset>): List<SketchCurveId> {
    val copies = offsets.map { it.curve }.toSet()
    val froms = offsets.map { it.from }.toSet()
    val copyEnds = sketch.curves.filter { it.id in copies }.flatMap { it.ends }.toSet()
    val corners = sketch.curves.filter { it.id in froms }.flatMap { it.ends }.toSet()
    return sketch.curves.filterIsInstance<SketchCurve.Arc>().filter {
        it.id !in copies && it.start in copyEnds && it.end in copyEnds && it.centre in corners
    }.map { it.id }
}

/**
 * [this] sketch with its size at [index] written as [expression]: an offset's for every offset of its chain, which share
 * one distance. Given how it is [solved] now and the [values] of the parameters in scope, an offset's copies are drawn
 * again that far off, so that solving moves nothing and the curves they copy stay as they are.
 */
fun SketchDefinition.resizedAt(
    index: Int,
    expression: String,
    solved: SolvedSketch? = null,
    values: Map<String, Quantity> = emptyMap(),
): SketchDefinition {
    val chain = offsetChain(this, index).toSet()
    val written = copy(
        constraints = constraints.mapIndexed { at, constraint ->
            if (at in
                chain
            ) {
                resized(constraint, expression)
            } else {
                constraint
            }
        },
    )
    val millimetres = evaluateExpression(expression, values).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
    if (constraints.getOrNull(index) !is SketchConstraint.Offset || solved == null || millimetres == null) return written
    val redrawn = offsetAgain(solved, index, flip = false, at = OffsetDistance(millimetres, expression)) ?: return written
    return written.placedAs(redrawn, chain.map { constraints[it] as SketchConstraint.Offset })
}

/**
 * [this] sketch with the copies of [chain] where [redrawn] draws them again: each point and radius of a copy taken from
 * the new copy of the same curve, and a spline's copy drawn through the new copy's shape, the copies themselves, their
 * ids, their points and their constraints kept, so the corners a copy shares with the next move with both.
 */
private fun SketchDefinition.placedAs(redrawn: SketchDefinition, chain: List<SketchConstraint.Offset>): SketchDefinition {
    val again = redrawn.constraints.filterIsInstance<SketchConstraint.Offset>().associateBy { it.from }
    val pairs = chain.mapNotNull { held ->
        val old = curvesById[held.curve]
        val new = again[held.from]?.let { redrawn.curvesById[it.curve] }?.takeIf { old != null && it::class == old::class }
        if (old == null || new?.points?.size != old.points.size) null else old to new
    }
    val places = pairs.flatMap { (old, new) -> old.points.zip(new.points) }.associate { (old, new) ->
        old to
            redrawn.pointsById.getValue(new)
    }
    val radii = pairs.mapNotNull { (old, new) -> new.radiusOrNull()?.let { old.id to it } }.toMap()
    val shapes = pairs.mapNotNull { (old, new) -> (new as? SketchCurve.Spline)?.let { old.id to it } }.toMap()
    return copy(
        points = points.map { point -> places[point.id]?.let { point.copy(x = it.x, y = it.y) } ?: point },
        curves = curves.map { curve ->
            radii[curve.id]?.let(curve::withRadius) ?: shapes[curve.id]?.let { (curve as SketchCurve.Spline).shapedAs(it) } ?: curve
        },
    )
}

/** This spline, its id, ends and whether it is construction kept, drawn through the shape of [other]. */
private fun SketchCurve.Spline.shapedAs(other: SketchCurve.Spline) =
    copy(degree = other.degree, knots = other.knots, controls = other.controls, weights = other.weights, piece = other.piece)

private fun SketchCurve.radiusOrNull(): Double? = (this as? SketchCurve.Round)?.radius

/** Whether the size at [index] of [sketch] is shown: an offset's is shown once for its whole chain, on its first. */
fun shownOnce(sketch: SketchDefinition, index: Int): Boolean = offsetChain(sketch, index).first() == index

/**
 * [this] sketch with the chain of offsets the offset at [index] belongs to drawn again on the other side of the curves
 * it copies, as far off them and held by the same size; the copies' own constraints go with them. Null where the other
 * side leaves a circle or an arc no room.
 */
fun SketchDefinition.flippedOffset(solved: SolvedSketch, index: Int): SketchDefinition? = offsetAgain(solved, index, flip = true)

/**
 * [this] sketch with the chain of offsets the offset at [index] belongs to drawn again, [flip] on the other side of the
 * curves it copies or else the same side, [at] from them where it is given or else as far as now; the copies' own
 * constraints go with them. Drawn where it stands, the curves it copies stay where they are as it solves. Null where
 * the side leaves a circle or an arc no room.
 */
fun SketchDefinition.offsetAgain(solved: SolvedSketch, index: Int, flip: Boolean, at: OffsetDistance? = null): SketchDefinition? {
    val chain = offsetChain(this, index).map { constraints[it] as SketchConstraint.Offset }
    val byId = curves.associateBy { it.id }
    val froms = chain.mapNotNull { byId[it.from] }
    val first = chain.first()
    val copy = byId[first.curve]
    val from = byId[first.from]
    val points = solved.geometry.points
    val radii = solved.geometry.radii
    val places = froms.flatMap(SketchCurve::points).mapNotNull(points::get)
    if (copy == null || from == null || places.isEmpty()) return null
    // How far off it stands, and on which side of the curves it copies, as solved now.
    val (distance, outward) = if (copy is SketchCurve.Spline && from is SketchCurve.Spline) {
        val standing = points.getValue(copy.start)
        val source = solved.geometry.splines.getValue(from.id)
        val nearest = source.point(source.parameter(Vec3(standing.x, standing.y, 0.0))).let { Vec2(it.x, it.y) }
        standing.distanceTo(nearest) to Offsetting(solved, froms, places, 1.0, null).isOutward(from, standing)
    } else if (copy is SketchCurve.Line && from is SketchCurve.Line) {
        val (a, b) = points.getValue(from.start) to points.getValue(from.end)
        val standing = points.getValue(copy.start)
        val across = (b - a).let { abs((it.x * (standing.y - a.y) - it.y * (standing.x - a.x)) / sqrt(it dot it)) }
        across to Offsetting(solved, froms, places, 1.0, null).isOutward(from, standing)
    } else {
        val (r, s) = radii.getValue(copy.id) to radii.getValue(from.id)
        abs(r - s) to Offsetting(solved, froms, places, 1.0, null).isOutward(from, r)
    }
    // The copies go, and the arcs that join them round corners.
    val copies = chain.map { it.curve }
    val removed = without((copies + jointsOf(this, chain)).map { SketchItem.Curve(it) })
    return removed.offset(solved, froms, inward = outward == flip, at = at ?: OffsetDistance(distance, first.value))
}
