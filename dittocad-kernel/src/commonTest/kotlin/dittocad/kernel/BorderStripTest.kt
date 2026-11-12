package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PIECES = 6
private const val TWIST = 0.8
private const val WIDE = 2.0
private const val NARROW = 0.3

/** The strip's span across, as a file writes a strip that is a small part of a wider ruled surface. */
private val ACROSS = listOf(0.65, 0.65, 0.70, 0.70)
private const val MIDDLE = 0.675

/** How far out along its lines a point is taken past the strip's border. */
private const val OUT = 0.25
private const val BORDER_SAMPLES = 4000
private const val CURVE_SAMPLES = 400

/** A step for a slope read from two distances, and how nearly the slope found must agree with it. */
private const val NUDGE = 1e-6
private const val SLOPE_AGREES = 1e-6

private const val TURNS = 6
private const val PIECES_A_TURN = 12
private const val LAND_RADIUS = 3.25
private const val LEAD = 3.5
private const val LAND_WIDTH = 2.8

/**
 * The land of a coarse thread about z: a band [LAND_WIDTH] wide along the axis, winding [TURNS] turns, its lines straight
 * along the axis. Past each border its slope carried on is the slope the next turn carries back, to a cubic's error.
 */
private fun threadLand(): BSplineSurface {
    val low = (0 until TURNS * PIECES_A_TURN + 3).map { i ->
        val angle = 2 * PI * i / PIECES_A_TURN
        Vec3(LAND_RADIUS * cos(angle), LAND_RADIUS * sin(angle), LEAD * i / PIECES_A_TURN)
    }
    return BSplineSurface(1, 3, ACROSS, cubicKnots(TURNS * PIECES_A_TURN), listOf(low, low.map { it + Vec3.Z * LAND_WIDTH }))
}

/**
 * A ruled strip between two wavy cubics, the second turning about the first by [TWIST] a control point: its lines are
 * not square to its borders, and its normal turns along them, as on a file's strip beside a swept cut.
 */
private fun strip(width: Double): BSplineSurface {
    val low = (0 until PIECES + 3).map { i -> Vec3(i * 2.0, sin(i * 0.7) * 1.5, 0.0) }
    val high = low.mapIndexed { i, at -> at + Vec3(0.3 * cos(i * 0.9), sin(i * TWIST) * width, cos(i * TWIST) * width) }
    return BSplineSurface(1, 3, ACROSS, cubicKnots(PIECES), listOf(low, high))
}

/**
 * A curve where a plane crosses a strip is followed a little past the strip's border, where the strip's distance is
 * from its slope carried on. A file's solid lost its curve there: the nearest point of a strip whose lines lean along
 * its border was not the nearest, and the distance's slope left out how the normal turns along the border.
 */
class BorderStripTest {
    /** Points past the high border of [strip], each out along the strip's own line from a point of the border. */
    private fun pastBorder(strip: BSplineSurface): List<Vec3> = listOf(0.7, 2.07, 3.3, 4.6).map { v ->
        val on = Vec2(ACROSS.last(), v)
        strip.point(on) + strip.derivatives(on).first.normalized() * OUT + strip.normal(on) * (OUT / 10)
    }

    @Test
    fun thePointNearestPastABorderTheLinesLeanAlongIsTheNearestOfTheBorder() {
        listOf(WIDE, NARROW).forEach { width ->
            val strip = strip(width)
            pastBorder(strip).forEach { p ->
                val found = strip.point(strip.parameters(p)).distanceTo(p)
                val least = (0..BORDER_SAMPLES).minOf {
                    strip.point(Vec2(ACROSS.last(), PIECES.toDouble() * it / BORDER_SAMPLES)).distanceTo(p)
                }
                assertTrue(found <= least, "width $width: found $found from $p, the border comes within $least")
            }
        }
    }

    @Test
    fun theSlopeOfTheDistancePastABorderIsTheOneItsDistancesShow() {
        listOf(WIDE, NARROW).forEach { width ->
            val strip = strip(width)
            pastBorder(strip).forEach { p ->
                assertTrue(strip.beyond(p) > OUT / 2, "the point lies past the border")
                val slope = strip.gradient(p)
                listOf(Vec3.X, Vec3.Y, Vec3.Z).forEach { axis ->
                    val shown = (strip.signedDistance(p + axis * NUDGE) - strip.signedDistance(p - axis * NUDGE)) / (2 * NUDGE)
                    assertEquals(shown, slope dot axis, SLOPE_AGREES, "width $width along $axis at $p")
                }
            }
        }
    }

    @Test
    fun aCurveAcrossATwistedStripIsFoundAllAlongItPastTheBorderToo() {
        listOf(Triple(WIDE, 4.6, 1.3), Triple(NARROW, 1.9, 0.4)).forEach { (width, v, lean) ->
            val strip = strip(width)
            val normal = Vec3(cos(lean) * cos(1.0), cos(lean) * sin(1.0), sin(lean))
            val plane = Plane(Frame.fromZ(strip.point(Vec2(MIDDLE, v)), normal))
            val met = intersect(plane, strip, Tolerance.DEFAULT, strip.box) as SurfaceIntersection.Curves
            val curves = met.curves.filterIsInstance<IntersectionCurve>()
            assertTrue(curves.isNotEmpty(), "the plane crosses the strip")
            curves.forEach { curve ->
                val points = (0..CURVE_SAMPLES).map { curve.point(curve.knots.last() * it / CURVE_SAMPLES) }
                assertTrue(points.any { strip.beyond(it) > 0.0 }, "the curve is followed past the border")
                points.forEach { assertTrue(abs(plane.signedDistance(it)) + abs(strip.signedDistance(it)) < 1e-9, "$it lies on both") }
            }
        }
    }

    /**
     * A plane along a thread's axis meets its land once a turn each side. A file's thread lost its curve between two
     * turns: followed past one turn's border it was carried over the gap onto the next turn's slope, where the nearest
     * point of the land jumps from one turn to the other and the curve has no point.
     */
    @Test
    fun aCurveAlongAThreadsLandEndsInTheGapBetweenItsTurns() {
        val land = threadLand()
        val plane = Plane(Frame.fromZ(Vec3(LAND_RADIUS / 3, 0.0, 0.0), Vec3.X))
        val met = intersect(plane, land, Tolerance.DEFAULT, land.box) as SurfaceIntersection.Curves
        val curves = met.curves.filterIsInstance<IntersectionCurve>()
        assertTrue(curves.size >= 2 * (TURNS - 1), "the plane crosses every turn twice: ${curves.size} curves")
        curves.forEach { curve ->
            val points = (0..CURVE_SAMPLES).map { curve.point(curve.knots.last() * it / CURVE_SAMPLES) }
            points.forEach { assertTrue(abs(plane.signedDistance(it)) + abs(land.signedDistance(it)) < 1e-9, "$it lies on both") }
            val along = points.map { land.parameters(it).y }
            assertTrue(along.max() - along.min() < PIECES_A_TURN / 2, "a curve keeps to one turn: ${along.min()}..${along.max()}")
        }
    }
}
