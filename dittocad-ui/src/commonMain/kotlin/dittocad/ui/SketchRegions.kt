package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.math.Vec2
import dittocad.model.evaluation.SketchRegion
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.curveSteps
import dittocad.model.evaluation.holds
import dittocad.model.evaluation.loopPoints
import dittocad.model.evaluation.turnOf
import kotlin.math.PI

/** The regions [solved] encloses, each by its name: what a pick names, an extrusion keeps and a fill draws. */
fun regionsOf(solved: SolvedSketch): List<SketchRegion> = solved.regions.orNull().orEmpty()

/** The name of the region of [solved] that [at] lies in, inside its outside and outside its holes; null in none. */
fun regionAt(solved: SolvedSketch, at: Vec2): String? = regionsOf(solved).firstOrNull { it.profile.holds(at) }?.name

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
