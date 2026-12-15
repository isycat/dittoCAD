package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SectionAcrossTest {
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
