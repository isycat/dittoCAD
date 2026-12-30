package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Border
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.concurrent.Volatile
import kotlin.math.abs

/** How near a border, as a share of the span, a rail lies that runs along it: a file fits the border to the rail no nearer. */
private const val ON_BORDER = 1e-2

/** [surface], cut back where it was run on past it, with the border of its that [rail] of [face] lies on; null where none. */
internal fun railBorder(surface: Surface, rail: Edge, face: Face): Pair<BSplineSurface, Border>? = (surface as? BSplineSurface)?.let {
    val uv = it.parameters(rail.midpoint)
    borderAt(it, uv)?.let { border -> it to border } ?: cutBack(it, uv, face)
}

/**
 * [surface] cut back to the border of its file's own that [uv], the parameters of a point of a rail of [face], lies on,
 * and that border: a wall beside a face moved is run on straight past where the file ended it ([runOnPastBorders]), the
 * file's border left inside it as a knot written as often as the degree. Run on so, a fillet's surface leaves its ball;
 * cut back, it is widened round the ball again. The part kept is the one [face] lies on. Null where [uv] lies on no
 * such knot.
 */
private fun cutBack(surface: BSplineSurface, uv: Vec2, face: Face): Pair<BSplineSurface, Border>? {
    val matched = internalKnotNear(surface.knotsU, surface.degreeU, uv.x)?.let { true to it }
        ?: internalKnotNear(surface.knotsV, surface.degreeV, uv.y)?.let { false to it }
        ?: return null
    val (alongU, knot) = matched
    var afterCount = 0
    var beforeCount = 0
    for (edge in face.edges) {
        RailBordersWork.edgeParameterSearches++
        val edgeUv = surface.parameters(edge.midpoint)
        val coord = if (alongU) edgeUv.x else edgeUv.y
        when {
            coord > knot -> afterCount++
            coord < knot -> beforeCount++
        }
    }
    // The face lies past the knot where the most of its edges do: one of them is the rail, on it.
    val after = afterCount > beforeCount
    val parted = if (alongU) {
        surface.transposed().partedAlongV(knot).let { (a, b) -> a.transposed() to b.transposed() }
    } else {
        surface.partedAlongV(knot)
    }
    return (if (after) parted.second else parted.first) to Border(alongU, atEnd = !after)
}

/** First interior knot of [knots] with multiplicity at least [degree] within [ON_BORDER] of [value], in one O(K) pass. */
private fun internalKnotNear(knots: List<Double>, degree: Int, value: Double): Double? {
    if (knots.size < 2) return null
    val first = knots.first()
    val last = knots.last()
    val limit = ON_BORDER * (last - first)
    var i = 0
    while (i < knots.size) {
        val knot = knots[i]
        var j = i + 1
        while (j < knots.size && knots[j] == knot) j++
        val interior = knot > first && knot < last
        if (interior && j - i >= degree && abs(knot - value) <= limit) return knot
        i = j
    }
    return null
}

/** The border of [surface] that [uv] lies on; null where it lies on none. */
private fun borderAt(surface: BSplineSurface, uv: Vec2): Border? {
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

/** Counted B-spline parameter searches over face edges inside [railBorder]. */
internal object RailBordersWork {
    @Volatile
    var edgeParameterSearches = 0L
}
