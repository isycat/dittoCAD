package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A surface bent back on itself about a tiny round meets a plane in a curve that turns there: the walk's steps shorten to
 * the round and grow again past it, dozens of them too short to see. The walk goes on round it to the curve's other end.
 */
class WalkRoundAHairpinTest {
    /** A sheet that runs out along x from [HALF] under y = 0, turns, and runs back [HALF] over it: a parabola, drawn along z. */
    private val hairpin = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 1.0, 1.0),
        listOf(Vec3(0.0, -HALF, 0.0), Vec3(2.0, 0.0, 0.0), Vec3(0.0, HALF, 0.0)).map { listOf(it - Vec3.Z, it + Vec3.Z) },
    )

    @Test
    fun aWalkGoesOnRoundATightTurn() {
        val meeting = Meeting(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), hairpin)
        val region = Aabb(Vec3(0.0, -1.0, -1.0), Vec3(1.0, 1.0, 1.0))
        val trace = assertNotNull(Marcher(meeting, region).trace(hairpin.point(Vec2(0.25, 0.5))))
        val ends = listOf(trace.points.first(), trace.points.last())
        assertTrue(ends.any { it.y < -HALF / 2 } && ends.any { it.y > HALF / 2 }, "from one side of the turn to the other: $ends")
        assertTrue(ends.all { it.x <= 0.0 }, "out of the region past both of the sheet's ends: $ends")
    }

    private companion object {
        /** Half the way between the sheet's two sides. */
        const val HALF = 1e-6
    }
}
