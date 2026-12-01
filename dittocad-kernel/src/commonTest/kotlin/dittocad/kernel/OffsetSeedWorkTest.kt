package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.MovedSeedWork
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** Each span's width: the sheets are as finely pieced, one larger. */
private const val SPAN = 1.0
private const val OFF = 0.3
private const val FEW = 8
private const val MANY = 128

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
}
