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

class ConeTrimSearchTest {
    private val plane = Plane(Frame.fromZ(Vec3.X * 1.5, Vec3.X))
    private val cone = Cone(Frame.WORLD, 0.0, 1.0)
    private val box = Aabb(Vec3(1.0, -7.0, 3.0), Vec3(2.0, 7.0, 6.0))
    private val fit = Tolerance.DEFAULT
    private val sides = listOf(-1.0, 1.0)

    private fun trim(side: Double) = Wanted(FacePair(plane, side), { cell -> side * cell.centre.y + cell.radius < 0.0 })

    private fun checkSide(found: SurfaceIntersection, side: Double): IntersectionCurve {
        val branch = assertIs<IntersectionCurve>(assertIs<SurfaceIntersection.Curves>(found).curves.single())
        val at = Vec3(1.5, side * 4.0, sqrt(1.5 * 1.5 + 16.0))
        assertTrue(branch.point(branch.parameter(at)).distanceTo(at) <= fit.linear)
        assertTrue(branch.trace.points.all { it.y * side > 0.0 })
        return branch
    }

    @Test
    fun twoTrimsOfASplitHyperbolaDoNotShareARestrictedArm() {
        for (side in sides) {
            val wanted = trim(side)
            val ask = Meet(plane, cone, fit, box, null, wanted.key)
            checkSide(intersect(ask, wanted) { true }, side)
            val counted = TracingWork.meetings
            checkSide(intersect(ask, wanted) { true }, side)
            assertEquals(counted, TracingWork.meetings)
        }
        val both = assertIs<SurfaceIntersection.Curves>(intersect(plane, cone, fit, box))
        assertEquals(2, both.curves.size)
    }

    @Test
    fun bothRestrictedArmsMatchTheFullSearchRegardlessOfUnrelatedTrims() {
        val finish = Vec3(1.5, 20.0, sqrt(1.5 * 1.5 + 400.0))
        for (side in sides) {
            val wanted = trim(side)
            val full = tracedBranches(plane, cone, box, wanted = wanted, ends = listOf(finish))
            val expected = checkSide(full, side)
            val counts = listOf(10, 1000).map { count ->
                val boxes = listOf(box) + (1..count).map {
                    val offset = Vec3.Y * (2.0 * it * box.size.y)
                    Aabb(box.min + offset, box.max + offset)
                }
                val tree = BoxTree(boxes)
                val cells = TracingWork.cells
                val steps = TracingWork.walkSteps
                var filtered = false
                val found = tree.overlapping(box, fit.linear).map { i ->
                    tracedBranches(plane, cone, boxes[i], wanted = wanted) { filtered = true }
                }
                assertTrue(filtered)
                assertEquals(expected.trace.points, checkSide(found.single(), side).trace.points)
                TracingWork.cells - cells to TracingWork.walkSteps - steps
            }
            assertEquals(counts.first(), counts.last())
        }
    }
}
