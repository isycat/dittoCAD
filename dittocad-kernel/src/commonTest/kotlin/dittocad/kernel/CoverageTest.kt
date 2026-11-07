package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Triangulation
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Cases that pin down behaviour the Boolean and corpus tests only reach in passing. */
class CoverageTest {
    @Test
    fun aTiltedPlaneCutsACylinderInAnExactEllipse() {
        val tilt = PI / 6
        val cutter = box(
            60.0,
            60.0,
            60.0,
            Vec3(-30.0, -30.0, 20.0),
            "cutter",
        ).transformed(Transform.rotation(Vec3.X, tilt, Vec3(0.0, 0.0, 20.0)))
        val result = Booleans.subtract(cylinder(10.0, 40.0), cutter).orThrow()
        val cap = result.faces.single { face -> face.surface is Plane && face.edges.any { it.curve is Ellipse } }
        assertTrue(cap.name.value.startsWith("cutter.bottom"), "the cap is the cutter's face: ${cap.name}")
        val r = 10.0
        assertSolid(result, PI * r * r * 20.0, PI * r * r + 2 * PI * r * 20.0 + PI * r * r / cos(tilt), faces = 3)
    }

    @Test
    fun aCircleTouchingACylinderMeetsItAtTheExactTangentPoint() {
        val circle = Circle(Frame(Vec3(0.0, 0.0, 5.0), Vec3.X, Vec3.Y), 5.0)
        val outside = Cylinder(Frame(Vec3(12.0, 0.0, 0.0), Vec3.X, Vec3.Y), 7.0)
        val inside = Cylinder(Frame(Vec3(2.0, 0.0, 0.0), Vec3.X, Vec3.Y), 7.0)
        for ((cylinder, touch) in listOf(outside to Vec3(5.0, 0.0, 5.0), inside to Vec3(-5.0, 0.0, 5.0))) {
            val contact = curveSurfaceContact(circle, 0.0, TWO_PI, cylinder, Tolerance.DEFAULT)
            assertEquals(1, contact.parameters.size, "a tangency is one point")
            assertTrue(circle.point(contact.parameters.single()).distanceTo(touch) < 1e-12)
        }
    }

    @Test
    fun theStructuralCheckFindsAnOpenShellAndAFlippedFace() {
        val whole = box(10.0, 10.0, 10.0)
        val open = Body(whole.faces.drop(1))
        assertTrue(BodyCheck.findings(open).any { "1 uses" in it.message }, "${BodyCheck.findings(open)}")
        val first = whole.faces.first()
        val flipped = Face(first.surface, !first.forward, first.loops.map(Loop::reversed), first.name)
        val inverted = Body(listOf(flipped) + whole.faces.drop(1))
        assertTrue(
            BodyCheck.findings(inverted).any {
                "twice in one direction" in it.message
            },
            "${BodyCheck.findings(inverted)}",
        )
    }

    @Test
    fun solidsTouchingAlongAnEdgeOrAtAPointStaySeparateShells() {
        val a = box(10.0, 10.0, 10.0)
        assertSolid(
            Booleans.union(a, box(10.0, 10.0, 10.0, Vec3(10.0, 10.0, 0.0), "edge")).orThrow(),
            2000.0,
            1200.0,
            shells = 2,
        )
        assertSolid(
            Booleans.union(a, box(10.0, 10.0, 10.0, Vec3(10.0, 10.0, 10.0), "corner")).orThrow(),
            2000.0,
            1200.0,
            shells = 2,
        )
        assertSolid(
            Booleans.union(a, box(10.0, 10.0, 10.0, Vec3(10.0, 0.0, 0.0), "face")).orThrow(),
            2000.0,
            1000.0,
            faces = 6,
        )
    }

    @Test
    fun tangentCylindersUniteExactly() {
        val inner = cylinder(2.5, 5.0, Frame(Vec3(0.0, 15.0, 10.0), Vec3.X, Vec3.Y), "inner")
        val outer = cylinder(7.5, 10.0, Frame(Vec3(0.0, 20.0, 10.0), Vec3.X, Vec3.Y), "outer")
        assertSolid(
            Booleans.union(inner, outer).orThrow(),
            PI * 7.5 * 7.5 * 10.0,
            2 * PI * 7.5 * 7.5 + 2 * PI * 7.5 * 10.0,
            faces = 3,
        )
        val left = cylinder(7.5, 15.0, Frame(Vec3(0.0, 5.0, 5.0), Vec3.X, Vec3.Y), "left")
        val right = cylinder(7.5, 5.0, Frame(Vec3(0.0, 20.0, 5.0), Vec3.X, Vec3.Y), "right")
        val area = 2 * (2 * PI * 7.5 * 7.5) + 2 * PI * 7.5 * 20.0
        assertSolid(Booleans.union(left, right).orThrow(), PI * 7.5 * 7.5 * 20.0, area, shells = 2)
    }

    @Test
    fun theTriangulationIsDelaunayWithoutConstraints() {
        val random = Random(5)
        val triangulation = Triangulation(List(200) { Vec2(random.nextDouble(), random.nextDouble()) })
        val points = triangulation.points
        for (triangle in triangulation.faces) {
            val (a, b, c) = triangle.map(points::get)
            val inside = points.indices.drop(3).filter { it !in triangle.toList() }.count {
                Predicates.inCircle(a, b, c, points[it]) >
                    0
            }
            assertEquals(0, inside, "a point lies inside the circumcircle of $a $b $c")
        }
    }
}
