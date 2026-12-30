package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GeomFinalWorkTest {
    @Test
    fun conicalSpiralMatchesFiniteDifferencesAndParameterRoundTrip() {
        val frame = Frame.fromZ(Vec3(1.0, -2.0, 0.5), Vec3(0.2, 0.3, 1.0))
        val spiral = ConicalSpiral(frame, rho = 6.0, rhoRate = 0.8, height = 1.0, heightRate = 1.2, span = 0.0..PI)
        val t = 1.35
        val p = spiral.point(t)
        val d1 = spiral.derivative(t)
        val d1Num = (spiral.point(t + EPS) - spiral.point(t - EPS)) / (2.0 * EPS)
        assertTrue(d1.distanceTo(d1Num) <= 1e-5, "derivative parity")
        val d2 = spiral.secondDerivative(t)
        val d2Num = (spiral.derivative(t + EPS) - spiral.derivative(t - EPS)) / (2.0 * EPS)
        assertTrue(d2.distanceTo(d2Num) <= 1e-5, "secondDerivative parity")
        assertEquals(t, spiral.parameter(p), 1e-9, "parameter round-trip")
        assertTrue(spiral.turnOver(0.2, 1.0) > 0.0)
        assertTrue(spiral.extremes(frame.x).isNotEmpty())
        assertTrue(spiral.coincidesWith(spiral, Tolerance.DEFAULT))
        val mirror = Transform(Vec3(-1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0), Vec3.ZERO)
        val reflected = spiral.transformed(mirror)
        assertTrue(reflected.point(t).distanceTo(mirror.point(p)) <= 1e-11)
    }

    @Test
    fun sideOneLineCarriedAndClosingNormalPreserveGeometry() {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 3.0, 3.0, 3.0)
        val net = List(6) { i -> List(6) { j -> Vec3(i.toDouble(), j.toDouble(), 0.1 * sin(i.toDouble())) } }
        val surface = BSplineSurface(3, 3, knots, knots, net)

        val fewOnLine = List(10) { Vec2(1.5, 3.0 * it / 9.0) }
        val manyOnLine = List(1_000) { Vec2(1.5, 3.0 * it / 999.0) }
        assertTrue(surface.oneLine(fewOnLine, 1e-6))
        assertTrue(surface.oneLine(manyOnLine, 1e-6))
        assertFalse(surface.oneLine(listOf(Vec2(0.0, 0.0), Vec2(2.0, 2.0)), 1e-6))

        val carried = assertNotNull(
            surface.carriedAt(Side.START_U, listOf(0.0 to Vec3(0.0, 0.0, 0.5), 3.0 to Vec3(0.0, 0.0, 0.5)), strip = 2.0),
        )
        assertTrue(carried.point(Vec2(0.0, 1.5)).distanceTo(surface.point(Vec2(0.0, 1.5)) + Vec3(0.0, 0.0, 0.5)) <= 1e-6)
        assertTrue(carried.point(Vec2(3.0, 1.5)).distanceTo(surface.point(Vec2(3.0, 1.5))) <= 1e-6)

        // Pinched north-pole patch exercises closingNormal.
        val domeNet = List(4) { i ->
            val a = PI / 2 * i / 3.0
            listOf(
                Vec3(cos(a), sin(a), 0.0),
                Vec3(0.7 * cos(a), 0.7 * sin(a), 0.5),
                Vec3(0.3 * cos(a), 0.3 * sin(a), 0.9),
                Vec3(0.0, 0.0, 1.0),
            )
        }
        val k4 = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val dome = BSplineSurface(3, 3, k4, k4, domeNet)
        val normal = dome.closingNormal(Vec2(0.5, 1.0), dome.crossFloor()) { dome.curved(it) }
        assertEquals(1.0, normal.length, 1e-12)
    }

    @Test
    fun similarityScrewsOnSheetsAndUnitSineStayExact() {
        val sim = Similarity(2.5, Vec3(1.0, 2.0, 3.0))
        val p = Vec3(3.0, 0.0, 5.0)
        assertEquals(Vec3(6.0, -3.0, 8.0), sim.point(p))

        val planeA = Plane(Frame.WORLD)
        val planeB = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 1.0, 1.0)))
        val meeting = Meeting(planeA, planeB)
        assertEquals(sqrt(0.5), meeting.unitSine(Vec3.ZERO), 1e-12)
        val sheetPt = OnSheets(Vec3.ZERO)
        val tangent = meeting.tangentAt(sheetPt, Vec3.X)
        assertEquals(1.0, abs(tangent.x), 1e-12)

        // Straight-extruded uniform B-spline surface exercises BSplineScrews.screwedOnPast.
        val countU = 10
        val knotsU = List(4) { 0.0 } + List(countU - 4) { it + 1.0 } + List(4) { (countU - 3).toDouble() }
        val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
        val net = List(countU) { i ->
            val x = i.toDouble()
            listOf(Vec3(x, 0.0, 0.0), Vec3(x, 4.0, 1.0))
        }
        val strip = BSplineSurface(3, 1, knotsU, knotsV, net)
        val extended = assertNotNull(strip.screwedOnPast(3.0, Tolerance.DEFAULT))
        assertTrue(extended.spanU.start < strip.spanU.start && extended.spanU.endInclusive > strip.spanU.endInclusive)
        assertTrue(extended.point(Vec2(3.5, 0.5)).distanceTo(strip.point(Vec2(3.5, 0.5))) <= 1e-6)
    }

    private companion object {
        const val EPS = 1e-6
    }
}
