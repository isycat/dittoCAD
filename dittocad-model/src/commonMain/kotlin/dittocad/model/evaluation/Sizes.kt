package dittocad.model.evaluation

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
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

    private companion object {
        const val MOST_PLACES = 9
        const val TEN = 10.0
    }
}

/**
 * This sketch, drawn where its points lie, held there by sizes as a person would give them, written by [sizes]: each
 * arc's and circle's radius, each line's length across and up, then each point's distance across and up from the
 * origin, a point on the origin held on it. A size the ones before it already imply is left out, so none can disagree;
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
    val placed = points.map { it.id }
    val onOrigin = placed.filter { at.getValue(it).length <= near }.map { Size.OnOrigin(it) }
    val fromOrigin = placed.flatMap { listOf(across(SketchPointId.ORIGIN, it), up(SketchPointId.ORIGIN, it)) }
    val (some, none) = fromOrigin.partition { abs(it.value) > near }
    val candidates = radii + lines + onOrigin + some + none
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
            val written = if (exact) "${abs(value)} mm" else sizes.length(abs(value))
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
            SketchConstraint.Radius(curve.id, if (exact) "${curve.radius} mm" else sizes.length(curve.radius))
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
