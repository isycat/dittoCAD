package dittocad.kernel.geometry

import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SweptPlaneSectionTest {
    private val fit = Tolerance.DEFAULT
    private val plane = Plane(Frame.fromZ(Vec3.Z * 0.5, Vec3(-0.25, 0.0, 1.0)))
    private val step = Vec3(0.5, -0.25, 1.0)

    private fun strip(at: Vec3): BSplineSurface {
        val points = listOf(at, at + Vec3(1.0, 1.0, 0.0), at + Vec3.X * 2.0)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = points.mapIndexed { i, p -> listOf(p, p + step * (2.0 + i)) }
        val weights = listOf(1.0, 0.75, 1.0).map { listOf(it, it) }
        return BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
    }

    private fun checkSection(strip: BSplineSurface, answer: SurfaceIntersection) {
        val curve = assertIs<BSplineCurve>(assertIs<SurfaceIntersection.Curves>(answer).curves.single())
        assertEquals(strip.knotsU, curve.knots)
        assertEquals(strip.weights?.map { it.first() }, curve.weights)
        for (u in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
            val low = strip.point(Vec2(u, 0.0))
            val high = strip.point(Vec2(u, 1.0))
            val v = plane.signedDistance(low) / (plane.signedDistance(low) - plane.signedDistance(high))
            assertTrue(strip.point(Vec2(u, v)).distanceTo(curve.point(u)) <= fit.linear)
            assertTrue(abs(plane.signedDistance(curve.point(u))) <= fit.linear)
        }
    }

    @Test
    fun aPlaneCrossingEveryLineOfAnOpenSweepKeepsItsRationalProfile() {
        val wall = strip(Vec3.ZERO)
        checkSection(wall, intersect(plane, wall, fit, wall.hull))
        checkSection(wall, intersect(wall, plane, fit, wall.hull))
    }

    @Test
    fun clippedOrSkewRulingsDoNotGiveAWholeSection() {
        val wall = strip(Vec3.ZERO)
        val clipped = Plane(Frame.fromZ(Vec3.Z * 2.5, Vec3.Z))
        assertNull(sweepAcross(clipped, wall, fit))
        val skew = wall.net.mapIndexed { i, row ->
            if (i == 1) listOf(row.first(), row.last() + Vec3.Y * (fit.linear / 2)) else row
        }
        assertNull(sweepAcross(plane, wall.copy(net = skew), fit))
        val varied = wall.weights.orEmpty().mapIndexed { i, row ->
            if (i == 1) listOf(row.first(), row.last() + fit.angular) else row
        }
        assertNull(sweepAcross(plane, wall.copy(weights = varied), fit))
    }

    @Test
    fun aContinuousProfileCanCrossAKnotWithEitherParameterAlongTheSweep() {
        val wall = strip(Vec3.ZERO)
        val longer = wall.copy(
            knotsU = listOf(0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0),
            net = wall.net + listOf(wall.net.last().map { it + Vec3.X }),
            weights = wall.weights.orEmpty() + listOf(listOf(1.0, 1.0)),
        )
        val turned = BSplineSurface(
            longer.degreeV,
            longer.degreeU,
            longer.knotsV,
            longer.knotsU,
            longer.net.first().indices.map { j -> longer.net.map { it[j] } },
            longer.weights?.let { w -> w.first().indices.map { j -> w.map { it[j] } } },
        )
        checkSection(longer, intersect(plane, longer, fit, longer.hull))
        checkSection(longer, intersect(plane, turned, fit, turned.hull))
        val back = longer.copy(net = longer.net.map { it.reversed() })
        checkSection(back, intersect(plane, back, fit, back.hull))
    }

    @Test
    fun aClosedOrFoldedSectionDoesNotBecomeAnOpenBranch() {
        val wall = strip(Vec3.ZERO)
        val (start, middle, end) = wall.net
        assertNull(sweepAcross(plane, wall.copy(net = listOf(start, middle, start)), fit))
        val shifted = start.map { it + step * 0.25 }
        assertNull(sweepAcross(plane, wall.copy(net = listOf(start, middle, shifted)), fit))
        val halfway = start.zip(end) { a, b -> (a + b) / 2.0 }
        assertNull(sweepAcross(plane, wall.copy(net = listOf(start, end, halfway)), fit))
    }

    @Test
    fun aSectionCanTurnPastAHalfCircleWithoutDoublingBack() {
        val x = Vec3.X
        val y = Vec3.Y
        val circle = listOf(x, x + y, y, y - x, -x, -x - y, -y)
        val wall = strip(Vec3.ZERO).copy(
            knotsU = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.75, 0.75, 1.0, 1.0, 1.0),
            net = circle.map { listOf(it, it + step * 2.0) },
            weights = circle.indices.map { i -> List(2) { if (i % 2 == 0) 1.0 else sqrt(0.5) } },
        )
        checkSection(wall, intersect(plane, wall, fit, wall.hull))
        val turningBack = wall.net.mapIndexed { i, row -> if (i == 4) wall.net[2] else row }
        assertNull(sweepAcross(plane, wall.copy(net = turningBack), fit))
    }

    @Test
    fun aJumpInTheProfileOrASecondSpanAlongTheSweepNeedsTracing() {
        val wall = strip(Vec3.ZERO)
        val split = wall.copy(
            knotsU = List(3) { 0.0 } + List(3) { 0.5 } + List(3) { 1.0 },
            net = wall.net + wall.net.map { row -> row.map { it + Vec3.X * 3.0 } },
            weights = null,
        )
        assertNull(sweepAcross(plane, split, fit))
        val broken = wall.copy(
            knotsV = listOf(0.0, 0.0, 0.5, 1.0, 1.0),
            net = wall.net.map { (a, b) -> listOf(a, b + step, b) },
            weights = null,
        )
        assertNull(sweepAcross(plane, broken, fit))
        val extended = wall.copy(knotsU = listOf(-1.0, 0.0, 0.0, 1.0, 1.0, 2.0))
        assertNull(sweepAcross(plane, extended, fit))
    }

    @Test
    fun aPlaneNearlyParallelToTheSweepDoesNotGiveASectionBelowAngularResolution() {
        val shallow = fit.copy(angular = 1e-5)
        val cutting = Plane(Frame.fromZ(Vec3.Z, Vec3.Y + Vec3.Z * (shallow.angular / 2)))
        val net = listOf(Vec3.ZERO, Vec3.X, Vec3.X * 2.0).map { listOf(it, it + Vec3.Z * 2.0) }
        val wall = strip(Vec3.ZERO).copy(net = net)
        assertNull(sweepAcross(cutting, wall, shallow))
    }

    @Test
    fun aSlantedSectionHasNoSearchOrWalkThroughTheOtherWalls() {
        for (count in listOf(10, 1000)) {
            val walls = (count..2 * count).map { strip(Vec3.Y * (it * 4.0)) }
            val tree = BoxTree(walls.map { it.hull })
            val region = walls.first().hull
            val cells = TracingWork.cells
            val walked = TracingWork.walkSteps
            val pairs = TracingWork.meetings
            val answers = tree.overlapping(region, fit.linear).map { intersect(plane, walls[it], fit, region) }
            checkSection(walls.first(), answers.single())
            assertEquals(1L, TracingWork.meetings - pairs)
            assertEquals(cells, TracingWork.cells)
            assertEquals(walked, TracingWork.walkSteps)
        }
    }
}
