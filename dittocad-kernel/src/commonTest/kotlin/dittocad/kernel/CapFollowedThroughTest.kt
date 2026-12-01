package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A blend's cap runs between two ends known before the curve between them is: the meeting of the blend's surface and the
 * face it ends on is followed from one end, and no box round the corner is searched for every branch of it. A cone
 * whose axis is not the torus's meets it in no closed form: searched for, cells are; followed through its ends, none.
 */
class CapFollowedThroughTest {
    private val torus = Torus(Frame.WORLD, MAJOR, MINOR)
    private val cone = Cone(Frame(Vec3(MAJOR + OFF, 0.0, -REACH), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0)), RADIUS, SLOPE)

    @Test
    fun aMeetingThroughKnownEndsIsFollowedFromThemWithNoSearch() {
        val cells = TracingWork.cells
        val searched = assertIs<SurfaceIntersection.Curves>(intersect(cone, torus, Tolerance.DEFAULT, box(REACH)))
        assertTrue(TracingWork.cells > cells, "the pair is traced: a search of the box looks at cells")
        val curve = assertIs<IntersectionCurve>(searched.curves.first())
        val ends = listOf(FIRST, SECOND).map { curve.point(curve.knots.last() * it) }
        val (looked, followed) = TracingWork.cells to TracingWork.followedThrough
        // Another box, so nothing is taken from the search before.
        val found = assertIs<SurfaceIntersection.Curves>(meetingThrough(cone, torus, Tolerance.DEFAULT, box(REACH + 1.0), ends))
        assertEquals(0L, TracingWork.cells - looked, "no cell searched")
        assertEquals(1L, TracingWork.followedThrough - followed, "followed from the first end")
        val one = found.curves.single()
        ends.forEach { end -> assertTrue(one.point(one.parameter(end)).distanceTo(end) <= ON, "it passes $end") }
    }

    private fun box(reach: Double) = Aabb(Vec3(MAJOR - reach, -reach, -reach), Vec3(MAJOR + reach, reach, reach))

    private companion object {
        const val MAJOR = 5.0
        const val MINOR = 1.0
        const val OFF = 0.2
        const val REACH = 3.0
        const val RADIUS = 0.5
        const val SLOPE = 0.2
        const val FIRST = 0.2
        const val SECOND = 0.6
        const val ON = 1e-7
    }
}
