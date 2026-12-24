package dittocad.kernel

import dittocad.kernel.blend.touchingSeam
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Two fillets of a door stop's corner, about ellipses, touch where they start and all but touch along their way. The
 * branch of their meeting that leaves the touching point passes the corner it should end at by 0.07 mm: no seam of the
 * two, so they are not mitred along it.
 */
class SeamThatMissesItsEndTest {
    @Test
    fun aBranchThatPassesTheCornerByIsNoSeam() {
        val tight = pipe(
            Vec3(35.0, -20.69934785804603, 14.917905213249064),
            Vec3(0.7421627814983264, -0.5196679741838136, -0.4232488657590929),
            Vec3(0.34670517362955805, -0.24276557611172278, 0.9060134643776777),
            5.293895630432911 to 4.188742588672279,
        )
        val wide = pipe(
            Vec3(42.51809472307103, -25.963574456115, 30.0717788340833),
            Vec3(-0.8191520442889918, 0.573576436351046, 0.0),
            Vec3(0.0, 0.0, -1.0),
            35.197998573839875 to 20.18874258867228,
        )
        val touch = Vec3(37.15857695339779, -17.558113513643264, 10.586647056697409)
        val corner = Vec3(35.01918171793256, -19.7199571609984, 6.898146523711131)
        val seam = outcomeOf { touchingSeam(tight, wide, touch, corner) }
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, assertIs<Outcome.Failed>(seam).failure.kind)
    }

    private fun pipe(centre: Vec3, x: Vec3, y: Vec3, axes: Pair<Double, Double>): Pipe =
        Pipe(Ellipse(Frame(centre, x, y), axes.first, axes.second), RADIUS, Plane(Frame.WORLD), -PI)

    private companion object {
        const val RADIUS = 3.8112574113277207
    }
}
