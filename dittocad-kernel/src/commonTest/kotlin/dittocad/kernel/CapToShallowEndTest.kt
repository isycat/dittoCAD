package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.gradient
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
 * A blend's cap can end where the face it ends on runs on from one of the blend's faces all but smoothly: the two
 * surfaces cross steeply at one end and at a shallow angle at the other. The cap is followed from the steep end to the
 * shallow one, with no search of the box round the corner. A cylinder lying along a torus's tube, nearly as high as
 * it, crosses it most shallowly where the tube is straightest under it.
 */
class CapToShallowEndTest {
    private val torus = Torus(Frame.WORLD, MAJOR, MINOR)
    private val cylinder = Cylinder(Frame(Vec3(MAJOR, 0.0, HEIGHT), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0)), RADIUS)

    @Test
    fun aCapFromASteepEndToAShallowOneIsFollowedWithNoSearch() {
        val searched = assertIs<SurfaceIntersection.Curves>(intersect(torus, cylinder, Tolerance.DEFAULT, box(ALONG)))
        val curve = assertIs<IntersectionCurve>(searched.curves.first())
        val points = curve.trace.points
        val shallow = points.minBy(::sine)
        val steep = points.maxBy(::sine)
        assertTrue(sine(shallow) < CROSSING && sine(steep) >= CROSSING, "one end crosses steeply, the other shallowly")
        val (looked, followed) = TracingWork.cells to TracingWork.followedThrough
        // Another box, so nothing is taken from the search before.
        val ends = listOf(steep, shallow)
        val found = assertIs<SurfaceIntersection.Curves>(meetingThrough(torus, cylinder, Tolerance.DEFAULT, box(ALONG + 1.0), ends))
        assertEquals(0L, TracingWork.cells - looked, "no cell searched")
        assertEquals(1L, TracingWork.followedThrough - followed, "followed from the steep end")
        val one = found.curves.single()
        ends.forEach { end -> assertTrue(one.point(one.parameter(end)).distanceTo(end) <= ON, "it passes $end") }
    }

    private fun sine(p: Vec3): Double = (unit(torus, p) cross unit(cylinder, p)).length

    private fun unit(surface: Surface, p: Vec3): Vec3 = surface.gradient(p).normalized()

    private fun box(along: Double) = Aabb(Vec3(MAJOR - REACH, -along, -REACH), Vec3(MAJOR + REACH, along, REACH))

    private companion object {
        const val MAJOR = 5.0
        const val MINOR = 1.0
        const val HEIGHT = 0.401
        const val RADIUS = 0.6
        const val ALONG = 1.5
        const val REACH = 2.0
        const val CROSSING = 0.05
        const val ON = 1e-7
    }
}
