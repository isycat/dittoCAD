package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KnotScaleTest {
    private val cylinder = Cylinder(Frame.WORLD, 0.45)
    private val region = Aabb(Vec3(-0.75, -0.75, 0.1), Vec3(0.75, 0.75, 0.9))

    private fun crossings(scale: Double, far: Int): Long {
        val x = (-1..(far + 1)).map(Int::toDouble)
        val wall = BSplineSurface(
            1,
            1,
            (listOf(x.first()) + x + x.last()).map { (it + 1.0) / 2.0 },
            listOf(0.0, 0.0, 0.5, 1.0, 1.0).map { it * scale },
            x.map { at -> listOf(0.0, 0.5, 1.0).map { z -> Vec3(at, 0.0, z) } },
        )
        val before = TracingWork.pieces
        val curves = assertNotNull(splineQuadricBranches(cylinder, wall, region)).curves
        val work = TracingWork.pieces - before
        val lines = curves.map { (it as IntersectionCurve).trace.points }.sortedBy { it.first().x }
        assertEquals(2, lines.size)
        val fit = Tolerance.DEFAULT.linear
        lines.zip(listOf(-cylinder.radius, cylinder.radius)).forEach { (line, side) ->
            line.forEach { point -> assertEquals(side, point.x, fit) }
            assertTrue(line.minOf { it.z } <= region.minZ && line.maxOf { it.z } >= region.maxZ)
        }
        return work
    }

    @Test
    fun rescalingOneKnotIntervalKeepsBothCylinderCrossings() {
        val scale = 1.0 / SMALLEST_CELL
        val local = crossings(1.0, 0)
        assertTrue(local > 0)
        assertEquals(local, crossings(scale, 0))
        assertEquals(crossings(scale, 10), crossings(scale, 1000))
    }
}
