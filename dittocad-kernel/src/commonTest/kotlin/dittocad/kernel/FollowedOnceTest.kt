package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.followed
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A curve made to follow a move ([followed]) is tried with its pieces halved again and again, and a curve of a low
 * degree raised and tried so once more: each try asks where the move takes points, many at a parameter a try before
 * asked. A move along a file's B-spline face asks the face's normal there, a whole search for the nearest point, which
 * was most of a refused move on a Voron toolhead's face. Each parameter is asked once, and the curve is the same.
 */
class FollowedOnceTest {
    /** A straight curve of [degree] along x, 10 long. */
    private fun straight(degree: Int): BSplineCurve = BSplineCurve(
        degree,
        List(degree + 1) { 0.0 } + List(degree + 1) { 1.0 },
        (0..degree).map { Vec3(10.0 * it / degree, 0.0, 0.0) },
    )

    // A bend no curve of a few pieces follows: up and down four times along it.
    private val bend = { t: Double -> Vec3(0.0, 0.0, 0.5 * sin(8.0 * PI * t)) }

    private fun askedOf(curve: BSplineCurve, within: Double): Pair<BSplineCurve?, List<Double>> {
        val asked = ArrayList<Double>()
        return curve.followed({ t ->
            asked += t
            bend(t)
        }, within) to asked
    }

    @Test
    fun aCurveHalvedToFollowAMoveAsksEachPointOnce() {
        val (followed, asked) = askedOf(straight(3), 1e-4)
        assertNotNull(followed, "it follows once its pieces are fine enough")
        assertTrue(asked.size > SAMPLES, "tried more than once: ${asked.size} asked")
        assertEquals(asked.size, asked.toSet().size, "each parameter asked once")
        (0..CHECKS).map { it.toDouble() / CHECKS }.forEach { t ->
            assertTrue(followed.point(t).distanceTo(Vec3(10.0 * t, 0.0, 0.0) + bend(t)) <= 1e-4, "on the bend at $t")
        }
    }

    @Test
    fun aCurveRaisedToFollowAMoveAsksNoPointItsTriesBeforeAsked() {
        // A straight line follows no bend however fine its pieces, and is raised: its tries asked again, each once.
        val (_, asked) = askedOf(straight(1), 1e-4)
        assertEquals(asked.size, asked.toSet().size, "each parameter asked once")
    }

    private companion object {
        const val SAMPLES = 48
        const val CHECKS = 97
    }
}
