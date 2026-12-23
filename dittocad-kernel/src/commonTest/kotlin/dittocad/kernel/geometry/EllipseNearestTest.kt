package dittocad.kernel.geometry

import dittocad.kernel.assertNear
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The point of a long thin ellipse nearest one beside its sharp end, and nearest one inside it: the point a short way
 * out along the curve's normal, or in along it by less than its bend there, was taken from.
 */
class EllipseNearestTest {
    private val leastRadius = 0.05 * 0.05 / 10.0

    private fun Ellipse.out(t: Double): Vec3 = Vec3(minor * cos(t), major * sin(t), 0.0).normalized()

    @Test
    fun theFootOfANormalIsTheNearestPoint() = footIsNearest(Ellipse(Frame.WORLD, 10.0, 0.05))

    @Test
    fun soItIsOnTheEllipseOfAFaceMovedPastItsOwnAxis() = footIsNearest(Ellipse(Frame.WORLD, -10.0, -0.05))

    /** A point at no finite place, as the end of an unbounded line asked where it meets a round, is answered at once. */
    @Test
    fun aPointAtNoFinitePlaceIsAnswered() {
        val ellipse = Ellipse(Frame.WORLD, 25.6, 25.5)
        val far = Double.POSITIVE_INFINITY
        listOf(Vec3(far, far, far), Vec3(-far, -far, -far), Vec3(Double.NaN, 0.0, 0.0)).forEach { p ->
            assertTrue(ellipse.parameter(p).let { it.isNaN() || it in 0.0..2 * PI }, "the parameter nearest $p")
        }
    }

    private fun footIsNearest(thin: Ellipse) {
        listOf(0.0, 1e-4, 1e-3, 0.01, 0.1, 0.8, 1.5).flatMap { listOf(it, 3.0 - it, -it - 0.1) }.forEach { t ->
            listOf(0.0, 1e-3, 0.3, 40.0, -leastRadius / 2).forEach { by ->
                val p = thin.point(t) + thin.out(t) * by
                assertNear(thin.point(t), thin.point(thin.parameter(p)), 1e-11, "from $by off $t")
            }
        }
    }
}
