package dittocad.kernel.geometry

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
        assertNull(coneSection(taper, sheet.copy(net = bowed), fit))
        assertNull(coneSection(taper, strip(Vec3.ZERO, d = step + Vec3.Y), fit))
        assertNull(coneSection(taper, sheet.copy(weights = null), fit))
        assertNull(coneSection(taper, strip(step), fit))
    }

    @Test
    fun onlyTheNearbyPairIsAskedAndNoCellsAreTraced() {
        listOf(10, 1000).forEach { count ->
            val at = Vec3.Y * count.toDouble()
            val walls = (0..count).map { strip(at + Vec3.X * (20.0 * it)) }
            val boxes = BoxTree(walls.map { it.hull })
            val taper = cone(at)
            val region = walls.first().hull
            val cells = TracingWork.cells
            val pairs = TracingWork.meetings
            val answers = boxes.overlapping(region, fit.linear).map { intersect(taper, walls[it], fit, region) }
            assertEquals(2, assertIs<SurfaceIntersection.Curves>(answers.single()).curves.size)
            assertEquals(1L, TracingWork.meetings - pairs)
            assertEquals(cells, TracingWork.cells)
        }
    }
}
