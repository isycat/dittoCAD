package dittocad.kernel

import dittocad.kernel.construct.BallOnCylinder
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BallOnCylinderTest {
    private val wall = Cylinder(Frame.WORLD, 25.0)
    private val along = Vec3.Y
    private val down = -Vec3.Z

    private fun centre(radius: Double, side: Double): Vec3 {
        val radial = wall.radius + side * radius
        val y = 3.0 + radius
        return Vec3(-sqrt((radial - y) * (radial + y)), -y, radius - 21.0)
    }

    private fun solver(side: Double) = BallOnCylinder(
        Sphere(Frame(centre(0.7, side), Vec3.X, Vec3.Y), 0.7),
        along,
        down,
        wall,
        Tolerance.DEFAULT,
    )

    @Test
    fun theResizedBallPassesThroughTheDraggedMiddle() {
        val direction = Vec3(sqrt(22.0 / 29.4), 1.0, -1.0).normalized()
        val point = centre(0.7, 1.0) + direction * (0.7 - 0.5)
        val radius = assertNotNull(solver(1.0).radiusAt(point))
        assertNear(radius, centre(radius, 1.0).distanceTo(point))
    }

    @Test
    fun bothSidesOfTheCylinderGrowAndShrinkOnTheOriginalBranch() {
        for (side in listOf(1.0, -1.0)) {
            for (radius in listOf(0.3, 0.7, 1.5)) {
                val at = centre(radius, side)
                val toWall = Vec3(at.x, at.y, 0.0).normalized() * -side
                val point = at + (along + down + toWall).normalized() * radius
                assertNear(radius, assertNotNull(solver(side).radiusAt(point)))
            }
        }
    }

    @Test
    fun aPointOutsideTheTwoWallsCannotBeOnThePatch() {
        assertNull(solver(1.0).radiusAt(Vec3(-25.0, 0.0, -22.0)))
    }
}
