package dittocad.kernel

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val MAJOR = 5.0
private const val MINOR = 0.25

/** How far the plane leans from square to the torus's axis, and how far under the torus's top it passes the axis. */
private const val LEAN = 0.01
private const val UNDER = 0.001
private const val REGION = 32.0

/** How far off the axis a plane a file means to hold it lies. */
private const val BESIDE = 1e-4
private const val SAMPLES = 64

/** The major radius of a torus that closes to a point on its axis. */
private const val NARROW = 0.2

/**
 * A plane meets a torus by a formula along the torus's circles, and no cell is searched for the curve. A plane a
 * hundredth of a radian off square to the axis, a thousandth under the torus's top, crosses it nearly along it: a face
 * moved past a file's fillet asks for such a curve (the door stop's move range, report 402), and a search refused it as
 * too intricate at 200,000 cells. A plane all but holding the axis, as a file's fit leaves one, crosses the tube's own
 * circles over a sliver of the angles about the axis: there the curve is found round the tube instead.
 */
class GrazingPlaneTorusTest {
    private val torus = Torus(Frame.WORLD, MAJOR, MINOR)
    private val region = Aabb(Vec3(-REGION, -REGION, -REGION), Vec3(REGION, REGION, REGION))

    private fun curvesOf(plane: Plane, torus: Torus = this.torus): List<IntersectionCurve> {
        val before = TracingWork.cells
        val found = assertIs<SurfaceIntersection.Curves>(intersect(plane, torus, Tolerance.DEFAULT, region))
        assertEquals(0L, TracingWork.cells - before, "cells searched")
        return found.curves.map { curve ->
            assertIs<IntersectionCurve>(curve).also {
                (0..SAMPLES).map { at -> it.point(it.knots.last() * at / SAMPLES) }.forEach { p ->
                    val off = maxOf(abs(plane.signedDistance(p)), abs(torus.signedDistance(p)))
                    assertTrue(off <= 1e-9, "a curve's point at $p lies $off off a surface")
                }
            }
        }
    }

    @Test
    fun aPlaneNearlyAlongATorusCrossesItInOneLoopRoundTheAxis() {
        val curves = curvesOf(Plane(Frame.fromZ(Vec3(0.0, 0.0, MINOR - UNDER), Vec3(sin(LEAN), 0.0, cos(LEAN)))))
        assertEquals(1, curves.size)
        assertTrue(curves.all { it.period != null && it.knots.last() > PI * MAJOR }, "a loop most of the way round the axis and back")
    }

    @Test
    fun aPlaneAllButHoldingTheAxisCrossesTheTubeTwice() {
        val curves = curvesOf(Plane(Frame.fromZ(Vec3(0.0, BESIDE, 0.0), Vec3.Y)))
        assertEquals(2, curves.size)
        val round = curves.map { it.period ?: 0.0 }
        assertTrue(round.all { abs(it - 2 * PI * MINOR) <= 1e-2 }, "two circles of the tube, nearly: $round")
    }

    @Test
    fun aPlaneAslantThroughOneSideCrossesItInOneLoop() {
        val curves = curvesOf(Plane(Frame.fromZ(Vec3(MAJOR, 0.0, 0.0), Vec3(1.0, 0.0, 1.0).normalized())))
        assertEquals(1, curves.size)
    }

    @Test
    fun aPlaneAslantCrossesATorusNarrowerThanItsTubeClearOfItsAxis() {
        val plane = Plane(Frame.fromZ(Vec3(NARROW + MINOR, 0.0, 0.0), Vec3(1.0, 0.0, 1.0).normalized()))
        val curves = curvesOf(plane, Torus(Frame.WORLD, NARROW, MINOR))
        assertEquals(1, curves.size)
    }

    @Test
    fun aPlaneAlongTheAxisThroughTheTubeOnlyCrossesItInOneLoop() {
        val curves = curvesOf(Plane(Frame.fromZ(Vec3(0.0, MAJOR, 0.0), Vec3.Y)))
        assertEquals(1, curves.size)
        assertTrue(curves.all { it.period != null }, "a closed loop")
    }
}
