package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Border
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.ranOnTo
import dittocad.kernel.geometry.widened
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A fillet a file holds as a B-spline surface ends at its rails, and past them runs on straight. A fillet beside it
 * that comes off leaves faces to meet it again past a rail, where the ball that rolled it would have gone on: widened,
 * the surface is the file's own over its span and the ball's arc beyond (regression case 425, the door stop's radius 8
 * fillets under its radius 1 ones).
 */
class BSplineWideningTest {
    /** A quarter of a round of 8 about the y axis, 30 long, as a file fits one: one cubic across, from x to z. */
    private fun fitted(): BSplineSurface {
        val handle = RADIUS * 4.0 / 3.0 * tan(QUARTER / 4.0)
        val arc = listOf(Vec3(RADIUS, 0.0, 0.0), Vec3(RADIUS, 0.0, handle), Vec3(handle, 0.0, RADIUS), Vec3(0.0, 0.0, RADIUS))
        val clamped = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        return BSplineSurface(3, 3, clamped, clamped, List(4) { i -> arc.map { it + Vec3.Y * (LENGTH * i / 3.0) } })
    }

    /** 1 where [surface]'s normal at the middle of its border points at the y axis, -1 where it points away. */
    private fun inward(surface: BSplineSurface, v: Double): Double {
        val uv = Vec2((surface.spanU.start + surface.spanU.endInclusive) / 2, v)
        val at = surface.point(uv)
        return if ((Vec3(0.0, at.y, 0.0) - at) dot surface.normal(uv) > 0.0) 1.0 else -1.0
    }

    private fun turnOf(point: Vec3): Double = atan2(point.z, point.x)

    @Test
    fun aBallRunsStraightAlongTheRoundedRibEvenJustPastItsEnds() {
        val fit = Tolerance.DEFAULT.linear
        val rib = fitted()
        val by = fit * 1.5
        val at = 0.37
        val first = rib.point(Vec2(0.0, at)) - Vec3.Y * by
        val last = rib.point(Vec2(1.0, at)) + Vec3.Y * by
        val longer = assertNotNull(rib.ranOnTo(listOf(first, last), fit))
        val centres = OffsetSurface(longer, 1.0)
        listOf(-by / LENGTH to first, 1.0 + by / LENGTH to last).forEach { (u, point) ->
            val uv = Vec2(u, at)
            assertTrue(longer.point(uv).distanceTo(point) <= fit)
            assertTrue(centres.derivatives(uv).first.distanceTo(Vec3.Y * LENGTH) <= fit)
        }
    }

    @Test
    fun carryingOneRibPastItsEndOnlyReadsThatRib() {
        val counts = listOf(10, 1000).map { count ->
            val ribs = List(count) { fitted() }
            val rib = ribs.last()
            val fit = Tolerance.DEFAULT.linear
            val end = rib.point(Vec2(1.0, 0.5)) + Vec3.Y * (fit * 1.5)
            val longer = assertNotNull(rib.ranOnTo(listOf(end), fit))
            val centres = OffsetSurface(longer, 1.0)
            centres.derivatives(Vec2(longer.spanU.endInclusive, 0.5))
            ribs.sumOf { it.evaluations } + longer.evaluations
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun pastItsRailItGoesOnRoundTheBallAndOverItsSpanIsUnchanged() {
        val file = fitted()
        listOf(true, false).forEach { atEnd ->
            val rail = if (atEnd) file.spanV.endInclusive else file.spanV.start
            val wider = assertNotNull(file.widened(Border(alongU = false, atEnd = atEnd), RADIUS, inward(file, rail), REACH))
            val grid = (0..STEPS).map { it.toDouble() / STEPS }
            grid.forEach { u ->
                grid.forEach { v ->
                    assertTrue(wider.point(Vec2(u, v)).distanceTo(file.point(Vec2(u, v))) <= SAME, "the file's own point at $u, $v")
                }
            }
            val far = if (atEnd) wider.spanV.endInclusive else wider.spanV.start
            assertTrue(abs(far - rail) > 0.0, "it is wider")
            grid.forEach { u ->
                grid.drop(1).forEach { step ->
                    val point = wider.point(Vec2(u, rail + (far - rail) * step))
                    assertEquals(RADIUS, hypot(point.x, point.z), ON_BALL, "on the ball at $u, $step past the rail")
                    assertEquals(LENGTH * u, point.y, ON_BALL, "square to the rail at $u, $step")
                }
                val turned = turnOf(wider.point(Vec2(u, far))) - turnOf(file.point(Vec2(u, rail)))
                assertEquals(if (atEnd) REACH / RADIUS else -REACH / RADIUS, turned, ON_BALL, "as far round as asked at $u")
            }
        }
    }

    @Test
    fun alongKnotsWhoseMiddleFallsAHairOutsideTheSpanStillWiden() {
        // A run-on wall's knots: the middle of the first three, worked out, is a hair below the first.
        val start = -1.9834245269599173
        val file = fitted().let { it.copy(knotsU = it.knotsU.map { knot -> knot + start }) }
        assertTrue((start + start + start) / 3 < start, "the middle falls outside")
        val rail = file.spanV.endInclusive
        val wider = assertNotNull(file.widened(Border(alongU = false, atEnd = true), RADIUS, inward(file, rail), REACH))
        val point = wider.point(Vec2(start + 0.5, wider.spanV.endInclusive))
        assertEquals(RADIUS, hypot(point.x, point.z), ON_BALL, "on the ball past the rail")
    }

    @Test
    fun aSurfaceThatIsNotAPlainCubicAcrossIsLeftAlone() {
        val file = fitted()
        val weighted = file.copy(weights = List(4) { List(4) { 1.0 } })
        assertNull(weighted.widened(Border(alongU = false, atEnd = true), RADIUS, 1.0, REACH), "a rational surface")
        val straight = BSplineSurface(3, 1, file.knotsU, listOf(0.0, 0.0, 1.0, 1.0), file.net.map { listOf(it.first(), it.last()) })
        assertNull(straight.widened(Border(alongU = false, atEnd = true), RADIUS, 1.0, REACH), "one that is straight across")
    }

    private companion object {
        const val RADIUS = 8.0
        const val LENGTH = 30.0
        const val REACH = 2.0
        const val QUARTER = kotlin.math.PI / 2
        const val STEPS = 8
        const val SAME = 1e-12
        const val ON_BALL = 1e-8
    }
}
