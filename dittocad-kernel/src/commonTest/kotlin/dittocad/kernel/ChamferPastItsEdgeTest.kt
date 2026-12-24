package dittocad.kernel

import dittocad.kernel.blend.crossingSpan
import dittocad.kernel.blend.parameterRunOn
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A chamfer's sweep reads how far the metal it cuts reaches along its edge. A curve that stops has no parameter past its end,
 * so a corner out there is read on along the end's tangent: read at the end itself, a chamfer that runs past goes unseen.
 */
class ChamferPastItsEdgeTest {
    private val arch = BSplineCurve(
        2,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(Vec3(0.0, 0.0, 0.0), Vec3(2.0, 2.0, 0.0), Vec3(4.0, 0.0, 0.0)),
    )

    @Test
    fun aCornerPastTheEndIsReadPastIt() {
        val on = arch.derivative(arch.to) * SHARE
        assertEquals(arch.to + SHARE, arch.parameterRunOn(arch.point(arch.to) + on), NEAR)
        assertEquals(arch.from - SHARE, arch.parameterRunOn(arch.point(arch.from) - arch.derivative(arch.from) * SHARE), NEAR)
    }

    @Test
    fun aCornerBesideTheCurveIsReadWhereItIs() {
        assertEquals(SHARE, arch.parameterRunOn(arch.point(SHARE) + Vec3.Z), NEAR)
    }

    /** A chamfer's cut goes by its edge's own parameter, which can be a hundredth of its length: its end is sought on it alone. */
    @Test
    fun aCutsEndIsSoughtNoFurtherThanTheCutRuns() {
        val cut = NormalFoot(arch, Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), SHARE, 1.0, arch.from..arch.to)
        val open = assertNotNull(cut.open)
        val (from, to) = crossingSpan(cut, cut.point(arch.to), SHARE)
        assertTrue(from >= open.start && to <= open.endInclusive, "$from to $to, past $open")
    }

    private companion object {
        const val SHARE = 0.25
        const val NEAR = 1e-6
    }
}
