package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConeExitTest {
    private val plane = Plane(Frame.fromZ(Vec3.X, Vec3.X))
    private val cone = Cone(Frame.WORLD, 0.0, 1.0)
    private val box = Aabb(Vec3(0.5, -8.0, 0.0), Vec3(1.5, 8.0, 10.0))
    private val fit = Tolerance.DEFAULT
    private val finish = Vec3(1.0, 20.0, sqrt(401.0))

    private fun branch(result: SurfaceIntersection.Curves): IntersectionCurve = assertIs<IntersectionCurve>(result.curves.single())

    private fun passes(curve: Curve, point: Vec3): Boolean = point.distanceTo(curve.point(curve.parameter(point))) <= fit.linear

    @Test
    fun aWholeSectionKeepsTheFirstTraceAndNeedsNoFurtherCells() {
        val before = TracingWork.cells
        val expected = branch(tracedBranches(plane, cone, box, ends = listOf(finish)))
        val full = TracingWork.cells - before
        val counts = listOf(10, 1000).map { count ->
            val regions = listOf(box) + (1..count).map {
                val offset = Vec3.X * (it * box.size.length)
                Aabb(box.min + offset, box.max + offset)
            }
            val tree = BoxTree(regions)
            val cells = TracingWork.cells
            val steps = TracingWork.walkSteps
            val seeds = TracingWork.seeds
            val found = tree.overlapping(box, fit.linear).map { tracedBranches(plane, cone, regions[it]) }
            val actual = branch(found.single())
            assertEquals(expected.trace.points, actual.trace.points)
            assertTrue(passes(actual, Vec3(1.0, 0.0, 1.0)))
            val used = TracingWork.cells - cells
            assertTrue(used in 1L until full)
            listOf(used, TracingWork.walkSteps - steps, TracingWork.seeds - seeds)
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun leavingTheBottomOfTheBoxDoesNotRuleOutTheOtherArm() {
        val above = Aabb(Vec3(0.5, -8.0, 3.0), Vec3(1.5, 8.0, 6.0))
        val found = tracedBranches(plane, cone, above)
        assertEquals(2, found.curves.size)
        for (y in listOf(-4.0, 4.0)) {
            val point = Vec3(1.0, y, sqrt(17.0))
            assertTrue(found.curves.any { passes(it, point) })
        }
    }

    @Test
    fun nearAParabolicSectionTheOrdinarySearchStillFindsTheWholeBranch() {
        val slope = 1.0 - fit.linear
        val inclined = Plane(Frame.fromZ(-Vec3.X, Vec3(1.0, 0.0, -slope)))
        val region = Aabb(Vec3(-2.0, -3.0, 0.0), Vec3(6.0, 3.0, 7.0))
        val curve = branch(tracedBranches(inclined, cone, region))
        for (y in listOf(-2.0, 0.0, 2.0)) {
            val value = 1.0 + y * y
            val height = value / (slope + sqrt(slope * slope + value * (1.0 - slope * slope)))
            assertTrue(passes(curve, Vec3(slope * height - 1.0, y, height)))
        }
    }

    @Test
    fun thePositiveNappeIsTheSameWhenTheAxisAndSlopeTurnTogether() {
        val slanted = Plane(Frame.fromZ(Vec3.X, Vec3(1.0, 0.0, -0.5)))
        val reversed = Cone(Frame.fromZ(Vec3.Z * 2.0, -Vec3.Z), 2.0, -1.0)
        val whole = Aabb(Vec3(0.0, -6.0, 0.0), Vec3(7.0, 6.0, 12.0))
        for (surface in listOf(cone, reversed)) {
            val curve = branch(tracedBranches(slanted, surface, whole))
            assertTrue(passes(curve, Vec3(2.0, 0.0, 2.0)))
            curve.trace.points.forEach {
                assertTrue(abs(slanted.signedDistance(it)) <= fit.linear)
                assertTrue(abs(cone.signedDistance(it)) <= fit.linear)
            }
        }
    }
}
