package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BezierExtractionWork
import dittocad.kernel.geometry.Homogeneous
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bezierPieces
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [BSplineSurface.liesOn] rejects non-coincident surfaces from five surface points without building Bézier patches,
 * and [bezierPieces] decomposes arbitrary (clamped, unclamped, multi-knot) splines in linear O(N * p^2) steps matching
 * exact Boehm knot insertion.
 */
class SplineOnQuadricWorkTest {
    private fun referenceBoehm(degree: Int, knots: List<Double>, points: List<Homogeneous>): List<List<Homogeneous>> {
        val start = knots[degree]
        val end = knots[knots.size - degree - 1]
        val k = ArrayList(knots)
        val pts = ArrayList(points)
        for (t in knots.filter { it in start..end }.distinct()) {
            repeat(degree - k.count { it == t }) {
                val span = k.indexOfLast { it <= t }.coerceAtMost(k.size - degree - 2)
                val many = k.count { it == t }
                val first = span - degree + 1
                val last = span - many
                val made = (first..last).map { i ->
                    pts[i - 1].between(pts[i], (t - k[i]) / (k[i + degree] - k[i]))
                }
                pts.subList(first, last).clear()
                pts.addAll(first, made)
                k.add(span + 1, t)
            }
        }
        return k.indices.filter { s -> s >= degree && s < k.size - degree - 1 && k[s] < k[s + 1] }
            .map { s -> pts.subList(s - degree, s + 1) }
    }

    private fun assertSamePieces(expected: List<List<Homogeneous>>, actual: List<List<Homogeneous>>, label: String) {
        assertEquals(expected.size, actual.size, "$label segment count")
        for (s in expected.indices) {
            assertEquals(expected[s].size, actual[s].size, "$label segment $s size")
            for (i in expected[s].indices) {
                val a = expected[s][i]
                val b = actual[s][i]
                assertTrue(abs(a.x - b.x) <= MATCH_TOL, "$label seg $s pt $i x")
                assertTrue(abs(a.y - b.y) <= MATCH_TOL, "$label seg $s pt $i y")
                assertTrue(abs(a.z - b.z) <= MATCH_TOL, "$label seg $s pt $i z")
                assertTrue(abs(a.w - b.w) <= MATCH_TOL, "$label seg $s pt $i w")
            }
        }
    }

    private fun curvedSurface(spans: Int, zOffset: Double): BSplineSurface {
        val knotsU = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val knotsV = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = List(spans + 3) { i ->
            List(3) { j -> Vec3(i * 2.0, j * 2.0, zOffset + if (zOffset == 0.0) 0.0 else sin(i * 0.4)) }
        }
        return BSplineSurface(3, 2, knotsU, knotsV, net)
    }

    private fun evalBezier(segment: List<Homogeneous>, u: Double): Vec3 {
        var row = segment
        while (row.size > 1) {
            row = List(row.size - 1) { i -> row[i].between(row[i + 1], u) }
        }
        return row.single().point
    }

    @Test
    fun bezierPiecesMatchesCurveAndBoehmAcrossClampedUnclampedAndMultiKnotSplines() {
        val cases = listOf(
            Triple(
                "clamped-cubic-rational",
                3,
                listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.5, 4.0, 4.0, 4.0, 4.0),
            ),
            Triple(
                "unclamped-periodic-cubic",
                3,
                listOf(-3.0, -2.0, -1.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0),
            ),
            Triple(
                "multi-knot-cubic",
                3,
                listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 2.0, 3.0, 3.0, 3.0, 3.0),
            ),
            Triple(
                "quadratic-unclamped",
                2,
                listOf(-2.0, -1.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0),
            ),
        )
        for ((label, degree, knots) in cases) {
            val count = knots.size - degree - 1
            val weights = List(count) { i -> 1.0 + 0.1 * (i % 3) }
            val points = List(count) { i -> Vec3(i.toDouble(), sin(i * 0.7), i * 0.25) }
            val homogeneous = List(count) { i ->
                val w = weights[i]
                Homogeneous(points[i].x * w, points[i].y * w, points[i].z * w, w)
            }
            val actual = bezierPieces(degree, knots, homogeneous)
            val spans = (degree until knots.size - degree - 1).filter { knots[it] < knots[it + 1] }
            assertEquals(spans.size, actual.size, "$label segment count")
            val curve = BSplineCurve(degree, knots, points, weights)
            for ((index, span) in spans.withIndex()) {
                val a = knots[span]
                val b = knots[span + 1]
                for (step in 0..4) {
                    val u = step / 4.0
                    val expected = curve.point(a + (b - a) * u)
                    val got = evalBezier(actual[index], u)
                    assertTrue(expected.distanceTo(got) <= MATCH_TOL, "$label span $index u=$u: $expected vs $got")
                }
            }
            if (knots[0] == knots[degree] && knots[knots.size - degree - 1] == knots.last()) {
                assertSamePieces(referenceBoehm(degree, knots, homogeneous), actual, label)
            }
        }
    }

    @Test
    fun liesOnRejectsWithoutBezierDecompositionAndDecompositionScalesLinearly() {
        val plane = Plane(Frame.WORLD)
        fun liesOnSteps(spans: Int): Long {
            val surface = curvedSurface(spans, zOffset = 3.0)
            val before = BezierExtractionWork.steps
            assertFalse(surface.liesOn(plane, Tolerance.DEFAULT))
            return BezierExtractionWork.steps - before
        }
        assertEquals(0L, liesOnSteps(SMALL_SPANS), "10-span non-coincident surface must not decompose Bézier patches")
        assertEquals(0L, liesOnSteps(LARGE_SPANS), "1,000-span non-coincident surface must not decompose Bézier patches")

        assertTrue(curvedSurface(SMALL_SPANS, zOffset = 0.0).liesOn(plane, Tolerance.DEFAULT))

        fun decomposeSteps(spans: Int): Long {
            val knots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
            val pts = List(spans + 3) { i -> Homogeneous(i.toDouble(), sin(i * 0.5), 0.0, 1.0) }
            val before = BezierExtractionWork.steps
            val pieces = bezierPieces(3, knots, pts)
            assertEquals(spans, pieces.size)
            return BezierExtractionWork.steps - before
        }
        val smallSteps = decomposeSteps(SMALL_SPANS)
        val largeSteps = decomposeSteps(LARGE_SPANS)
        // Strictly linear: each interior knot inserts degree-1=2 times -> 3 steps per interior knot.
        assertEquals((SMALL_SPANS - 1) * 3L, smallSteps)
        assertEquals((LARGE_SPANS - 1) * 3L, largeSteps)
    }

    private companion object {
        const val MATCH_TOL = 1e-12
        const val SMALL_SPANS = 10
        const val LARGE_SPANS = 1_000
    }
}
