package dittocad.kernel.exact

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * Sign-exact geometric predicates on double coordinates. Each evaluates in floating point first and falls back to
 * exact expansion arithmetic only when the rounding bound cannot decide the sign, so the answer is always correct.
 */
object Predicates {
    private const val EPSILON = 1.1102230246251565e-16 // 2^-53
    private const val ORIENT2D_BOUND = (3.0 + 16.0 * EPSILON) * EPSILON
    private const val ORIENT3D_BOUND = (7.0 + 56.0 * EPSILON) * EPSILON
    private const val IN_CIRCLE_BOUND = (10.0 + 96.0 * EPSILON) * EPSILON

    // At twice a double's digits a term is out by under 27 squares of a double's rounding of itself without its signs,
    // and the three summed by under 34 of [inCircle]'s permanent: 128 leaves room for the permanent's own rounding.
    private const val TWICE_IN_CIRCLE_BOUND = 128.0 * EPSILON * EPSILON

    // Below this a product's rounding error is no longer a double: such points go to the expansions.
    private const val TWICE_FLOOR = 1e-200

    /** Positive when [a], [b], [c] turn counterclockwise, negative when clockwise, zero when collinear. */
    fun orient2d(a: Vec2, b: Vec2, c: Vec2): Int {
        val left = (a.x - c.x) * (b.y - c.y)
        val right = (a.y - c.y) * (b.x - c.x)
        val determinant = left - right
        val bound = ORIENT2D_BOUND * (abs(left) + abs(right))
        return if (abs(determinant) > bound) signOf(determinant) else exactOrient2d(a, b, c)
    }

    /** Positive when [d] lies below the plane of [a], [b], [c] seen counterclockwise from above. */
    fun orient3d(a: Vec3, b: Vec3, c: Vec3, d: Vec3): Int {
        val adx = a.x - d.x
        val ady = a.y - d.y
        val adz = a.z - d.z
        val bdx = b.x - d.x
        val bdy = b.y - d.y
        val bdz = b.z - d.z
        val cdx = c.x - d.x
        val cdy = c.y - d.y
        val cdz = c.z - d.z
        val bdxCdy = bdx * cdy
        val cdxBdy = cdx * bdy
        val cdxAdy = cdx * ady
        val adxCdy = adx * cdy
        val adxBdy = adx * bdy
        val bdxAdy = bdx * ady
        val determinant = adz * (bdxCdy - cdxBdy) + bdz * (cdxAdy - adxCdy) + cdz * (adxBdy - bdxAdy)
        val permanent = (abs(bdxCdy) + abs(cdxBdy)) *
            abs(adz) +
            (abs(cdxAdy) + abs(adxCdy)) *
            abs(bdz) +
            (abs(adxBdy) + abs(bdxAdy)) *
            abs(cdz)
        val bound = ORIENT3D_BOUND * permanent
        return if (abs(determinant) > bound) signOf(determinant) else exactOrient3d(a, b, c, d)
    }

    /** Positive when [d] lies inside the circle through counterclockwise [a], [b], [c]. */
    fun inCircle(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Int {
        val adx = a.x - d.x
        val ady = a.y - d.y
        val bdx = b.x - d.x
        val bdy = b.y - d.y
        val cdx = c.x - d.x
        val cdy = c.y - d.y
        val bdxCdy = bdx * cdy
        val cdxBdy = cdx * bdy
        val aLift = adx * adx + ady * ady
        val cdxAdy = cdx * ady
        val adxCdy = adx * cdy
        val bLift = bdx * bdx + bdy * bdy
        val adxBdy = adx * bdy
        val bdxAdy = bdx * ady
        val cLift = cdx * cdx + cdy * cdy
        val determinant = aLift * (bdxCdy - cdxBdy) + bLift * (cdxAdy - adxCdy) + cLift * (adxBdy - bdxAdy)
        val permanent = (abs(bdxCdy) + abs(cdxBdy)) *
            aLift +
            (abs(cdxAdy) + abs(adxCdy)) *
            bLift +
            (abs(adxBdy) + abs(bdxAdy)) *
            cLift
        val bound = IN_CIRCLE_BOUND * permanent
        return if (abs(determinant) > bound) signOf(determinant) else closeInCircle(a, b, c, d, permanent)
    }

    /**
     * The in-circle sign where doubles could not tell it, [permanent] the sum of the determinant's terms without their
     * signs. The determinant of the points' differences from [d], each held with what its double rounds away, is taken
     * at twice a double's digits first: points drawn on one circle, as a round hole's are, lie on it to within a
     * double's rounding and seldom nearer, so that tells nearly all of them, and the expansions are left for those that
     * lie on it exactly.
     */
    private fun closeInCircle(a: Vec2, b: Vec2, c: Vec2, d: Vec2, permanent: Double): Int {
        if (mirrored(a, b, c, d) || mirrored(a, c, b, d) || mirrored(a, d, b, c)) return 0
        if (permanent > TWICE_FLOOR) {
            val adx = Twice.difference(a.x, d.x)
            val ady = Twice.difference(a.y, d.y)
            val bdx = Twice.difference(b.x, d.x)
            val bdy = Twice.difference(b.y, d.y)
            val cdx = Twice.difference(c.x, d.x)
            val cdy = Twice.difference(c.y, d.y)
            val twice = (
                (adx * adx + ady * ady) * (bdx * cdy - cdx * bdy) +
                    (bdx * bdx + bdy * bdy) * (cdx * ady - adx * cdy) +
                    (cdx * cdx + cdy * cdy) * (adx * bdy - bdx * ady)
                ).high
            if (abs(twice) > TWICE_IN_CIRCLE_BOUND * permanent) return signOf(twice)
        }
        PredicateWork.expanded()
        return exactInCircle(a, b, c, d)
    }

    /**
     * Whether [p] and [q] are each other's image in a line along x or along y that [r] and [s] are each other's image
     * in too: all four then lie on one circle, or on one line, exactly. So lie the points a round hole is drawn in,
     * which stand alike on either side of its middle, and the corners of a chart's grid.
     */
    private fun mirrored(p: Vec2, q: Vec2, r: Vec2, s: Vec2): Boolean =
        (p.x == q.x && r.x == s.x && sameSum(p.y, q.y, r.y, s.y)) || (p.y == q.y && r.y == s.y && sameSum(p.x, q.x, r.x, s.x))

    /** Whether [a] and [b] add up to what [c] and [d] do, exactly. */
    private fun sameSum(a: Double, b: Double, c: Double, d: Double): Boolean =
        a + b == c + d && sumError(a, b, a + b) == sumError(c, d, c + d)

    /** The in-circle sign by expansions of the points as they stand: exact whatever they are, and what every shorter way is held to. */
    internal fun expandedInCircle(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Int =
        (liftedDeterminant(a, b, c) - liftedDeterminant(a, b, d) + liftedDeterminant(a, c, d) - liftedDeterminant(b, c, d)).sign

    private fun signOf(value: Double): Int = if (value > 0.0) {
        1
    } else if (value < 0.0) {
        -1
    } else {
        0
    }

    /**
     * The orientation's sign, exactly. Where each point's difference from [c] is a double with nothing lost, as it is
     * for points near one another, the cross product of the two differences is taken, a third of the six products of
     * the points as they stand.
     */
    private fun exactOrient2d(a: Vec2, b: Vec2, c: Vec2): Int {
        PredicateWork.oriented()
        val ac = a - c
        val bc = b - c
        if (differsExactly(a, c, ac) && differsExactly(b, c, bc)) return cross(ac, bc).sign
        return (
            Expansion.product(a.x, b.y) -
                Expansion.product(a.x, c.y) -
                Expansion.product(c.x, b.y) -
                Expansion.product(a.y, b.x) +
                Expansion.product(a.y, c.x) +
                Expansion.product(c.y, b.x)
            ).sign
    }

    /** Whether [difference], `p - d` as doubles give it, is that difference with nothing lost. */
    private fun differsExactly(p: Vec2, d: Vec2, difference: Vec2): Boolean =
        differenceError(p.x, d.x, difference.x) == 0.0 && differenceError(p.y, d.y, difference.y) == 0.0

    private fun determinant3(a: Vec3, b: Vec3, c: Vec3): Expansion = (Expansion.product(b.y, c.z) - Expansion.product(c.y, b.z)) *
        a.x +
        (Expansion.product(c.y, a.z) - Expansion.product(a.y, c.z)) *
        b.x +
        (Expansion.product(a.y, b.z) - Expansion.product(b.y, a.z)) *
        c.x

    private fun exactOrient3d(a: Vec3, b: Vec3, c: Vec3, d: Vec3): Int =
        (determinant3(a, b, c) - determinant3(a, b, d) + determinant3(a, c, d) - determinant3(b, c, d)).sign

    private fun lifted(p: Vec2): Expansion = Expansion.product(p.x, p.x) + Expansion.product(p.y, p.y)

    /** The determinant of the rows (x, y, lift) of three points, with the lifts held exactly. */
    private fun liftedDeterminant(a: Vec2, b: Vec2, c: Vec2): Expansion = lifted(a) *
        (Expansion.product(b.x, c.y) - Expansion.product(c.x, b.y)) +
        lifted(b) *
        (Expansion.product(c.x, a.y) - Expansion.product(a.x, c.y)) +
        lifted(c) *
        (Expansion.product(a.x, b.y) - Expansion.product(b.x, a.y))

    /**
     * The in-circle sign, exactly. Where each point's difference from [d] is a double with nothing lost, as it is for
     * points near one another, the determinant of the three differences is taken, a third of the work of the four
     * determinants of the points as they stand.
     */
    private fun exactInCircle(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Int {
        val ad = a - d
        val bd = b - d
        val cd = c - d
        if (!(differsExactly(a, d, ad) && differsExactly(b, d, bd) && differsExactly(c, d, cd))) return expandedInCircle(a, b, c, d)
        return (lifted(ad) * cross(bd, cd) + lifted(bd) * cross(cd, ad) + lifted(cd) * cross(ad, bd)).sign
    }

    private fun cross(p: Vec2, q: Vec2): Expansion = Expansion.product(p.x, q.y) - Expansion.product(q.x, p.y)

    /** The rounding error of `a - b`, given `difference = a - b`: nothing where the difference is exact. */
    private fun differenceError(a: Double, b: Double, difference: Double): Double {
        val bVirtual = a - difference
        val aVirtual = difference + bVirtual
        return (a - aVirtual) + (bVirtual - b)
    }
}

/** The in-circle tests that took expansions to tell and the turns of three points told exactly, counted and never timed. */
internal object PredicateWork {
    @Volatile
    var expansions = 0L
        private set

    @Volatile
    var orientations = 0L
        private set

    fun expanded() {
        expansions++
    }

    fun oriented() {
        orientations++
    }
}
