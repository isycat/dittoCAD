package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.bendAlong
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet's tube beside a wall a file wrote as a B-spline, bent sharply across the way the tube runs and hardly along it.
 * Where the wall and the face cross at a small angle the wall's bend across, over the sine of that angle, says that the
 * tube folds; the wall's bend along the tube says that it runs straight.
 */
class TubeAlongAStraightFoldTest {
    /** A fold about y, near enough a quarter round of radius [WALL] in [SPANS] spans, one end a little wider than the other. */
    private val wall = BSplineSurface(
        2,
        2,
        listOf(0.0, 0.0) + (0..SPANS).map { it.toDouble() / SPANS } + listOf(1.0, 1.0),
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        (0..SPANS + 1).map { it * PI / 2 / (SPANS + 1) }.map { turn ->
            listOf(-LONG to 1.0, 0.0 to 1.0, LONG to SWELL).map { (y, wide) ->
                Vec3(sin(turn) * WALL * wide, y, cos(turn) * WALL * wide)
            }
        },
    )
    private val off = wall.offset(if (wall.normal(MIDDLE).let { it.x + it.z } > 0.0) TUBE else -TUBE)

    /** The face beside the wall, leaning [LEAN] off it where the two offsets meet. */
    private val beside = off.point(MIDDLE).let { at ->
        val out = off.gradient(at).normalized().let { it - Vec3.Y * it.y }.normalized()
        val along = Vec3.Y cross out
        Plane(Frame.fromZ(at, out * cos(LEAN) + along * sin(LEAN)))
    }

    private val spine = assertIs<SurfaceIntersection.Curves>(
        intersect(beside, off, Tolerance.DEFAULT, Aabb(Vec3(-ROOM, -LONG, -ROOM), Vec3(ROOM, LONG, ROOM))),
    ).curves.filterIsInstance<IntersectionCurve>().minBy { it.point(it.parameter(off.point(MIDDLE))).distanceTo(off.point(MIDDLE)) }

    private val tube = Pipe(spine, TUBE, wall, 0.0)

    @Test
    fun theOffsetWallsBendAlongAWayHoldsWhatIsMeasured() {
        val steps = (1 until STEPS).map { it.toDouble() / STEPS }
        steps.forEach { u ->
            steps.forEach { v ->
                val p = off.point(Vec2(u, v))
                val normal = off.normal(Vec2(u, v))
                val across = (Vec3.Y - normal * (Vec3.Y dot normal)).normalized()
                (0 until TURNS).map { it * PI / TURNS }.forEach { turn ->
                    val way = across * cos(turn) + (normal cross across) * sin(turn)
                    val bound = off.bendAlong(listOf(way), p, REACH)
                    val turned = (off.gradient(p + way * NEAR).normalized() - off.gradient(p - way * NEAR).normalized()) / (2 * NEAR)
                    val bend = -(turned dot way)
                    assertTrue(turned.length <= bound.turning(0.0) + ROUGH, "turns ${turned.length}, bound ${bound.turning(0.0)} at $p")
                    assertTrue(bend in bound.low(0.0) - ROUGH..bound.high(0.0) + ROUGH, "bends $bend at $p")
                }
            }
        }
    }

    @Test
    fun aCutAcrossTheTubeIsFoundInFewCells() {
        val at = spine.point(spine.parameter(off.point(MIDDLE)))
        val square = Plane(Frame.fromZ(at, spine.derivative(spine.parameter(at)).normalized()))
        val along = off.bendAlong(listOf(spine.derivative(spine.parameter(at))), at, REACH)
        assertTrue(off.curvatureBound(at, REACH) / sin(LEAN) > 1.0 / TUBE, "the wall's bend across says the tube folds")
        assertTrue(maxOf(along.high(0.0), -along.low(0.0)) / sin(LEAN) < 1.0 / LONG, "its bend along says it runs all but straight")
        val room = Vec3(1.0, 1.0, 1.0) * (2 * TUBE)
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(square, tube, Tolerance.DEFAULT, Aabb(at - room, at + room)))
        val cells = TracingWork.cells - before
        assertTrue(met.curves.isNotEmpty(), "the plane cuts the tube")
        assertTrue(cells <= FEW, "$cells cells")
    }

    private companion object {
        const val WALL = 1.0
        const val SPANS = 8
        const val TUBE = 0.5
        const val LONG = 3.0
        const val SWELL = 1.02
        const val LEAN = 0.2
        const val ROOM = 2.5
        const val STEPS = 6
        const val TURNS = 8
        const val REACH = 0.01
        const val NEAR = 1e-4
        const val ROUGH = 1e-4

        /** 7,441 on 2026-12-24; without the bend along the tube the search gives up after 200,000. */
        const val FEW = 10_000L
        val MIDDLE = Vec2(0.5, 0.5)
    }
}
