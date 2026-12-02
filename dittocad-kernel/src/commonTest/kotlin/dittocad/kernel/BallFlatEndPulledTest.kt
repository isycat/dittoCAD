package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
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
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A ball lever's ball: a sphere cut flat across near its top, a bore down into it from the flat. Its flat end pulled out
 * further than the sphere can follow, past where the sphere closes over the ring of the end round the bore or past the
 * sphere's top altogether, adds the end swept straight out, the bore running on up through it: as the pull's preview
 * shows, and as an extrude of the face does elsewhere.
 */
class BallFlatEndPulledTest {
    private fun ball(): Body {
        val path = listOf(
            Segment.LineTo(Vec2(RIM, TOP)),
            Segment.ArcTo(Vec2(0.0, -RADIUS), Vec2(0.0, 0.0), false),
            Segment.LineTo(Vec2(0.0, TOP - DEEP)),
            Segment.LineTo(Vec2(BORE, TOP - DEEP)),
            Segment.LineTo(Vec2(BORE, TOP)),
        )
        return Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(BORE, TOP), path)),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "ball",
        ).orThrow()
    }

    private fun end(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.edges.first().midpoint.z > TOP - 1e-6
    }

    @Test
    fun theEndPulledPastWhereTheSphereClosesOverItGoesStraightOut() = listOf(1.0, 1.613, 4.5).forEach { by ->
        val body = ball()
        val moved = FaceMoves.moved(body, end(body).name, by, Tolerance.DEFAULT) { true }
        assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT).map { it.message }, "sound at $by")
        assertNear(body.properties.volume + PI * (RIM * RIM - BORE * BORE) * by, moved.properties.volume, 1e-9, "the ring swept $by out:")
    }

    private companion object {
        const val RADIUS = 16.0
        const val TOP = 14.387
        val RIM = kotlin.math.sqrt(RADIUS * RADIUS - TOP * TOP)
        const val BORE = 5.5
        const val DEEP = 6.0
    }
}
