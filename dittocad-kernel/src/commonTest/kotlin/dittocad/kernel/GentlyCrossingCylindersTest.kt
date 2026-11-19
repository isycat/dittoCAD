package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Two cylinders lying on one floor, their axes crossing at a shallow angle one over the other: they touch at the floor,
 * and meet in curves through that point along which they cross ever so gently.
 * Near the touching points they come to cross steeply enough for the walk only past where their caps are exact, as two
 * fillets of one radius rolled on one face along edges meeting at a shallow angle do (magnet door stop, the r4 fillet
 * at the r24 and r8 rounds' corner, refused as "curves where two surfaces osculate rather than cross are not built
 * yet"). They cross there, and do not osculate: the cap goes out as far as it is exact and the walk takes over.
 */
class GentlyCrossingCylindersTest {
    @Test
    fun cylindersCrossingAtAShallowAngleMeetThroughTheirTouchingPoints() {
        val half = SHALLOW / 2
        val (one, other) = listOf(half to RADIUS, -half to LARGER).map { (turn, radius) ->
            val along = Vec3(cos(turn), sin(turn), 0.0)
            Cylinder(Frame(Vec3(0.0, 0.0, radius), along cross Vec3.Z, Vec3.Z), radius)
        }
        val region = Aabb(Vec3(-REACH, -REACH, -REACH), Vec3(REACH, REACH, REACH))
        val meeting = Meeting(one, other)
        val touch = Touch(one, other, Vec3.ZERO)
        assertTrue(touch.directions.size == 4, "the curve leaves the touching point four ways: ${touch.directions}")
        touch.directions.forEach { way ->
            val branch = branchToward(meeting, touch, way, region)
            assertTrue(branch.point(0.0).distanceTo(Vec3.ZERO) <= 1e-9, "the branch leaves the touching point")
            assertTrue(branch.span >= REACH / 2, "the branch runs on out of the region: ${branch.span}")
            (0..SAMPLES).map { branch.point(branch.span * it / SAMPLES) }.forEach { p ->
                assertTrue(abs(one.signedDistance(p)) <= ON && abs(other.signedDistance(p)) <= ON, "$p lies on both")
            }
        }
    }

    private companion object {
        const val RADIUS = 4.0
        const val LARGER = 4.5
        const val SHALLOW = 3.0 * PI / 180
        const val REACH = 5.0
        const val SAMPLES = 32
        const val ON = 1e-6
    }
}
