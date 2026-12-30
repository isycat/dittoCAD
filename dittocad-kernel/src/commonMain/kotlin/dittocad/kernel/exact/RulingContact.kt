package dittocad.kernel.exact

import dittocad.kernel.math.Vec3
import dittocad.numbers.Rational

/** A quadric `pᵀMp + 2 bᵀp + c = 0` exactly, symmetric `M` held by its three rows. */
internal class ExactQuadric(
    private val r0: ExactVec,
    private val r1: ExactVec,
    private val r2: ExactVec,
    private val b: ExactVec,
    val constant: Rational,
) {
    /** `uᵀ M v`. */
    fun form(u: ExactVec, v: ExactVec): Rational = u.x * (r0 dot v) + u.y * (r1 dot v) + u.z * (r2 dot v)

    /** `bᵀ v`. */
    fun linear(v: ExactVec): Rational = b dot v
}

/** The sphere as an exact quadric: `|p − c|² − r²`. */
internal fun ExactSphere.quadric() = ExactQuadric(UNIT_X, UNIT_Y, UNIT_Z, centre * -Rational.ONE, (centre dot centre) - radiusSquared)

/** The cylinder as an exact quadric: `|p − q|² |w|² − ((p − q) · w)² − r² |w|²`, so M = |w|² I − w wᵀ. */
internal fun ExactCylinder.quadric(): ExactQuadric {
    val length = axis dot axis
    val r0 = ExactVec(length - axis.x * axis.x, -(axis.x * axis.y), -(axis.x * axis.z))
    val r1 = ExactVec(-(axis.y * axis.x), length - axis.y * axis.y, -(axis.y * axis.z))
    val r2 = ExactVec(-(axis.z * axis.x), -(axis.z * axis.y), length - axis.z * axis.z)
    val mq = ExactVec(r0 dot point, r1 dot point, r2 dot point)
    return ExactQuadric(r0, r1, r2, mq * -Rational.ONE, (point dot mq) - radiusSquared * length)
}

/** Where the lines of a cylinder turn about another quadric with multiplicity: the points where the two surfaces touch. */
internal sealed interface RulingContact {
    /** No line touches the quadric twice over: every turning point is simple, and the surfaces touch nowhere. */
    data object Crossing : RulingContact

    /**
     * The surfaces touch at these points: at those [touching], the curves they share meet; at those [isolated], they
     * meet only in that point.
     */
    data class Touches(val touching: List<Vec3>, val isolated: List<Vec3>) : RulingContact

    /** A contact these predicates do not settle: of higher order, or with the discriminant zero along a whole line. */
    data class Undecided(val reason: String) : RulingContact
}

/**
 * Decides exactly where the lines of [cylinder] touch [other] with multiplicity. Along the line through the point
 * `p + s u + t v` of the cylinder's cross-section, the quadric's value is `a h² + 2β h + γ`, and the turning points are where
 * the discriminant `D = β² − aγ`, a conic in (s, t), meets the section's circle `E`. A turning point of multiplicity two is
 * where the conics touch, exactly when the cubic `det(D + λE)` has a repeated root λ₀; the conic `D + λ₀E` then is a pair of
 * lines crossing at the point, or one line through two such points. The basis u, v is rational and orthogonal, never
 * normalised, so every number here is exact.
 */
internal fun rulingContact(cylinder: ExactCylinder, other: ExactQuadric): RulingContact {
    val section = Section.of(cylinder, other)
        ?: return RulingContact.Undecided("the cylinder's lines do not meet the quadric in a quadratic")
    val cubic = pencilCubic(section.discriminant, section.circle)
    if (cubicDiscriminant(cubic).signum != 0) return RulingContact.Crossing
    val degenerate = section.discriminant + section.circle * repeatedRoot(cubic)
    val rows = degenerate.rows
    return when (rank(rows)) {
        2 -> section.atCrossingOf(kernelOfRankTwo(rows))
        1 -> rows.first { row -> row.any { it.signum != 0 } }.let { (l0, l1, l2) -> section.onLine(l0, l1, l2) }
        else -> RulingContact.Undecided("the discriminant vanishes along the whole section")
    }
}

/** `constant + s along + t across`, a linear function on the cross-section. */
private class Linear(val constant: Rational, val along: Rational, val across: Rational) {
    fun at(s: Surd, t: Surd): Surd = s * along + t * across + constant
}

/**
 * A cylinder's cross-section in a rational orthogonal basis across its axis: the [discriminant] of the quadric along each
 * line, `a h² + 2β h + γ`, and the [circle]; [lift] gives the cylinder's point over (s, t) at a height along the axis.
 */
private class Section(
    val discriminant: Conic,
    val circle: Conic,
    val a: Rational,
    val beta: Linear,
    val lift: (Double, Double, Double) -> Vec3,
) {
    /** Where the two lines of a degenerate conic cross, at the projective point [crossing]: a touching point if a real one. */
    fun atCrossingOf(crossing: ExactVec): RulingContact {
        if (crossing.z.signum == 0) return RulingContact.Crossing
        val (s, t) = crossing.x / crossing.z to crossing.y / crossing.z
        if (circle.at(s, t).signum != 0 || discriminant.at(s, t).signum != 0) {
            return RulingContact.Undecided("the section's conics meet with multiplicity away from the circle")
        }
        return classify(listOf(Surd.of(s, Rational.ONE) to Surd.of(t, Rational.ONE)))
    }

    /** Where the line `l0 s + l1 t + l2 = 0`, through two touching points, meets the circle. */
    fun onLine(l0: Rational, l1: Rational, l2: Rational): RulingContact {
        // Along the line, one coordinate is the other's linear function: t = k s + m, or s = k t + m where l1 is zero.
        val alongS = l1.signum != 0
        // A line l2 = 0 alone is the line at infinity, which the circle never meets.
        if (!alongS && l0.signum == 0) return RulingContact.Crossing
        val (k, m) = if (alongS) (-l0 / l1) to (-l2 / l1) else (-l1 / l0) to (-l2 / l0)
        val (first, second) = if (alongS) circle.xx to circle.yy else circle.yy to circle.xx
        // first x² + second (k x + m)² + one = 0, with x the free coordinate.
        val qa = first + second * k * k
        val qb = TWO * second * k * m
        val qc = second * m * m + circle.one
        val spread = qb * qb - FOUR * qa * qc
        return when (spread.signum) {
            -1 -> RulingContact.Crossing
            0 -> RulingContact.Undecided("two touching points of the surfaces coincide")
            else -> {
                val points = listOf(Rational.ONE, -Rational.ONE).map { sign ->
                    val free = Surd(-qb / (TWO * qa), sign / (TWO * qa), spread)
                    val bound = free * k + m
                    if (alongS) free to bound else bound to free
                }
                classify(points)
            }
        }
    }

    /**
     * Each point touching or isolated by the sign of the discriminant's second derivative along the circle there, which
     * is that of `Tᵀ(H_D − μ H_E)T` with T the circle's tangent and `∇D = μ ∇E`; zero is a contact of higher order.
     */
    fun classify(points: List<Pair<Surd, Surd>>): RulingContact {
        val (touching, isolated) = points.map { (s, t) ->
            val (dx, dy) = halfGradient(discriminant, s, t)
            val (ex, ey) = halfGradient(circle, s, t)
            val mu = if (ex.signum != 0) dx / ex else dy / ey
            val (tx, ty) = (Surd.of(Rational.ZERO, s.d) - ey) to ex
            val bend = halfBend(discriminant, tx, ty) - halfBend(circle, tx, ty) * mu
            if (bend.signum == 0) return RulingContact.Undecided("the surfaces osculate at a touching point")
            val height = -(beta.at(s, t).toDouble() / a.toDouble())
            (bend.signum > 0) to lift(s.toDouble(), t.toDouble(), height)
        }.partition { it.first }
        return RulingContact.Touches(touching.map { it.second }, isolated.map { it.second })
    }

    companion object {
        /** The section of [cylinder] with [other]'s discriminant along its lines; null where the lines meet it in no quadratic. */
        fun of(cylinder: ExactCylinder, other: ExactQuadric): Section? {
            val w = cylinder.axis
            val u = w cross leastAligned(w)
            val v = w cross u
            val p = cylinder.point
            val a = other.form(w, w)
            if (a.signum == 0) return null
            val beta0 = other.form(w, p) + other.linear(w)
            val (betaS, betaT) = other.form(w, u) to other.form(w, v)
            val gamma0 = other.form(p, p) + TWO * other.linear(p) + other.constant
            val (gammaS, gammaT) = (other.form(u, p) + other.linear(u)) to (other.form(v, p) + other.linear(v))
            val discriminant = Conic(
                betaS * betaS - a * other.form(u, u),
                betaS * betaT - a * other.form(u, v),
                betaT * betaT - a * other.form(v, v),
                beta0 * betaS - a * gammaS,
                beta0 * betaT - a * gammaT,
                beta0 * beta0 - a * gamma0,
            )
            val circle = Conic(u dot u, Rational.ZERO, v dot v, Rational.ZERO, Rational.ZERO, -cylinder.radiusSquared)
            val lift = { s: Double, t: Double, height: Double ->
                p.approximate() + u.approximate() * s + v.approximate() * t + w.approximate() * height
            }
            return Section(discriminant, circle, a, Linear(beta0, betaS, betaT), lift)
        }
    }
}

private fun halfGradient(c: Conic, s: Surd, t: Surd): Pair<Surd, Surd> = (s * c.xx + t * c.xy + c.x) to (s * c.xy + t * c.yy + c.y)

private fun halfBend(c: Conic, dx: Surd, dy: Surd): Surd = dx * dx * c.xx + dx * dy * (c.xy * TWO) + dy * dy * c.yy

/** The unit axis least aligned with [w], so its cross product with w is far from zero. */
private fun leastAligned(w: ExactVec): ExactVec {
    val ax = w.x.abs()
    val ay = w.y.abs()
    val az = w.z.abs()
    return when {
        ax <= ay && ax <= az -> UNIT_X
        ay <= az -> UNIT_Y
        else -> UNIT_Z
    }
}

private val TWO = Rational.of(2)
private val FOUR = Rational.of(4)

private val UNIT_X = ExactVec(Rational.ONE, Rational.ZERO, Rational.ZERO)
private val UNIT_Y = ExactVec(Rational.ZERO, Rational.ONE, Rational.ZERO)
private val UNIT_Z = ExactVec(Rational.ZERO, Rational.ZERO, Rational.ONE)
