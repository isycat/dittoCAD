package dittocad.model.evaluation

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.numbers.Notation
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/**
 * How sizes found on a solid are written: each in the fewest decimal places that keep it within [near] of where it was
 * found, or, with no [near], as found to the model's resolution.
 */
internal class Sizes(private val near: Double?) {
    fun of(value: Double): String = near?.let { within ->
        (0..MOST_PLACES).firstNotNullOfOrNull { places ->
            val scale = TEN.pow(places)
            (round(value * scale) / scale).takeIf { abs(it - value) <= within }
        }
    }.let { plainNumber(it ?: value) }

    fun length(value: Double): String = "${of(value)} mm"
}

/**
 * This sketch, drawn where its points lie, held there by sizes as a person would give them, written by [sizes]: each
 * arc's and circle's radius, how far apart a regular polygon's sides running alike lie, each line's length across and up,
 * then each point's distance across and up from the origin and each regular side's from it, the plainest first, a point
 * on the origin held on it. A size the ones before it already imply is left out, so none can disagree;
 * a size of nothing is given only where nothing else holds the point. [scale] is the sketch's size: a coordinate within
 * a share of it of nothing is nothing.
 */
internal fun SketchDefinition.sized(sizes: Sizes, scale: Double): SketchDefinition {
    val near = ON_SHARE * scale
    val at = points.associate { it.id to Vec2(it.x, it.y) } + (SketchPointId.ORIGIN to Vec2(0.0, 0.0))
    val across = { a: SketchPointId, b: SketchPointId -> Size(at.getValue(b).x - at.getValue(a).x, a, b, Way.ACROSS) }
    val up = { a: SketchPointId, b: SketchPointId -> Size(at.getValue(b).y - at.getValue(a).y, a, b, Way.UP) }
    val radii = curves.filterIsInstance<SketchCurve.Round>().filterNot { it.construction }.map { Size.Radius(it) }
    val lines = curves.filterIsInstance<SketchCurve.Line>().filterNot { it.construction }.flatMap { line ->
        listOf(across(line.start, line.end), up(line.start, line.end)).filter { abs(it.value) > near }
    }
    // A regular polygon's sides, as a hexagon's: how far apart those running alike lie, as across its flats, and how far
    // each lies from the origin, as a polygon drawn about it.
    val regular = constraints.filterIsInstance<SketchConstraint.Equal>().flatMap { listOf(it.a, it.b) }.toSet()
    val sides = curves.filterIsInstance<SketchCurve.Line>().filter { it.id in regular }
    val gaps = sides.flatMapIndexed { i, a -> sides.drop(i + 1).mapNotNull { b -> Size.Gap.of(a, b, at, near) } }
    val placed = points.map { it.id }
    val onOrigin = placed.filter { at.getValue(it).length <= near }.map { Size.OnOrigin(it) }
    val fromOrigin = placed.flatMap { listOf(across(SketchPointId.ORIGIN, it), up(SketchPointId.ORIGIN, it)) } +
        sides.map { Size.FromOrigin.of(it, at) }
    val (some, none) = fromOrigin.partition { abs(it.value) > near }
    // Of the places, those written in fewest decimals first, as a person gives a polygon's flats before its corners.
    val candidates = radii + gaps + lines + onOrigin + some.sortedBy { placesOf(it.value) } + none
    val start = solvedOrNull(this) ?: return this
    // One at a time, each kept where it takes a way the sketch can still move away.
    val (_, kept) = candidates.fold(Triple(this, start, emptyList<Size>())) { (sketch, solved, kept), size ->
        val free = solved.freedom
        if (free.count == 0 || !size.moves(free)) return@fold Triple(sketch, solved, kept)
        val trial = sketch.constrained(size.constraint(sizes, exact = true))
        val next = solvedOrNull(trial)?.takeIf { it.freedom.count < free.count }
        if (next == null) Triple(sketch, solved, kept) else Triple(trial, next, kept + size)
    }.let { (sketch, _, kept) -> sketch to kept }
    return kept.fold(this) { sketch, size -> sketch.constrained(size.constraint(sizes, exact = false)) }
}

/** How many decimal places [value] needs, at most [MOST_PLACES] and one more where none write it. */
private fun placesOf(value: Double): Int = (0..MOST_PLACES).firstOrNull { places ->
    val scale = TEN.pow(places)
    abs(round(value * scale) / scale - value) <= PLAIN_SHARE * maxOf(1.0, abs(value))
} ?: (MOST_PLACES + 1)

private const val MOST_PLACES = 9
private const val TEN = 10.0

/** How near, as a share of a value, its few decimal places must come to write it plainly. */
private const val PLAIN_SHARE = 1e-9

/** [sketch] solved where it lies, or null where its relations conflict or do not settle. */
private fun solvedOrNull(sketch: SketchDefinition): SketchSolve? =
    runCatching { solveSketch(sketch, emptyMap()) }.getOrNull()?.takeIf { it.conflicting.isEmpty() && !it.unsettled }

/** Which way a distance between two points runs. */
private enum class Way { ACROSS, UP }

/** A size a sketch can be given, as found. */
private sealed interface Size {
    val value: Double

    /** Whether this size holds something that can still move, as [free] says. */
    fun moves(free: SketchFreedom): Boolean

    /** The constraint giving this size, written by [sizes]; [exact] writes it to the last digit, for finding what repeats. */
    fun constraint(sizes: Sizes, exact: Boolean): SketchConstraint

    /** [b] lies [value] across from or up from [a], given from the lower of the two so it is never below nothing. */
    class Between(override val value: Double, val a: SketchPointId, val b: SketchPointId, val way: Way) : Size {
        override fun moves(free: SketchFreedom): Boolean = a in free.points || b in free.points

        override fun constraint(sizes: Sizes, exact: Boolean): SketchConstraint {
            val (from, to) = if (value >= 0) a to b else b to a
            val written = if (exact) Notation.TYPED.length(abs(value)) else sizes.length(abs(value))
            return when (way) {
                Way.ACROSS -> SketchConstraint.HorizontalDistance(from, to, written)
                Way.UP -> SketchConstraint.VerticalDistance(from, to, written)
            }
        }
    }

    class Radius(val curve: SketchCurve.Round) : Size {
        override val value: Double get() = curve.radius

        override fun moves(free: SketchFreedom): Boolean = curve.id in free.curves || curve.points.any { it in free.points }

        override fun constraint(sizes: Sizes, exact: Boolean): SketchConstraint =
            SketchConstraint.Radius(curve.id, if (exact) Notation.TYPED.length(curve.radius) else sizes.length(curve.radius))
    }

    /** Lines [a] and [b], parallel, [value] apart. */
    class Gap(override val value: Double, val a: SketchCurve.Line, val b: SketchCurve.Line) : Size {
        override fun moves(free: SketchFreedom): Boolean =
            a.id in free.curves || b.id in free.curves || listOf(a.start, a.end, b.start, b.end).any { it in free.points }

        override fun constraint(sizes: Sizes, exact: Boolean): SketchConstraint =
            SketchConstraint.CurveGap(a.id, b.id, if (exact) Notation.TYPED.length(value) else sizes.length(value))

        companion object {
            /** [a] and [b] the gap apart they lie, where they run parallel and not along one another, with points [at]. */
            fun of(a: SketchCurve.Line, b: SketchCurve.Line, at: Map<SketchPointId, Vec2>, near: Double): Gap? {
                val way = at.getValue(a.end) - at.getValue(a.start)
                val unit = way * (1.0 / way.length)
                val other = at.getValue(b.end) - at.getValue(b.start)
                val apart = (at.getValue(b.start) - at.getValue(a.start)).let { abs(unit.x * it.y - unit.y * it.x) }
                return Gap(apart, a, b).takeIf { abs(unit.x * other.y - unit.y * other.x) <= near * other.length && apart > near }
            }
        }
    }

    /** The origin [value] from [line], on the side it lies. */
    class FromOrigin(override val value: Double, val line: SketchCurve.Line) : Size {
        override fun moves(free: SketchFreedom): Boolean = line.id in free.curves || line.start in free.points || line.end in free.points

        override fun constraint(sizes: Sizes, exact: Boolean): SketchConstraint =
            SketchConstraint.PointGap(SketchPointId.ORIGIN, line.id, if (exact) Notation.TYPED.length(value) else sizes.length(value))

        companion object {
            fun of(line: SketchCurve.Line, at: Map<SketchPointId, Vec2>): FromOrigin {
                val (start, end) = at.getValue(line.start) to at.getValue(line.end)
                val way = (end - start) * (1.0 / (end - start).length)
                return FromOrigin(abs(way.x * start.y - way.y * start.x), line)
            }
        }
    }

    class OnOrigin(val point: SketchPointId) : Size {
        override val value: Double get() = 0.0

        override fun moves(free: SketchFreedom): Boolean = point in free.points

        override fun constraint(sizes: Sizes, exact: Boolean): SketchConstraint = SketchConstraint.Coincident(SketchPointId.ORIGIN, point)
    }

    companion object {
        operator fun invoke(value: Double, a: SketchPointId, b: SketchPointId, way: Way): Size = Between(value, a, b, way)
    }
}

/** How near, as a share of the sketch's size, a coordinate or a length is to nothing to be read as nothing. */
private const val ON_SHARE = 1e-12
