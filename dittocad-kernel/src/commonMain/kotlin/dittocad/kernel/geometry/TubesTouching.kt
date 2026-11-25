package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Whether every point the faces [first] and [second] share, if any, lies within [fine] of one of [touches], where both are
 * tubes ([TubePair]) whose spines' speed and bends are known in closed form: a line, a circle or an ellipse.
 *
 * A point of a tube of radius r about spine s lies r from the spine's point at its own parameter along the spine, t.
 * A point of both tubes then lies r₁ from s₁(t) and r₂ from s₂(τ), so those spine points lie no further apart than
 * R = r₁ + r₂: Φ(t, τ) = |s₁(t) − s₂(τ)|² − R² is nothing or less there. Over the box of the faces' parameters along
 * their spines, Φ is bounded below box by box from its Taylor polynomial of second order about the box's middle and a
 * bound on its third derivatives over the box; the spines' distance alone, which changes no faster than they run,
 * clears a box far off. A box where Φ stays above nothing holds no shared point. Where two tubes touch from outside,
 * Φ comes to nothing only at the touch and rises away from it, however slowly along the spines: boxes are halved about
 * the touch alone, till every shared point a box may hold lies within [fine] of the touching point. Such a point lies
 * r₁ along the step from s₁(t) to s₂(τ), off it by no more than the two spheres' circle where they cross at the least
 * spine distance Φ allows.
 *
 * False where either face is not such a tube, or the boxes are halved past [MOST_BOXES]: where the tubes touch from
 * inside, or cross, Φ is below nothing all along their curve.
 */
internal fun touchingOnlyAt(first: FaceSide, second: FaceSide, touches: List<Vec3>, fine: Double): Boolean {
    val one = SpineStretch.of(first) ?: return false
    val other = SpineStretch.of(second) ?: return false
    return TouchBoxes(one, other, touches, fine).allClear()
}

/**
 * A face's tube with the [stretch] of its spine its points lie about, and bounds on the spine's speed ([fastest]) and
 * on its second and third derivatives ([bend]) by its parameter: a line has neither; a circle's or an ellipse's are its
 * point's step from its [centre] and its velocity turned back, no longer than its largest radius.
 */
private class SpineStretch(
    val tube: TubePair.Tube,
    val stretch: ClosedFloatingPointRange<Double>,
    val fastest: Double,
    val bend: Double,
    private val centre: Vec3?,
) {
    fun point(t: Double): Vec3 = tube.spine.point(t)

    fun derivative(t: Double): Vec3 = tube.spine.derivative(t)

    /** The second derivative where the spine's point is [at]. */
    fun second(at: Vec3): Vec3 = centre?.let { it - at } ?: Vec3.ZERO

    companion object {
        fun of(side: FaceSide): SpineStretch? {
            val tube = TubePair.tube(side.surface) ?: return null
            // A cylinder's height along its axis, a torus's and a pipe's first parameter, is its spine's parameter.
            val stretch = when (side.surface) {
                is Cylinder -> side.low.y..side.high.y
                else -> side.low.x..side.high.x
            }
            return when (val spine = tube.spine) {
                is Line -> SpineStretch(tube, stretch, spine.direction.length, 0.0, null)
                is Circle -> SpineStretch(tube, stretch, spine.radius, spine.radius, spine.frame.origin)
                is Ellipse -> max(spine.major, spine.minor).let { SpineStretch(tube, stretch, it, it, spine.frame.origin) }
                else -> null
            }
        }
    }
}

/**
 * A quadratic in two variables, g₁x + g₂y + (h₁₁x² + 2h₁₂xy + h₂₂y²)/2. Its least over a box about nothing is where its
 * gradient vanishes, where that lies in the box and it rises every way there, or else on an edge, along which it is a
 * quadratic in one variable, least at an end or where its slope vanishes.
 */
private class Quadratic(val g1: Double, val g2: Double, val h11: Double, val h12: Double, val h22: Double) {
    private fun at(x: Double, y: Double): Double = g1 * x + g2 * y + (h11 * x * x + 2.0 * h12 * x * y + h22 * y * y) * HALF

    /** Its least where x lies within [w1] of nothing and y within [w2]. */
    fun leastOver(w1: Double, w2: Double): Double {
        val determinant = h11 * h22 - h12 * h12
        val inside = if (h11 > 0.0 && determinant > 0.0) {
            val x = (h12 * g2 - h22 * g1) / determinant
            val y = (h12 * g1 - h11 * g2) / determinant
            if (abs(x) <= w1 && abs(y) <= w2) at(x, y) else Double.POSITIVE_INFINITY
        } else {
            Double.POSITIVE_INFINITY
        }
        val acrossX = listOf(-w1, w1).map { x -> along(g2 + h12 * x, h22, w2) { y -> at(x, y) } }
        val acrossY = listOf(-w2, w2).map { y -> along(g1 + h12 * y, h11, w1) { x -> at(x, y) } }
        return minOf(inside, (acrossX + acrossY).min())
    }

    /** The least of [value] along an edge, where it runs as slope·s + bend·s²/2 and a constant, s within [width] of nothing. */
    private fun along(slope: Double, bend: Double, width: Double, value: (Double) -> Double): Double {
        val ends = minOf(value(-width), value(width))
        val turning = (-slope / bend).takeIf { bend > 0.0 && abs(it) <= width }
        return turning?.let { minOf(ends, value(it)) } ?: ends
    }
}

private class TouchBoxes(
    private val one: SpineStretch,
    private val other: SpineStretch,
    private val touches: List<Vec3>,
    private val fine: Double,
) {
    private val r1 = one.tube.radius
    private val r2 = other.tube.radius
    private val reach = r1 + r2

    /** A box of the two spines' parameters: [t] along the first, [tau] along the second. */
    private class Box(val t: ClosedFloatingPointRange<Double>, val tau: ClosedFloatingPointRange<Double>) {
        val h1: Double get() = (t.endInclusive - t.start) * HALF
        val h2: Double get() = (tau.endInclusive - tau.start) * HALF
        val middleT: Double get() = t.start + h1
        val middleTau: Double get() = tau.start + h2
    }

    fun allClear(): Boolean {
        val pending = ArrayDeque(listOf(Box(one.stretch, other.stretch)))
        var boxes = 0
        while (pending.isNotEmpty()) {
            val box = pending.removeLast()
            if (++boxes > MOST_BOXES) return false
            TracingWork.touchBoxes += 1
            if (holdsNoneApart(box)) continue
            val (t, tau) = box.t to box.tau
            if (one.fastest * box.h1 >= other.fastest * box.h2) {
                pending.addLast(Box(t.start..box.middleT, tau))
                pending.addLast(Box(box.middleT..t.endInclusive, tau))
            } else {
                pending.addLast(Box(t, tau.start..box.middleTau))
                pending.addLast(Box(t, box.middleTau..tau.endInclusive))
            }
        }
        return true
    }

    /** Whether [box] holds no shared point, or none further than [fine] from a touching point. */
    private fun holdsNoneApart(box: Box): Boolean {
        val p = one.point(box.middleT)
        val step = other.point(box.middleTau) - p
        val apart = step.length
        // How far either spine point runs from the box's middle, at most, along their arcs together.
        val arcs = one.fastest * box.h1 + other.fastest * box.h2
        if (apart - arcs > reach) return true
        val least = phiAbove(box, p, step, apart + arcs)
        if (least > 0.0) return true
        return apart > 0.0 && withinFine(p, step, one.fastest * box.h1, arcs, least)
    }

    /**
     * A bound below Φ over [box]: its Taylor polynomial of second order about the middle, least over the box, less what
     * its third derivatives allow there, with d = s₂ − s₁ the [step] from the first spine's point [p], no longer than
     * [far] anywhere in the box. Φ_t = −2 d·s₁′, Φ_τ = 2 d·s₂′, Φ_tt = 2(|s₁′|² − d·s₁″), Φ_ττ = 2(|s₂′|² + d·s₂″),
     * Φ_tτ = −2 s₁′·s₂′; Φ_ttt = 6 s₁′·s₁″ − 2 d·s₁‴, Φ_ttτ = −2 s₂′·s₁″, Φ_tττ = −2 s₁′·s₂″, Φ_τττ = 6 s₂′·s₂″ + 2 d·s₂‴.
     */
    private fun phiAbove(box: Box, p: Vec3, step: Vec3, far: Double): Double {
        val (h1, h2) = box.h1 to box.h2
        val (v1, v2) = one.derivative(box.middleT) to other.derivative(box.middleTau)
        val (a1, a2) = one.second(p) to other.second(p + step)
        val taylor = Quadratic(
            -2.0 * (step dot v1),
            2.0 * (step dot v2),
            2.0 * ((v1 dot v1) - (step dot a1)),
            -2.0 * (v1 dot v2),
            2.0 * ((v2 dot v2) + (step dot a2)),
        )
        val (s1, s2) = one.fastest to other.fastest
        val (b1, b2) = one.bend to other.bend
        val third = (6.0 * s1 * b1 + 2.0 * far * b1) * h1 * h1 * h1 + 3.0 * (2.0 * s2 * b1) * h1 * h1 * h2 +
            3.0 * (2.0 * s1 * b2) * h1 * h2 * h2 + (6.0 * s2 * b2 + 2.0 * far * b2) * h2 * h2 * h2
        return (step dot step) - reach * reach + taylor.leastOver(h1, h2) - third / SIX
    }

    /**
     * Whether every shared point whose spine points lie in the box lies within [fine] of a touching point: such a point
     * lies on the first sphere, off the point r₁ along the step [step] from the middle's first spine point [p] by the
     * spheres' crossing circle at the spines' least distance Φ allows above [least]; the first spine point runs [run]
     * from [p] at most, and the step's direction turns by no more than twice the [arcs] both run over its length.
     */
    private fun withinFine(p: Vec3, step: Vec3, run: Double, arcs: Double, least: Double): Boolean {
        val apart = step.length
        val nearest = reach * reach + least
        // The crossing circle grows as the spheres' centres close only while they keep further apart than this.
        if (nearest <= abs(r1 * r1 - r2 * r2) || arcs >= apart) return false
        val closest = sqrt(nearest)
        val cosine = ((r1 * r1 + closest * closest - r2 * r2) / (2.0 * r1 * closest)).coerceAtMost(1.0)
        val circle = r1 * sqrt(2.0 * (1.0 - cosine))
        val spread = run + 2.0 * r1 * arcs / apart + circle
        val at = p + step * (r1 / apart)
        return touches.any { it.distanceTo(at) + spread <= fine }
    }

    private companion object {
        const val SIX = 6.0

        /** The most boxes looked at before the tubes are given up as not shown to touch only. */
        const val MOST_BOXES = 4096
    }
}

private const val HALF = 0.5
