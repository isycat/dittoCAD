package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SphereSectionTest {
    private val fit = Tolerance.DEFAULT
    private val radius = sqrt(18.0)
    private val step = Vec3(0.0, 4.0, 8.0)

    private fun ball(at: Vec3) = Sphere(Frame(at, Vec3.X, Vec3.Y), radius)

    private fun strip(at: Vec3, d: Vec3 = step): BSplineSurface {
        val points = listOf(Vec3(3.0, -3.0, 0.0), Vec3(6.0, 0.0, 0.0), Vec3(3.0, 3.0, 0.0))
        return BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            points.map { p -> listOf(at + p - d / 2.0, at + p + d / 2.0) },
            listOf(1.0, sqrt(0.5), 1.0).map { listOf(it, it) },
        )
    }

    @Test
    fun twoSectionsCrossWhereOneLineOfTheSweepTouchesTheSphere() {
        val at = Vec3(10000.0, 5.0, -17.0)
        val sphere = ball(at)
        for (d in listOf(step, -step)) {
            val wall = strip(at, d)
            val hit = assertIs<SurfaceIntersection.Curves>(intersect(wall, sphere, fit))
            assertTrue(hit.touching.isEmpty())
            assertEquals(2, hit.curves.size)
            val p = at + Vec3.X * radius
            assertTrue(hit.crossings.single().distanceTo(p) <= fit.linear)
            for (u in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
                val section = wall.point(Vec2(u, 0.5))
                val other = wall.point(Vec2(u, 0.5 - 2 * ((section - at) dot d) / (d dot d)))
                val points = hit.curves.map { assertIs<BSplineCurve>(it).point(u) }
                assertTrue(points.any { it.distanceTo(section) <= fit.linear })
                assertTrue(points.any { it.distanceTo(other) <= fit.linear })
                points.forEach { assertEquals(0.0, sphere.signedDistance(it), fit.linear) }
            }
        }
    }

    @Test
    fun endpointsAloneDoNotProveTheSectionOrItsReflection() {
        val at = Vec3.ZERO
        val sphere = ball(at)
        val sheet = strip(at)
        val bowed = sheet.net.mapIndexed { i, row -> if (i == 1) row.map { it + Vec3.X } else row }
        val skew = sheet.net.mapIndexed { i, row -> if (i == 1) listOf(row.first(), row.last() + Vec3.X) else row }
        assertNull(sphereSection(sphere, sheet.copy(net = bowed), fit))
        assertNull(sphereSection(sphere, sheet.copy(net = skew), fit))
        assertNull(sphereSection(sphere, sheet.copy(weights = null), fit))
        assertNull(sphereSection(sphere, strip(at, Vec3.Z), fit))
        assertNull(sphereSection(sphere, strip(at, Vec3.Y), fit))
        assertNull(sphereSection(sphere, strip(at + step), fit))
    }

    @Test
    fun aNearMissAtTheTangentIsNotACrossing() {
        val at = Vec3.ZERO
        val sphere = ball(at)
        val sheet = strip(at)
        val gap = fit.linear / 8.0
        assertNull(sphereSection(sphere.copy(radius = radius + gap), sheet, fit))
        assertNull(sphereSection(sphere.copy(radius = radius - gap), sheet, fit))
        val drift = Vec3.X * (fit.angular * step.length / 2.0)
        val tilted = sheet.net.mapIndexed { i, row -> if (i == 1) listOf(row.first() - drift / 2.0, row.last() + drift / 2.0) else row }
        assertNull(sphereSection(sphere, sheet.copy(net = tilted), fit))
    }

    @Test
    fun theSecondArcOfAnOffCentreSectionCrossesInsideItsSecondSpan() {
        val sphere = Sphere(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 5.0)
        val y = Vec3.Y * 4.0
        val x = Vec3.X * 4.0
        val d = -(Vec3.Y + Vec3.Z) * 4.0
        val points = listOf(-y, x - y, x, x + y, y).map { it - Vec3.Z * 3.0 }
        val wall = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 2.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            points.map { p -> listOf(p - d * 0.25, p + d * 0.75) },
            listOf(1.0, sqrt(0.5), 1.0, sqrt(0.5), 1.0).map { listOf(it, it) },
        )
        val region = Aabb(Vec3(0.0, -4.0, -4.0), Vec3(4.0, 4.0, -2.5))
        val hit = assertIs<SurfaceIntersection.Curves>(intersect(wall, sphere, fit, region))
        val at = Vec3(sqrt(7.0), 3.0, -3.0)
        assertTrue(hit.crossings.single().distanceTo(at) <= fit.linear)
        assertEquals(2, hit.curves.size)
        val ends = hit.curves.map { assertIs<BSplineCurve>(it).point(2.0) }
        assertTrue(ends.any { it.distanceTo(wall.point(Vec2(2.0, 0.25))) <= fit.linear })
        assertTrue(ends.any { it.distanceTo(wall.point(Vec2(2.0, 0.5))) <= fit.linear })
    }

    @Test
    fun aShortSweepCarriesBothBranchesOnlyInTheAskedBox() {
        val at = Vec3.ZERO
        val sphere = ball(at)
        val sheet = strip(at, step / 4.0)
        val region = Aabb(Vec3(3.0, -3.0, -0.5), Vec3(5.0, 3.0, 0.5))
        assertNull(sphereSection(sphere, sheet, fit))
        val hit = assertIs<SurfaceIntersection.Curves>(intersect(sphere, sheet, fit, region))
        assertEquals(2, hit.curves.size)
        assertTrue(hit.crossings.single().distanceTo(at + Vec3.X * radius) <= fit.linear)
        assertNull(sphereSection(sphere, sheet, fit, region.grown(1.0)))
    }

    @Test
    fun onlyTheNearbyPairIsAskedAndNeitherBranchIsTraced() {
        listOf(10, 1000).forEach { count ->
            val at = Vec3.Y * count.toDouble()
            val walls = (0..count).map { strip(at + Vec3.X * (20.0 * it)) }
            val boxes = BoxTree(walls.map { it.hull })
            val sphere = ball(at)
            val region = walls.first().hull
            val cells = TracingWork.cells
            val steps = TracingWork.walkSteps
            val pairs = TracingWork.meetings
            val answers = boxes.overlapping(region, fit.linear).map { intersect(sphere, walls[it], fit, region) }
            val hit = assertIs<SurfaceIntersection.Curves>(answers.single())
            assertEquals(2, hit.curves.size)
            assertTrue(hit.crossings.single().distanceTo(at + Vec3.X * radius) <= fit.linear)
            assertEquals(1L, TracingWork.meetings - pairs)
            assertEquals(cells, TracingWork.cells)
            assertEquals(steps, TracingWork.walkSteps)
        }
    }
}
