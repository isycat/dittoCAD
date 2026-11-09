package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

/**
 * [this] sketch with [curves] drawn again alongside, as [solved] has them, a tenth of their size out from the middle of
 * them all, each held that far off the curve it copies by one size to set: a line along its line, two lines that met
 * at a corner meeting again where their copies cross; a circle or an arc round the same centre, its radius that much
 * more.
 */
fun SketchDefinition.offset(solved: SolvedSketch, curves: List<SketchCurve>): SketchDefinition {
    val points = solved.geometry.points
    val places = curves.flatMap(::pointsOf).mapNotNull(points::get)
    if (places.isEmpty()) return this
    val offsetting = Offsetting(solved, curves, places)
    return curves.fold(offsetting.corners(this)) { sketch, curve -> offsetting.copy(sketch, curve) }
}

/** An offset of [curves], whose points stand at [places], as [solved] has them. */
private class Offsetting(private val solved: SolvedSketch, private val curves: List<SketchCurve>, places: List<Vec2>) {
    private val points = solved.geometry.points
    private val lines = curves.filterIsInstance<SketchCurve.Line>()
    private val middle = places.fold(Vec2(0.0, 0.0)) { sum, place -> sum + place } * (1.0 / places.size)
    private val extent = maxOf(places.maxOf { it.x } - places.minOf { it.x }, places.maxOf { it.y } - places.minOf { it.y })
    val distance = maxOf(round(extent * SHARE * HUNDRED) / HUNDRED, 1 / HUNDRED)
    private val written = startingSize(distance)

    // Each line's way out from the middle, a unit square to it.
    private val out = lines.associate { line ->
        val (a, b) = points.getValue(line.start) to points.getValue(line.end)
        val left = (b - a).let { Vec2(-it.y, it.x) * (1 / sqrt(it dot it)) }
        line.id to if ((((a + b) * HALF) - middle) dot left >= 0.0) left else left * -1.0
    }

    // The new points at the corners two of the curves share, by the corner, once [corners] has made them.
    private var cornerPoints = emptyMap<SketchPointId, SketchPointId>()

    private fun moved(line: SketchCurve.Line, end: SketchPointId) = points.getValue(end) + out.getValue(line.id) * distance

    /**
     * [sketch] with a new point at each corner two of the curves share, a line's or an arc's end: where their copies
     * meet, the meeting nearest where either copy's end would be on its own.
     */
    fun corners(sketch: SketchDefinition): SketchDefinition {
        val shared = curves.flatMap(::endsOf).groupingBy { it }.eachCount().filterValues { it == 2 }.keys
        return shared.fold(sketch) { next, corner ->
            val (first, second) = curves.filter { corner in endsOf(it) }
            val alone = alone(first, corner)
            val at = meetings(first, second).minByOrNull { it.distanceTo(alone) } ?: alone
            next.addingPoint(at.x, at.y).let { (made, id) -> made.also { cornerPoints = cornerPoints + (corner to id) } }
        }
    }

    /** Where the copy of [curve] would end at its end [corner], on its own. */
    private fun alone(curve: SketchCurve, corner: SketchPointId): Vec2 = when (curve) {
        is SketchCurve.Line -> moved(curve, corner)
        else -> centreOf(curve)?.let(points::get)?.let { centre ->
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
        val centre = centreOf(round)?.let(points::get) ?: return emptyList()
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
        val (p, q) = (centreOf(a)?.let(points::get) ?: return emptyList()) to (centreOf(b)?.let(points::get) ?: return emptyList())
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
        }
        return withCopy.constrained(SketchConstraint.Offset(id, curve.id, written))
    }

    private fun radius(curve: SketchCurve): Double = (solved.geometry.radii[curve.id] ?: 0.0) + distance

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

/** A line's or an arc's two ends; a circle has none. */
private fun endsOf(curve: SketchCurve): List<SketchPointId> = when (curve) {
    is SketchCurve.Line -> listOf(curve.start, curve.end)
    is SketchCurve.Arc -> listOf(curve.start, curve.end)
    is SketchCurve.Circle -> emptyList()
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
