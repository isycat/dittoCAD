package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Where a cone meets a cylinder or another cone about its own axis: in circles, by formula. They were traced, and two
 * cones of one slope 0.05 mm apart, a chamfer and the same chamfer moved, ran out of cells with nothing to find
 * (regression case 381). And a traced curve in a region far longer than it is wide, which was lost.
 */
class ConeMeetingsTest {
    private val tolerance = Tolerance.DEFAULT

    /** A cone 10 wide at the origin that narrows by one for each millimetre up: its apex is at 10. */
    private val cone = Cone(Frame.WORLD, 10.0, -1.0)

    /** The circles two surfaces about the z axis meet in, as height and radius, lowest first. */
    private fun circles(a: Surface, b: Surface): List<Pair<Double, Double>> = assertIs<SurfaceIntersection.Curves>(
        intersect(a, b, tolerance, Aabb(Vec3(-30.0, -30.0, -30.0), Vec3(30.0, 30.0, 30.0))),
    ).curves.map {
        val circle = assertIs<Circle>(it)
        assertTrue(
            (circle.frame.z cross Vec3.Z).length < 1e-12 && circle.frame.origin.let { o ->
                o.x == 0.0 && o.y == 0.0
            },
            "about the axis",
        )
        circle.frame.origin.z to circle.radius
    }.sortedBy { it.first }

    private fun assertCircles(expected: List<Pair<Double, Double>>, actual: List<Pair<Double, Double>>) {
        assertEquals(expected.size, actual.size, "$actual")
        expected.zip(actual).forEach { (want, got) ->
            assertNear(want.first, got.first, what = "height")
            assertNear(want.second, got.second, what = "radius")
        }
    }

    @Test
    fun aConeMeetsACylinderAboutItsAxisInACircleEachSideOfItsApex() {
        val both = listOf(6.0 to 4.0, 14.0 to 4.0)
        assertCircles(both, circles(cone, Cylinder(Frame.WORLD, 4.0)))
        assertCircles(both, circles(Cylinder(Frame(Vec3(0.0, 0.0, 3.0), Vec3.Y, Vec3.X), 4.0), cone))
    }

    @Test
    fun conesAboutOneAxisMeetInCircles() {
        // 10 - h = 4 + h/2 at 4, where both are 6 wide; 10 - h = -(4 + h/2) at 28, beyond the first's apex, both 18 wide.
        val both = listOf(4.0 to 6.0, 28.0 to 18.0)
        assertCircles(both, circles(cone, Cone(Frame.WORLD, 4.0, 0.5)))
        // The same second cone written from 3 up its axis, which runs the other way.
        assertCircles(both, circles(cone, Cone(Frame(Vec3(0.0, 0.0, 3.0), Vec3.X, Vec3.Y * -1.0), 5.5, -0.5)))
    }

    /** A chamfer and the same chamfer moved: one slope, apexes apart. They meet between the apexes only, far from either face. */
    @Test
    fun conesOfOneSlopeMeetOnlyBetweenTheirApexes() {
        assertCircles(listOf(9.0 to 1.0), circles(cone, Cone(Frame.WORLD, 8.0, -1.0)))
        assertCircles(listOf(10.0 - 0.025 to 0.025), circles(cone, Cone(Frame.WORLD, 10.0 - 0.05, -1.0)))
        assertEquals(
            SurfaceIntersection.Coincident,
            intersect(cone, Cone(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 8.0, -1.0), tolerance),
        )
    }

    @Test
    fun conesAboutDifferentAxesAreStillTraced() {
        val leaning = Cone(Frame(Vec3(1.0, 0.0, 0.0), Vec3.X, Vec3.Y), 4.0, 0.5)
        val met =
            assertIs<SurfaceIntersection.Curves>(intersect(cone, leaning, tolerance, Aabb(Vec3(-8.0, -8.0, 2.0), Vec3(8.0, 8.0, 6.0))))
        assertTrue(met.curves.isNotEmpty() && met.curves.all { it is IntersectionCurve }, "${met.curves}")
    }

    /**
     * A flat pocket wall 8 µm wide and 1.5 mm tall against a chamfer's cone that crosses it near its foot: the region
     * the curve is wanted in is fifty times as long as wide. The curve's point nearest the region's middle, its
     * seed, lies outside the region, and the walk from it stopped at its first step either way as having left: the
     * curve was given as a stretch that never came into the region, and the wall was not cut.
     */
    @Test
    fun aCurveIsTracedThroughARegionFarLongerThanWide() {
        val wall = Plane(Frame(Vec3(9.0, -20.0, 33.0), Vec3.Y, Vec3.Z))
        val apex = 50.671572875253815
        val chamfer = Cone(Frame(Vec3(0.0, 0.0, apex), Vec3.X, Vec3.Y), 0.0, -1.0)
        val region = Aabb(Vec3(8.9857, -15.0226, 33.1573), Vec3(9.0143, -14.9857, 34.5143))
        // Where the wall's inner edge, at y = -15, passes through the cone: within the region.
        val through = Vec3(9.0, -15.0, apex - sqrt(81.0 + 225.0))
        assertTrue(region.contains(through), "the point lies in the region")
        val curves = assertIs<SurfaceIntersection.Curves>(intersect(wall, chamfer, tolerance, region)).curves
        assertTrue(curves.any { it.point(it.parameter(through)).distanceTo(through) < 1e-9 }, "a curve passes through $through")
    }

    /**
     * A plane slanted 20 degrees to a cone's axis, steeper than its 45-degree sides, cuts it in an ellipse, by formula:
     * the cup's rim round between its wall and a flat of its handle is rolled along that ellipse's offset. The same
     * plane over the apex meets only the nappe the cone's radius does not run on to, and so nothing.
     */
    @Test
    fun aPlaneSlantedLessThanAConesSidesCutsItInAnEllipse() {
        val n = Vec3(sin(0.35), 0.0, cos(0.35))
        val plane = Plane(Frame.fromZ(Vec3(0.0, 0.0, 3.0), n))
        val ellipse = assertIs<Ellipse>(assertIs<SurfaceIntersection.Curves>(intersect(plane, cone, tolerance)).curves.single())
        (0 until 16).map { ellipse.point(it * 0.4) }.forEach { p ->
            assertNear(0.0, plane.signedDistance(p), 1e-9, "off the plane")
            assertNear(0.0, cone.signedDistance(p), 1e-9, "off the cone")
        }
        val beyond = Plane(Frame.fromZ(Vec3(0.0, 0.0, 15.0), n))
        assertTrue(assertIs<SurfaceIntersection.Curves>(intersect(beyond, cone, tolerance)).curves.isEmpty())
    }
}
