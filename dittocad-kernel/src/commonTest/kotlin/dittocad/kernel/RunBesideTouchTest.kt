package dittocad.kernel

import dittocad.kernel.blend.sectionNear
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.OnSheets
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.tangentAt
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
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

    /**
     * Where a run's chord midpoint projects straight onto a point where a plane and a torus touch, the crossed normals
     * vanish: the run falls back to the curve's own velocity rather than failing with a touching-tangent error.
     */
    @Test
    fun aRunThroughAnExactTouchingPointFallsBackToTheCurve() {
        val plane = Plane(Frame.fromZ(Vec3(0.0, 4.0, 0.0), Vec3.Y))
        val torus = Torus(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 6.0, 2.0)
        val step = 0.1
        val cosV = (4.0 / cos(step) - 6.0) / 2.0
        val x = 2.0 * sqrt(1.0 - cosV * cosV)
        val z = 4.0 * sin(step) / cos(step)
        val start = Vec3(-x, 4.0, -z)
        val end = Vec3(x, 4.0, z)
        val meeting = Meeting(plane, torus)
        val chord = end - start
        val trace = Trace(listOf(start, end), listOf(meeting.tangentAt(start, chord), meeting.tangentAt(end, chord)), false, listOf(0.5))
        val curve = IntersectionCurve(plane, torus, trace)
        val run = curve.runs(0.0, curve.trace.lengths.last()).single()
        val passing = run.at((run.marks.first() + run.marks.last()) / 2.0)
        assertTrue(passing.point.distanceTo(Vec3(0.0, 4.0, 0.0)) <= 1e-6, "missed touch: ${passing.point}")
        assertTrue(passing.rate.isFinite && (passing.rate dot chord) > 0.0, "bad rate at touch: ${passing.rate}")
    }

    /** Dividing by the cross product's signed length matches [Vec3.normalized] bit-for-bit in both directions. */
    @Test
    fun onSheetsTangentAtMatchesNormalizedBitForBit() {
        val flat = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y))
        val meeting = Meeting(flat, flat)
        for (k in 1..12) {
            val a = Vec3(1.0, 2.0, k.toDouble())
            val b = Vec3(3.0, 5.0, (2 * k + 1).toDouble())
            val across = a cross b
            val unit = across.normalized()
            val on = OnSheets(Vec3.ZERO).apply {
                firstGradient = a
                secondGradient = b
            }
            assertEquals(unit, meeting.tangentAt(on, across))
            assertEquals(-unit, meeting.tangentAt(on, -across))
        }
    }

    private companion object {
        val CENTRE = Vec3(-29.1756, 8.4685, 0.0)
    }
}
