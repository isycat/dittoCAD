package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.followed
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A curve made to follow a move ([followed]) follows it everywhere along it. An edge offset along a file's face whose
 * curvature jumps across a knot line turns where it crosses that line (the Voron toolhead's face 439 and the round
 * beside it), and a file's edge written with short pieces near an end has control points no even spread of points
 * draws (the toolhead's rounds, left 0.05 mm behind there).
 */
class FollowedKinksTest {
    private fun straight(knots: List<Double>): BSplineCurve {
        // A straight cubic along x, 10 long, with [knots] inside: its control points evenly along it by their Greville spots.
        val all = List(4) { 0.0 } + knots + List(4) { 1.0 }
        val points = (0 until all.size - 4).map { i -> Vec3(10.0 * (all[i + 1] + all[i + 2] + all[i + 3]) / 3, 0.0, 0.0) }
        return BSplineCurve(3, all, points)
    }

    private fun BSplineCurve.misses(move: (Double) -> Vec3, followed: BSplineCurve): Double =
        (0..CHECKS).map { it.toDouble() / CHECKS }.maxOf { t -> followed.point(t).distanceTo(point(t) + move(t)) }

    @Test
    fun aMoveThatTurnsAtAKinkIsFollowedThroughIt() {
        // Up as far as it is from 0.37 along, as an offset that turns where a face's curvature jumps.
        val move = { t: Double -> Vec3(0.0, 0.0, 0.2 * abs(t - KINK)) }
        val curve = straight(listOf(0.25, 0.5, 0.75))
        val followed = assertNotNull(curve.followed(move, 1e-8, kinks = listOf(KINK)), "a kinked move is followed")
        assertTrue(curve.misses(move, followed) <= 1e-8, "on the move everywhere: ${curve.misses(move, followed)}")
    }

    @Test
    fun aCurveWithShortPiecesNearAnEndFollowsInThemToo() {
        // A file's edge: pieces of 1e-4 near its end, as the toolhead's rounds were written.
        val curve = straight(listOf(0.5, 0.9997, 0.9998, 0.9999))
        val move = { t: Double -> Vec3(0.0, 0.05 * sin(3.0 * t), 0.05) }
        val followed = assertNotNull(curve.followed(move, 1e-8), "a smooth move is followed")
        val near = (0..CHECKS).map { 0.9996 + 0.0004 * it / CHECKS }.maxOf { t -> followed.point(t).distanceTo(curve.point(t) + move(t)) }
        assertTrue(near <= 1e-8, "on the move in its short pieces: $near")
        assertTrue(curve.misses(move, followed) <= 1e-8, "and everywhere else")
    }

    private companion object {
        const val KINK = 0.37
        const val CHECKS = 997
    }
}
