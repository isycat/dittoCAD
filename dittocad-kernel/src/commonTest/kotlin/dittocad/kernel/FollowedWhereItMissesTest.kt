package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.followed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A curve made to follow a move is made finer only where it does not follow it yet. A move that swells at one place
 * along an edge, as a face carried beside a moved one goes where its bend fades out, halved the whole edge again and
 * again to fit that place: a file's edge half a millimetre long came to thousands of pieces, each fitted at four points.
 */
class FollowedWhereItMissesTest {
    @Test
    fun aMoveThatSwellsAtOnePlaceMakesTheCurveFinerThereOnly() {
        val curve = Circle(Frame.WORLD, RADIUS).asCubic(0.0, PI / 2, FIT)
        val pieces = curve.knots.distinct().size - 1
        val place = curve.from + (curve.to - curve.from) * PLACE
        val wide = (curve.to - curve.from) * WIDE
        val move = { t: Double -> Vec3.Z * (SWELL * exp(-((t - place) / wide) * ((t - place) / wide))) }
        val followed = assertNotNull(curve.followed(move, WITHIN), "the curve follows the move")
        val off = (0..SAMPLES).maxOf { k ->
            val t = curve.from + (curve.to - curve.from) * k / SAMPLES
            followed.point(t).distanceTo(curve.point(t) + move(t))
        }
        assertTrue(off <= WITHIN * LOOSE, "the curve lies off where the move takes it by $off")
        val now = followed.knots.distinct().size - 1
        assertTrue(now > pieces, "it is finer than it was: $now pieces of $pieces")
        assertTrue(now < 2 * pieces, "it is finer about the swell only: $now pieces, the whole of it halved once is ${2 * pieces}")
    }

    private companion object {
        const val RADIUS = 9.0
        const val FIT = 1e-9
        const val PLACE = 0.3
        const val WIDE = 0.01
        const val SWELL = 0.1
        const val WITHIN = 1e-7
        const val LOOSE = 10
        const val SAMPLES = 4001
    }
}
