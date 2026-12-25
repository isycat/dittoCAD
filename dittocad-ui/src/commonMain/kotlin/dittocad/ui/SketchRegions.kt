package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.model.evaluation.SketchRegion
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The regions [solved] encloses, each by its name: what a pick names, an extrusion keeps and a fill draws. */
fun regionsOf(solved: SolvedSketch): List<SketchRegion> = solved.regions.orNull().orEmpty()

/** The name of the region of [solved] that [at] lies in, inside its outside and outside its holes; null in none. */
fun regionAt(solved: SolvedSketch, at: Vec2): String? = regionsOf(solved).firstOrNull { region ->
    inside(loopPoints(region.profile.outer), at) && region.profile.holes.none { inside(loopPoints(it), at) }
}?.name

/** The name of the region of [solved] that [at] lies in, else of the one whose outline runs nearest it; null where it has none. */
fun regionNearest(solved: SolvedSketch, at: Vec2): String? = regionAt(solved, at) ?: regionsOf(solved).minByOrNull { region ->
    (listOf(region.profile.outer) + region.profile.holes).map(::loopPoints).minOf { loop ->
        loop.indices.minOf { distanceTo(loop[it], loop[(it + 1) % loop.size], at) }
    }
}?.name

/** How far [at] is from the straight line from [a] to [b]. */
private fun distanceTo(a: Vec2, b: Vec2, at: Vec2): Double {
    val along = b - a
    val square = along dot along
    val share = if (square == 0.0) 0.0 else (((at - a) dot along) / square).coerceIn(0.0, 1.0)
    return at.distanceTo(a + along * share)
}

/** A loop as the points it runs through, its arcs and circles in short steps, to fill and to test against. */
fun loopPoints(loop: ProfileLoop): List<Vec2> = when (loop) {
    is ProfileLoop.Round -> (0 until STEPS).map { loop.centre + Vec2(cos(2 * PI * it / STEPS), sin(2 * PI * it / STEPS)) * loop.radius }
    is ProfileLoop.Path -> (listOf(loop.start) + loop.segments.map { it.end }).zipWithNext().zip(loop.segments).flatMap { (ends, segment) ->
        val (from, to) = ends
        when (segment) {
            is Segment.LineTo -> listOf(from)
            is Segment.ArcTo -> arcSteps(from, to, segment)
            is Segment.CurveTo -> curveSteps(segment.curve)
        }
    }
}

/** How far [arc] turns from [from] to [to], about its centre: positive counterclockwise. */
private fun turnOf(from: Vec2, to: Vec2, arc: Segment.ArcTo): Double {
    val start = atan2(from.y - arc.centre.y, from.x - arc.centre.x)
    val end = atan2(to.y - arc.centre.y, to.x - arc.centre.x)
    return (end - start).let { if (arc.counterclockwise) (it + 2 * PI) % (2 * PI) else -((start - end + 2 * PI) % (2 * PI)) }
}

private fun arcSteps(from: Vec2, to: Vec2, arc: Segment.ArcTo): List<Vec2> {
    val radius = from.distanceTo(arc.centre)
    val start = atan2(from.y - arc.centre.y, from.x - arc.centre.x)
    val turn = turnOf(from, to, arc)
    return (0 until STEPS).map { arc.centre + Vec2(cos(start + turn * it / STEPS), sin(start + turn * it / STEPS)) * radius }
}

/** Points along [curve] from its start, short of its end: [CURVE_STEPS] to each of its pieces. */
private fun curveSteps(curve: BSplineCurve): List<Vec2> = curve.knots.distinct().zipWithNext().flatMap { (a, b) ->
    (0 until CURVE_STEPS).map { curve.point(a + (b - a) * it / CURVE_STEPS).let { p -> Vec2(p.x, p.y) } }
}

/** Whether [at] lies inside the polygon [points], by the crossings of a ray to its right. */
private fun inside(points: List<Vec2>, at: Vec2): Boolean = points.indices.count { index ->
    val a = points[index]
    val b = points[(index + 1) % points.size]
    (a.y > at.y) != (b.y > at.y) && at.x < a.x + (at.y - a.y) / (b.y - a.y) * (b.x - a.x)
} % 2 == 1

/** [loop]'s area, whichever way it runs. */
private fun areaOf(loop: ProfileLoop): Double = when (loop) {
    is ProfileLoop.Round -> PI * loop.radius * loop.radius
    is ProfileLoop.Path -> kotlin.math.abs(loop.signedArea())
}

/** How long [loop] runs round. */
private fun lengthOf(loop: ProfileLoop): Double = when (loop) {
    is ProfileLoop.Round -> 2 * PI * loop.radius
    is ProfileLoop.Path -> (listOf(loop.start) + loop.segments.map { it.end }).zip(loop.segments) { from, segment ->
        when (segment) {
            is Segment.LineTo -> from.distanceTo(segment.end)
            is Segment.ArcTo -> from.distanceTo(segment.centre) * kotlin.math.abs(turnOf(from, segment.end, segment))
            is Segment.CurveTo -> (curveSteps(segment.curve) + segment.end).zipWithNext { a, b -> a.distanceTo(b) }.sum()
        }
    }.sum()
}

/** What a region measures: its [area] inside its outside and outside its holes, its [perimeter] round both, its [holes]. */
class RegionMeasures(val area: Double, val perimeter: Double, val holes: Int)

/** What [regions] measure together. */
fun measuresOf(regions: List<SketchRegion>): RegionMeasures = RegionMeasures(
    regions.sumOf { r -> areaOf(r.profile.outer) - r.profile.holes.sumOf(::areaOf) },
    regions.sumOf { r -> lengthOf(r.profile.outer) + r.profile.holes.sumOf(::lengthOf) },
    regions.sumOf { it.profile.holes.size },
)

// How finely an arc or a circle is followed, to fill a region and to find the one under the pointer.
private const val STEPS = 72

// Points to each piece of a curve a formula draws, to fill and measure it by: its pieces are already short.
private const val CURVE_STEPS = 4
