package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A rib on a plate with a rounded foot, cut off by a ramp down to its toe on the plate, and the ramp's edge rounded: the
 * round runs down the rib's side, turns over the foot and runs out at the toe, touching the plate at one corner of the
 * short edge it ends on there and crossing it at the other. About the ellipse its middle runs along over the foot it
 * bends tighter than its radius. Resized, it ends on the plate anew: the part comes out as built at that radius.
 */
class FilletOverARampsToeResizedTest {
    private val down = Vec3(cos(SLOPE), 0.0, -sin(SLOPE))
    private val up = Vec3(sin(SLOPE), 0.0, cos(SLOPE))

    private fun part(radius: Double): Body {
        val section = Profile(
            ProfileLoop.Path(
                Vec2(-SIDE, -1.0),
                listOf(
                    Segment.LineTo(Vec2(SIDE + FOOT, -1.0)),
                    Segment.LineTo(Vec2(SIDE + FOOT, 0.0)),
                    Segment.ArcTo(Vec2(SIDE, FOOT), Vec2(SIDE + FOOT, FOOT), false),
                    Segment.LineTo(Vec2(SIDE, HEIGHT + 1.0)),
                    Segment.LineTo(Vec2(-SIDE, HEIGHT + 1.0)),
                    Segment.LineTo(Vec2(-SIDE, -1.0)),
                ),
            ),
        )
        val rib = Solids.extrude(section, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 30.0, "rib").orThrow()
        val over = Solids.box(Vec3(45.0, 12.0, 12.0), "ramp", Frame(top - down * 5.0 - Vec3.Y * 6.0, down, Vec3.Y)).orThrow()
        val plate = box(30.0, 10.0, 3.0, Vec3(0.0, -5.0, -3.0), "plate")
        val bare = Booleans.union(plate, Booleans.subtract(rib, over).orThrow()).orThrow()
        val rim = bare.edges.filter { edge ->
            val at = edge.midpoint
            abs((at - top) dot up) < ON && at.y > SIDE - ON && at.z > ON
        }
        return Blends.fillet(bare, rim, radius, "rim").orThrow()
    }

    @Test
    fun theResizedPartIsThePartBuiltAtThatRadius() {
        val body = part(RIM)
        val rim = body.faces.filter { it.name.value.startsWith("rim") }.mapTo(LinkedHashSet()) { it.name }
        listOf(RIM / 2, RIM * 0.75).forEach { radius ->
            val resized = Rounds.resize(body, rim, radius, alone = true).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(resized, listOf(body), Tolerance.DEFAULT.over(body)), "sound at $radius")
            assertNear(checkedProperties(part(radius)).volume, checkedProperties(resized).volume, 1e-7, "at $radius")
            assertEquals(body.faces.size, resized.faces.size, "no face more or fewer at $radius")
        }
    }

    private companion object {
        const val SLOPE = 0.147
        const val SIDE = 2.0
        const val HEIGHT = 3.0
        const val FOOT = 0.3
        const val RIM = 0.3
        const val ON = 1e-6
        val top = Vec3(0.0, 0.0, HEIGHT)
    }
}
