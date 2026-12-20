package dittocad.kernel

import dittocad.kernel.construct.RulingSection
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RulingSectionTest {
    @Test
    fun aPlaneCutsTheTwoStraightRowsInARationalGraph() {
        val ks = listOf(0.0, 0.0, 1.0, 1.0)
        val knots = listOf(0.0, 0.0, 0.5, 1.0, 1.0)
        val xs = listOf(0.0, 0.5, 1.0)
        val a = xs.map { Vec3(it, 0.0, 0.0) }
        val b = xs.map { Vec3(it, 2.0 + it, 1.0) }
        val ruled = BSplineSurface(1, 1, ks, knots, listOf(a, b))
        val strip = assertNotNull(RulingSection.from(ruled, a.first(), a.last(), Tolerance.DEFAULT))
        val curve = assertNotNull(strip.section(Vec3.Y) { it.y - 1.0 })
        listOf(0.0, 0.125, 0.5, 0.625, 1.0).forEach { t ->
            val p = curve.point(t)
            assertNear(t, p.x)
            assertNear(1.0, p.y)
            assertNear(1.0 / (2.0 + t), p.z)
        }
        assertNull(strip.section(Vec3.X) { it.x - 0.5 })
    }

    @Test
    fun cubicRulingsRetainTheirBowWhenCut() {
        val ks = List(4) { 0.0 } + List(4) { 1.0 }
        val linear = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = listOf(0.0, 1.0, -1.0, 0.0).mapIndexed { i, bow ->
            listOf(Vec3(0.0, bow, i / 3.0), Vec3(1.0, bow, i / 3.0))
        }
        val surface = BSplineSurface(3, 1, ks, linear, rows)
        val strip = assertNotNull(RulingSection.from(surface, Vec3.ZERO, Vec3.X, Tolerance.DEFAULT))
        val curve = assertNotNull(strip.section(Vec3.Z) { it.z - 0.25 })
        val p = curve.point(0.5)
        assertNear(0.5, p.x)
        assertNear(3.0 * 0.25 * 0.75 * 0.5, p.y)
        assertNear(0.25, p.z)
    }
}
