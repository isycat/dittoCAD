package dittocad.kernel

import dittocad.kernel.construct.cornerBranch
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CornerBranchTest {
    private val tolerance = Tolerance.DEFAULT
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val region = Aabb(Vec3(-0.5, -0.5, -0.5), Vec3(0.5, 0.5, 0.5))
    private val plane = Plane(Frame.WORLD)

    private fun sheet(side: Double): BSplineSurface {
        val controls = listOf(-1.0, 0.0, 1.0)
        val rows = controls.map { x -> controls.map { y -> Vec3(x, y, (2 * x * x - 1) + side * (2 * y * y - 1)) } }
        return BSplineSurface(2, 2, knots, knots, rows)
    }

    @Test
    fun aBowlTouchesThePlaneAndCylinderAtOnePoint() {
        val bowl = sheet(1.0)
        val cylinder = Cylinder(Frame.fromZ(-Vec3.Z, Vec3.Y), 1.0)
        for (size in listOf(10.0, 1000.0)) {
            val extent = Vec3(size, size, size)
            val box = Aabb(-extent, extent)
            val before = TracingWork.followed
            for (other in listOf(plane, cylinder)) {
                assertNull(cornerBranch(bowl, other, Vec3.ZERO, box, tolerance))
                assertNull(cornerBranch(other, bowl, Vec3.ZERO, box, tolerance))
            }
            assertEquals(0L, TracingWork.followed - before)
        }
    }

    @Test
    fun aCrossingStillRunsThroughTheCorner() {
        val bowl = sheet(1.0)
        val wall = Plane(Frame.fromZ(Vec3.ZERO, Vec3.X))
        val curve = assertNotNull(cornerBranch(bowl, wall, Vec3.ZERO, region, tolerance))
        for (y in listOf(-0.25, 0.0, 0.25)) {
            val point = Vec3(0.0, y, y * y)
            assertTrue(curve.point(curve.parameter(point)).distanceTo(point) <= tolerance.linear)
        }
    }
}
