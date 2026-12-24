package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Basis
import dittocad.kernel.geometry.CurveStretch
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.MovedSeedWork
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.levelsAlong
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Each span's width: the sheets are as finely pieced, one larger. */
private const val SPAN = 1.0
private const val OFF = 0.3
private const val FEW = 8
private const val MANY = 128
private const val SAMPLES = 64

/**
 * A point's nearest on an offset of a spline is sought from the nearest of its base's spread of points moved along the
 * normal: only the pieces whose boxes come as near as the nearest found are read, so a wavy sheet of thousands of
 * pieces reads as few as one of a few dozen, and the point is found at its foot.
 */
class OffsetSeedWorkTest {
    private fun sheet(spans: Int): BSplineSurface {
        val knots = List(4) { 0.0 } + (1 until spans).map(Int::toDouble) + List(4) { spans.toDouble() }
        val net = (0 until spans + 3).map { i ->
            (0 until spans + 3).map { j ->
                val (x, y) = i * SPAN to j * SPAN
                Vec3(x, y, sin(x) * 0.8 + sin(y * 0.7) * 0.5)
            }
        }
        return BSplineSurface(3, 3, knots, knots, net)
    }

    /** The pieces asked to find [points]' nearest on [offset], each point's foot within the offset's tolerance of where it was put. */
    private fun asked(offset: OffsetSurface, points: List<Pair<Vec2, Vec3>>): Long {
        val before = MovedSeedWork.piecesRead
        points.forEach { (uv, p) ->
            val found = offset.parameters(p)
            assertTrue(offset.point(found).distanceTo(offset.point(uv)) < 1e-6, "$p found at its foot")
        }
        return MovedSeedWork.piecesRead - before
    }

    @Test
    fun offsetSeedsMoveOnlyTheSamplesOfThePieceReachedAndOnlyOnce() {
        val counts = listOf(10, 1000).map { spans ->
            val knots = listOf(0.0) + (0..spans).map(Int::toDouble) + spans.toDouble()
            val strip = (0..spans).map { i -> listOf(Vec3(i.toDouble(), 0.0, 0.0), Vec3(i.toDouble(), 1.0, 0.0)) }
            val base = BSplineSurface(1, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), strip)
            val before = MovedSeedWork.pointsMoved
            assertEquals(Vec2(0.0, 0.0), base.movedSpread.nearest(Vec3(0.0, 0.0, OFF), OFF))
            val first = MovedSeedWork.pointsMoved
            base.movedSpread.nearest(Vec3(0.0, 0.0, OFF / 2), OFF)
            assertEquals(first, MovedSeedWork.pointsMoved)
            first - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun eachOffsetFindsTheSameSeedAsSearchingItsMovedSamples() {
        val base = sheet(FEW)
        val us = Basis(base.degreeU, base.knotsU).samples
        val vs = Basis(base.degreeV, base.knotsV).samples
        val samples = us.flatMap { u -> vs.map { v -> Vec2(u, v) } }
        val point = Vec3(3.0, 4.0, 0.0)
        listOf(OFF, -OFF, 0.0, OFF).forEach { by ->
            val offset = OffsetSurface(base, by)
            val expected = samples.minBy { offset.point(it).distanceTo(point) }
            assertEquals(expected, base.movedSpread.nearest(point, by))
        }
    }

    @Test
    fun aPointsNearestOnAnOffsetAsksAFewPiecesHoweverManyTheSplineHas() {
        val counts = listOf(FEW, MANY).map { spans ->
            val offset = OffsetSurface(sheet(spans), OFF)
            val points = (1..9).map { k ->
                // The same places on both, the larger sheet's pieces round them as many and alike.
                val uv = Vec2(FEW / 2 - 1 + 2 * (k * 0.618034 % 1.0), FEW / 2 - 1 + 2 * (k * 0.414214 % 1.0))
                uv to offset.point(uv) + offset.normal(uv) * 0.05
            }
            asked(offset, points)
        }
        println("pieces read: ${counts.joinToString()}")
        assertTrue(counts.last() <= counts.first(), "pieces read: ${counts.joinToString()}")
    }

    /**
     * A face walked to its distance asks each edge's points which side of the moved face they lie on, at each distance
     * tried: the base's distances along the edge are read once, and every offset of it reads none again.
     */
    @Test
    fun anEdgesSidesOfEveryOffsetOfASplineReadTheBaseOnce() {
        val base = sheet(FEW)
        val edge = Line(Vec3(0.5, 0.5, -1.0), Vec3(FEW - 0.5, FEW - 0.5, 2.0) - Vec3(0.5, 0.5, -1.0))
        val stretch = CurveStretch(edge, 0.0, 1.0, SAMPLES)
        val searches = base.searches
        val first = (0..SAMPLES).map(OffsetSurface(base, OFF).levelsAlong(stretch))
        val read = base.searches - searches
        val second = (0..SAMPLES).map(OffsetSurface(base, OFF * 2).levelsAlong(stretch))
        assertTrue(read > 0, "the base read for the first offset")
        assertEquals(read, base.searches - searches, "the base read for no other offset")
        first.zip(second).forEach { (a, b) -> assertEquals(a - OFF, b, 1e-12) }
    }
}
