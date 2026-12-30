package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OpposedConesTest {
    private val fit = Tolerance.DEFAULT
    private val box = Aabb(Vec3(-1.0, -2.0, -1.0), Vec3(6.0, 2.0, 5.0))

    private fun rising(at: Vec3) = Cone(Frame(at + Vec3.Z, Vec3.X, Vec3.Y), 1.0, 1.0)

    private fun falling(at: Vec3, spacing: Double) = Cone(Frame(at + Vec3(spacing, 0.0, 3.0), Vec3.X, -Vec3.Y), 1.0, 1.0)

    @Test
    fun opposedConesSeparatedByAPlaneNeedNoSearch() {
        for (count in listOf(10, 1000)) {
            val at = Vec3.Y * count.toDouble()
            val offsets = (0..count).map { at + Vec3.X * (box.size.x * 2 * it) }
            val bounds = offsets.map { Aabb(box.min + it, box.max + it) }
            val tree = BoxTree(bounds)
            val a = rising(at)
            val walls = offsets.map { falling(it, 4.01) }
            val region = bounds.first()
            val cells = TracingWork.cells
            val meetings = TracingWork.meetings
            val results = tree.overlapping(region, fit.linear).map { intersect(a, walls[it], fit, region) }
            assertEquals(SurfaceIntersection.Curves(emptyList()), results.single())
            assertEquals(1L, TracingWork.meetings - meetings)
            assertEquals(cells, TracingWork.cells)
        }
    }

    @Test
    fun reversingTheAxisAndSlopeLeavesTheGap() {
        val a = rising(Vec3.ZERO)
        val b = Cone(Frame(Vec3(4.01, 0.0, 4.0), Vec3.X, Vec3.Y), 0.0, -1.0)
        val cells = TracingWork.cells
        assertEquals(SurfaceIntersection.Curves(emptyList()), intersect(b, a, fit, box))
        assertEquals(cells, TracingWork.cells)
    }

    @Test
    fun theLastContactAndTheCrossingAreBothKept() {
        val a = rising(Vec3.ZERO)
        fun meeting(spacing: Double) = assertIs<SurfaceIntersection.Curves>(intersect(a, falling(Vec3.ZERO, spacing), fit, box))
        val contact = meeting(4.0)
        assertIs<Line>(contact.touching.single())
        val curve = meeting(3.0).curves.single()
        val point = Vec3(1.5, sqrt(4.0 - 1.5 * 1.5), 2.0)
        assertTrue(curve.point(curve.parameter(point)).distanceTo(point) <= fit.linear)
    }
}
