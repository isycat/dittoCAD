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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SurfacesAndGeometryWorkTest {
    private val tilted = Frame.fromZ(Vec3(1.5, -2.25, 3.0), Vec3(1.0, 2.0, 3.0), Vec3(2.0, -1.0, 0.5))

    @Test
    fun flatSurfaceCheckBendingAndBendAlongStayExact() {
        val flatNet = List(6) { i ->
            List(6) { j -> tilted.toWorld(Vec3(i.toDouble(), j.toDouble(), 0.0)) }
        }
        val flatKnots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 3.0, 3.0, 3.0)
        val flat = BSplineSurface(3, 3, flatKnots, flatKnots, flatNet)
        assertTrue(flat.isFlat(Tolerance.DEFAULT))
        val curvedNet = List(6) { i ->
            List(6) { j -> tilted.toWorld(Vec3(i.toDouble(), j.toDouble(), 0.25 * sin(i.toDouble()))) }
        }
        val curved = BSplineSurface(3, 3, flatKnots, flatKnots, curvedNet)
        assertFalse(curved.isFlat(Tolerance.DEFAULT))

        val cyl = Cylinder(tilted, 4.0)
        val bend = cyl.bending(cyl.point(Vec2(0.7, 1.2)))
        assertEquals(0.25, abs(bend.sharpest), 1e-9)
        assertEquals(0.0, abs(bend.gentlest), 1e-9)
        assertTrue(abs(bend.along dot tilted.z) >= 1.0 - 1e-9)

        val cone = Cone(tilted, 3.0, 0.5)
        val cp = cone.point(Vec2(0.8, 2.0))
        val coneBend = cone.bendAlong(listOf(tilted.x, tilted.y), cp, 0.2)
        assertTrue(coneBend.turning(0.05) > 0.0 && coneBend.turning(0.05).isFinite())

        val torus = Torus(tilted, 8.0, 2.0)
        val tp = torus.point(Vec2(0.8, 0.4))
        val torusBend = torus.bendAlong(listOf(tilted.x, tilted.z), tp, 0.2)
        assertTrue(torusBend.high(0.05) > 0.0 && torusBend.high(0.05).isFinite())
    }

    @Test
    fun mayMeetMatchesOverlapForSplineAndOffset() {
        val knots = List(4) { 0.0 } + List(8) { it + 1.0 } + List(4) { 9.0 }
        val net = List(12) { i -> List(12) { j -> Vec3(i.toDouble(), j.toDouble(), 0.5 * sin(i * 0.7) * cos(j * 0.6)) } }
        val spline = BSplineSurface(3, 3, knots, knots, net)
        val offset = OffsetSurface(spline, 0.75)
        val near = Aabb(Vec3(4.0, 4.0, -0.5), Vec3(5.0, 5.0, 0.5))
        val far = Aabb(Vec3(40.0, 40.0, 40.0), Vec3(41.0, 41.0, 41.0))
        assertTrue(spline.mayMeet(near, 0.01))
        assertFalse(spline.mayMeet(far, 0.01))
        assertTrue(offset.mayMeet(near, 0.01))
        assertFalse(offset.mayMeet(far, 0.01))
    }

    @Test
    fun breaksCrossedScalesLinearlyWithInteriorKnotCount() {
        fun wavySplineWithInteriorBreaks(interiorBreaks: Int): BSplineSurface {
            val knotsU = mutableListOf(0.0, 0.0, 0.0, 0.0)
            for (k in 1..interiorBreaks) {
                knotsU.add(k.toDouble())
                knotsU.add(k.toDouble())
            }
            val end = (interiorBreaks + 1).toDouble()
            repeat(4) { knotsU.add(end) }
            val countU = knotsU.size - 4
            val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
            val net = List(countU) { i ->
                val x = end * i / (countU - 1)
                listOf(Vec3(x, 0.0, 0.0), Vec3(x, 10.0, 0.0))
            }
            return BSplineSurface(3, 1, knotsU, knotsV, net)
        }

        val small = wavySplineWithInteriorBreaks(10)
        val large = wavySplineWithInteriorBreaks(1_000)
        val smallLine = Line(Vec3(0.0, 5.0, 0.0), Vec3.X)
        val largeLine = Line(Vec3(0.0, 5.0, 0.0), Vec3.X)

        JoinsWork.knotReads = 0L
        val smallCrossings = small.breaksCrossed(smallLine, 0.5, 3.5, 24) { Vec2(it.x, it.y / 10.0) }
        val smallReads = JoinsWork.knotReads

        JoinsWork.knotReads = 0L
        val largeCrossings = large.breaksCrossed(largeLine, 0.5, 3.5, 24) { Vec2(it.x, it.y / 10.0) }
        val largeReads = JoinsWork.knotReads

        assertEquals(listOf(1.0, 2.0, 3.0).size, smallCrossings.size)
        assertEquals(smallCrossings.size, largeCrossings.size)
        for (i in smallCrossings.indices) {
            assertEquals(i + 1.0, smallCrossings[i], 1e-9)
            assertEquals(smallCrossings[i], largeCrossings[i], 1e-9)
        }
        // Linear O(K) scan: 100x more interior breaks means ~100x knot reads, not ~10,000x O(K^2).
        assertTrue(largeReads < smallReads * 150, "expected linear knotReads ($smallReads -> $largeReads)")
    }

    @Test
    fun chordSideAndSectionAcrossPreserveExactGeometry() {
        val contact = Circle(Frame.WORLD, 10.0)
        val other = Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 10.0)
        val pole = Circle(Frame(Vec3(0.0, 0.0, 1.0), Vec3.X, Vec3.Y), 8.0)
        val side = ChordSide(contact, other, pole, poleInside = true, lift = 3.0, over = 0.0..PI)
        val t = 0.85
        val pt = side.point(t)
        val deriv = side.derivative(t)
        val derivNum = (side.point(t + EPS) - side.point(t - EPS)) / (2.0 * EPS)
        assertTrue(deriv.distanceTo(derivNum) <= 1e-5, "ChordSide derivative parity")
        val tBack = side.parameter(pt)
        assertEquals(t, tBack, 1e-9, "ChordSide parameter round-trip")

        val ruled = Ruled(Line(Vec3(0.0, 0.0, 0.0), Vec3.X), Line(Vec3(0.0, 4.0, 2.0), Vec3.X))
        val cutter = Plane(Frame.fromZ(Vec3(5.0, 0.0, 0.0), Vec3(1.0, 0.25, 0.0)))
        val section = SectionAcross(ruled, cutter, near = 5.0, from = 0.0, to = 1.0)
        val mid = section.point(0.5)
        assertEquals(0.0, cutter.signedDistance(mid), 1e-9, "SectionAcross point lies on cutter")
        val secDeriv = section.derivative(0.5)
        val secDerivNum = (section.point(0.5 + EPS) - section.point(0.5 - EPS)) / (2.0 * EPS)
        assertTrue(secDeriv.distanceTo(secDerivNum) <= 1e-5, "SectionAcross derivative parity")
        assertTrue(section.coincidesWith(section, Tolerance.DEFAULT))
    }

    private companion object {
        const val EPS = 1e-6
    }
}
