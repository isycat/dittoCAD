package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.forgetKeptEvaluations
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

class SplineScalarTest {
    private val tangent = Vec3(-0.2, 0.9, 0.3)

    private fun patch(rational: Boolean): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = List(3) { i -> List(3) { j -> Vec3(i * 1.3, j + i * 0.2, (i - j) * (i - j) * 0.5) } }
        val weights = List(3) { i -> List(3) { j -> 1.0 + i * 0.4 + j * 0.1 } }.takeIf { rational }
        return BSplineSurface(2, 2, knots, knots, net, weights)
    }

    @Test
    fun signedDistanceAndRateKeepTheVectorResultsToTheLastBit() {
        for (rational in listOf(false, true)) {
            val surface = patch(rational)
            for (p in listOf(Vec3(1.3, 0.1, 0.5), Vec3(-0.5, 1.0, -0.5), Vec3(1.2, 2.4, 0.0))) {
                val uv = surface.parameters(p)
                val (du, dv) = surface.derivatives(uv)
                val cross = du cross dv
                val rate = ((tangent cross dv) dot cross) / (cross dot cross)
                val distance = (p - surface.point(uv)) dot surface.normal(uv)
                assertEquals(rate.toBits(), surface.uRate(uv, tangent).toBits())
                assertEquals(distance.toBits(), surface.signedDistance(p).toBits())
            }
        }
    }

    @Test
    fun aGradientBeyondEachSideFollowsThatSide() {
        val surface = patch(true)
        val p = Vec3(1.3, 0.1, 0.5)
        for (uv in listOf(Vec2(0.0, 0.4), Vec2(1.0, 0.6), Vec2(0.2, 0.0), Vec2(0.7, 1.0))) {
            val at = surface.curved(uv)
            val uEnd = uv.x == 0.0 || uv.x == 1.0
            val along = if (uEnd) at.dv else at.du
            val across = if (uEnd) at.du else at.dv
            val bend = if (uEnd) at.dvv else at.duu
            val offset = p - at.point
            val normal = (at.du cross at.dv).normalized()
            val e = along dot along
            val f = along dot across
            val g = across dot across
            val a = offset dot along
            val b = offset dot across
            val u = (g * a - f * b) / (e * g - f * f)
            val v = (e * b - f * a) / (e * g - f * f)
            val turned = -(u * (normal dot bend) + v * (normal dot at.duv))
            val expected = normal + along * (turned / (e - (offset dot bend)))
            assertEquals(expected, surface.distanceGradient(p, uv = uv))
        }
    }

    @Test
    fun distanceAndRateShareOneEvaluationOnALongWall() {
        for (count in listOf(10, 1000)) {
            val net = List(count + 1) { i -> listOf(Vec3.X * i.toDouble(), Vec3.X * i.toDouble() + Vec3.Y) }
            val knots = listOf(0.0) + (0..count).map(Int::toDouble) + count.toDouble()
            val wall = BSplineSurface(1, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net)
            val p = Vec3(2.5, 0.5, 0.125)
            val uv = wall.parametersNear(p, Vec2(2.5, 0.5), 0.125)
            forgetKeptEvaluations()
            val before = wall.evaluations
            assertEquals(tangent.x, wall.uRate(uv, tangent))
            assertEquals(p.z, wall.signedDistance(p))
            assertEquals(1L, wall.evaluations - before)
            wall.point(Vec2(1.5, 0.5))
            val warm = wall.evaluations
            assertEquals(tangent.x, wall.uRate(uv, tangent))
            assertEquals(p.z, wall.signedDistance(p))
            assertEquals(0L, wall.evaluations - warm)
        }
    }
}
