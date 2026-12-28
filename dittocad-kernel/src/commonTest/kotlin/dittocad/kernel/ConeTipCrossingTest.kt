package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConeTipCrossingTest {
    private val cone = Cone(Frame.WORLD.copy(origin = Vec3.Z), 1.0, 1.0)
    private val tol = Tolerance.DEFAULT
    private val across = Frame.fromZ(Vec3(0.0, 2.0, 0.0), Vec3.X)

    @Test
    fun aCylinderCutsALoopFromTheTipAndBack() {
        val cylinder = Cylinder(across, 2.0)
        val point = Vec3(0.0, 2.0, 2.0)
        for (size in listOf(10.0, 1000.0)) {
            val loop = branches(cone, cylinder, point, size).single()
            assertTrue(loop.point(loop.from).length <= tol.linear)
            assertTrue(loop.point(loop.to).length <= tol.linear)
            assertTrue((loop.derivative(loop.from) cross loop.derivative(loop.to)).length > tol.angular)
        }
    }

    @Test
    fun twoCountersinksCrossOnEitherSideOfTheAngularSeam() {
        val second = Cone(Frame.WORLD.copy(origin = Vec3(2.0, 0.0, 0.0)), 2.0, 0.5)
        val point = Vec3(8.0, 0.0, 8.0)
        assertEquals(1, branches(cone, second, point).size)
        assertEquals(1, branches(second, cone, point).size)
        val down = Cone(Frame.WORLD.copy(origin = -Vec3.Z), 1.0, -1.0)
        assertEquals(1, branches(down, second, Vec3(8.0 / 3, 0.0, -8.0 / 3)).size)
    }

    @Test
    fun anUnboundedCrossingKeepsOnlyThePositiveRadii() {
        val other = Cone(across, 2.0, 1.5)
        val paths = branches(cone, other, Vec3(0.0, 2.0, 2.0))
        val wrong = Vec3(-4.8, 0.0, 4.8)
        assertTrue(paths.none { it.point(it.parameter(wrong)).distanceTo(wrong) <= tol.linear })
    }

    @Test
    fun aLoopThroughTheApexBoundsTheSameSolidEitherWay() {
        val path = listOf(Vec2(3.0, 3.0), Vec2(0.0, 3.0), Vec2(0.0, 0.0))
        val tip = Solids.revolve(
            Profile(ProfileLoop.Path(path.last(), path.map(Segment::LineTo))),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "cone",
        ).orThrow()
        val rod = Solids.cylinder(2.0, 8.0, "rod", Frame.fromZ(Vec3(-4.0, 2.0, 0.0), Vec3.X)).orThrow()
        // In the yz section integrate width 2ρ√cos(2θ) to ρ = 4 sin θ, from θ = 0 to π/4.
        val expected = 8.0 / 3 * (5 - 7 * asinh(1.0) / sqrt(2.0))
        for ((a, b) in listOf(tip to rod, rod to tip)) {
            val part = Booleans.intersect(a, b).orThrow()
            assertEquals(2, part.faces.size)
            assertEquals(emptyList(), BodyCheck.findings(part))
            assertEquals(expected, MassProperties.of(part).volume, tol.linear)
        }
    }

    private fun branches(a: Surface, b: Surface, point: Vec3, size: Double = 10.0): List<BSplineCurve> {
        val corner = Vec3(size, size, size)
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(a, b, tol, Aabb(-corner, corner)))
        assertEquals(0L, TracingWork.cells - before)
        assertTrue(met.touching.isEmpty())
        val curves = met.curves.map { assertIs<BSplineCurve>(it) }
        assertTrue(curves.any { it.point(it.parameter(point)).distanceTo(point) <= tol.linear })
        for (curve in curves) {
            assertEquals(4, curve.degree)
            for (step in 0..64) {
                val p = curve.point(curve.from + (curve.to - curve.from) * step / 64)
                for (s in listOf(a, b)) assertTrue(abs(s.signedDistance(p)) <= tol.linear, "$p misses $s")
            }
        }
        return curves
    }
}
