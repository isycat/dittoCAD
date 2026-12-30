package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConeContactTest {
    private val fit = Tolerance(linear = 0.001)
    private val cone = Cone(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 10.0, 0.75)
    private val frame = Frame(Vec3(10.625, 0.0, 0.0), Vec3(0.6, 0.0, 0.8), Vec3.Y)
    private val contact = Vec3(13.225, 0.0, 4.3)
    private val room = Vec3(0.5, 0.5, 0.5)
    private val box = Aabb(contact - room, contact + room)

    private fun pipe(shift: Double = 0.0): Pipe {
        val path = Ellipse(frame.copy(origin = frame.origin + Vec3.X * shift), 5.0, 4.0)
        return Pipe(path, 0.5, Plane(path.frame.copy(origin = path.frame.origin + frame.z * 0.5)), 0.0)
    }

    private fun onlyContact(result: SurfaceIntersection): Vec3 {
        val answer = assertIs<SurfaceIntersection.Curves>(result)
        assertTrue(answer.curves.isEmpty() && answer.touching.isEmpty())
        return answer.crossings.single().also { assertTrue(it.distanceTo(contact) <= fit.linear) }
    }

    @Test
    fun theSmallBoxKeepsTheSameContactWithFewerCells() {
        val pipe = pipe()
        // Turning the cone's reference directions about its axis leaves it unchanged and forces the unrestricted search.
        val turned = cone.copy(frame = Frame(Vec3.ZERO, Vec3(0.6, 0.8, 0.0), Vec3(-0.8, 0.6, 0.0)))
        val before = TracingWork.cells
        val traced = onlyContact(tracedBranches(turned, pipe, box))
        val full = TracingWork.cells - before
        listOf(cone to pipe, pipe to cone).forEach { (a, b) ->
            val small = withOtherBoxes(10, a, b, traced)
            assertTrue(small > 0 && small < full)
            assertEquals(small, withOtherBoxes(1000, a, b, traced))
        }
    }

    private fun withOtherBoxes(count: Int, a: Surface, b: Surface, traced: Vec3): Long {
        forgetLately()
        val boxes = BoxTree(
            (0..count).map { index ->
                val by = Vec3.Y * (index * 2.0)
                Aabb(box.min + by, box.max + by)
            },
        )
        val cells = TracingWork.cells
        val meetings = TracingWork.meetings
        val answers = boxes.overlapping(box, fit.linear).map { onlyContact(intersect(a, b, fit, box)) }
        assertTrue(traced.distanceTo(answers.single()) <= fit.linear)
        assertEquals(1L, TracingWork.meetings - meetings)
        forgetLately()
        return TracingWork.cells - cells
    }

    @Test
    fun aPipeCuttingThroughTheConeKeepsItsCrossing() {
        forgetLately()
        val cells = TracingWork.cells
        val answer = assertIs<SurfaceIntersection.Curves>(intersect(pipe(-0.005), cone, fit, box))
        assertTrue(answer.curves.isNotEmpty())
        assertTrue(TracingWork.cells > cells)
        forgetLately()
    }

    @Test
    fun anExcludedTouchIsNotPutBack() {
        forgetLately()
        val pipe = pipe()
        val key = FacePair(cone, pipe)
        val wanted = Wanted(key, { it.surface === cone })
        val answer = intersect(Meet(cone, pipe, fit, box, null, key), wanted) { true }
        assertEquals(SurfaceIntersection.Curves(emptyList()), answer)
        forgetLately()
    }
}
