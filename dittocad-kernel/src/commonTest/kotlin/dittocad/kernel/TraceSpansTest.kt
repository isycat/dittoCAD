package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraceSpansTest {
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)

    private fun patch(from: Double, to: Double) = BSplineSurface(
        1,
        1,
        knots,
        knots,
        listOf(from, to).map { x -> listOf(Vec3(x, -2.0, 0.0), Vec3(x, 2.0, 0.0)) },
    )

    private fun straight(pieces: Int): IntersectionCurve {
        val surface = patch(0.0, pieces.toDouble())
        val plane = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y))
        val points = (0..pieces).map { Vec3.X * it.toDouble() }
        val on = (0..pieces).map { Vec2(it.toDouble() / pieces, 0.5) }
        return IntersectionCurve(plane, surface, Trace(points, points.map { Vec3.X }, false, List(pieces) { 0.0 }, on), surface)
    }

    private fun circle(): IntersectionCurve {
        val surface = patch(-2.0, 2.0)
        val angles = List(16) { it * PI / 8 }
        val points = angles.map { Vec3(cos(it), sin(it), 0.0) }
        val tangents = angles.map { Vec3(-sin(it), cos(it), 0.0) }
        val on = points.map { Vec2((it.x + 2.0) / 4.0, (it.y + 2.0) / 4.0) }
        val trace = Trace(points, tangents, true, angles.map { 1.0 }, on)
        return IntersectionCurve(surface, Cylinder(Frame.WORLD, 1.0), trace, surface)
    }

    @Test
    fun aSpanReadsOnlyTheKnotsAndPiecesItCovers() {
        val small = spanWork(10)
        assertTrue(small.all { it > 0 })
        assertEquals(small, spanWork(1000))
    }

    private fun spanWork(pieces: Int): List<Long> {
        val curve = straight(pieces)
        fun reads() = with(TraceWork) { listOf(boxReads, runReads, stretchReads, drawnReads) }
        val before = reads()
        val box = assertNotNull(curve.enclosure(2.25, 4.5))
        assertEquals(2.0, box.minX)
        assertEquals(5.0, box.maxX)
        val passing = curve.runs(5.0, 2.0).single().knots
        assertEquals(listOf(5.0, 4.0, 3.0, 2.0), passing.map { it.t })
        assertTrue(passing.all { (it.rate dot Vec3.X) == -1.0 })
        val knots = assertNotNull(curve.drawnKnots(curve.second, 5.0, 2.0, 2))
        assertEquals(listOf(4.0, 3.0), knots.map { it.first })
        assertNull(curve.drawnKnots(curve.second, 5.0, 2.0, 1))
        assertEquals(emptyList(), curve.extremes(Vec3.X, 2.0, 5.0))
        assertEquals(emptyList(), curve.outermost(listOf(Vec3.X), 2.5, 4.5))
        val spans = assertNotNull(curve.pieceBoxes(2.0, 5.0))
        assertEquals(listOf(2.0..2.0, 2.0..3.0, 3.0..4.0, 4.0..5.0, 5.0..5.0), spans.map { it.first })
        return reads().zip(before) { now, was -> now - was }
    }

    @Test
    fun aSingleKnotTouchesBothChordsButIncludesNoInteriorKnot() {
        val curve = straight(10)
        val spans = assertNotNull(curve.pieceBoxes(2.0, 2.0))
        assertEquals(listOf(1.0, 2.0), spans.map { it.second.minX })
        assertEquals(listOf(2.0, 3.0), spans.map { it.second.maxX })
        assertEquals(2.0, assertNotNull(curve.enclosure(2.0, 2.0)).minX)
        assertEquals(emptyList(), curve.drawnKnots(curve.second, 2.0, 2.0, 0))
        assertNull(curve.pieceBoxes(-1.0, 1.0))
        assertNull(curve.enclosure(3.0, 2.0))
    }

    @Test
    fun turnsKeepTheirSeamAndOrderWhenReadEitherWay() {
        val curve = circle()
        val period = assertNotNull(curve.period)
        val from = curve.knots.last()
        val to = period + curve.knots[2]
        val expected = listOf(period, period + curve.knots[1])
        fun times(a: Double, b: Double) = assertNotNull(curve.drawnKnots(curve.first, a, b, 2)).map { it.first }
        assertEquals(expected, times(from, to))
        assertEquals(expected.asReversed(), times(to, from))
        val runs = curve.runs(from, to)
        val timesAlong = runs.flatMap { it.knots.dropLast(1) }.map { it.t } + runs.last().knots.last().t
        assertEquals(listOf(from) + expected + to, timesAlong)
        val repeat = assertNotNull(curve.drawnKnots(curve.first, -period, period, 2 * curve.knots.size))
        val all = listOf(-period, 0.0).flatMap { shift -> curve.knots.map { it + shift } }.filter { it > -period && it < period }
        assertEquals(all, repeat.map { it.first })
        val before = Aabb.of(listOf(curve.trace.points.last(), curve.trace.points.first())).grown(curve.errorBound)
        val after = Aabb.of(curve.trace.points.take(2)).grown(curve.errorBound)
        val across = assertNotNull(curve.boxOver(from..period + curve.knots[1] / 2))
        assertEquals(before.union(after).min, across.min)
        assertEquals(before.union(after).max, across.max)
    }
}
