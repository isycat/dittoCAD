package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A V-groove across a block's top, as a scale's tick marks are cut. One flank moved out into the groove by less than
 * the groove is wide makes it shallower. Moved past the far flank's rim, it fills the groove completely: both flanks
 * go, and the top is whole again with the block's full volume.
 */
class VGrooveFilledTest {
    private fun grooved(): Body {
        val corners = listOf(Vec2(-HALF, TOP + 1.0), Vec2(-HALF, TOP), Vec2(0.0, TOP - DEPTH), Vec2(HALF, TOP), Vec2(HALF, TOP + 1.0))
        val path = (corners.drop(1) + corners.first()).map(Segment::LineTo)
        val vee = Solids.extrude(
            Profile(ProfileLoop.Path(corners.first(), path)),
            Frame(Vec3(0.0, LONG + 1.0, 0.0), Vec3.X, Vec3.Z),
            LONG + 2.0,
            "v",
        )
            .orThrow()
        return Booleans.subtract(box(WIDE, LONG, TOP, Vec3(-WIDE / 2, 0.0, 0.0), "block"), vee).orThrow()
    }

    /** The flank on the -x side. */
    private fun flank(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.normalAt(face.edges.first().midpoint).let { it.x > 0.5 && it.z > 0.5 }
    }

    @Test
    fun aFlankMovedLessThanTheGrooveIsWideMakesItShallower() {
        val body = grooved()
        val by = 0.2
        val moved = FaceMoves.moved(body, flank(body).name, by, Tolerance.DEFAULT) { true }
        assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT).map { it.message })
        // The groove's section, a right isosceles triangle, loses the strip the flank sweeps: its width by the flank's length.
        val left = (sqrt(2.0) * HALF - by)
        assertNear(WIDE * LONG * TOP - left * left / 2 * LONG, moved.properties.volume, 1e-9, "shallower:")
    }

    @Test
    fun aFlankMovedPastTheFarRimFillsTheGroove() = listOf(sqrt(2.0) * HALF + 0.1, 2.0 * HALF).forEach { by ->
        val body = grooved()
        val moved = FaceMoves.moved(body, flank(body).name, by, Tolerance.DEFAULT) { true }
        assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT).map { it.message }, "sound at $by")
        assertNear(WIDE * LONG * TOP, moved.properties.volume, 1e-9, "filled at $by:")
        assertEquals(6, moved.faces.size, "a plain block's faces at $by")
    }

    private companion object {
        const val WIDE = 10.0
        const val LONG = 6.0
        const val TOP = 4.0
        const val HALF = 0.25
        const val DEPTH = HALF
    }
}
