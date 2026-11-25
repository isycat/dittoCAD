package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Border
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/** How near a border, as a share of the span, a rail lies that runs along it: a file fits the border to the rail no nearer. */
private const val ON_BORDER = 1e-2

/** [surface], cut back where it was run on past it, with the border of its that [rail] of [face] lies on; null where none. */
internal fun railBorder(surface: Surface, rail: Edge, face: Face): Pair<BSplineSurface, Border>? = (surface as? BSplineSurface)?.let {
    borderAt(it, rail.midpoint)?.let { border -> it to border } ?: cutBack(it, rail.midpoint, face)
}

/**
 * [surface] cut back to the border of its file's own that [at], a point of a rail of [face], lies on, and that
 * border: a wall beside a face moved is run on straight past where the file ended it ([runOnPastBorders]), the file's
 * border left inside it as a knot written as often as the degree. Run on so, a fillet's surface leaves its ball; cut
 * back, it is widened round the ball again. The part kept is the one [face] lies on. Null where [at] lies on no such knot.
 */
private fun cutBack(surface: BSplineSurface, at: Vec3, face: Face): Pair<BSplineSurface, Border>? {
    val uv = surface.parameters(at)
    val inside = face.edges.map { surface.parameters(it.midpoint) }
    return listOf(true, false).firstNotNullOfOrNull { alongU ->
        val (degree, knots) = if (alongU) surface.degreeU to surface.knotsU else surface.degreeV to surface.knotsV
        val span = knots.last() - knots.first()
        val value = if (alongU) uv.x else uv.y
        val knot =
            knots.distinct().filter { knot -> knot > knots.first() && knot < knots.last() && knots.count { it == knot } >= degree }
                .firstOrNull { abs(it - value) <= ON_BORDER * span } ?: return@firstNotNullOfOrNull null
        // The face lies past the knot where the most of its edges do: one of them is the rail, on it.
        val after = inside.count { (if (alongU) it.x else it.y) > knot } > inside.count { (if (alongU) it.x else it.y) < knot }
        val parted = if (alongU) {
            surface.transposed().partedAlongV(knot).let { (a, b) ->
                a.transposed() to b.transposed()
            }
        } else {
            surface.partedAlongV(knot)
        }
        (if (after) parted.second else parted.first) to Border(alongU, atEnd = !after)
    }
}

/** The border of [surface] that [at], a point of a rail, lies on; null where it lies on none. */
private fun borderAt(surface: BSplineSurface, at: Vec3): Border? {
    val uv = surface.parameters(at)
    val near = { value: Double, end: Double, span: ClosedFloatingPointRange<Double> ->
        abs(value - end) <= ON_BORDER * (span.endInclusive - span.start)
    }
    return when {
        near(uv.x, surface.spanU.start, surface.spanU) -> Border(alongU = true, atEnd = false)
        near(uv.x, surface.spanU.endInclusive, surface.spanU) -> Border(alongU = true, atEnd = true)
        near(uv.y, surface.spanV.start, surface.spanV) -> Border(alongU = false, atEnd = false)
        near(uv.y, surface.spanV.endInclusive, surface.spanV) -> Border(alongU = false, atEnd = true)
        else -> null
    }
}
