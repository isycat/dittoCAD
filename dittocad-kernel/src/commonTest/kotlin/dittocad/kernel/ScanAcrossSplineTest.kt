package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PIECES = 64
private const val SAMPLES = 2000

/**
 * Where a plane may cross a spline is read from its control points, and only the pieces it may cross that also turn there
 * are searched: whether a point lies inside a solid scans across every long edge of a file's faces, each time another way.
 */
class ScanAcrossSplineTest {
    private val points = longCurve(PIECES).points
    private val plain = BSplineCurve(3, cubicKnots(PIECES), points)
    private val rational = BSplineCurve(3, cubicKnots(PIECES), points, points.indices.map { 1.0 + it % 3 })

    @Test
    fun aPlaneAcrossTheRunSearchesNoPiece() = listOf(plain, rational).forEach { curve ->
        assertEquals(0L, searched(curve, Vec3.X, 16.2))
    }

    @Test
    fun aPlaneAlongTheRunSearchesOnlyThePiecesThatTurnBesideIt() = listOf(plain, rational).forEach { curve ->
        val read = searched(curve, Vec3.Y, 20.96)
        assertTrue(read in 1..PIECES / 4, "$read of $PIECES pieces searched")
    }

    @Test
    fun aPlaneClearOfTheCurveSearchesNoPieceAndSplitsItNowhere() {
        assertEquals(0L, searched(plain, Vec3.Y, 30.0))
        assertEquals(emptyList(), plain.stopsAcross(Vec3.Y, { it.y - 30.0 }, plain.from, plain.to))
    }

    /** How many pieces are searched for the plane [height] along [normal], each stretch between its stops crossing it at most once. */
    private fun searched(curve: BSplineCurve, normal: Vec3, height: Double): Long {
        val offset = { p: Vec3 -> (p dot normal) - height }
        val before = SplineWork.piecesSearched
        val stops = curve.stopsAcross(normal, offset, curve.from, curve.to)
        val read = SplineWork.piecesSearched - before
        val changes = { low: Double, high: Double ->
            (0..SAMPLES).map { offset(curve.point(low + (high - low) * it / SAMPLES)) > 0.0 }.zipWithNext().count { (a, b) -> a != b }
        }
        val stretches = (listOf(curve.from) + stops + curve.to).zipWithNext { low, high -> changes(low, high) }
        assertTrue(stretches.all { it <= 1 }, "a stretch crosses the plane more than once: $stretches")
        assertEquals(changes(curve.from, curve.to), stretches.sum())
        return read
    }
}
