package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SectionAcrossTest {
    @Test
    fun aChamferOnASplineFindsTheCrossingWithinItsContactAtEveryParameterScale() {
        val round = Cylinder(Frame.WORLD, sqrt(0.5))
        for (span in listOf(0.001, 1.0, 1000.0)) {
            val guide = BSplineCurve(1, listOf(0.0, 0.0, span, span), listOf(Vec3.ZERO, Vec3.X))
            val first = NormalFoot(guide, Plane(Frame.WORLD), 0.5, 1.0)
            val second = NormalFoot(guide, Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y)), 0.5, -1.0)
            val band = Ruled(first, second)
            val cut = SectionAcross(band, round, 0.0, 0.0, 1.0)
            assertEquals(0.5, cut.point(0.0).x, 1e-9)
            val beyond = SectionAcross(band, Cylinder(Frame.WORLD, 2.0), 0.0, 0.0, 1.0)
            assertTrue(outcomeOf { beyond.point(0.0) } is Outcome.Failed)
        }
    }

    /**
     * A blend ending on a round its edge runs into: the round's surface runs along the blend where the cut starts, so
     * Newton's step there is without end. The cut is still found, on the round, the section's width from where it starts.
     */
    @Test
    fun aCutByAFaceThatRunsAlongTheBlendWhereItStartsIsFoundOnThatFace() {
        val radius = 5.0
        // Sections run along x at each height y from 0 to 1; the round stands on the plane, touching the line y = 0 at x = 0.
        val blend = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Z, Vec3.X))
        val round = Cylinder(Frame.fromZ(Vec3(0.0, radius, 0.0), Vec3.Z, Vec3.X), radius)
        val cut = SectionAcross(blend, round, 0.0, 0.0, 1.0)
        assertEquals(0.0, cut.point(0.0).length, 1e-9, "where it starts")
        listOf(0.25, 0.5, 1.0).forEach { height ->
            val p = cut.point(height)
            assertEquals(height, p.y, 1e-9, "on its section")
            assertEquals(sqrt(2.0 * radius * height - height * height), abs(p.x), 1e-9, "on the round at height $height")
            assertTrue(abs(round.signedDistance(p)) <= 1e-9, "on the round")
        }
    }
}
