package dittocad.kernel

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A plane beside a fillet's ring, as far from its axis as the ring's inside, touches the ring there and meets it in
 * curves that leave that point as caps, each point of a cap solved for. A Boolean asks the same points again and again:
 * every scan across a face asks each edge's extremes along the same few axes, and a velocity is asked beside each
 * point. A fillet round a rim between two concave fillets spent two thirds of its time solving the same points again.
 * A cap's point and velocity at a distance, and a branch's extremes along an axis, are kept once solved for, a few
 * dozen of each: asked again, under a tenth of the points are solved for again: none measured, where all 372 were before.
 */
class TouchingCapReuseTest {
    @Test
    fun aCapSolvesEachPointAndEachAxisExtremesOnce() {
        val torus = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), MAJOR, MINOR)
        val plane = Plane(Frame(Vec3(MAJOR - MINOR, 0.0, 0.0), Vec3.Y, Vec3.Z))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(plane, torus, Tolerance.DEFAULT))
        val branches = found.curves.filterIsInstance<TouchingBranch>()
        assertTrue(branches.isNotEmpty(), "the curves through the touching point: ${found.curves}")
        val ask = {
            branches.forEach { branch ->
                listOf(Vec3.X, Vec3.Y, Vec3.Z).forEach { branch.extremes(it) }
                (0..SAMPLES).map { branch.span * it / SAMPLES }.forEach { t ->
                    branch.point(t)
                    branch.derivative(t)
                }
            }
        }
        val before = TracingWork.capPoints
        ask()
        val first = TracingWork.capPoints - before
        assertTrue(first > 0, "the caps were solved for no points")
        ask()
        val again = TracingWork.capPoints - before - first
        assertTrue(again * AGAIN_SHARE <= first, "$again points solved for again when asked again, $first the first time")
    }

    private companion object {
        const val MAJOR = 4.0
        const val MINOR = 2.0
        const val SAMPLES = 8
        const val AGAIN_SHARE = 10
    }
}
