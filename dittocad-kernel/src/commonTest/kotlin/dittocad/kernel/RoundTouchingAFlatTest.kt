package dittocad.kernel

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** The round's tube about its axis and across. */
private const val MAJOR = 4.7
private const val MINOR = 0.3

/** How far the round's axis leans off square to the flat, as a file writes it: a hundredth of a picoradian. */
private const val LEAN = 1.4e-14

/**
 * A collet's round, its tube reaching out to 5 mm from its axis, beside a hex's flat 5 mm from the same axis: the round
 * touches the flat at one point, from beside it, and no curve passes through that point. Written in a file, the flat
 * lay two hundredths of a picometre inside the round, and the loop where the two then cross, too slight for any piece
 * of it to be proven to bend little, was traced and refused, and the collet seated in its coupler with it. A loop that
 * passes no deeper than the tolerance is a touch, and a touch with no way out has no branch.
 */
class RoundTouchingAFlatTest {
    @Test
    fun aRoundTouchingAFlatFromBesideMeetsItInNoCurve() {
        val round = Torus(Frame(Vec3.ZERO, Vec3(-1.0, 0.0, 0.0), Vec3(0.0, 1.0, LEAN)), MAJOR, MINOR)
        val out = Vec3(-0.5, -sqrt(3.0) / 2, 0.0)
        // The flat at the round's reach, written a few roundings inside it.
        val flat = Plane(Frame(out * (MAJOR + MINOR - 2e-14), Vec3(sqrt(3.0) / 2, -0.5, 0.0), Vec3.Z))
        val region = Aabb(Vec3(-MAJOR, -MAJOR - MINOR, -MINOR), Vec3(0.0, -2.9, MINOR))
        val met = intersect(flat, round, Tolerance.DEFAULT, region)
        assertTrue(met is SurfaceIntersection.Curves && met.curves.isEmpty(), "where the round touches the flat: $met")
    }
}
