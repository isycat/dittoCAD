package dittocad.drawing

import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** The pieces of [line] within [radius] of [centre], moved so [centre] is their origin. */
internal fun clipped(line: ViewLine, centre: Vec2, radius: Double): List<ViewLine> {
    val arc = line.arc
    if (arc != null) return clippedArc(arc, centre, radius).map { piece -> ViewLine(arcPoints(piece), line.kind, piece) }
    val inside = line.points.zipWithNext().flatMap { (a, b) ->
        val stops = listOf(0.0) + segmentCrossings(a, b, centre, radius) + listOf(1.0)
        fun at(t: Double) = when (t) {
            0.0 -> a
            1.0 -> b
            else -> a + (b - a) * t
        }
        stops.zipWithNext().map { (from, to) -> at(from) to at(to) }
    }.filter { (from, to) -> ((from + to) * HALF).distanceTo(centre) <= radius }
    val pieces = inside.fold(emptyList<List<Vec2>>()) { pieces, (from, to) ->
        val last = pieces.lastOrNull()
        if (last != null && last.last() == from) pieces.dropLast(1) + listOf(last + to) else pieces + listOf(listOf(from, to))
    }
    return pieces.map { piece -> ViewLine(piece.map { it - centre }, line.kind) }
}

/** Where, as fractions of the way from [a] to [b], the segment crosses the circle about [centre] of [radius]. */
internal fun segmentCrossings(a: Vec2, b: Vec2, centre: Vec2, radius: Double): List<Double> {
    val d = b - a
    val f = a - centre
    val qa = d dot d
    val qb = 2 * (f dot d)
    val qc = (f dot f) - radius * radius
    val discriminant = qb * qb - 4 * qa * qc
    if (qa == 0.0 || discriminant <= 0.0) return emptyList()
    val root = sqrt(discriminant)
    return listOf((-qb - root) / (2 * qa), (-qb + root) / (2 * qa)).filter { it > 0.0 && it < 1.0 }
}

/** The pieces of [arc] within [radius] of [centre], moved so [centre] is their origin. */
private fun clippedArc(arc: SeenArc, centre: Vec2, radius: Double): List<SeenArc> {
    val apart = arc.centre.distanceTo(centre)
    val crossing = apart > 0.0 && apart < arc.radius + radius && apart > abs(arc.radius - radius)
    val angles = if (crossing) {
        val towards = (centre - arc.centre).let { atan2(it.y, it.x) }
        val spread = acos(((arc.radius * arc.radius + apart * apart - radius * radius) / (2 * arc.radius * apart)).coerceIn(-1.0, 1.0))
        listOf(towards - spread, towards + spread)
    } else {
        emptyList()
    }
    val within = angles.flatMap { angle ->
        (-TURNS_BACK..TURNS_BACK).map { angle + TURN * it }
    }.filter { it > arc.from && it < arc.to }.sorted()
    val stops = listOf(arc.from) + within + listOf(arc.to)
    return stops.zipWithNext().filter { (from, to) ->
        val mid = (from + to) * HALF
        (arc.centre + Vec2(cos(mid), sin(mid)) * arc.radius).distanceTo(centre) <= radius
    }.map { (from, to) -> SeenArc(arc.centre - centre, arc.radius, from, to) }
}

/** Points along [arc], a degree or less apart. */
private fun arcPoints(arc: SeenArc): List<Vec2> {
    val count = max(1, ceil((arc.to - arc.from) / ARC_STEP).toInt())
    return List(count + 1) { arc.from + (arc.to - arc.from) * it / count }.map { arc.centre + Vec2(cos(it), sin(it)) * arc.radius }
}

private const val HALF = 0.5
private const val TURN = 2 * PI
private const val TURNS_BACK = 2
private const val ARC_STEP = PI / 180
