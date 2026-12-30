package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PlaneFormulaWorkTest {
    private val fit = Tolerance.DEFAULT
    private val plane = Plane(Frame.WORLD)
    private val cylinder = Cylinder(Frame.WORLD, 2.0)
    private val sphere = Sphere(Frame.WORLD, 3.0)

    @Test
    fun aPlaneSectionKeepsItsCircleAsTheSearchBoxAndReachChange() {
        for (count in listOf(10, 1000)) {
            forgetLately()
            val before = TracingWork.meetings
            for (i in 1..count) {
                val at = Vec3.X * i.toDouble()
                val box = Aabb(-at - Vec3.Y - Vec3.Z, at + Vec3.Y + Vec3.Z)
                val ring = intersect(plane, cylinder, fit, box, fit.linear * i)
                val round = intersect(sphere, plane, fit, box, fit.linear * i)
                assertEquals(2.0, circle(ring).radius)
                assertEquals(3.0, circle(round).radius)
            }
            assertEquals(2L, TracingWork.meetings - before)
            forgetLately()
        }
    }

    private fun circle(section: SurfaceIntersection): Circle =
        assertIs<Circle>(assertIs<SurfaceIntersection.Curves>(section).curves.single())

    @Test
    fun clippingOtherCylindersAndSpheresDoesNotDisplaceATorusTrace() {
        val torus = Torus(Frame.WORLD, 5.0, 1.0)
        val point = Vec3.X * 6.0
        val wall = Cylinder(Frame.fromZ(point + Vec3.Y, Vec3.Z), 1.0)
        val reach = Vec3(0.25, 0.25, 0.25)
        val box = Aabb(point - reach, point + reach)
        for (count in listOf(10, 1000)) {
            forgetLately()
            val first = assertIs<SurfaceIntersection.Curves>(intersect(torus, wall, fit, box))
            val curve = assertIs<IntersectionCurve>(first.curves.single())
            assertTrue(curve.point(curve.parameter(point)).distanceTo(point) <= fit.linear)
            for (i in 1..count) {
                val frame = Frame.fromZ(Vec3.X * i.toDouble(), Vec3.Z)
                intersect(plane, Cylinder(frame, 2.0), fit, box)
                intersect(Sphere(frame, 1.0), plane, fit, box)
            }
            val cells = TracingWork.cells
            val meetings = TracingWork.meetings
            assertSame(first, intersect(torus, wall, fit, box))
            assertEquals(cells, TracingWork.cells)
            assertEquals(meetings, TracingWork.meetings)
            forgetLately()
            assertEquals(0L, knotsKeptLately())
        }
    }

    @Test
    fun aTurnedPairOfTrimmedPlanesKeepsTheDirectionForItsOwnBox() {
        forgetLately()
        val side = Plane(Frame.fromZ(Vec3.X, Vec3.X))
        val small = Aabb(Vec3.ZERO, Vec3(2.0, 1.0, 1.0))
        val pair = FacePair(plane, side)
        val one = Meet(plane, side, fit, small, null, pair)
        val two = Meet(side, plane, fit, small.grown(1.0), null, pair.turned())
        intersect(one, Wanted(pair, { false })) { true }
        val wanted = Wanted(pair.turned(), { false })
        val expected = intersectAside(two, { true }, wanted)
        assertEquals(expected, intersect(two, wanted) { true })
        forgetLately()
    }

    @Test
    fun theToleranceStillDecidesWhetherASectionTouches() {
        val near = Plane(Frame.fromZ(Vec3.Z * (3.0 - fit.linear), Vec3.Z))
        val loose = fit.copy(linear = fit.linear * 2.0)
        val tight = fit.copy(linear = fit.linear / 2.0)
        val touching = assertIs<SurfaceIntersection.Curves>(intersect(near, sphere, loose))
        assertTrue(touching.curves.isEmpty())
        assertTrue(circle(intersect(near, sphere, tight)).radius > fit.linear)
    }
}
