package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Where two surfaces lie nearly level, a walk's step is proven from how each bends along the way it heads, asked for
 * every length it tries ([turnAlong]). Each asking made a function for the turn, a list of four bounds boxed for each
 * turn tried, and both surfaces' gradients at the point the step stands on, which the point keeps ([OnSheets]).
 * Half a pleat's fold met along its axis by a cone about it, as FoldMetAlongItsAxisTest's.
 */
@Alone
class TurnAlongGarbageJvmTest {
    @Test
    fun aTurnAlongTheCurveLeavesLittleBehind() {
        val across = listOf(Vec3.ZERO, Vec3(SIDE / 2, 0.0, 0.0), Vec3(SIDE, 0.0, BEND / 2 * SIDE * SIDE))
        val fold = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            across.map { listOf(it, it + Vec3(0.0, RUN, 0.0)) },
        )
        val housing = Cone(Frame.fromZ(Vec3(0.0, 0.0, ABOVE - RADIUS), Vec3.Y), RADIUS, WIDENING)
        val met = intersect(housing, fold, Tolerance.DEFAULT, Aabb(Vec3(0.0, 0.0, -1.0), Vec3(SIDE, RUN, 1.0)))
        val curve = assertIs<IntersectionCurve>(assertIs<SurfaceIntersection.Curves>(met).curves.single())
        val meeting = Meeting(housing, fold)
        val points = List(POINTS) { OnSheets(curve.point(curve.knots.last() * (it + 1) / (POINTS + 1))) }
        val ends = listOf(Vec3.Y)
        val ask = {
            for (at in points) {
                val sine = meeting.crossingSine(at)
                sink += meeting.turnAlong(ends, at, LENGTH * 1.5, LENGTH * ARC_PER_CHORD, sine) ?: 0.0
            }
        }
        repeat(ROUNDS) { ask() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        ask()
        val each = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / POINTS
        assertTrue(each <= BYTES_EACH, "$each bytes left by each turn asked")
    }

    private var sink = 0.0

    private companion object {
        const val BEND = 5.0
        const val SIDE = 0.5
        const val RUN = 20.0
        const val RADIUS = 50.0
        const val ABOVE = 4e-5
        const val WIDENING = 1e-6
        const val POINTS = 2_000
        const val ROUNDS = 20
        const val LENGTH = 0.05

        /** Measured 928 bytes each; 1008 while the gradients were read again and the tangents listed per length. */
        const val BYTES_EACH = 960L
    }
}
