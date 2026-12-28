package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet's tube round a traced path, the loop a ball makes on an upright round, whole or cut off open. Whether the tube
 * keeps clear of a cell of a search is told from the path's stored chords, with no foot sought on the path itself, which
 * is worked from both the path's surfaces at every step.
 */
class TubeClearOfACellWorkTest {
    private val upright = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), UPRIGHT)
    private val ball = Sphere(Frame(Vec3(UPRIGHT, 0.0, 0.0), Vec3.X, Vec3.Y), BALL)

    private val met = assertIs<SurfaceIntersection.Curves>(intersect(upright, ball, Tolerance.DEFAULT))
    private val loop = met.curves.filterIsInstance<IntersectionCurve>().first()

    private val whole = Pipe(loop, TUBE, upright, 0.0)
    private val open = Pipe(loop.between(0.0, loop.trace.lengths.last() / 3), TUBE, upright, 0.0)

    @Test
    fun aCellNearTheTubeReusesItsNearestChordForTheFoot() {
        for (tube in listOf(whole, open)) {
            val path = tube.spine as IntersectionCurve
            val start = TraceWork.footSteps
            for (i in 1 until GRID) {
                val point = tube.point(Vec2(path.knots.last() * i / GRID, STEP * i))
                assertTrue(!tube.clearOf(point, TUBE))
                val before = TraceWork.chordsRead
                val uv = tube.parameters(point)
                assertEquals(0L, TraceWork.chordsRead - before)
                assertTrue(tube.point(uv).distanceTo(point) <= Tolerance.DEFAULT.linear)
            }
            assertTrue(TraceWork.footSteps > start)
        }
    }

    @Test
    fun trimmingPastTheSeamKeepsTheOriginalKnotsAndBends() {
        val trace = loop.trace
        val period = requireNotNull(loop.period)
        val start = trace.knots.last()
        val end = period + trace.knots[1]
        val part = loop.between(start, end).trace
        assertEquals(3, part.points.size)
        assertEquals(trace.points.first(), part.points[1])
        assertEquals(trace.numbers.curvatureOf(trace.pieces.lastIndex), part.numbers.curvatureOf(0))
        assertEquals(trace.numbers.curvatureOf(0), part.numbers.curvatureOf(1))
    }

    @Test
    fun aBallToldClearHoldsNoPointOfTheTube() {
        assertEquals(null, (open.spine as IntersectionCurve).period, "part of the path is open")
        listOf(whole, open).forEach { tube ->
            val steps = (-GRID..GRID).map { it * STEP }
            val places = steps.flatMap { x -> steps.flatMap { y -> steps.map { z -> Vec3(UPRIGHT + x, y, z) } } }
            val before = TraceWork.footSteps
            val told = places.map { p -> p to WITHIN.filter { tube.clearOf(p, it) } }
            assertEquals(0L, TraceWork.footSteps - before, "steps to feet on the path")
            var clear = 0
            told.forEach { (p, clearOf) ->
                val away = abs(tube.signedDistance(p))
                clear += WITHIN.count { away > it }
                clearOf.forEach { assertTrue(away > it, "$p is $away from the tube, told clear by $it") }
            }
            val share = told.sumOf { it.second.size }.toDouble() / clear
            assertTrue(share >= MOSTLY, "$share of the balls clear of the tube are told so")
        }
    }

    @Test
    fun aSearchSeeksFeetOnlyForCellsNearTheTube() {
        val plane = Plane(Frame(Vec3(UPRIGHT, 0.3, 0.0), Vec3(1.0, 0.2, 0.0).normalized(), Vec3(0.0, 0.1, 1.0).normalized()))
        val (cells, steps) = TracingWork.cells to TraceWork.footSteps
        val region = Aabb(Vec3(UPRIGHT - ROOM, -ROOM, -ROOM), Vec3(UPRIGHT + ROOM, ROOM, ROOM))
        val met = assertIs<SurfaceIntersection.Curves>(intersect(plane, whole, Tolerance.DEFAULT, region))
        val (asked, stepped) = TracingWork.cells - cells to TraceWork.footSteps - steps
        assertTrue(met.curves.isNotEmpty(), "the plane cuts the tube")
        assertTrue(stepped < asked, "$stepped steps to feet for $asked cells: a cell clear of the tube takes none")
    }

    private companion object {
        const val UPRIGHT = 6.0
        const val BALL = 2.0
        const val TUBE = 0.5
        const val ROOM = 4.0
        const val GRID = 8
        const val STEP = 0.37
        val WITHIN = listOf(0.05, 0.2, 0.6)
        const val MOSTLY = 0.9
    }
}
