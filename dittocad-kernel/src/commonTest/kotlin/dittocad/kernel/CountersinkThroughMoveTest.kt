package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A plate with a hole countersunk from its top almost through, a short bore left below the countersink: an RC buggy's
 * chassis has such holes. The countersink widened by more than the bore is long goes on through the plate: the bore is
 * gone, and the countersink meets the plate's bottom, as a deeper countersink would.
 */
class CountersinkThroughMoveTest {
    /** The plate with its hole, the countersink's rim at the top [rim] in radius, down at 45° to the bore. */
    private fun plate(rim: Double = RIM): Body {
        val block = box(WIDE, WIDE, THICK, at = Vec3(-WIDE / 2, -WIDE / 2, 0.0), name = "plate")
        val bore = cylinder(HOLE, THICK + 2.0, Frame.fromZ(Vec3(0.0, 0.0, -1.0), Vec3.Z), "bore")
        // A 45° cone from [rim] at the plate's top on down past its bottom, cut out as one with the bore.
        val down = rim + 1.0
        val path = listOf(Vec2(THICK + 1.0, down), Vec2(THICK + 1.0 - down, 0.0), Vec2(THICK + 1.0, 0.0))
        val profile = Profile(ProfileLoop.Path(Vec2(THICK + 1.0, 0.0), path.map(Segment::LineTo)))
        val along = Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0))
        val sink = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.Z, Vec3.X), along, 2 * PI, "sink").orThrow()
        return Booleans.subtract(Booleans.subtract(block, bore).orThrow(), sink).orThrow()
    }

    @Test
    fun theCountersinkWidenedPastItsBoreGoesThroughThePlate() {
        val body = plate()
        val cone = body.faces.single { it.surface is Cone }
        // Along the cone's face normal, its rim widens by the distance over sin 45°; the bore, 0.5 long, goes at 0.354.
        listOf(0.2, 0.36, 0.5, 1.0).forEach { by ->
            val wider = listOf(by, -by).firstNotNullOfOrNull { signed ->
                Shells.moveFace(body, cone.name, signed).orNull()?.takeIf { checkedProperties(it).volume < checkedProperties(body).volume }
            }
            assertTrue(wider != null, "the countersink widened by $by is built")
            assertNear(checkedProperties(plate(RIM + by * sqrt(2.0))).volume, checkedProperties(wider).volume, 1e-9, "widened by $by:")
        }
    }

    private companion object {
        const val WIDE = 10.0
        const val THICK = 2.0
        const val HOLE = 1.0

        /** The countersink's rim: 1.5 deep at 45° to the bore, which runs the last 0.5 through the plate. */
        const val RIM = 2.5
    }
}
