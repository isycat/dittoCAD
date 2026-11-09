package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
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

/** A loop as the points it runs through, its arcs and circles in short steps, to fill and to test against. */
fun loopPoints(loop: ProfileLoop): List<Vec2> = when (loop) {
    is ProfileLoop.Round -> (0 until STEPS).map { loop.centre + Vec2(cos(2 * PI * it / STEPS), sin(2 * PI * it / STEPS)) * loop.radius }
    is ProfileLoop.Path -> (listOf(loop.start) + loop.segments.map { it.end }).zipWithNext().zip(loop.segments).flatMap { (ends, segment) ->
        val (from, to) = ends
        when (segment) {
            is Segment.LineTo -> listOf(from)
            is Segment.ArcTo -> arcSteps(from, to, segment)
        }
    }
}

private fun arcSteps(from: Vec2, to: Vec2, arc: Segment.ArcTo): List<Vec2> {
    val radius = from.distanceTo(arc.centre)
    val start = atan2(from.y - arc.centre.y, from.x - arc.centre.x)
    val end = atan2(to.y - arc.centre.y, to.x - arc.centre.x)
    val turn = (end - start).let { if (arc.counterclockwise) (it + 2 * PI) % (2 * PI) else -((start - end + 2 * PI) % (2 * PI)) }
    return (0 until STEPS).map { arc.centre + Vec2(cos(start + turn * it / STEPS), sin(start + turn * it / STEPS)) * radius }
}

/** Whether [at] lies inside the polygon [points], by the crossings of a ray to its right. */
private fun inside(points: List<Vec2>, at: Vec2): Boolean = points.indices.count { index ->
    val a = points[index]
    val b = points[(index + 1) % points.size]
    (a.y > at.y) != (b.y > at.y) && at.x < a.x + (at.y - a.y) / (b.y - a.y) * (b.x - a.x)
} % 2 == 1

// How finely an arc or a circle is followed, to fill a region and to find the one under the pointer.
private const val STEPS = 72
