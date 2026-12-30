package dittocad.kernel

import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.WallWalk
import dittocad.kernel.construct.crossing
import dittocad.kernel.construct.followed
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConeRingWalkTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 3.3
    private val tube = Cylinder(Frame.fromZ(Vec3.Z * 2.0, -Vec3.Z), radius)

    private fun ring(wall: Cone, at: Double, angle: Double): WallWalk {
        val centre = Vec3.Z * at
        val cap = Plane(Frame.WORLD.copy(origin = centre))
        val start = centre + Vec3(cos(angle), sin(angle), 0.0) * radius
        val out = Vec3(-sin(angle), cos(angle), 0.0)
        return WallWalk(start, out, 1.0, listOf(tube, cap), wall, fit, wall.signedDistance(start))
    }

    @Test
    fun neitherSideOfASeparatedConeNeedsAnyStepsAroundTheRing() {
        val wall = Cone(Frame.WORLD, radius, 1.0)
        for (height in listOf(-0.5, 0.5)) {
            val first = ring(wall, height, 0.0)
            val before = TracingWork.gradients
            assertNull(first.followed())
            assertTrue(TracingWork.gradients > before)
            for (count in listOf(10, 1_000)) {
                val gradients = TracingWork.gradients
                val walks = MoveWork.wallWalks
                repeat(count) {
                    val search = ring(wall, height, 2 * PI * it / count)
                    assertNull(search.crossing())
                    assertNull(search.copy(surfaces = search.surfaces.reversed()).crossing())
                }
                assertEquals(gradients, TracingWork.gradients)
                assertEquals(walks, MoveWork.wallWalks)
            }
        }
    }

    @Test
    fun anOffsetConeStillCrossesOnTheSameBranch() {
        val cone = Cone(Frame.WORLD.copy(origin = Vec3.X), radius, 1.0)
        val search = ring(cone, 0.0, 0.0)
        val hit = assertNotNull(search.crossing())
        assertEquals(search.followed(), hit)
        assertEquals(0.5, hit.x, fit.linear)
        assertEquals(sqrt(radius * radius - 0.25), hit.y, fit.linear)
    }

    @Test
    fun aTiltOrAGapWithinTheFitKeepsTheSearch() {
        val square = Cone(Frame.WORLD, radius, 1.0)
        val leaning = Cone(Frame.fromZ(Vec3.ZERO, (Vec3.X + Vec3.Z).normalized()), radius, 1.0)
        val flat = ring(square, 0.5, 0.0)
        val cap = Plane(Frame.fromZ(flat.from, (Vec3.Y + Vec3.Z).normalized()))
        val tilted = flat.copy(surfaces = listOf(cap, tube))
        for (search in listOf(tilted, ring(leaning, 0.5, 0.0), ring(square, fit.linear, 0.0))) {
            val expected = search.followed()
            val before = MoveWork.wallWalks
            assertEquals(expected, search.crossing())
            assertEquals(1L, MoveWork.wallWalks - before)
        }
    }
}
