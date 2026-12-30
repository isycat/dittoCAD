package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GeomRestWorkTest {
    @Test
    fun turnsAlongUScalesLinearlyWithInteriorKnots() {
        fun splineWithInteriorKnots(interiorCount: Int): BSplineSurface {
            val knotsU = mutableListOf(0.0, 0.0, 0.0, 0.0)
            for (k in 1..interiorCount) knotsU.add(k.toDouble())
            val end = (interiorCount + 1).toDouble()
            repeat(4) { knotsU.add(end) }
            val countU = knotsU.size - 4
            val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
            val net = List(countU) { i ->
                val x = end * i / (countU - 1)
                listOf(Vec3(x, 0.0, 0.0), Vec3(x, 5.0, 0.0))
            }
            return BSplineSurface(3, 1, knotsU, knotsV, net)
        }

        val small = splineWithInteriorKnots(10)
        val large = splineWithInteriorKnots(1_000)

        JoiningWork.turnKnotReads = 0L
        assertTrue(small.turnsAlongU().isEmpty())
        val smallReads = JoiningWork.turnKnotReads

        JoiningWork.turnKnotReads = 0L
        assertTrue(large.turnsAlongU().isEmpty())
        val largeReads = JoiningWork.turnKnotReads

        assertTrue(largeReads < smallReads * 150, "expected linear turnKnotReads ($smallReads -> $largeReads)")
    }

    @Test
    fun displacingRefinedHalvedAndRaisedPreserveExactCurveAndSurface() {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 3.0, 3.0, 3.0)
        val pts = List(6) { i -> Vec3(i.toDouble(), sin(i * 0.6), cos(i * 0.4)) }
        val curve = BSplineCurve(3, knots, pts)
        assertTrue(curve.clamped)
        val halved = curve.halved()
        val raised = curve.raised()
        for (i in 0..10) {
            val t = 3.0 * i / 10
            val p = curve.point(t)
            assertTrue(halved.point(t).distanceTo(p) <= 1e-11, "halved parity at $t")
            assertTrue(raised.point(t).distanceTo(p) <= 1e-10, "raised parity at $t")
        }

        val net = List(6) { i -> List(6) { j -> Vec3(i.toDouble(), j.toDouble(), 0.4 * sin(i * 0.7) * cos(j * 0.5)) } }
        val surface = BSplineSurface(3, 3, knots, knots, net)
        val refined = surface.refined(listOf(0.5, 1.5, 2.5), listOf(0.5, 2.5))
        for (i in 1..4) {
            for (j in 1..4) {
                val uv = Vec2(0.6 * i, 0.6 * j)
                assertTrue(refined.point(uv).distanceTo(surface.point(uv)) <= 1e-11, "refined parity at $uv")
            }
        }
    }

    @Test
    fun overBothAndSolvedAgreeWithExactIntersection() {
        val sys = doubleArrayOf(
            2.0, 1.0, -1.0, 0.0,
            -3.0, -1.0, 2.0, 1.0,
            -2.0, 1.0, 2.0, -1.0,
            1.0, -2.0, 1.0, 3.0,
        )
        val rhs = doubleArrayOf(8.0, -8.0, -6.0, 4.0)
        assertTrue(solved(sys, rhs))
        val expected = doubleArrayOf(2.0, 3.0, -1.0, 3.0)
        for (i in expected.indices) assertEquals(expected[i], rhs[i], 1e-12)

        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val netA = List(4) { i -> List(4) { j -> Vec3(i.toDouble(), j.toDouble(), 0.1 * i * i) } }
        val netB = List(4) { i -> List(4) { j -> Vec3(i.toDouble(), 1.5 + 0.05 * i, j.toDouble() - 1.0) } }
        val surfA = BSplineSurface(3, 3, knots, knots, netA)
        val surfB = BSplineSurface(3, 3, knots, knots, netB)
        val seed = OnSheets(surfA.point(Vec2(0.4, 0.5)), Vec2(0.4, 0.5), Vec2(0.4, 0.4))
        val hit = assertNotNull(Meeting(surfA, surfB).overBoth(Vec3(1.5, 1.5, 0.0), Vec3.X, seed, 20, 1e-12))
        assertEquals(1.5, hit.point.x, 1e-9)
        assertTrue(abs(surfA.signedDistance(hit.point)) <= 1e-9)
        assertTrue(abs(surfB.signedDistance(hit.point)) <= 1e-9)
    }

    @Test
    fun lineOnSplineAndRuledAndTubePairStayExact() {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 2.0, 2.0, 2.0)
        val net = List(5) { i -> List(5) { j -> Vec3(i.toDouble(), j.toDouble(), 0.3 * sin(i * 0.8) * cos(j * 0.7)) } }
        val spline = BSplineSurface(3, 3, knots, knots, net)
        val offset = OffsetSurface(spline, 0.4)
        val ray = Line(Vec3(2.1, 1.8, -2.0), Vec3.Z)
        val rootsSpline = assertNotNull(lineSplineRoots(ray, 0.0, 4.0, spline, Tolerance.DEFAULT))
        val rootsOffset = assertNotNull(lineOffsetRoots(ray, 0.0, 4.0, offset, Tolerance.DEFAULT))
        assertEquals(1, rootsSpline.size)
        assertEquals(1, rootsOffset.size)
        assertTrue(abs(spline.signedDistance(ray.point(rootsSpline[0]))) <= 1e-9)
        assertTrue(abs(offset.signedDistance(ray.point(rootsOffset[0]))) <= 1e-9)

        val c1 = Circle(Frame.WORLD, 10.0)
        val c2 = Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 12.0)
        val ruled = Ruled(c1, c2)
        val uv = Vec2(0.9, 0.4)
        val p = ruled.point(uv) + ruled.normal(uv) * 0.25
        val foundUv = ruled.parameters(p)
        assertEquals(uv.x, foundUv.x, 1e-8)
        assertEquals(uv.y, foundUv.y, 1e-8)
        assertEquals(0.25, ruled.signedDistance(p), 1e-8)
        assertTrue(ruled.clearance(Vec3(40.0, 0.0, 0.0)) > 20.0)

        val cylA = Cylinder(Frame.WORLD, 4.0)
        val cylB = Cylinder(Frame.fromZ(Vec3(2.0, 0.0, 0.0), Vec3(0.0, 0.2, 1.0)), 4.0)
        val meeting = Meeting(cylA, cylB)
        val pt = Vec3(1.0, 3.872983346207417, 0.0)
        assertTrue(meeting.levelSine(pt) > 0.0)
        assertTrue(meeting.mayStepOnLevel(OnSheets(pt), 0.01, 0.25, 0.25))
    }

    @Test
    fun tubeSeamPreservesExactCurveAndExtremes() {
        val line = Line(Vec3(0.0, 0.0, 0.0), Vec3.X)
        val circle = Circle(Frame(Vec3(0.0, 10.0, 0.0), Vec3.X, Vec3.Y), 10.0)
        val seam = TubeSeam(
            line,
            circle,
            Frame.WORLD,
            radius = 2.0,
            firstSide = 1.0,
            secondSide = -1.0,
            start = Vec3(0.0, 0.0, 2.0),
            end = Vec3(sqrt(80.0), 2.0, 0.0),
        )
        val mid = seam.point(0.5)
        val tBack = seam.parameter(mid)
        assertEquals(0.5, tBack, 1e-8)
        val deriv = seam.derivative(0.5)
        val num = (seam.point(0.5 + 1e-6) - seam.point(0.5 - 1e-6)) / 2e-6
        assertTrue(deriv.distanceTo(num) <= 1e-4)
        assertTrue(seam.extremes(Vec3.X).isEmpty())
        assertTrue(seam.extremes(Vec3.Z).all { t -> abs(seam.derivative(t) dot Vec3.Z) <= 1e-8 })
    }
}
