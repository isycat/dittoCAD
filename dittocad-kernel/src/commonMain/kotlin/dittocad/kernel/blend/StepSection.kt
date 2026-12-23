package dittocad.kernel.blend

import dittocad.kernel.math.Vec2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The section across a step: its face [width] wide between its convex and its concave edge, the angle inside the
 * [solid] at the convex edge and the [open] one outside it at the concave edge.
 *
 * Rounds on both edges too large to lie side by side on the face are laid as one after the other is: the round of the
 * concave edge first, resting on the step's face where it has room there and on the convex edge where it has none, as
 * a ball rolled along the wall beyond that edge rests on the rim of the step; then the round of the convex edge,
 * touching the face beyond that edge and the first round. Drawn with the concave edge at the origin and the face
 * along x to the convex edge, the solid below it.
 */
internal class StepSection(val width: Double, val solid: Double, val open: Double) {
    private val edge = Vec2(width, 0.0)

    // Along the face beyond the concave edge away from that edge, and off it into the open.
    private val up = Vec2(cos(open), sin(open))
    private val off = Vec2(sin(open), -cos(open))

    // Along the face beyond the convex edge away from that edge, and off it into the solid.
    private val down = Vec2(-cos(solid), -sin(solid))
    private val within = Vec2(-sin(solid), cos(solid))

    /** The lines the two rounds' common tangent, where they touch, cuts the step's three faces along. */
    class Tangent(val fromConvex: Double, val fromConcave: Double, val alongOuter: Double, val alongInner: Double) {
        val least: Double get() = minOf(minOf(fromConvex, fromConcave), minOf(alongOuter, alongInner))
    }

    /** Whether rounds of [round] and [fill] have no room side by side on the step's face, by more than [slack]. */
    fun pass(round: Double, fill: Double, slack: Double): Boolean = round / tan(solid / 2) + fill / tan(open / 2) > width + slack

    /** The larger `t` with `|from + along t| = far`, [along] a unit vector; null where no point of that line is so far. */
    private fun reach(from: Vec2, along: Vec2, far: Double): Double? {
        val half = from dot along
        val under = half * half - (from dot from) + far * far
        return if (under >= 0.0) sqrt(under) - half else null
    }

    /** The centre of the concave edge's round of [fill]: on the step's face where it rests there, else on the convex edge. */
    private fun filled(fill: Double): Vec2? {
        val rests = fill / tan(open / 2)
        return if (rests <= width) Vec2(rests, fill) else reach(off * fill - edge, up, fill)?.let { up * it + off * fill }
    }

    /**
     * Where the tangent the rounds of [round] and [fill] share, at the point they touch, cuts the step's face and the
     * faces beyond its edges: how far from each edge. Null where the rounds do not come together so.
     */
    fun tangent(round: Double, fill: Double): Tangent? {
        val concave = filled(fill) ?: return null
        val start = edge + within * round
        val convex = reach(start - concave, down, round + fill)?.let { start + down * it } ?: return null
        val normal = (convex - concave) * (1.0 / (round + fill))
        val touch = concave + normal * fill
        val (across, outer, inner) = Triple(normal.x, down dot normal, up dot normal)
        if (across == 0.0 || outer == 0.0 || inner == 0.0) return null
        val cut = touch.x + touch.y * normal.y / across
        return Tangent(width - cut, cut, ((touch - edge) dot normal) / outer, (touch dot normal) / inner)
    }
}
