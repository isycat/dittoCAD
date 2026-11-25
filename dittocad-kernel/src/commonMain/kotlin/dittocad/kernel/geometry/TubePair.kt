package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * Two tubes, each the points at one distance from a curve, its spine: a pipe of one radius, a cylinder or a torus. A
 * point of [first] lies on [second] too where G, its squared distance from the first's spine less its squared distance
 * from the second's, equals the first's radius squared less the second's. G's gradient is twice the step from the first
 * spine's nearest point to the second's, and its Hessian 2(T₂T₂ᵀ/σ₂ − T₁T₁ᵀ/σ₁), T the spine's unit tangent at its
 * nearest point and σ = 1 − (p − nearest)·κ, κ its curvature there. Two tubes about spines close beside each other, as
 * two fillets of one size on a face's two rims are, cross at a small angle, and a cell must be that small for their
 * own bends to show it; G changes there as slowly as the spines part, and shows a cell far larger clear of their curve
 * or crossed by it once.
 */
internal class TubePair private constructor(private val first: Tube, private val second: Tube) {
    /** Where within [region] the tubes cannot meet, told by their spines' distance ([TubeSpacing]), to [smallest] spans. */
    fun spacing(region: Aabb, smallest: Double): TubeSpacing = TubeSpacing(first, second, region, smallest)

    /**
     * How G stands within [radius] of [centre]: its value and gradient at the centre, and a bound on its Hessian all
     * over that ball. Null where a point of the ball lies as far from either spine as the spine's centre of curvature.
     */
    fun at(centre: Vec3, radius: Double): Reading? {
        val one = first.nearest(centre, radius) ?: return null
        val other = second.nearest(centre, radius) ?: return null
        val value = one.squared - other.squared - (first.radius * first.radius - second.radius * second.radius)
        val gradient = (one.off - other.off) * 2.0
        // T₁T₁ᵀ and T₂T₂ᵀ differ by the sine between the tangents, which grows by the tangents' turns across the ball;
        // 1/σ₁ and 1/σ₂ each lie within their spreads of one.
        val skew = (one.tangent cross other.tangent).length + 2.0 * (one.turn + other.turn) * radius
        val slides = (one.spread + other.spread) / ((1.0 - one.spread) * (1.0 - other.spread))
        return Reading(value, gradient, 2.0 * (skew / (1.0 - other.spread) + slides), radius)
    }

    /** The sine of the angle at which [surface], either tube, crosses G's level through [p]; nothing where G has no slope there. */
    fun crossingSine(surface: Surface, p: Vec3): Double = at(p, 0.0)?.normal?.let { (surface.gradient(p) cross it).length } ?: 0.0

    /** G within a ball of [radius]: its [value] and [gradient] at the centre and [bend], a bound on its Hessian all over the ball. */
    class Reading(private val value: Double, private val gradient: Vec3, private val bend: Double, private val radius: Double) {
        private val slope = gradient.length

        /** Whether G stays off nothing all over the ball, which then holds no point of both tubes. */
        val clear: Boolean get() = abs(value) > slope * radius + bend * radius * radius * HALF

        /**
         * G over its slope at the centre, which changes at the rate of one along its [normal] there and strays from that
         * by no more than half its Hessian over its slope times [within] squared: none where it has no slope.
         */
        internal fun linear(within: Double): NearlyLinear? =
            normal?.let { NearlyLinear(value / slope, it, bend * within * within * HALF / slope) }

        /** G's unit normal at the centre; none where its gradient is nothing. */
        val normal: Vec3? get() = gradient.takeIf { slope > 0.0 }?.let { it / slope }

        /**
         * How fast G's unit normal turns anywhere in the ball, at most: its Hessian over its slope, which falls across
         * the ball by no more than the Hessian allows. Unbounded where it may fall to nothing.
         */
        val bendOfLevel: Double get() = (slope - bend * radius).let { least -> if (least > 0.0) bend / least else Double.POSITIVE_INFINITY }
    }

    /**
     * What a tube's spine gives at its nearest point to a ball's centre: the step from that point to the centre, [off],
     * and the unit tangent there, how fast the tangent at the nearest point turns as a point moves within the ball ([turn]), and
     * how far σ strays from one anywhere in the ball ([spread]); and the nearest point's parameter [t] and the least σ
     * anywhere in the ball, [least]: the nearest point of any point of the ball lies within the ball's radius over it
     * of the centre's, along the spine.
     */
    class Nearest(val off: Vec3, val tangent: Vec3, val turn: Double, val spread: Double, val t: Double, val least: Double) {
        val squared: Double get() = off dot off
    }

    /**
     * A tube of [radius] about [spine], a curve in the plane square to [normal] where it lies in one, and ending at
     * [ends] where it does not run on without end or close.
     */
    class Tube(val spine: Curve, val radius: Double, val normal: Vec3?, val ends: List<Vec3> = emptyList()) {
        /**
         * Its nearest point to [centre], read for the ball of [radius] about it. The spine bends by no more than κ
         * near, so the nearest point moves by no more than one over σ as fast as a point does, and T turns by κ as it
         * moves; 1 − σ is the step from the nearest point times κ, which lies in the spine's plane where it has one,
         * so only that step's share along the plane counts. Null where a point of the ball may lie as far as one over
         * κ, where σ comes to nothing and the nearest point jumps.
         */
        fun nearest(centre: Vec3, radius: Double): Nearest? {
            val t = spine.parameter(centre)
            val foot = spine.point(t)
            val off = centre - foot
            val farthest = off.length + radius
            val bend = spine.curvatureNear(centre, farthest + radius)
            val least = 1.0 - farthest * bend
            // Its nearest point to a point of the ball lies within the farthest distance of that point: where an end
            // lies that near, the nearest point may be the end, about which the distance bends as about a point.
            if (least <= 0.0 || ends.any { it.distanceTo(centre) <= farthest + radius }) return null
            val along = normal?.let { (off - it * (off dot it)).length + radius * (1.0 + 1.0 / least) } ?: farthest
            val spread = minOf(farthest, along) * bend
            return Nearest(off, spine.derivative(t).normalized(), bend / least, spread, t, least)
        }
    }

    companion object {
        /** The pair, where both are tubes of one radius: a pipe whose ball keeps its size, a cylinder or a torus; null otherwise. */
        fun of(a: Surface, b: Surface): TubePair? {
            val first = tube(a) ?: return null
            val second = tube(b) ?: return null
            return TubePair(first, second)
        }

        /** [surface] as a tube of one radius about its spine: a pipe whose ball keeps its size, a cylinder or a torus; null otherwise. */
        fun tube(surface: Surface): Tube? = when (surface) {
            is Cylinder -> Tube(Line(surface.frame.origin, surface.frame.z), surface.radius, null)
            is Torus -> Tube(Circle(surface.frame, surface.major), surface.minor, surface.frame.z)
            is Pipe -> if (surface.varies) null else spined(surface.spine, surface.radius)
            else -> null
        }

        /**
         * A pipe's tube about a line, a circle, an ellipse or a traced curve, which lies in the plane of either of
         * its surfaces that is one; none about any other spine.
         */
        private fun spined(spine: Curve, radius: Double): Tube? = when (spine) {
            is Line -> Tube(spine, radius, null)
            is Circle -> Tube(spine, radius, spine.frame.z)
            is Ellipse -> Tube(spine, radius, spine.frame.z)
            is IntersectionCurve -> Tube(
                spine,
                radius,
                listOf(spine.first, spine.second).firstNotNullOfOrNull { (it as? Plane)?.frame?.z },
                if (spine.trace.closed) emptyList() else spine.trace.points.let { listOf(it.first(), it.last()) },
            )
            else -> null
        }

        private const val HALF = 0.5
    }
}

/**
 * Whether a step of [length] from [here] may bend little enough to be proven where both surfaces are tubes: either's
 * bend there, [bends], and that of the level they meet on ([TubePair]) over the sine the two cross at.
 */
internal fun Meeting.mayStepOnLevel(here: Vec3, length: Double, bends: Pair<Double, Double>): Boolean = tubes?.let { pair ->
    pair.at(here, length)?.bendOfLevel?.let { level ->
        listOf(first to bends.first, second to bends.second).any { (tube, bend) ->
            length * (bend + level) <= PIECE_BEND * pair.crossingSine(tube, here)
        }
    }
} == true

/**
 * Where both surfaces are tubes, the sine at which either crosses the level they meet on ([TubePair]) at [p], the
 * greater: there the curve is clear of their touching, however gently they cross. Nothing for any other pair.
 */
internal fun Meeting.levelSine(p: Vec3): Double = tubes?.let { maxOf(it.crossingSine(first, p), it.crossingSine(second, p)) } ?: 0.0
