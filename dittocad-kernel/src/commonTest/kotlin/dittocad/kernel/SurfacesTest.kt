package dittocad.kernel

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Harmonic
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SurfacesTest {
    private val tolerance = Tolerance.DEFAULT
    private val sphere = Sphere(Frame(Vec3(1.0, 2.0, 3.0), Vec3.X, Vec3.Y), 5.0)

    @Test
    fun aSpheresParametersRoundTripAwayFromItsPoles() {
        for (uv in listOf(Vec2(0.3, 0.2), Vec2(3.0, -1.1), Vec2(6.1, 1.2))) {
            val p = sphere.point(uv)
            assertNear(0.0, sphere.signedDistance(p), what = "on the sphere")
            val back = sphere.parameters(p)
            assertNear(uv.x, back.x, what = "u")
            assertNear(uv.y, back.y, what = "v")
            val (du, dv) = sphere.derivatives(uv)
            assertNear(0.0, du dot sphere.normal(uv), what = "du square to the normal")
            assertNear(25.0 * kotlin.math.cos(uv.y), (du cross dv).length, what = "area element r² cos v")
            assertTrue(((du cross dv) dot sphere.normal(uv)) > 0.0, "the parameters run counterclockwise about the outward normal")
        }
    }

    @Test
    fun aPlaneCutsASphereInACircleAndTouchesItAtNoCurve() {
        val cut = intersect(Plane(Frame.fromZ(Vec3(1.0, 2.0, 6.0), Vec3.Z)), sphere, tolerance)
        val circle = assertIs<Circle>(assertIs<SurfaceIntersection.Curves>(cut).curves.single())
        assertNear(4.0, circle.radius, what = "√(25 - 9)")
        val touching = intersect(Plane(Frame.fromZ(Vec3(1.0, 2.0, 8.0), Vec3.Z)), sphere, tolerance)
        assertEquals(emptyList(), assertIs<SurfaceIntersection.Curves>(touching).curves)
    }

    @Test
    fun twoSpheresMeetInACircle() {
        val other = Sphere(Frame(Vec3(1.0, 2.0, 9.0), Vec3.X, Vec3.Y), 5.0)
        val circle = assertIs<Circle>(assertIs<SurfaceIntersection.Curves>(intersect(sphere, other, tolerance)).curves.single())
        assertNear(4.0, circle.radius)
        assertNear(Vec3(1.0, 2.0, 6.0), circle.frame.origin)
    }

    @Test
    fun aCylinderThroughASpheresCentreMeetsItInTwoCirclesOrTouchesAlongOne() {
        val narrow = Cylinder(Frame(Vec3(1.0, 2.0, -40.0), Vec3.X, Vec3.Y), 3.0)
        val circles = assertIs<SurfaceIntersection.Curves>(intersect(narrow, sphere, tolerance)).curves.map { assertIs<Circle>(it) }
        assertEquals(listOf(-1.0, 7.0), circles.map { it.frame.origin.z }.sorted())
        val touching = Cylinder(Frame(Vec3(1.0, 2.0, -40.0), Vec3.X, Vec3.Y), 5.0)
        assertEquals(1, assertIs<SurfaceIntersection.Curves>(intersect(touching, sphere, tolerance)).curves.size)
    }

    @Test
    fun almostParallelCylindersStayNestedAcrossTheRequestedBox() {
        val slope = 9.05390990694155e-9
        val region = Aabb(Vec3(-2.0, -2.0, -2.0), Vec3(2.0, 2.0, 2.0))
        val small = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X), 0.3)
        val counts = listOf(10, 1000).map { count ->
            val origin = Vec3.X * (-count.toDouble())
            val tilt = Frame.fromZ(origin, Vec3(1.0, 0.0, slope))
            val tube = cylinder(0.6, 2.0 * count, tilt, "tilt")
            val wall = tube.faces.single { it.surface is Cylinder }
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Y * (3.0 * it), "box$it").faces }
            val body = Body(tube.faces + boxes)
            val large = body.faceNamed(wall.name)!!.surface as Cylinder
            val before = TracingWork.meetings
            val result = intersect(small, large, tolerance, region)
            assertTrue(assertIs<SurfaceIntersection.Curves>(result).curves.isEmpty())
            TracingWork.meetings - before
        }
        assertEquals(listOf(1L, 1L), counts)
        val far = Cylinder(Frame.fromZ(Vec3.Y, Vec3(1.0, 0.0, slope)), 0.6)
        assertTrue(assertIs<SurfaceIntersection.Curves>(intersect(small, far, tolerance)).curves.isEmpty())
    }

    @Test
    fun aLocalSeparationDoesNotHideTheTwoCrossingsOutsideIt() {
        val a = Cylinder(Frame.WORLD, 1.0)
        val b = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X), 3.0)
        val region = Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, 1.0, 1.0))
        assertTrue(assertIs<SurfaceIntersection.Curves>(intersect(a, b, tolerance, region)).curves.isEmpty())
        val all = assertIs<SurfaceIntersection.Curves>(intersect(a, b, tolerance))
        assertEquals(2, all.curves.size)
        for (curve in all.curves) {
            val p = curve.point(0.0)
            assertNear(0.0, a.signedDistance(p))
            assertNear(0.0, b.signedDistance(p))
        }
    }

    @Test
    fun anUndefinedDiscriminantCannotBeIsolated() {
        val failed = assertIs<Outcome.Failed>(outcomeOf { Harmonic(Double.NaN, 1.0).zeros() })
        assertEquals(FailureKind.INVALID_RESULT, failed.failure.kind)
    }

    @Test
    fun crossedCylindersOfOneRadiusMeetInTwoEllipses() {
        val a = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2.0)
        val b = Cylinder(Frame.fromZ(Vec3(0.0, 0.0, 1.0), Vec3(1.0, 1.0, 0.0)), 2.0)
        val ellipses = assertIs<SurfaceIntersection.Curves>(intersect(a, b, tolerance)).curves.map { assertIs<Ellipse>(it) }
        assertEquals(2, ellipses.size)
        for (ellipse in ellipses) {
            for (t in listOf(0.0, 0.7, 2.0, 4.4)) {
                val p = ellipse.point(t)
                assertNear(0.0, a.signedDistance(p), what = "on the first cylinder")
                assertNear(0.0, b.signedDistance(p), what = "on the second cylinder")
            }
        }
        val skew = Cylinder(Frame.fromZ(Vec3(0.0, 3.0, 1.0), Vec3.X), 2.0)
        val loop = assertIs<IntersectionCurve>(assertIs<SurfaceIntersection.Curves>(intersect(a, skew, tolerance)).curves.single())
        assertTrue(
            (0 until 24).all {
                abs(skew.signedDistance(loop.point(loop.period!! * it / 24))) < 1e-12
            },
            "one loop, where sin θ ≥ 1/2",
        )
    }

    /** The Steinmetz bicylinder: two cylinders of radius r whose axes cross at right angles share 16 r³ / 3. */
    @Test
    fun crossedCylindersOfOneRadiusIntersectInASteinmetzSolid() {
        val r = 5.0
        val along = cylinder(r, 30.0, Frame(Vec3(0.0, 0.0, -15.0), Vec3.X, Vec3.Y), "a")
        val across = cylinder(r, 30.0, Frame.fromZ(Vec3(-15.0, 0.0, 0.0), Vec3.X), "b")
        val shared = dittocad.kernel.boolean.Booleans.intersect(along, across).orThrow()
        assertNear(16 * r * r * r / 3, checkedProperties(shared).volume, what = "16 r³ / 3")
    }

    @Test
    fun aTorusAndAConeRoundTripTheirParametersAndCutSquarePlanesInCircles() {
        val torus = Torus(Frame(Vec3(1.0, 2.0, 3.0), Vec3.X, Vec3.Y), 6.0, 2.0, 0.5)
        val cone = Cone(Frame(Vec3(1.0, 2.0, 3.0), Vec3.X, Vec3.Y), 4.0, -0.5)
        for (surface in listOf(torus, cone)) {
            for (uv in listOf(Vec2(0.3, 1.0), Vec2(4.0, 2.5))) {
                val p = surface.point(uv)
                assertNear(0.0, surface.signedDistance(p), what = "on the surface")
                assertNear(uv.x, surface.parameters(p).x, what = "u")
                assertNear(uv.y, surface.parameters(p).y, what = "v")
                val (du, dv) = surface.derivatives(uv)
                assertTrue(((du cross dv) dot surface.normal(uv)) > 0.0, "the parameters run counterclockwise about the outward normal")
            }
        }
        val level = Plane(Frame.fromZ(Vec3(1.0, 2.0, 4.0), Vec3.Z))
        val rings = assertIs<SurfaceIntersection.Curves>(intersect(level, torus, tolerance)).curves.map { assertIs<Circle>(it).radius }
        val expected = listOf(6.0 - sqrt(3.0), 6.0 + sqrt(3.0))
        assertEquals(expected.map { kotlin.math.round(it * 1e9) }, rings.map { kotlin.math.round(it * 1e9) })
        val cut = assertIs<Circle>(assertIs<SurfaceIntersection.Curves>(intersect(level, cone, tolerance)).curves.single())
        assertNear(3.5, cut.radius)
    }

    @Test
    fun aLineMeetsASphereInClosedForm() {
        val through = curveSurfaceContact(Line(Vec3(-10.0, 2.0, 3.0), Vec3.X), 0.0, 30.0, sphere, tolerance)
        assertEquals(listOf(6.0, 16.0), through.parameters.map { kotlin.math.round(it * 1e9) / 1e9 })
        val grazing = curveSurfaceContact(Line(Vec3(-10.0, 7.0, 3.0), Vec3.X), 0.0, 30.0, sphere, tolerance)
        assertEquals(1, grazing.parameters.size)
        val circle = Circle(Frame(Vec3(1.0, 2.0, 3.0 + 3.0), Vec3.X, Vec3.Y), sqrt(7.0))
        assertEquals(0, curveSurfaceContact(circle, 0.0, 6.283185307179586, sphere, tolerance).parameters.size)
    }

    /**
     * A circle of radius 4 that touches a slanted plane: the one point of touching is the circle's point nearest the
     * plane, placed far closer than the tolerance. Taken from an arc cosine it once lay 1.2e-7 mm along the circle.
     */
    @Test
    fun aCircleTouchingAPlaneMeetsItAtItsNearestPoint() {
        val normal = Vec3(3.0, -2.0, 0.0).normalized()
        val plane = Plane(Frame.fromZ(Vec3(40.0, 0.0, 0.0), normal))
        val centre = Vec3(40.0, 0.0, 4.0) + Vec3(2.0, 3.0, 0.0).normalized() * 2.5 - normal * 4.0
        val touch = centre + normal * 4.0
        assertNear(0.0, plane.signedDistance(touch), what = "the circle touches the plane")
        val circle = Circle(Frame(centre, Vec3.X, Vec3.Y), 4.0)
        val met = curveSurfaceContact(circle, 0.0, 6.283185307179586, plane, tolerance).parameters
        assertEquals(1, met.size, "one point of touching")
        assertTrue(circle.point(met.single()).distanceTo(touch) < 1e-12, "at the nearest point: ${circle.point(met.single())}")
    }
}
