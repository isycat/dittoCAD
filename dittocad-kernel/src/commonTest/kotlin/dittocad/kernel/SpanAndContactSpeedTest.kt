package dittocad.kernel

import dittocad.kernel.blend.ContactPolynomial
import dittocad.kernel.blend.ContactSheet
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Numerators
import dittocad.kernel.geometry.ParameterSpan
import dittocad.kernel.geometry.Piecing
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SplineQuadricBends
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.closingPoints
import dittocad.kernel.geometry.crossPatch
import dittocad.kernel.geometry.crossPatchInto
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.derivativesInto
import dittocad.kernel.geometry.highestAlong
import dittocad.kernel.geometry.pointAndSlopes
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.geometry.within
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SpanAndContactSpeedTest {
    private fun uniformKnots(degree: Int, spans: Int): List<Double> =
        List(degree) { 0.0 } + List(spans + 1) { it.toDouble() } + List(degree) { spans.toDouble() }

    private fun wavySurface(spansU: Int, spansV: Int, rational: Boolean): BSplineSurface {
        val degree = 3
        val knotsU = uniformKnots(degree, spansU)
        val knotsV = uniformKnots(degree, spansV)
        val nu = spansU + degree
        val nv = spansV + degree
        val net = List(nu) { i ->
            List(nv) { j ->
                val x = i.toDouble()
                val y = j.toDouble()
                val z = 0.8 * sin(x * 0.7) * cos(y * 0.5)
                Vec3(x, y, z)
            }
        }
        val weights = if (rational) {
            List(nu) { i -> List(nv) { j -> 1.0 + 0.25 * ((i + j) % 3) } }
        } else {
            null
        }
        return BSplineSurface(degree, degree, knotsU, knotsV, net, weights)
    }

    private fun linearSplineCurve(spans: Int): BSplineCurve {
        val degree = 3
        val knots = uniformKnots(degree, spans)
        val count = spans + degree
        val points = List(count) { i ->
            val x = (knots[i + 1] + knots[i + 2] + knots[i + 3]) / 3.0
            Vec3(x, 0.0, 0.0)
        }
        return BSplineCurve(degree, knots, points)
    }

    @Test
    fun spanPatchesPointDerivativesWithinAndHalvedMatchSurface() {
        for (rational in listOf(false, true)) {
            val surface = wavySurface(spansU = 5, spansV = 4, rational = rational)
            val patches = surface.spanPatches()
            assertEquals(20, patches.size)
            val flat = DoubleArray(18)
            for (patch in patches) {
                val samples = listOf(
                    patch.span.fromU to patch.span.fromV,
                    patch.span.fromU to patch.span.toV,
                    patch.span.toU to patch.span.fromV,
                    patch.span.toU to patch.span.toV,
                    patch.span.middleU to patch.span.middleV,
                    (patch.span.fromU + 0.3 * (patch.span.toU - patch.span.fromU)) to
                        (patch.span.fromV + 0.7 * (patch.span.toV - patch.span.fromV)),
                )
                for ((u, v) in samples) {
                    val expected = surface.point(Vec2(u, v))
                    val pt = patch.point(u, v)
                    assertTrue(pt.distanceTo(expected) <= 1e-11, "point mismatch: $pt vs $expected")

                    val d = patch.derivatives(u, v)
                    patch.derivativesInto(u, v, flat)
                    assertEquals(d[0][0], Vec3(flat[0], flat[1], flat[2]))
                    assertEquals(d[1][0], Vec3(flat[3], flat[4], flat[5]))
                    assertEquals(d[0][1], Vec3(flat[6], flat[7], flat[8]))
                    assertEquals(d[2][0], Vec3(flat[9], flat[10], flat[11]))
                    assertEquals(d[1][1], Vec3(flat[12], flat[13], flat[14]))
                    assertEquals(d[0][2], Vec3(flat[15], flat[16], flat[17]))

                    val first = patch.pointAndSlopes(u, v)
                    assertTrue(first.point.distanceTo(d[0][0]) <= 1e-12)
                    assertTrue(first.du.distanceTo(d[1][0]) <= 1e-11)
                    assertTrue(first.dv.distanceTo(d[0][1]) <= 1e-11)
                }

                val sub = ParameterSpan(
                    patch.span.fromU + 0.2 * (patch.span.toU - patch.span.fromU),
                    patch.span.fromU + 0.75 * (patch.span.toU - patch.span.fromU),
                    patch.span.fromV + 0.15 * (patch.span.toV - patch.span.fromV),
                    patch.span.fromV + 0.85 * (patch.span.toV - patch.span.fromV),
                )
                val cut = patch.within(sub)
                val midU = sub.middleU
                val midV = sub.middleV
                assertTrue(cut.point(midU, midV).distanceTo(patch.point(midU, midV)) <= 1e-12)

                val (lowU, highU) = patch.halved(true)
                val lowMid = lowU.point(lowU.span.middleU, lowU.span.middleV)
                assertTrue(lowMid.distanceTo(patch.point(lowU.span.middleU, lowU.span.middleV)) <= 1e-12)
                val highMid = highU.point(highU.span.middleU, highU.span.middleV)
                assertTrue(highMid.distanceTo(patch.point(highU.span.middleU, highU.span.middleV)) <= 1e-12)
            }
        }
    }

    @Test
    fun highestAlongMatchesDenseSurfaceMaximum() {
        val surface = wavySurface(spansU = 6, spansV = 6, rational = false)
        val peak = surface.highestAlong(Vec3.Z, 1e-5)
        val trough = surface.highestAlong(-Vec3.Z, 1e-5)
        var maxZ = Double.NEGATIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        for (iu in 0..60) {
            val u = surface.spanU.start + (surface.spanU.endInclusive - surface.spanU.start) * iu / 60.0
            for (iv in 0..60) {
                val v = surface.spanV.start + (surface.spanV.endInclusive - surface.spanV.start) * iv / 60.0
                val z = surface.point(Vec2(u, v)).z
                if (z > maxZ) maxZ = z
                if (z < minZ) minZ = z
            }
        }
        assertTrue(peak.z >= maxZ - 1e-5, "peak ${peak.z} below grid max $maxZ")
        assertTrue(trough.z <= minZ + 1e-5, "trough ${trough.z} above grid min $minZ")
    }

    @Test
    fun bernsteinCrossPatchIntoAndLessMatchAllocatingPaths() {
        val a = BernsteinPatch(2, 2, 3, DoubleArray(27) { k -> sin(k * 0.7 + 1.0) })
        val b = BernsteinPatch(2, 1, 3, DoubleArray(18) { k -> cos(k * 0.5 + 0.3) })
        val expected = a.crossPatch(b)
        val out = DoubleArray(expected.c.size + 12) { -999.0 }
        val written = a.crossPatchInto(b, out)
        assertEquals(expected.c.size, written)
        for (i in 0 until written) assertEquals(expected.c[i], out[i])

        val shift = Vec3(0.4, -0.7, 1.2)
        val wConst = BernsteinPatch(0, 0, 1, doubleArrayOf(1.5))
        val shifted = a.less(shift, wConst)
        assertEquals(shifted.most(), a.mostLess(shift, 1.5), 1e-12)
        val dir = Vec3(0.6, 0.8, 0.0)
        assertEquals(shifted.most(dir), a.mostLess(shift, 1.5, dir), 1e-12)

        val elevated = a.elevated(4, 3)
        assertEquals(4, elevated.p)
        assertEquals(3, elevated.q)
    }

    @Test
    fun numeratorsPiecesAndClosingSidesProduceValidBounds() {
        val surface = wavySurface(spansU = 3, spansV = 3, rational = false)
        val piecing = Piecing(Tolerance.DEFAULT.linear, 1e-3)
        for (patch in surface.spanPatches()) {
            val refined = patch.halved(true).first.halved(false).first
            assertNotNull(Numerators(refined).plainForm())
            val piece = piecing.root(refined)
            assertTrue(piece.size > 0.0)
            assertNotNull(piece.curvatures)
            assertNotNull(piece.seen)
            assertTrue(piece.halves().size == 2)
        }
        val rational = wavySurface(spansU = 2, spansV = 2, rational = true)
        for (patch in rational.spanPatches()) {
            var piece = piecing.root(patch)
            assertTrue(piece.size > 0.0)
            var depth = 0
            while (piece.curvatures == null && depth < 12) {
                piece = piece.halves().first()
                depth++
            }
            assertNotNull(piece.curvatures)
            assertNotNull(piece.seen)
        }
        // A patch whose u = 0 side collapses to a pole tests closingAlongU without transposing.
        val pole = Vec3(0.0, 0.0, 5.0)
        val degenerate = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(
                listOf(pole, pole, pole),
                listOf(Vec3(1.0, 0.0, 2.5), Vec3(1.0, 1.0, 2.5), Vec3(0.0, 1.0, 2.5)),
                listOf(Vec3(2.0, 0.0, 0.0), Vec3(2.0, 2.0, 0.0), Vec3(0.0, 2.0, 0.0)),
            ),
        )
        val closing = degenerate.spanPatches().single().closingPoints()
        assertEquals(listOf(pole), closing)
    }

    @Test
    fun splineQuadricBendsWorksAcrossQuadricsAndScalesLocally() {
        val plane = Plane(Frame.WORLD)
        val small = wavySurface(spansU = 4, spansV = 4, rational = false)
        val large = wavySurface(spansU = 32, spansV = 32, rational = false)
        val smallBends = assertNotNull(SplineQuadricBends.of(small, plane))
        val largeBends = assertNotNull(SplineQuadricBends.of(large, plane))
        val probe = small.point(Vec2(2.0, 2.0))
        val queryBox = Aabb(probe.x - 0.1, probe.y - 0.1, probe.z - 0.1, probe.x + 0.1, probe.y + 0.1, probe.z + 0.1)
        val smallSpans = smallBends.spansMeeting(queryBox)
        val largeSpans = largeBends.spansMeeting(queryBox)
        assertTrue(smallSpans.isNotEmpty())
        assertTrue(largeSpans.size <= smallSpans.size * 2, "large=${largeSpans.size}, small=${smallSpans.size}")

        val beforeSmall = TracingWork.pieces
        val bSmall = smallBends.bend(probe, probe, 0.25, 0.0)
        val workSmall = TracingWork.pieces - beforeSmall

        val beforeLarge = TracingWork.pieces
        val bLarge = largeBends.bend(probe, probe, 0.25, 0.0)
        val workLarge = TracingWork.pieces - beforeLarge

        assertTrue(bSmall.isFinite() && bLarge.isFinite())
        assertTrue(workLarge <= workSmall * 2 + 4, "workLarge=$workLarge vs workSmall=$workSmall")

        val cone = Cone(Frame.WORLD, radius = 1.0, slope = 0.5)
        val coneBends = assertNotNull(SplineQuadricBends.of(small, cone))
        for (piece in coneBends.spansMeeting(queryBox)) coneBends.onNappe(piece)

        val torus = Torus(Frame.WORLD, major = 3.0, minor = 1.0)
        val torusBends = assertNotNull(SplineQuadricBends.of(small, torus))
        assertTrue(torusBends.spansMeeting(queryBox).isNotEmpty())
    }

    @Test
    fun contactSheetAndContactPolynomialProduceValidGeometry() {
        val torus = Torus(Frame.WORLD, major = 20.0, minor = 4.0)
        val angle = 0.2
        val basis = ContactSheet.Directions(Vec3(20.0, 0.0, 0.0), Vec3.X, Vec3.Y, Vec3.Z)
        val sheet = ContactSheet(basis, torus, radius = 3.0, cosine = cos(angle), sine = sin(angle), accuracy = 1e-4)
        val full = assertNotNull(sheet.patch(1.0))
        assertTrue(full.net.size >= 4)
        val mid = full.point(Vec2(0.5, 0.5))
        assertTrue(mid.isFinite)

        val partial = assertNotNull(sheet.patch(0.7, 0.4))
        assertTrue(partial.net.size >= 4)

        val net = listOf(
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.2)),
            listOf(Vec3(1.0, 0.0, 0.3), Vec3(1.0, 1.0, 0.7)),
        )
        val poly = ContactPolynomial.through(net, listOf(0.0, 1.0), listOf(0.0, 1.0))
        assertEquals(3, poly.points.size)
        assertEquals(Vec3(0.0, 0.0, 0.0), poly.points.first())
        assertTrue(poly.points.last().distanceTo(Vec3(1.0, 1.0, 0.7)) <= 1e-12)
        val deriv = poly.derivative()
        assertEquals(2, deriv.points.size)
        assertTrue(poly.most() > 0.0)
    }

    @Test
    fun curveSurfaceContactOn10Vs1000SpansDoesSameLocalWork() {
        val plane = Plane(Frame(Vec3(1.5, 0.0, 0.0), Vec3.Y, Vec3.Z))
        val smallCurve = linearSplineCurve(spans = 10)
        val largeCurve = linearSplineCurve(spans = 1_000)

        val beforeSmall = CurveContactWork.distances
        val smallContact = curveSurfaceContact(smallCurve, 0.0, 10.0, plane, Tolerance.DEFAULT)
        val workSmall = CurveContactWork.distances - beforeSmall

        val beforeLarge = CurveContactWork.distances
        val largeContact = curveSurfaceContact(largeCurve, 0.0, 1_000.0, plane, Tolerance.DEFAULT)
        val workLarge = CurveContactWork.distances - beforeLarge

        assertEquals(1, smallContact.parameters.size)
        assertEquals(1, largeContact.parameters.size)
        assertTrue(abs(smallContact.parameters.single() - 1.5) <= 1e-9)
        assertTrue(abs(largeContact.parameters.single() - 1.5) <= 1e-9)
        assertEquals(workSmall, workLarge, "distance evaluations grew with span count: $workSmall vs $workLarge")

        // Also verify curved multi-span contact with cylinder.
        val cylinder = Cylinder(Frame(Vec3(5.0, 0.0, 0.0), Vec3.X, Vec3.Y), radius = 1.0)
        val cylContact = curveSurfaceContact(smallCurve, 0.0, 10.0, cylinder, Tolerance.DEFAULT)
        assertEquals(2, cylContact.parameters.size)
        assertTrue(abs(cylContact.parameters[0] - 4.0) <= 1e-6)
        assertTrue(abs(cylContact.parameters[1] - 6.0) <= 1e-6)
    }
}
