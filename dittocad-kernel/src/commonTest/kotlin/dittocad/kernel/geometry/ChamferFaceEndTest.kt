package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A chamfer's face along a rim that does not close, drawn as a B-spline: it is searched only so far past the rim's ends
 * and past its own two edges, and a point beyond that says how far out it lies. A curve followed off the face ends there.
 * It went on along the end, 200,000 steps each shorter than the last.
 */
class ChamferFaceEndTest {
    private val slant = PI / 12
    private val along = Vec3(cos(slant), 0.0, sin(slant))
    private val top = Plane(Frame(Vec3.ZERO, along, Vec3.Y))
    private val upright = Cylinder(Frame.WORLD, RADIUS)
    private val rim = Ellipse(Frame(Vec3.ZERO, along, Vec3.Y), RADIUS / cos(slant), RADIUS).asSpline(0.0, PI / 2, 1e-7)

    private fun cut(surface: Surface, inside: Vec3) = listOf(1.0, -1.0).map { NormalFoot(rim, surface, DISTANCE, it) }
        .first { ((it.point(rim.from) - rim.point(rim.from)) dot inside) > 0.0 }

    private val face = Ruled(cut(top, -Vec3.X), cut(upright, -Vec3.Z))
    private val run = checkNotNull((face.first as NormalFoot).open)

    @Test
    fun aPointPastAnEndOfTheFaceSaysHowFar() {
        assertEquals(0.0, face.beyond(face.point(Vec2((rim.from + rim.to) / 2, 0.5))))
        assertEquals(0.0, face.beyond(face.point(Vec2((rim.from + rim.to) / 2, 1.5))), "along a ruling past the face's edge")
        val end = Vec2(run.endInclusive, 0.5)
        val out = face.derivatives(end).first.normalized()
        assertEquals(1.0, face.beyond(face.point(end) + out), 1e-3, "past the last ruling")
        val far = Vec2((rim.from + rim.to) / 2, 2.0)
        val on = face.derivatives(far).second.normalized()
        assertEquals(1.0, face.beyond(face.point(far) + on), 1e-3, "further along a ruling than it is searched")
    }

    @Test
    fun aCurveFollowedOffTheFaceEndsThere() {
        val middle = Vec2((rim.from + rim.to) / 2, 0.5)
        val (du, dv) = face.derivatives(middle)
        val at = face.point(middle)
        (0 until WAYS).forEach { k ->
            val way = (du.normalized() * cos(PI * k / WAYS) + dv.normalized() * sin(PI * k / WAYS)).normalized()
            val across = Plane(Frame(at, way, face.normal(middle)))
            val before = TracingWork.walkSteps
            val met = assertNotNull(branchNear(face, across, at, Aabb(at, at).grown(REGION)), "cut $k")
            assertTrue(met.trace.points.all { abs(across.signedDistance(it)) <= 1e-6 })
            val steps = TracingWork.walkSteps - before
            assertTrue(steps <= MOST_STEPS, "cut $k was followed for $steps steps")
        }
    }

    private companion object {
        const val RADIUS = 5.0
        const val DISTANCE = 0.5
        const val WAYS = 12
        const val REGION = 20.0

        /** The most steps any of the cuts takes from one end of the face to the other, and half as many again. */
        const val MOST_STEPS = 1000L
    }
}
