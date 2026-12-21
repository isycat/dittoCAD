package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val ASKED = 40
private const val OFF = 0.3

/**
 * A point's foot on a traced curve is found on the trace's own cubics first, and the curve's points, each a projection
 * onto both surfaces, are then stepped to once: a fillet's pipe round a traced centre path asks a foot for every
 * point it is measured at, and three steps or more from the nearest chord took a third of a gear's fillet.
 */
class CubicFootTest {
    private val cone = Cone(Frame.WORLD, 10.0, 0.3)
    private val plane = Plane(Frame(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-0.1, 0.0, 1.0) * (1 / sqrt(1.01))))
    private val branch = (
        intersect(plane, cone, Tolerance.DEFAULT, Aabb(Vec3(4.0, -6.0, -6.0), Vec3(16.0, 6.0, 6.0))) as SurfaceIntersection.Curves
        ).curves.first() as IntersectionCurve

    private val asked = (1..ASKED).map { branch.knots.first() + (branch.knots.last() - branch.knots.first()) * (it - 0.5) / ASKED }

    @Test
    fun aPointOnTheCurveFindsItsOwnParameterInOneStep() {
        val before = TraceWork.footSteps
        asked.forEach { t ->
            val at = branch.parameter(branch.point(t))
            assertTrue(abs(at - t) * branch.derivative(t).length <= Tolerance.DEFAULT.linear * 1e-3, "$at for $t")
        }
        val steps = TraceWork.footSteps - before
        assertTrue(steps <= ASKED, "$steps steps for $ASKED feet")
    }

    @Test
    fun aPointOffTheCurveFindsItsNearestPoint() {
        asked.forEach { t ->
            val p = branch.point(t) + plane.frame.z * OFF
            val at = branch.parameter(p)
            val near = (0..ASKED * ASKED).map { branch.knots.first() + (branch.knots.last() - branch.knots.first()) * it / (ASKED * ASKED) }
                .minOf { branch.point(it).distanceTo(p) }
            assertTrue(branch.point(at).distanceTo(p) <= near + Tolerance.DEFAULT.linear, "foot of $p at $at")
        }
    }
}
