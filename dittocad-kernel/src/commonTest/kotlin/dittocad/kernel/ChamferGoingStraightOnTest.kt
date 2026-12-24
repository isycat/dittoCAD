package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer on the rim of a screw's cross slot where it climbs the crown of the head alone: the rim runs on smoothly over
 * the flat in the middle, a corner of it narrower than the chamfer. Past the rim's end the chamfer's face goes straight
 * on until the slot's other wall cuts it off, and adds no flat face across its end.
 */
class ChamferGoingStraightOnTest {
    /** A turned head with a small flat top and a round crown falling away from it at a tangent, a cross slot sunk in it. */
    private fun head(): Body {
        val fall = 0.9
        val (out, down) = FLAT + CROWN * sin(fall) to -CROWN * (1 - cos(fall))
        val outline = ProfileLoop.Path(
            Vec2(0.0, -3.0),
            listOf(
                Segment.LineTo(Vec2(out, -3.0)),
                Segment.LineTo(Vec2(out, down)),
                Segment.ArcTo(Vec2(FLAT, 0.0), Vec2(FLAT, -CROWN), true),
                Segment.LineTo(Vec2(0.0, 0.0)),
                Segment.LineTo(Vec2(0.0, -3.0)),
            ),
        )
        val along = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val turned = Solids.revolve(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), along, 2 * PI, "head").orThrow()
        return listOf(Vec2(HALF, REACH), Vec2(REACH, HALF)).foldIndexed(turned) { i, left, half ->
            val slot = Solids.box(
                Vec3(2 * half.x, 2 * half.y, 2.0),
                "slot$i",
                Frame(Vec3(-half.x, -half.y, -1.27), Vec3.X, Vec3.Y),
            ).orThrow()
            Booleans.subtract(left, slot).orThrow()
        }
    }

    @Test
    fun aChamferOnTheCrownGoesStraightOnToTheSlotsOtherWall() {
        val body = head()
        val rim = body.edges.single { edge ->
            val at = edge.midpoint
            abs(at.x - HALF) < NEAR && at.y > FLAT && at.z < -NEAR && at.z > -0.2
        }
        // What lies outside the chamfer's face, drawn from its two setbacks and run straight on, summed on a grid.
        listOf(0.44 to 0.09351, 0.5 to 0.12158).forEach { (size, taken) ->
            val made = Blends.chamfer(body, listOf(rim), size, "bevel").orThrow()
            assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
            assertEquals(listOf("bevel.chamfer.face"), made.faces.map { it.name.value }.filter { it.startsWith("bevel.chamfer.") })
            assertEquals(-taken, MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-4)
        }
    }

    private companion object {
        const val FLAT = 0.73
        const val CROWN = 1.22
        const val HALF = 0.263
        const val REACH = 1.205
        const val NEAR = 1e-6
    }
}
