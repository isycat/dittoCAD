package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConeCellTest {
    private val cone = Cone(Frame.WORLD, 5.0, 0.2)
    private val shifted = Frame.WORLD.copy(origin = Vec3.X * 0.2)
    private val region = Aabb(Vec3(4.0, -0.5, -0.4), Vec3(6.0, 0.5, 0.4))

    @Test
    fun aConeAndTheInsideOfARingBothCrossTheBoxButStayApart() {
        val ring = Torus(shifted, 7.2, 1.7)
        for (wall in listOf(cone, ring)) {
            assertTrue(wall.signedDistance(Vec3.X * 4.0) * wall.signedDistance(Vec3.X * 6.0) < 0.0)
        }
        val before = TracingWork.cells
        val met = tracedBranches(cone, ring, region)
        assertTrue(met.curves.isEmpty() && met.crossings.isEmpty())
        assertEquals(1L, TracingWork.cells - before)
    }

    @Test
    fun aRoundedBoxCentreLeavesTheFartherSideInTheSearch() {
        val box = Aabb(region.min, Vec3(region.maxX.nextUp(), region.maxY, region.maxZ))
        assertTrue(box.maxX - box.center.x > box.center.x - box.minX)
        val ring = Torus(shifted, 7.2, 1.7)
        val before = TracingWork.cells
        val met = tracedBranches(cone, ring, box)
        assertTrue(met.curves.isEmpty() && met.crossings.isEmpty())
        assertEquals(1L, TracingWork.cells - before)
        val closer = Torus(shifted, 6.5, 1.7)
        val curve = tracedBranches(cone, closer, box).curves.single()
        val point = Vec3.X * 5.0
        assertTrue(curve.point(curve.parameter(point)).distanceTo(point) <= Tolerance.DEFAULT.linear)
    }

    @Test
    fun aConeOpeningIntoTheTubeMeetsItAtItsApex() {
        val ring = Torus(Frame.WORLD, 6.0, 1.0)
        val apex = Vec3.X * 5.0
        val side = Cone(Frame(apex + Vec3.X, Vec3.Y, Vec3.Z), 0.25, 0.25)
        assertTrue(side.signedDistance(apex - Vec3.X) > 0.0)
        val met = tracedBranches(side, ring, Aabb(apex, apex).grown(0.5))
        assertTrue(met.curves.isEmpty())
        assertEquals(listOf(apex), met.crossings)
    }

    @Test
    fun aThinRegionStillFindsTheBranchSeededJustBeyondIt() {
        val box = Aabb(Vec3(4.98, -0.35, 0.003), Vec3(5.02, 0.35, 0.005))
        val wall = Plane(Frame.WORLD)
        val point = Vec3.X * 5.0
        assertTrue(point.z < box.minZ)
        val curve = tracedBranches(cone, wall, box).curves.single()
        assertTrue(curve.point(curve.parameter(point)).distanceTo(point) <= Tolerance.DEFAULT.linear)
    }

    @Test
    fun aCloserRingMeetsTheConeOnItsInnerSide() {
        val ring = Torus(shifted, 6.5, 1.7)
        val point = Vec3.X * 5.0
        for ((a, b) in listOf(cone to ring, ring to cone)) {
            val curve = tracedBranches(a, b, region).curves.single()
            assertTrue(curve.point(curve.parameter(point)).distanceTo(point) <= Tolerance.DEFAULT.linear)
        }
    }
}
