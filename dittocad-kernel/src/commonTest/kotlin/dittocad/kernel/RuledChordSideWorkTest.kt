package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted work and accuracy checks for [ChordSide] and [Ruled]: sharing the contact evaluation between a ruled side
 * and its [ChordSide], caching the last [ChordSide] evaluation, and running scalar search steps preserve exact points,
 * derivatives, normals and clearances while keeping work independent of unrelated spline spans.
 */
class RuledChordSideWorkTest {
    private fun arcSpline(spans: Int, offsetY: Double, offsetZ: Double): BSplineCurve {
        val knots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val count = knots.size - 4
        val points = List(count) { i ->
            val t = i.toDouble() / (count - 1)
            Vec3(t * 10.0, offsetY + 0.4 * sin(t * 2.0), offsetZ + 0.3 * cos(t * 1.5))
        }
        return BSplineCurve(3, knots, points)
    }

    private fun sideRuled(spans: Int): Pair<Ruled, ChordSide> {
        val contact = arcSpline(spans, offsetY = 0.0, offsetZ = 0.0)
        val other = arcSpline(spans, offsetY = 0.0, offsetZ = 1.0)
        val pole = arcSpline(spans, offsetY = -1.0, offsetZ = 0.5)
        val far = ChordSide(contact, other, pole, poleInside = true, lift = 1.2, over = 0.2..0.8)
        return Ruled(contact, far, within = 0.2..0.8) to far
    }

    @Test
    fun ruledAndChordSideMatchDirectFormulasAndStayBoundedAcross10And1000Spans() {
        val (smallRuled, smallSide) = sideRuled(spans = 10)
        val (largeRuled, largeSide) = sideRuled(spans = 1_000)

        // Direct evaluation matches point + derivative on both orientations (normal and reflected).
        val uv = Vec2(0.42, 0.37)
        val expectedPoint = smallRuled.first.point(uv.x) + (smallSide.point(uv.x) - smallRuled.first.point(uv.x)) * uv.y
        assertEquals(expectedPoint, smallRuled.point(uv))
        val (du, dv) = smallRuled.derivatives(uv)
        val expectedDu = smallRuled.first.derivative(uv.x) * (1.0 - uv.y) + smallSide.derivative(uv.x) * uv.y
        assertEquals(expectedDu, du)
        assertEquals(smallSide.point(uv.x) - smallRuled.first.point(uv.x), dv)

        // Search settles accurately and RuledWork.steps stays bounded between 10 and 1,000 unrelated spans.
        val probeSmall = smallRuled.point(uv) + smallRuled.normal(uv) * 0.05
        val probeLarge = largeRuled.point(uv) + largeRuled.normal(uv) * 0.05
        val smallBefore = RuledWork.steps
        val foundSmall = smallRuled.parameters(probeSmall)
        val smallSteps = RuledWork.steps - smallBefore
        val largeBefore = RuledWork.steps
        val foundLarge = largeRuled.parameters(probeLarge)
        val largeSteps = RuledWork.steps - largeBefore
        assertTrue(smallRuled.point(foundSmall).distanceTo(smallRuled.point(uv)) < 1e-4)
        assertTrue(largeRuled.point(foundLarge).distanceTo(largeRuled.point(uv)) < 1e-4)
        assertTrue(
            largeSteps <= smallSteps + 2L,
            "ruled search steps must not grow with unrelated spans: 10=$smallSteps vs 1000=$largeSteps",
        )

        // Reflected ruled (ChordSide as first, contact as second) produces the same geometry.
        val reflected = Ruled(smallSide, smallRuled.first, within = 0.0..1.0)
        assertEquals(smallRuled.point(uv), reflected.point(Vec2(uv.x, 1.0 - uv.y)))
        assertTrue(smallRuled.clearance(Vec3(0.0, 50.0, 0.0)) > 40.0)
        assertTrue(largeRuled.clearance(Vec3(0.0, 50.0, 0.0)) > 40.0)
    }
}
