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
private class Quadratic {
    private var g1 = 0.0
    private var g2 = 0.0
    private var h11 = 0.0
    private var h12 = 0.0
    private var h22 = 0.0

    fun set(g1: Double, g2: Double, h11: Double, h12: Double, h22: Double) {
        this.g1 = g1
        this.g2 = g2
        this.h11 = h11
        this.h12 = h12
        this.h22 = h22
    }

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
        val lowX = alongX(-w1, w2)
        val highX = alongX(w1, w2)
        val lowY = alongY(-w2, w1)
        val highY = alongY(w2, w1)
        return minOf(inside, minOf(lowX, highX), minOf(lowY, highY))
    }

    private fun alongX(x: Double, w2: Double): Double {
        val ends = minOf(at(x, -w2), at(x, w2))
        if (h22 <= 0.0) return ends
        val y = -(g2 + h12 * x) / h22
        return if (abs(y) <= w2) minOf(ends, at(x, y)) else ends
    }

    private fun alongY(y: Double, w1: Double): Double {
        val ends = minOf(at(-w1, y), at(w1, y))
        if (h11 <= 0.0) return ends
        val x = -(g1 + h12 * y) / h11
        return if (abs(x) <= w1) minOf(ends, at(x, y)) else ends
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
    private val taylor = Quadratic()
    private var curMidT = 0.0
    private var curMidTau = 0.0
    private var curH1 = 0.0
    private var curH2 = 0.0

    fun allClear(): Boolean {
        val stack = BoxStack()
        stack.push(one.stretch.start, one.stretch.endInclusive, other.stretch.start, other.stretch.endInclusive)
        var boxes = 0
        while (stack.size > 0) {
            val i = --stack.size
            val t0 = stack.t0s[i]
            val t1 = stack.t1s[i]
            val tau0 = stack.tau0s[i]
            val tau1 = stack.tau1s[i]
            if (++boxes > MOST_BOXES) return false
            TracingWork.touchBoxes += 1
            val h1 = (t1 - t0) * HALF
            val h2 = (tau1 - tau0) * HALF
            curH1 = h1
            curH2 = h2
            curMidT = t0 + h1
            curMidTau = tau0 + h2
            if (holdsNoneApart()) continue
            if (one.fastest * h1 >= other.fastest * h2) {
                val mid = t0 + h1
                stack.push(t0, mid, tau0, tau1)
                stack.push(mid, t1, tau0, tau1)
            } else {
                val mid = tau0 + h2
                stack.push(t0, t1, tau0, mid)
                stack.push(t0, t1, mid, tau1)
            }
        }
        return true
    }

    private class BoxStack {
        private val initial = 64
        var t0s = DoubleArray(initial)
        var t1s = DoubleArray(initial)
        var tau0s = DoubleArray(initial)
        var tau1s = DoubleArray(initial)
        var size = 0

        fun push(t0: Double, t1: Double, tau0: Double, tau1: Double) {
            if (size == t0s.size) {
                val grown = size * 2
                t0s = t0s.copyOf(grown)
                t1s = t1s.copyOf(grown)
                tau0s = tau0s.copyOf(grown)
                tau1s = tau1s.copyOf(grown)
            }
            val i = size++
            t0s[i] = t0
            t1s[i] = t1
            tau0s[i] = tau0
            tau1s[i] = tau1
        }
    }

    /** Whether the current box holds no shared point, or none further than [fine] from a touching point. */
    private fun holdsNoneApart(): Boolean {
        val p = one.point(curMidT)
        val q = other.point(curMidTau)
        val step = q - p
        val apart = step.length
        // How far either spine point runs from the box's middle, at most, along their arcs together.
        val arcs = one.fastest * curH1 + other.fastest * curH2
        if (apart - arcs > reach) return true
        val least = phiAbove(p, q, step, apart + arcs)
        if (least > 0.0) return true
        return apart > 0.0 && withinFine(p, step, one.fastest * curH1, arcs, least)
    }

    /**
     * A bound below Φ over the current box: its Taylor polynomial of second order about the middle, least over the box,
     * less what its third derivatives allow there, with d = s₂ − s₁ the [step] from [p] to [q], no longer than [far]
     * anywhere in the box. Φ_t = −2 d·s₁′, Φ_τ = 2 d·s₂′, Φ_tt = 2(|s₁′|² − d·s₁″), Φ_ττ = 2(|s₂′|² + d·s₂″),
     * Φ_tτ = −2 s₁′·s₂′; Φ_ttt = 6 s₁′·s₁″ − 2 d·s₁‴, Φ_ttτ = −2 s₂′·s₁″, Φ_tττ = −2 s₁′·s₂″, Φ_τττ = 6 s₂′·s₂″ + 2 d·s₂‴.
     */
    private fun phiAbove(p: Vec3, q: Vec3, step: Vec3, far: Double): Double {
        val h1 = curH1
        val h2 = curH2
        val v1 = one.derivative(curMidT)
        val v2 = other.derivative(curMidTau)
        val a1 = one.second(p)
        val a2 = other.second(q)
        taylor.set(
            -(2.0 * (step dot v1)),
            2.0 * (step dot v2),
            2.0 * ((v1 dot v1) - (step dot a1)),
            -(2.0 * (v1 dot v2)),
            2.0 * ((v2 dot v2) + (step dot a2)),
        )
        val s1 = one.fastest
        val s2 = other.fastest
        val b1 = one.bend
        val b2 = other.bend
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
