package dittocad.kernel

import dittocad.kernel.check.Integrals
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A share of what was summed two rules must agree within, as the measure across a face asks. */
private const val SHARE = 1e-6

/** How far apart, as a share of the moment, two rules are taken to disagree on it. */
private const val APART = 1e-3

/**
 * Two rules summing a face's mass properties agree on the moment as nearly as its whole size allows each way: a
 * component that is nought but for rounding rounds as the others do. Held to its own size, the sum across a filter
 * housing's pleat, parallel to an axis, never agreed on it, and its volume was measured for minutes.
 */
class MomentAgreementTest {
    // What the 15-point Kronrod rule summed across one piece of the pleat: the moment along y is rounding alone.
    private val fine =
        Integrals(1.8778697131965017E-14, 7.042018045861503E-15, Vec3(3.2117228595709726E-14, -5.5e-29, 1.397270468996145E-13))
    private val sizes = Integrals(fine.volume, fine.area, Vec3(fine.moment.x, 6.0e-29, fine.moment.z))

    @Test
    fun twoRulesThatDifferOnlyByRoundingInAMomentNoughtButForItAgree() {
        val coarse = Integrals(fine.volume * (1 + 1e-15), fine.area, Vec3(fine.moment.x, 3.0e-29, fine.moment.z))
        assertTrue(coarse.agrees(fine, sizes, Integrals.ZERO, SHARE))
    }

    @Test
    fun twoRulesApartOnTheMomentStillDisagree() {
        val coarse = Integrals(fine.volume, fine.area, Vec3(fine.moment.x * (1 + APART), fine.moment.y, fine.moment.z))
        assertFalse(coarse.agrees(fine, sizes, Integrals.ZERO, SHARE))
    }
}
