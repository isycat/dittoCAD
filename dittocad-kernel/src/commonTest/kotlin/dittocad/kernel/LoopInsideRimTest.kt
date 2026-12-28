package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.Follow
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.followedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LoopInsideRimTest {
    private val rim = Torus(Frame.WORLD, 5.0, 2.0)
    private val box = Aabb(Vec3(-7.0, -7.0, -2.0), Vec3(7.0, 7.0, 2.0))

    @Test
    fun aCylinderCrossingTheHoleSideFindsALoopWithNoStops() {
        val short = checkLoops(2.0, 2.0, 10.0, 1)
        assertTrue(short > 0)
        assertEquals(short, checkLoops(2.0, 2.0, 1000.0, 1))
    }

    @Test
    fun twoLoopsWrappingTheWallCrossItsSeam() {
        checkLoops(1.0, 5.0, 10.0, 2)
    }

    private fun checkLoops(offset: Double, radius: Double, height: Double, count: Int): Long {
        val wall = Cylinder(Frame.WORLD.copy(origin = Vec3.X * offset), radius)
        val low = Vec2(-PI, -height)
        val high = Vec2(PI, height)
        val bounds = Aabb(Vec3(offset - radius, -radius, -height), Vec3(offset + radius, radius, height))
        val tube = FaceSide(wall, low, high, bounds, listOf(low to Vec2(low.x, high.y))) { true }
        val ring = FaceSide(rim, Vec2(-PI, -PI), Vec2(PI, PI), box, emptyList()) { true }
        val lines = TracingWork.linePieces
        val before = TracingWork.cells
        val patches = TracingWork.patches
        val found = assertNotNull(followedBranches(wall, rim, box, Follow(emptyList(), listOf(tube, ring))))
        assertEquals(count, found.curves.size)
        assertEquals(0L, TracingWork.cells - before)
        assertEquals(0L, TracingWork.patches - patches)
        for (curve in found.curves) {
            val period = assertNotNull(curve.period)
            for (i in 0..32) {
                val point = curve.point(period * i / 32)
                assertTrue(abs(wall.signedDistance(point)) <= Tolerance.DEFAULT.linear)
                assertTrue(abs(rim.signedDistance(point)) <= Tolerance.DEFAULT.linear)
            }
        }
        return TracingWork.linePieces - lines
    }
}
