package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

/**
 * [this] sketch with [curves] drawn again alongside, as [solved] has them, [at] from them or else a tenth of their size,
 * out from the middle of them all or, [inward], in towards it, each held that far off the curve it copies by one size
 * that stands for the whole chain: a line along its line, two lines that met at a corner meeting again where their
 * copies cross; a circle or an arc round the same centre, its radius that much more or less. Null where inward leaves a
 * circle or an arc no room.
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
    if (curves.any { it !is SketchCurve.Line && offsetting.radius(it) <= 0.0 }) return null
    return curves.fold(offsetting.corners(this)) { sketch, curve -> offsetting.copy(sketch, curve) }
}

/**
 * An offset of [curves], whose points stand at [places], as [solved] has them, out from their middle where [side] is 1
 * and in towards it where it is -1, [at] from them or else a tenth of their size.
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
    private val middle = places.fold(Vec2(0.0, 0.0)) { sum, place -> sum + place } * (1.0 / places.size)
    private val extent = maxOf(places.maxOf { it.x } - places.minOf { it.x }, places.maxOf { it.y } - places.minOf { it.y })
    val distance = at?.millimetres ?: maxOf(round(extent * SHARE * HUNDRED) / HUNDRED, 1 / HUNDRED)
    private val written = at?.written ?: startingSize(distance)

    // Each line's way out from the middle, or in towards it, a unit square to it.
    private val out = lines.associate { line ->
        val (a, b) = points.getValue(line.start) to points.getValue(line.end)
        val left = (b - a).let { Vec2(-it.y, it.x) * (1 / sqrt(it dot it)) }
        line.id to (if ((((a + b) * HALF) - middle) dot left >= 0.0) left else left * -1.0) * side
    }

    /** Whether [copy], a point of the copy of line [line], lies out from the middle of the curves. */
    fun isOutward(line: SketchCurve.Line, copy: Vec2): Boolean =
        ((copy - points.getValue(line.start)) dot out.getValue(line.id)) * side >= 0.0

    // The new points at the corners two of the curves share, by the corner, once [corners] has made them.
    private var cornerPoints = emptyMap<SketchPointId, SketchPointId>()

    private fun moved(line: SketchCurve.Line, end: SketchPointId) = points.getValue(end) + out.getValue(line.id) * distance

    /**
     * [sketch] with a new point at each corner two of the curves share, a line's or an arc's end: where their copies
     * meet, the meeting nearest where either copy's end would be on its own.
     */
    fun corners(sketch: SketchDefinition): SketchDefinition {
        val shared = curves.flatMap(SketchCurve::ends).groupingBy { it }.eachCount().filterValues { it == 2 }.keys
        return shared.fold(sketch) { next, corner ->
            val (first, second) = curves.filter { corner in it.ends }
            val alone = alone(first, corner)
            val at = meetings(first, second).minByOrNull { it.distanceTo(alone) } ?: alone
            next.addingPoint(at.x, at.y).let { (made, id) -> made.also { cornerPoints = cornerPoints + (corner to id) } }
        }
    }

    /** Where the copy of [curve] would end at its end [corner], on its own. */
    private fun alone(curve: SketchCurve, corner: SketchPointId): Vec2 = when (curve) {
        is SketchCurve.Line -> moved(curve, corner)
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
            // Offset takes lines, circles and arcs only, as the command picks them.
            is EquationCurve -> return sketch
        }
        return withCopy.constrained(SketchConstraint.Offset(id, curve.id, written))
    }

    fun radius(curve: SketchCurve): Double = (solved.geometry.radii[curve.id] ?: 0.0) + distance * side

    /** The copy of [line]'s end [end]: the point at its corner, or a new one straight out from it. */
    private fun end(sketch: SketchDefinition, line: SketchCurve.Line, end: SketchPointId): Pair<SketchDefinition, SketchPointId> =
        cornerPoints[end]?.let { sketch to it } ?: moved(line, end).let { sketch.addingPoint(it.x, it.y) }

    /** The copy of [arc]'s end [end]: the point at its corner, or a new one straight out from it. */
    private fun rim(sketch: SketchDefinition, arc: SketchCurve.Arc, end: SketchPointId): Pair<SketchDefinition, SketchPointId> {
        cornerPoints[end]?.let { return sketch to it }
        val centre = points.getValue(arc.centre)
        val at = (points.getValue(end) - centre).let { centre + it * (radius(arc) / sqrt(it dot it)) }
        return sketch.addingPoint(at.x, at.y)
    }
}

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

// Lines whose directions' cross product is this small are taken as parallel.
private const val PARALLEL = 1e-12

/**
 * The offsets made together with the offset constraint at [index] of [sketch], by their indices, in order: those whose
 * copies share ends with its copy, on and on, as the copies of one chain or loop do; a circle's copy alone.
 */
fun offsetChain(sketch: SketchDefinition, index: Int): List<Int> {
    val offsets = sketch.constraints.withIndex().filter { it.value is SketchConstraint.Offset }
        .associate { (at, constraint) -> at to (constraint as SketchConstraint.Offset).curve }
    if (index !in offsets) return listOf(index)
    val ends = sketch.curves.associate { it.id to it.ends.toSet() }
    val chain = generateSequence(setOf(index)) { reached ->
        val reachedEnds = reached.flatMap { ends[offsets.getValue(it)].orEmpty() }.toSet()
        val next = reached + offsets.filter { (_, curve) -> ends[curve].orEmpty().any { it in reachedEnds } }.keys
        next.takeIf { it.size > reached.size }
    }.last()
    return chain.sorted()
}

/** [this] sketch with its size at [index] written as [expression]: an offset's for every offset of its chain, which share one distance. */
fun SketchDefinition.resizedAt(index: Int, expression: String): SketchDefinition {
    val chain = offsetChain(this, index).toSet()
    return copy(constraints = constraints.mapIndexed { at, constraint -> if (at in chain) resized(constraint, expression) else constraint })
}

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
    val (distance, outward) = if (copy is SketchCurve.Line && from is SketchCurve.Line) {
        val (a, b) = points.getValue(from.start) to points.getValue(from.end)
        val standing = points.getValue(copy.start)
        val across = (b - a).let { abs((it.x * (standing.y - a.y) - it.y * (standing.x - a.x)) / sqrt(it dot it)) }
        across to Offsetting(solved, froms, places, 1.0, null).isOutward(from, standing)
    } else {
        val (r, s) = radii.getValue(copy.id) to radii.getValue(from.id)
        abs(r - s) to (r > s)
    }
    val removed = without(chain.map { SketchItem.Curve(it.curve) })
    return removed.offset(solved, froms, inward = outward == flip, at = at ?: OffsetDistance(distance, first.value))
}
