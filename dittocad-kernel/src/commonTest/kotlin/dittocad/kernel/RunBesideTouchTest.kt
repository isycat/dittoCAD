package dittocad.kernel

import dittocad.kernel.blend.sectionNear
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

class RunBesideTouchTest {
    /** A dish's flank as a file writes it: an arc of [bend], level on the ring of [ring] at z = 0, turned about the z axis. */
    private fun flank(ring: Double, bend: Double): BSplineSurface {
        val (low, high) = PI / 12 to PI / 2
        val (middle, half) = (low + high) / 2 to (high - low) / 2
        val arc = listOf(low to bend, middle to bend / cos(half), high to bend).map { (at, reach) ->
            ring + reach * cos(at) to bend - reach * sin(at)
        }
        val arcWeights = listOf(1.0, cos(half), 1.0)
        val round = (0..8).map { -PI * it / 4.0 to if (it % 2 == 0) 1.0 else sqrt(0.5) }
        return BSplineSurface(
            degreeU = 2,
            degreeV = 2,
            knotsU = listOf(-PI, -PI, -PI, -PI / 2, -PI / 2, 0.0, 0.0, PI / 2, PI / 2, PI, PI, PI),
            knotsV = listOf(low, low, low, high, high, high),
            net = round.map { (turn, weight) ->
                arc.map { (out, up) -> CENTRE + Vec3(cos(turn) * out / weight, sin(turn) * out / weight, up) }
            },
            weights = round.map { (_, weight) -> arcWeights.map { it * weight } },
        )
    }

    /**
     * A fillet's cylinder comes down level where a file's round flank does, as nearly as a file places it, and two
     * branches of their meeting pass through each other there. What is summed along one branch keeps to it up to that
     * point: it never takes one of the other's.
     */
    @Test
    fun aRunKeepsToItsBranchBesideATouchingPoint() {
        val (ring, bend, radius) = Triple(0.7312, 1.2706, 0.5)
        val touch = CENTRE + Vec3(-0.263, 1e-9 - sqrt(ring * ring - 0.263 * 0.263), -1e-10)
        val round = Cylinder(Frame.fromZ(touch + Vec3.Z * radius, -Vec3.Y), radius)
        val turned = 0.6
        val (x, z) = -0.263 + radius * sin(turned) to radius - radius * cos(turned)
        val out = ring + sqrt(bend * bend - (bend - z) * (bend - z))
        val far = CENTRE + Vec3(x, -sqrt(out * out - x * x), z)
        val curve = sectionNear(round, flank(ring, bend), touch, radius, Tolerance.DEFAULT, listOf(far, touch)) as IntersectionCurve
        curve.runs(curve.parameter(touch), curve.parameter(far)).forEach { run ->
            val (from, to) = run.marks.first() to run.marks.last()
            (1 until 200).map { run.at(from + (to - from) * it / 200) }.forEach { passing ->
                assertTrue(passing.point.distanceTo(curve.point(passing.t)) <= 1e-3, "off its branch at ${passing.point}")
            }
        }
    }

    private companion object {
        val CENTRE = Vec3(-29.1756, 8.4685, 0.0)
    }
}
