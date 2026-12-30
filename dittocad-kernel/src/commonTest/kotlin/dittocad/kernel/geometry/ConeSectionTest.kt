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

class ConeSectionTest {
    private val fit = Tolerance.DEFAULT
    private val radius = sqrt(18.0)
    private val step = Vec3(1.0, 0.0, 2.0)

    private fun cone(at: Vec3) = Cone(Frame(at, Vec3.X, Vec3.Y), radius, 0.5)

    private fun strip(at: Vec3, side: Double = 1.0, d: Vec3 = step): BSplineSurface {
        val points = listOf(Vec3(3.0 * side, -3.0, 0.0), Vec3(6.0 * side, 0.0, 0.0), Vec3(3.0 * side, 3.0, 0.0))
        val net = points.map { p -> listOf(at + p - d * 0.25, at + p + d * 0.75) }
        return BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            net,
            listOf(1.0, sqrt(0.5), 1.0).map { listOf(it, it) },
        )
    }

    @Test
    fun theConeCutsTheWholeSectionAndTouchesOneRuling() {
        val at = Vec3(10000.0, 5.0, -17.0)
        val wall = strip(at)
        val taper = cone(at)
        val met = assertIs<SurfaceIntersection.Curves>(intersect(wall, taper, fit))
        val section = assertIs<BSplineCurve>(met.curves.single { it !in met.touching })
        val line = assertIs<Line>(met.touching.single())
        assertTrue(line in met.curves)
        assertTrue((line.direction cross step).length < fit.angular)
        assertTrue(met.crossings.single().distanceTo(at + Vec3.X * radius) < fit.linear)
        listOf(0.0, 0.25, 0.5, 0.75, 1.0).forEach { t ->
            val p = section.point(t)
            assertEquals(0.0, taper.signedDistance(p), fit.linear)
            assertTrue(p.distanceTo(wall.point(Vec2(t, 0.25))) < fit.linear)
            assertTrue(line.point((t - 0.25) * step.length).distanceTo(wall.point(Vec2(0.5, t))) < fit.linear)
        }
    }

    @Test
    fun theOppositeSideHasNoTouchingLine() {
        val met = assertIs<SurfaceIntersection.Curves>(intersect(cone(Vec3.ZERO), strip(Vec3.ZERO, -1.0), fit))
        assertIs<BSplineCurve>(met.curves.single())
        assertTrue(met.touching.isEmpty())
        assertTrue(met.crossings.isEmpty())
    }

    @Test
    fun matchingEndsDoNotProveASectionAndAnObliqueSweepCanMeetTwice() {
        val taper = cone(Vec3.ZERO)
        val sheet = strip(Vec3.ZERO)
        val bowed = sheet.net.mapIndexed { i, row -> if (i == 1) row.map { it + Vec3.X } else row }
        assertNull(coneSection(taper, sheet.copy(net = bowed), fit, null))
        assertNull(coneSection(taper, strip(Vec3.ZERO, d = step + Vec3.Y), fit, null))
        assertNull(coneSection(taper, sheet.copy(weights = null), fit, null))
        assertNull(coneSection(taper, strip(step), fit, null))
    }

    @Test
    fun aLongSweepAwayFromTheApexMeetsTheSectionInEitherDirection() {
        val at = Vec3.ZERO
        val taper = cone(at)
        val wall = strip(at, d = step * (2 * radius))
        for (sheet in listOf(wall, wall.copy(net = wall.net.map { it.reversed() }))) {
            val hit = assertIs<SurfaceIntersection.Curves>(intersect(taper, sheet, fit))
            val section = assertIs<BSplineCurve>(hit.curves.single { it !in hit.touching })
            val line = assertIs<Line>(hit.touching.single())
            val p = at + Vec3.X * radius
            assertTrue(hit.crossings.single().distanceTo(p) <= fit.linear)
            assertTrue(section.point(0.5).distanceTo(p) <= fit.linear)
            assertTrue((line.direction cross step).length <= fit.angular)
        }
        val apex = strip(at, d = step * (4 * radius))
        assertNull(coneSection(taper, apex, fit, null))
        assertNull(coneSection(taper, apex.copy(net = apex.net.map { it.reversed() }), fit, null))
    }

    @Test
    fun aSweepPastTheApexNeedsABoxOnThePositiveSide() {
        val at = Vec3.ZERO
        val taper = cone(at)
        val wall = strip(at, d = step * (5 * radius))
        val region = Aabb(Vec3(-radius, -radius, -radius), Vec3(radius, radius, radius))
        val apex = at - Vec3.Z * (radius / taper.slope)
        val hit = assertIs<SurfaceIntersection.Curves>(intersect(wall, taper, fit, region))
        val p = at + Vec3.X * radius
        assertTrue(hit.crossings.single().distanceTo(p) <= fit.linear)
        assertIs<Line>(hit.touching.single())
        assertNull(coneSection(taper, wall, fit, region.including(apex)))
        assertNull(coneSection(taper, wall, fit, wall.hull))
        assertNull(coneSection(taper, wall, fit, null))
    }

    @Test
    fun onlyTheNearbyPairIsAskedAndNoCellsAreTraced() {
        listOf(step, step * (2 * radius), step * (5 * radius)).forEach(::nearby)
    }

    private fun nearby(sweep: Vec3) {
        listOf(10, 1000).forEach { count ->
            val at = Vec3.Y * count.toDouble()
            val walls = (0..count).map { strip(at + Vec3.X * (40.0 * it), d = sweep) }
            val boxes = BoxTree(walls.map { it.hull })
            val taper = cone(at)
            val region = if (sweep == step) walls.first().hull else Aabb(at, at + Vec3(radius, radius, radius))
            val cells = TracingWork.cells
            val pairs = TracingWork.meetings
            val answers = boxes.overlapping(region, fit.linear).map { intersect(taper, walls[it], fit, region) }
            assertEquals(2, assertIs<SurfaceIntersection.Curves>(answers.single()).curves.size)
            assertEquals(1L, TracingWork.meetings - pairs)
            assertEquals(cells, TracingWork.cells)
        }
    }
}
