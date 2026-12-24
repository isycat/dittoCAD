package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.crossingAsBefore
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A boss with a round rim stands a little higher than a block it runs into, whose top runs smoothly into the round along
 * its edge. The boss's rim crosses the line between those two twice, at its outer side and its inner. The boss made
 * wider by more than the two lie apart, its rim still ends at its outer side.
 */
class RoundRimFollowedTest {
    private fun part(radius: Double): Body {
        val boss = cylinder(radius, 10.0, name = "boss")
        val rim = boss.edges.single { it.curve is Circle && it.midpoint.z > 9.0 }
        val block = box(40.0, 27.0, 9.93, Vec3(0.0, -13.0, 0.0), "block")
        val along = block.edges.filter { abs(it.midpoint.y) > 12.0 && it.midpoint.z > 9.0 && abs(it.midpoint.x - 20.0) < 1e-9 }
        return Booleans.union(
            Blends.fillet(boss, listOf(rim), 0.7, "rim").orThrow(),
            Blends.fillet(block, along, 1.0, "along").orThrow(),
        ).orThrow()
    }

    @Test
    fun aRimMovedFurtherThanItIsWideEndsAtItsOuterSideStill() {
        val body = part(24.0)
        val wall = body.faces.first { (it.surface as? Cylinder)?.radius == 24.0 }
        for (by in listOf(0.2, 0.5, 1.0)) {
            val made = FaceOffsets.offset(body, wall.name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound at $by")
            assertNear(checkedProperties(part(24.0 + by)).volume, checkedProperties(made).volume, what = "the volume at $by:")
        }
    }

    /** A round lies along a line, its corner a hair to one side of where they touch; lowered, it crosses the line at 6 either side. */
    @Test
    fun aFaceThatOnlyTouchedTheLineHasNoSideToKeep() {
        val round = { height: Double -> Cylinder(Frame(Vec3(0.0, height, 0.0), Vec3.X, Vec3.Y), 10.0) }
        val line = Line(Vec3.ZERO, Vec3.X)
        for (corner in listOf(-1e-9, 1e-9)) {
            val found = Vec3(6.0, 0.0, 0.0)
            assertEquals(found, crossingAsBefore(line, round(10.0) to Vec3(corner, 0.0, 0.0), round(8.0), found, 20.0))
        }
    }
}
