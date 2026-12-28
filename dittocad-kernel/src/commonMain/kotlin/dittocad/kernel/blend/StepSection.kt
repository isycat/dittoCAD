package dittocad.kernel.blend

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.atan2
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

    /** Whether the concave edge's round of [fill] has room to rest on the step's face: its contact there lies on it. */
    fun rests(fill: Double): Boolean = fill / tan(open / 2) <= width

    fun reversed(): StepSection = StepSection(width, open, solid)

    // Swapping the two walls and reversing both axes makes the outside round the one held in place.
    private fun outsideFirst(round: Double, fill: Double): Pair<Vec2, Vec2>? {
        val (other, held) = reversed().centres(fill, round) ?: return null
        return (edge - held) to (edge - other)
    }

    /** The centre of the concave edge's round of [fill]: on the step's face where it rests there, else on the convex edge. */
    private fun filled(fill: Double): Vec2? =
        if (rests(fill)) Vec2(fill / tan(open / 2), fill) else reach(off * fill - edge, up, fill)?.let { up * it + off * fill }

    /** The centres of the rounds of [round] and [fill], the convex edge's first; null where they do not come together. */
    fun centres(round: Double, fill: Double): Pair<Vec2, Vec2>? {
        val concave = filled(fill) ?: return null
        val start = edge + within * round
        return reach(start - concave, down, round + fill)?.let { (start + down * it) to concave }
    }

    /**
     * The section of the rounds from the face beyond the concave edge down to the one beyond the convex edge, each point
     * across from the concave edge and up from the step's face: where the concave edge's round, centred [concave],
     * leaves its face at the [top], where the convex edge's, centred [convex], comes to its own at the [bottom], and
     * between them the place the rounds [touch], or else where each [rest]s on the step's face.
     */
    inner class Laid(val concave: Vec2, val convex: Vec2, private val fill: Double, private val round: Double, val touch: Vec2?) {
        val top: Vec2 = concave - off * fill
        val bottom: Vec2 = convex - within * round
        val rest: Pair<Vec2, Vec2> = Vec2(concave.x, 0.0) to Vec2(convex.x, 0.0)

        /** How far across the section is at [height], on its [part]: the wall, the concave round, the face, the convex round, the face beyond. */
        fun reach(part: Int, height: Double): Double = when (part) {
            0 -> height * up.x / up.y
            1 -> concave.x - half(fill, height - concave.y)
            2 + 1 -> convex.x + half(round, height - convex.y)
            2 -> width
            else -> width + height * down.x / down.y
        }

        private fun half(radius: Double, off: Double): Double = sqrt(maxOf(0.0, radius * radius - off * off))
    }

    /**
     * The rounds of [round] and [fill] as laid along a side that is carried on round a sharp corner. Where they have
     * no room side by side the convex edge's round is the ordinary one where it has room on the step's face, and the
     * concave edge's is laid on it, touching the face beyond its own edge; elsewhere as [centres] has them. Null where
     * they do not come together.
     */
    fun carried(round: Double, fill: Double, slack: Double, holdOutside: Boolean = false): Laid? {
        val back = round / tan(solid / 2)
        val ordinary = Vec2(width - back, -round)
        if (!pass(round, fill, -slack)) return Laid(Vec2(fill / tan(open / 2), fill), ordinary, fill, round, null)
        val centres = if (holdOutside) {
            outsideFirst(round, fill)
        } else if (back <= width + slack) {
            reach(off * fill - ordinary, up, round + fill)?.let { ordinary to up * it + off * fill }
        } else {
            centres(round, fill)
        }
        return centres?.let { (convex, concave) ->
            Laid(concave, convex, fill, round, concave + (convex - concave) * (fill / (round + fill)))
        }
    }

    companion object {
        /**
         * The section of a step across [between] from [from], on its convex edge beside [outer], to [to], on its concave
         * edge beside [inner].
         */
        fun across(from: Vec3, to: Vec3, outer: Face, between: Face, inner: Face): StepSection {
            val turn = { a: Vec3, b: Vec3 -> atan2((a cross b).length, a dot b) }
            val solid = PI - turn(outer.normalAt(from), between.normalAt(from))
            val open = PI - turn(inner.normalAt(to), between.normalAt(to))
            return StepSection(from.distanceTo(to), solid, open)
        }
    }

    /**
     * Where the tangent the rounds of [round] and [fill] share, at the point they touch, cuts the step's face and the
     * faces beyond its edges: how far from each edge. Null where the rounds do not come together so.
     */
    fun tangent(round: Double, fill: Double, holdOutside: Boolean = false): Tangent? {
        val (convex, concave) = (if (holdOutside) outsideFirst(round, fill) else centres(round, fill)) ?: return null
        val normal = (convex - concave) * (1.0 / (round + fill))
        val touch = concave + normal * fill
        val (across, outer, inner) = Triple(normal.x, down dot normal, up dot normal)
        if (across == 0.0 || outer == 0.0 || inner == 0.0) return null
        val cut = touch.x + touch.y * normal.y / across
        return Tangent(width - cut, cut, ((touch - edge) dot normal) / outer, (touch dot normal) / inner)
    }
}
