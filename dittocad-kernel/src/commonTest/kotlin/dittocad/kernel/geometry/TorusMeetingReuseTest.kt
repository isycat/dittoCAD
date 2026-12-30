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

class TorusMeetingReuseTest {
    private val fit = Tolerance.DEFAULT
    private val at = Vec3(0.0, 2.0, 0.5)
    private val room = Vec3(0.25, 0.25, 0.25)
    private val wide = Aabb(at - room, at + room)
    private val narrow = Aabb(at - room / 2.0, at + room / 2.0)
    private val left = Torus(Frame(-Vec3.X * 1.5, Vec3.X, Vec3.Y), 2.5, 0.5)
    private val right = Torus(Frame(Vec3.X * 1.5, Vec3.X, Vec3.Y), 2.5, 0.5)

    @Test
    fun aTrimInsideTheFirstTraceUsesBothFacesInEitherOrder() {
        listOf(10, 1000).forEach { count ->
            forgetLately()
            val shifted = (0..count).map { Vec3.X * (10.0 * it) }
            val boxes = BoxTree(shifted.map { Aabb(narrow.min + it, narrow.max + it) })
            val pairs = TracingWork.meetings
            val first = assertIs<SurfaceIntersection.Curves>(intersect(left, right, fit, wide))
            assertTrue(first.crossings.single().distanceTo(at) <= fit.linear)
            assertTrue(first.curves.isNotEmpty() && first.curves.all { it is TouchingBranch })
            val cells = TracingWork.cells
            val answers = boxes.overlapping(wide, fit.linear).map { index ->
                val key = FacePair(index, count)
                intersect(Meet(right, left, fit, narrow, null, key), null) { true }
            }
            assertEquals(first, answers.single())
            assertEquals(1L, TracingWork.meetings - pairs)
            assertEquals(cells, TracingWork.cells)
            forgetLately()
        }
    }

    @Test
    fun anUntrimmedQueryNeedsItsOwnTrace() {
        forgetLately()
        intersect(left, right, fit, wide)
        val pairs = TracingWork.meetings
        val second = assertIs<SurfaceIntersection.Curves>(intersect(right, left, fit, narrow))
        assertEquals(1L, TracingWork.meetings - pairs)
        assertTrue(second.curves.any { it.point(it.parameter(at)).distanceTo(at) <= fit.linear })
        forgetLately()
    }

    @Test
    fun twoCrossingRingsKeepTheOrdinaryTraceInItsOwnOrder() {
        forgetLately()
        val a = left.copy(major = 2.0)
        val b = right.copy(major = 2.0)
        val point = Vec3.Y * 2.0
        val region = Aabb(point - room, point + room)
        intersect(a, b, fit, region)
        val pairs = TracingWork.meetings
        val asked = Meet(b, a, fit, region, null, FacePair(b, a))
        val answer = assertIs<SurfaceIntersection.Curves>(intersect(asked, null) { true })
        assertTrue(answer.curves.any { it.point(it.parameter(point)).distanceTo(point) <= fit.linear })
        assertEquals(1L, TracingWork.meetings - pairs)
        assertEquals(answer, intersect(b, a, fit, region))
        assertEquals(1L, TracingWork.meetings - pairs)
        forgetLately()
    }

    private fun fresh(region: Aabb, point: Vec3) {
        val pairs = TracingWork.meetings
        val asked = Meet(right, left, fit, region, null, FacePair(right, left))
        val answer = assertIs<SurfaceIntersection.Curves>(intersect(asked, null) { true })
        assertEquals(1L, TracingWork.meetings - pairs)
        assertTrue(answer.curves.any { it.point(it.parameter(point)).distanceTo(point) <= fit.linear })
    }

    @Test
    fun aTrimBeyondTheFirstTraceAndADisconnectedContactAreSearched() {
        forgetLately()
        intersect(left, right, fit, narrow)
        fresh(wide, at)
        val other = Vec3(at.x, -at.y, at.z)
        fresh(Aabb(other - room, other + room), other)
        forgetLately()
    }

    @Test
    fun aSmallerBoxOnOneArmDoesNotInheritTheCrossing() {
        forgetLately()
        intersect(left, right, fit, wide)
        val y = at.y + room.y / 2.0
        val radial = sqrt(y * y + left.frame.origin.x * left.frame.origin.x) - left.major
        val onArm = Vec3(0.0, y, sqrt(left.minor * left.minor - radial * radial))
        val side = room / 4.0
        fresh(Aabb(onArm - side, onArm + side), onArm)
        forgetLately()
    }
}
