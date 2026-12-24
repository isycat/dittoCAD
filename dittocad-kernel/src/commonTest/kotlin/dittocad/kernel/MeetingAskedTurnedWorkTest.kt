package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FacePair
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Two faces, one of a fillet's tube round a traced path, met one way round and then the other, as filling along an edge
 * meets them: it adds a piece to a solid, then takes the solid from the piece. The second is answered from the first.
 */
class MeetingAskedTurnedWorkTest {
    private val upright = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), UPRIGHT)
    private val ball = Sphere(Frame(Vec3(UPRIGHT, 0.0, 0.0), Vec3.X, Vec3.Y), BALL)
    private val loop = assertIs<SurfaceIntersection.Curves>(intersect(upright, ball, Tolerance.DEFAULT)).curves
        .filterIsInstance<IntersectionCurve>().first()
    private val tube = Pipe(loop, TUBE, upright, 0.0)
    private val plane = Plane(Frame(Vec3(UPRIGHT, 0.3, 0.0), Vec3(1.0, 0.2, 0.0).normalized(), Vec3(0.0, 0.1, 1.0).normalized()))
    private val region = Aabb(Vec3(UPRIGHT - ROOM, -ROOM, -ROOM), Vec3(UPRIGHT + ROOM, ROOM, ROOM))

    @Test
    fun theSameTwoFacesTurnedAreNotSearchedAgain() {
        val asked = Meet(tube, plane, Tolerance.DEFAULT, region, null, FacePair("tube", "plane"))
        val turned = asked.copy(a = plane, b = tube, within = FacePair("plane", "tube"))
        val start = TracingWork.meetings
        val one = assertIs<SurfaceIntersection.Curves>(intersect(asked, null) { true })
        val searched = TracingWork.meetings
        val other = assertIs<SurfaceIntersection.Curves>(intersect(turned, null) { true })
        assertEquals(1L, searched - start, "meetings worked out for the two faces")
        assertEquals(0L, TracingWork.meetings - searched, "meetings worked out for the same two faces turned")
        assertEquals(one.curves, other.curves)
    }

    private companion object {
        const val UPRIGHT = 6.0
        const val BALL = 2.0
        const val TUBE = 0.5
        const val ROOM = 4.0
    }
}
