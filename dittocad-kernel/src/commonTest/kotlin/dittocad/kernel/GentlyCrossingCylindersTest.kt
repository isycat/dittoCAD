package dittocad.kernel

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
        val (one, other) = cylinders()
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

    /** A corner so near the touching point that the branch leaves the region within its cap is a refusal, not a fault. */
    @Test
    fun aBranchThatLeavesItsRegionWithinItsCapIsRefused() {
        val (one, other) = cylinders()
        val touch = Touch(one, other, Vec3.ZERO)
        val region = Aabb(Vec3(-NEAR, -NEAR, -NEAR), Vec3(NEAR, NEAR, NEAR))
        touch.directions.forEach { way ->
            assertIs<Outcome.Failed>(outcomeOf { branchToward(Meeting(one, other), touch, way, region) })
        }
    }

    @Test
    fun aCollapsedSeamTakesNoStepsFromTheTouch() {
        val (one, other) = cylinders()
        val solids = listOf(one, other).mapIndexed { index, side -> cylinder(side.radius, REACH, side.frame, "wall$index") }
        val walls = solids.map { solid -> solid.faces.single { it.surface is Cylinder } }
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (4 * REACH * it), "box$it").faces }
            val body = Body(solids.flatMap { it.faces } + boxes)
            val (a, b) = walls.map { requireNotNull(body.faceOfName(it.name)).surface }
            val touch = Touch(a, b, Vec3.ZERO)
            assertTrue(touch.directions.isNotEmpty())
            val before = TracingWork.capPoints
            val result = outcomeOf { branchToward(Meeting(a, b), touch, Vec3.ZERO, Aabb(touch.point, touch.point)) }
            assertIs<Outcome.Failed>(result)
            assertEquals(listOf(touch.point), result.failure.at)
            assertEquals(0L, TracingWork.capPoints - before)
        }
    }

    private fun cylinders(): List<Cylinder> = listOf(SHALLOW / 2 to RADIUS, -SHALLOW / 2 to LARGER).map { (turn, radius) ->
        val along = Vec3(cos(turn), sin(turn), 0.0)
        Cylinder(Frame(Vec3(0.0, 0.0, radius), along cross Vec3.Z, Vec3.Z), radius)
    }

    private companion object {
        const val RADIUS = 4.0
        const val LARGER = 4.5
        const val SHALLOW = 3.0 * PI / 180
        const val REACH = 5.0
        const val NEAR = 1e-3
        const val SAMPLES = 32
        const val ON = 1e-6
    }
}
